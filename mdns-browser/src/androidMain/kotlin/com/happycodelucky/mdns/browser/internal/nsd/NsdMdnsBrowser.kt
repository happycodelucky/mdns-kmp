/*
 * mdns — Android MdnsBrowser over NsdManager (the platform mDNS service).
 *
 * The system NSD service owns the mDNS socket, so there is no multicast lock and
 * no port sharing, and the Android emulator's host-bridged mDNS keeps working
 * (raw multicast never reaches an emulator — see ssdp-kmp's bridge).
 *
 * Resolution splits on API level:
 * - API 34+: `registerServiceInfoCallback` — a live subscription that delivers
 *   every address and later TXT/port changes, and reports the service lost.
 * - API 30–33: the one-shot `resolveService`, which those releases only allow one
 *   of at a time, so resolves are queued and run serially. No later updates.
 */
package com.happycodelucky.mdns.browser.internal.nsd

import android.annotation.TargetApi
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import co.touchlab.kermit.Logger
import com.happycodelucky.kotlinresult.Result
import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.MdnsError
import com.happycodelucky.mdns.ServiceChange
import com.happycodelucky.mdns.ServiceType
import com.happycodelucky.mdns.browser.MdnsBrowser
import com.happycodelucky.mdns.browser.MdnsBrowserOptions
import com.happycodelucky.mdns.browser.internal.ServiceRegistry
import com.happycodelucky.mdns.internal.decodeTxtAttributes
import com.happycodelucky.mdns.serviceKey
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * [MdnsBrowser] backed by [NsdManager].
 *
 * NSD reports a lost service without saying whether it said goodbye or lapsed,
 * so every loss here is ambiguous (`Lost`) and starts the grace period.
 */
internal class NsdMdnsBrowser(context: Context, options: MdnsBrowserOptions) : MdnsBrowser {
    private val log = Logger.withTag("mdns")
    private val nsd =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
            ?: throw MdnsError.PlatformFailed("Android NsdManager service unavailable", code = -1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val registry = ServiceRegistry(options, scope)

    // Allocated lazily on API 34+ only (pre-34 never registers ServiceInfoCallbacks).
    private val executorService =
        lazy {
            Executors.newSingleThreadExecutor { Thread(it, "mdns-nsd").apply { isDaemon = true } }
        }
    private val callbackExecutor: Executor =
        Executor { command ->
            val executor =
                synchronized(lock) {
                    if (closed) return@Executor
                    executorService.value
                }
            try {
                executor.execute(command)
            } catch (_: RejectedExecutionException) {
                // close() shut the executor down while NsdManager was delivering a
                // trailing onServiceInfoCallbackUnregistered on its binder thread.
            }
        }

    // NSD calls back on its own threads; everything below is guarded by [lock].
    private val lock = SynchronizedObject()
    private val discoveries = HashMap<ServiceType, Discovery>()
    private val resolvers = HashMap<String, Resolver>()
    private val legacyQueue = ArrayDeque<LegacyResolve>()
    private var legacyInFlight: LegacyResolve? = null
    private var legacyTimeoutJob: Job? = null
    private var legacyRetryJob: Job? = null
    private var timeoutJob: Job? = null
    private var browseGeneration = 0L
    private var closed = false

    override val services: StateFlow<Map<String, DiscoveredService>> get() = registry.services
    override val changes: SharedFlow<ServiceChange> get() = registry.changes

    override val errors: SharedFlow<MdnsError>
        field = MutableSharedFlow<MdnsError>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    //
    // Public functions
    //

    override suspend fun browse(types: Set<ServiceType>, timeout: Duration?): Result<Unit> =
        synchronized(lock) {
            check(!closed) { "MdnsBrowser is closed" }
            val started = mutableListOf<ServiceType>()
            for (type in types - discoveries.keys) {
                val discovery = Discovery(type)
                discoveries[type] = discovery
                val error =
                    runCatching { nsd.discoverServices(type.toString(), NsdManager.PROTOCOL_DNS_SD, discovery) }
                        .exceptionOrNull()
                if (error != null) {
                    discoveries.remove(type)
                    started.forEach(::stopTypeLocked)
                    return@synchronized Result.failure(
                        MdnsError.PlatformFailed("discoverServices($type): ${error.message}", code = -1),
                    )
                }
                started += type
            }
            (discoveries.keys - types).forEach(::stopTypeLocked)
            scheduleTimeoutLocked(if (types.isEmpty()) null else timeout)
            Result.success(Unit)
        }

    override suspend fun stopBrowse() {
        synchronized(lock) {
            scheduleTimeoutLocked(null)
            discoveries.keys.toList().forEach(::stopTypeLocked)
        }
    }

    override suspend fun clearServices() {
        // Restart active discoveries after clearing: NsdManager won't re-emit
        // already-resolved services (and pre-API-34 resolveService is one-shot),
        // so restarting is what refills the registry with still-live services.
        synchronized(lock) {
            val activeTypes = discoveries.keys.toList()
            activeTypes.forEach(::stopTypeLocked)
            registry.clear(ServiceChange.Removed.Reason.Cleared)
            if (closed) return
            for (type in activeTypes) {
                val discovery = Discovery(type)
                discoveries[type] = discovery
                runCatching { nsd.discoverServices(type.toString(), NsdManager.PROTOCOL_DNS_SD, discovery) }
                    .onFailure {
                        discoveries.remove(type)
                        report("discoverServices($type): ${it.message}", code = -1)
                    }
            }
        }
    }

    override fun close() {
        scope.cancel()
        val executorToShutdown: ExecutorService? =
            synchronized(lock) {
                if (closed) return
                closed = true
                timeoutJob?.cancel()
                timeoutJob = null
                legacyTimeoutJob?.cancel()
                legacyTimeoutJob = null
                legacyRetryJob?.cancel()
                legacyRetryJob = null
                browseGeneration++
                discoveries.keys.toList().forEach(::stopTypeLocked)
                if (executorService.isInitialized()) executorService.value else null
            }
        executorToShutdown?.shutdown()
    }

    //
    // Internals
    //

    /** Replace the active browse timeout; must be called with [lock] held. */
    private fun scheduleTimeoutLocked(timeout: Duration?) {
        timeoutJob?.cancel()
        val generation = ++browseGeneration
        timeoutJob =
            timeout?.let { duration ->
                scope.launch {
                    delay(duration)
                    synchronized(lock) {
                        if (!closed && browseGeneration == generation) {
                            timeoutJob = null
                            discoveries.keys.toList().forEach(::stopTypeLocked)
                        }
                    }
                }
            }
    }

    private fun stopTypeLocked(type: ServiceType) {
        discoveries.remove(type)?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        resolvers.values.filter { it.type == type }.forEach { stopResolverLocked(it.key) }
    }

    private fun stopResolverLocked(key: String) {
        val resolver = resolvers.remove(key) ?: return
        legacyQueue.removeAll { it.resolver === resolver }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) resolver.unregister()
    }

    private fun report(what: String, code: Int) {
        val error = MdnsError.PlatformFailed(what, code)
        log.w { error.message.orEmpty() }
        errors.tryEmit(error)
    }

    /** A running `discoverServices` for one type. */
    private inner class Discovery(val type: ServiceType) : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) {
            val serviceName = info.serviceName ?: return
            synchronized(lock) {
                val key = serviceKey(serviceName, type)
                if (discoveries[type] === this && key !in resolvers) {
                    val resolver = Resolver(type, serviceName, key)
                    resolvers[key] = resolver
                    resolver.start(info)
                }
            }
        }

        override fun onServiceLost(info: NsdServiceInfo) {
            val serviceName = info.serviceName ?: return
            synchronized(lock) {
                if (discoveries[type] !== this) return
                val key = serviceKey(serviceName, type)
                stopResolverLocked(key)
                registry.lost(key, ServiceChange.Removed.Reason.Lost)
            }
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            synchronized(lock) { if (discoveries[type] === this) discoveries.remove(type) }
            report("discovery of $type failed to start", errorCode)
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

        override fun onDiscoveryStarted(serviceType: String) = Unit

        override fun onDiscoveryStopped(serviceType: String) = Unit
    }

    /** Resolution of one discovered instance into a published service. */
    private inner class Resolver(val type: ServiceType, val name: String, val key: String) {
        var published: DiscoveredService? = null
        private var callback: NsdManager.ServiceInfoCallback? = null

        fun start(info: NsdServiceInfo) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                subscribe(info)
            } else {
                legacyQueue.addLast(LegacyResolve(this, info))
                pumpLegacyLocked()
            }
        }

        @TargetApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        private fun subscribe(info: NsdServiceInfo) {
            val cb =
                object : NsdManager.ServiceInfoCallback {
                    override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                        synchronized(lock) {
                            if (resolvers[key] ===
                                this@Resolver
                            ) {
                                publish(serviceInfo.port, serviceInfo.hostAddresses, serviceInfo.attributes)
                            }
                        }
                    }

                    override fun onServiceLost() {
                        synchronized(lock) {
                            if (resolvers[key] !== this@Resolver) return
                            published = null
                            registry.lost(key, ServiceChange.Removed.Reason.Lost)
                        }
                    }

                    override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                        synchronized(lock) {
                            if (resolvers[key] === this@Resolver) resolvers.remove(key)
                        }
                        report("resolve of $name failed", errorCode)
                    }

                    override fun onServiceInfoCallbackUnregistered() = Unit
                }
            callback = cb
            runCatching { nsd.registerServiceInfoCallback(info, callbackExecutor, cb) }
                .onFailure {
                    if (resolvers[key] === this) resolvers.remove(key)
                    callback = null
                    report("resolve of $name failed: ${it.message}", code = -1)
                }
        }

        @TargetApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        fun unregister() {
            callback?.let { runCatching { nsd.unregisterServiceInfoCallback(it) } }
            callback = null
        }

        /** Publish (or update) the service; called with [lock] held. */
        fun publish(port: Int, hostAddresses: List<InetAddress>, attributes: Map<String, ByteArray?>) {
            val addresses =
                hostAddresses.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress } +
                    hostAddresses.filterNot { it is Inet4Address }.mapNotNull { it.hostAddress }
            if (addresses.isEmpty()) return
            // NsdServiceInfo exposes no SRV host name, so hostname stays null.
            val service = DiscoveredService(type, name, hostname = null, port, addresses.distinct(), decodeTxtAttributes(attributes))
            if (service == published) return
            published = service
            registry.seen(service)
        }
    }

    /** A queued pre-API-34 one-shot resolve. */
    private class LegacyResolve(val resolver: Resolver, val info: NsdServiceInfo, var activeRetries: Int = 0)

    /** Start the next queued legacy resolve if none is running; called with [lock] held. */
    @Suppress("DEPRECATION")
    private fun pumpLegacyLocked() {
        if (legacyInFlight != null || legacyRetryJob != null || closed) return
        val next = legacyQueue.removeFirstOrNull() ?: return
        legacyInFlight = next
        val listener =
            object : NsdManager.ResolveListener {
                override fun onServiceResolved(info: NsdServiceInfo) {
                    synchronized(lock) {
                        if (resolvers[next.resolver.key] === next.resolver) {
                            next.resolver.publish(info.port, listOfNotNull(info.host), info.attributes)
                        }
                        if (legacyInFlight === next) finishLegacyLocked()
                    }
                }

                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    var shouldReport = true
                    synchronized(lock) {
                        val isStillTracked = resolvers[next.resolver.key] === next.resolver
                        val canRetryActive =
                            errorCode == NsdManager.FAILURE_ALREADY_ACTIVE &&
                                next.activeRetries < MAX_LEGACY_ACTIVE_RETRIES
                        if (canRetryActive && isStillTracked && !closed) {
                            // A previously timed-out resolve may still be finishing inside NsdManager;
                            // re-queue this resolve after a brief backoff instead of dropping it.
                            next.activeRetries++
                            legacyQueue.addFirst(next)
                            shouldReport = false
                            if (legacyInFlight === next) scheduleLegacyRetryLocked()
                        } else {
                            if (isStillTracked) resolvers.remove(next.resolver.key)
                            if (legacyInFlight === next) finishLegacyLocked()
                        }
                    }
                    if (shouldReport) report("resolve of ${next.resolver.name} failed", errorCode)
                }
            }
        runCatching { nsd.resolveService(next.info, listener) }
            .onSuccess {
                // Guard against API 30-32 NsdManager dropping both callbacks if
                // the device disappears mid-resolve, which would deadlock the queue.
                legacyTimeoutJob?.cancel()
                legacyTimeoutJob =
                    scope.launch {
                        delay(LEGACY_RESOLVE_TIMEOUT)
                        var timedOut = false
                        synchronized(lock) {
                            if (legacyInFlight === next) {
                                timedOut = true
                                if (resolvers[next.resolver.key] === next.resolver) resolvers.remove(next.resolver.key)
                                finishLegacyLocked()
                            }
                        }
                        if (timedOut) report("resolve of ${next.resolver.name} timed out", code = -1)
                    }
            }.onFailure {
                if (resolvers[next.resolver.key] === next.resolver) resolvers.remove(next.resolver.key)
                report("resolve of ${next.resolver.name} failed: ${it.message}", code = -1)
                finishLegacyLocked()
            }
    }

    private fun scheduleLegacyRetryLocked() {
        legacyTimeoutJob?.cancel()
        legacyTimeoutJob = null
        legacyInFlight = null
        legacyRetryJob?.cancel()
        legacyRetryJob =
            scope.launch {
                delay(LEGACY_ALREADY_ACTIVE_BACKOFF)
                synchronized(lock) {
                    legacyRetryJob = null
                    pumpLegacyLocked()
                }
            }
    }

    private fun finishLegacyLocked() {
        legacyTimeoutJob?.cancel()
        legacyTimeoutJob = null
        legacyInFlight = null
        pumpLegacyLocked()
    }

    private companion object {
        val LEGACY_RESOLVE_TIMEOUT = 10.seconds
        val LEGACY_ALREADY_ACTIVE_BACKOFF = 1.seconds
        const val MAX_LEGACY_ACTIVE_RETRIES = 5
    }
}
