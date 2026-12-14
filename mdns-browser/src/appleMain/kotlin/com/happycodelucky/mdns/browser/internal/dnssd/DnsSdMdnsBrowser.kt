/*
 * mdns — Apple MdnsBrowser over dns_sd (mDNSResponder).
 *
 * One implementation for iOS and macOS. dns_sd talks to the system
 * mDNSResponder, which already runs a continuously-querying, cache-sharing mDNS
 * stack for the whole OS — so there is no socket here, no multicast entitlement,
 * and no port-5353 sharing. The host app needs `NSBonjourServices` (every browsed
 * type) and `NSLocalNetworkUsageDescription`.
 *
 * Why dns_sd rather than Network.framework's NWBrowser: NWBrowser reports a
 * service *endpoint*, not its host, port, or addresses — getting those means
 * opening a connection. dns_sd's Browse → Resolve → GetAddrInfo chain yields all
 * of them, plus TXT updates, without connecting to anything.
 *
 * Threading: every dns_sd operation is scheduled on one private serial dispatch
 * queue, and all mutable state below is touched only from that queue.
 */
@file:OptIn(ExperimentalForeignApi::class)

package com.happycodelucky.mdns.browser.internal.dnssd

import co.touchlab.kermit.Logger
import com.happycodelucky.kotlinresult.Result
import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.MdnsError
import com.happycodelucky.mdns.ServiceChange
import com.happycodelucky.mdns.ServiceType
import com.happycodelucky.mdns.browser.MdnsBrowser
import com.happycodelucky.mdns.browser.MdnsBrowserOptions
import com.happycodelucky.mdns.browser.internal.ServiceRegistry
import com.happycodelucky.mdns.internal.decodeTxtStrings
import com.happycodelucky.mdns.internal.dns.splitTxtRdata
import com.happycodelucky.mdns.serviceKey
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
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
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.darwin.DNSServiceBrowse
import platform.darwin.DNSServiceErrorType
import platform.darwin.DNSServiceFlags
import platform.darwin.DNSServiceGetAddrInfo
import platform.darwin.DNSServiceRef
import platform.darwin.DNSServiceRefDeallocate
import platform.darwin.DNSServiceRefVar
import platform.darwin.DNSServiceResolve
import platform.darwin.DNSServiceSetDispatchQueue
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create
import platform.darwin.kDNSServiceErr_NoError
import platform.darwin.kDNSServiceErr_PolicyDenied
import platform.darwin.kDNSServiceFlagsAdd
import platform.darwin.kDNSServiceProtocol_IPv4
import platform.darwin.kDNSServiceProtocol_IPv6
import platform.posix.NI_NUMERICHOST
import platform.posix.getnameinfo
import platform.posix.sockaddr
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration

private const val LOCAL_DOMAIN = "local."
private const val MAX_HOST = 1025

/**
 * [MdnsBrowser] backed by dns_sd.
 *
 * dns_sd reports a removal the same way whether the service said goodbye or its
 * records lapsed, so every loss here is ambiguous (`Lost`) and starts the grace
 * period.
 *
 * @param options the availability policy handed to the registry.
 * @param interfaceIndex the interface to browse on; `0` (kDNSServiceInterfaceIndexAny)
 *   browses every interface.
 */
internal class DnsSdMdnsBrowser(private val interfaceIndex: UInt, options: MdnsBrowserOptions) : MdnsBrowser {
    private val log = Logger.withTag("mdns")
    private val queue = dispatch_queue_create("com.happycodelucky.mdns.dnssd", null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val registry = ServiceRegistry(options, scope)

    // --- Queue-owned state ----------------------------------------------------
    private val browses = HashMap<ServiceType, BrowseOperation>()
    private val instances = HashMap<String, Instance>()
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
        onQueue {
            check(!closed) { "MdnsBrowser is closed" }
            val started = mutableListOf<ServiceType>()
            try {
                for (type in types - browses.keys) {
                    val op = BrowseOperation(type)
                    op.start()
                    browses[type] = op
                    started += type
                }
            } catch (e: MdnsError) {
                started.forEach(::stopType)
                return@onQueue Result.failure(e)
            }
            (browses.keys - types).forEach(::stopType)
            scheduleTimeoutOnQueue(if (types.isEmpty()) null else timeout)
            Result.success(Unit)
        }

    override suspend fun stopBrowse() {
        onQueue {
            scheduleTimeoutOnQueue(null)
            browses.keys.toList().forEach(::stopType)
        }
    }

    override suspend fun clearServices() {
        // Restart active browse operations after clearing: dns_sd will not
        // re-deliver resolve/address callbacks for already-resolved, unchanged
        // services, so restarting is what refills the registry with live ones.
        onQueue {
            val activeTypes = browses.keys.toList()
            activeTypes.forEach(::stopType)
            registry.clear(ServiceChange.Removed.Reason.Cleared)
            if (closed) return@onQueue
            for (type in activeTypes) {
                runCatching {
                    val op = BrowseOperation(type)
                    op.start()
                    browses[type] = op
                }.onFailure { (it as? MdnsError)?.let(errors::tryEmit) }
            }
        }
    }

    override fun close() {
        scope.cancel()
        dispatch_async(queue) {
            if (closed) return@dispatch_async
            closed = true
            timeoutJob?.cancel()
            timeoutJob = null
            browseGeneration++
            browses.keys.toList().forEach(::stopType)
        }
    }

    //
    // Internals
    //

    /** Run [block] on the dns_sd queue and return its result (or rethrow its failure). */
    private suspend fun <T> onQueue(block: () -> T): T =
        suspendCancellableCoroutine { cont ->
            dispatch_async(queue) {
                if (!cont.isActive) return@dispatch_async
                runCatching(block).fold(
                    onSuccess = { if (cont.isActive) cont.resume(it) },
                    onFailure = { if (cont.isActive) cont.resumeWithException(it) },
                )
            }
        }

    /** Replace the active browse timeout; must be called on [queue]. */
    private fun scheduleTimeoutOnQueue(timeout: Duration?) {
        timeoutJob?.cancel()
        val generation = ++browseGeneration
        timeoutJob =
            timeout?.let { duration ->
                scope.launch {
                    delay(duration)
                    dispatch_async(queue) {
                        if (!closed && browseGeneration == generation) {
                            timeoutJob = null
                            browses.keys.toList().forEach(::stopType)
                        }
                    }
                }
            }
    }

    /** Stop browsing [type]; its services stay published until cleared. */
    private fun stopType(type: ServiceType) {
        browses.remove(type)?.cancel()
        instances.values.filter { it.type == type }.forEach { instance ->
            instance.cancel()
            instances.remove(instance.key)
        }
    }

    private fun report(error: Int, what: String) {
        val mapped =
            if (error == kDNSServiceErr_PolicyDenied) {
                MdnsError.PermissionDenied("$what: Local Network access denied, or the type is missing from NSBonjourServices")
            } else {
                MdnsError.PlatformFailed(what, error)
            }
        log.w { mapped.message.orEmpty() }
        errors.tryEmit(mapped)
    }

    /** A running `DNSServiceBrowse` for one type. */
    private inner class BrowseOperation(val type: ServiceType) {
        private var self: StableRef<BrowseOperation>? = null
        private var ref: DNSServiceRef? = null

        /** Start browsing. @throws MdnsError if dns_sd refuses the request. */
        fun start() {
            val handle = StableRef.create(this)
            runCatching {
                ref =
                    startOperation("browse $type") { out ->
                        DNSServiceBrowse(out, 0u, interfaceIndex, type.toString(), LOCAL_DOMAIN, browseReply, handle.asCPointer())
                    }
                self = handle
            }.onFailure { handle.dispose() }.getOrThrow()
        }

        fun onReply(flags: DNSServiceFlags, ifIndex: UInt, error: DNSServiceErrorType, name: String, domain: String) {
            if (error != kDNSServiceErr_NoError) {
                report(error, "browse $type")
                stopType(type)
                return
            }
            val key = serviceKey(name, type)
            if (flags and kDNSServiceFlagsAdd != 0u) {
                // The same instance is reported once per interface it's seen on;
                // resolve it once and count the interfaces. Resolve on the browser's
                // interface (any, by default) rather than the one reported first:
                // this Mac's own services are reported on lo0 first, and resolving
                // there yields only ::1.
                val instance = instances.getOrPut(key) { Instance(type, name, domain).also { it.resolve(interfaceIndex) } }
                instance.interfaces += ifIndex
            } else {
                val instance = instances[key] ?: return
                instance.interfaces -= ifIndex
                if (instance.interfaces.isEmpty()) {
                    instance.cancel()
                    instances.remove(key)
                    registry.lost(key, ServiceChange.Removed.Reason.Lost)
                }
            }
        }

        fun cancel() {
            ref?.let(::DNSServiceRefDeallocate)
            ref = null
            self?.dispose()
            self = null
        }
    }

    /** One browsed instance being resolved: SRV + TXT via Resolve, then addresses via GetAddrInfo. */
    private inner class Instance(val type: ServiceType, val name: String, val domain: String) {
        val key = serviceKey(name, type)
        val interfaces = HashSet<UInt>()
        var published: DiscoveredService? = null
        private var self: StableRef<Instance>? = StableRef.create(this)
        private var resolveRef: DNSServiceRef? = null
        private var addressRef: DNSServiceRef? = null
        private var host: String? = null
        private var port = 0
        private var txt: Map<String, String>? = null
        private val addressesByInterface = HashMap<UInt, LinkedHashSet<String>>()

        fun resolve(ifIndex: UInt) {
            val handle = self ?: return
            // Left running: while the operation is live, dns_sd calls back again
            // whenever the SRV or TXT changes.
            resolveRef =
                runCatching {
                    startOperation("resolve $name") { out ->
                        DNSServiceResolve(out, 0u, ifIndex, name, type.toString(), domain, resolveReply, handle.asCPointer())
                    }
                }.onFailure { (it as? MdnsError)?.let(errors::tryEmit) }.getOrNull()
        }

        fun onResolved(error: DNSServiceErrorType, target: String, networkPort: UShort, txtBytes: ByteArray) {
            if (error != kDNSServiceErr_NoError) {
                report(error, "resolve $name")
                return
            }
            val handle = self ?: return
            // dns_sd hands the port over in network byte order.
            port = networkPort.byteSwapped()
            txt = decodeTxtStrings(splitTxtRdata(txtBytes))
            if (!target.equals(host, ignoreCase = true)) {
                host = target
                addressesByInterface.clear()
                addressRef?.let(::DNSServiceRefDeallocate)
                addressRef =
                    runCatching {
                        startOperation("addresses of $target") { out ->
                            DNSServiceGetAddrInfo(
                                out,
                                0u,
                                interfaceIndex,
                                kDNSServiceProtocol_IPv4 or kDNSServiceProtocol_IPv6,
                                target,
                                addressReply,
                                handle.asCPointer(),
                            )
                        }
                    }.onFailure { (it as? MdnsError)?.let(errors::tryEmit) }.getOrNull()
            }
            publish()
        }

        fun onAddress(ifIndex: UInt, flags: DNSServiceFlags, error: DNSServiceErrorType, address: String?) {
            // Errors here are usually transient (no AAAA for an IPv4-only host);
            // the service is still published from whatever addresses we have.
            if (error != kDNSServiceErr_NoError || address == null) return
            if (flags and kDNSServiceFlagsAdd != 0u) {
                addressesByInterface.getOrPut(ifIndex) { LinkedHashSet() } += address
            } else {
                val set = addressesByInterface[ifIndex]
                if (set != null) {
                    set -= address
                    if (set.isEmpty()) addressesByInterface.remove(ifIndex)
                }
            }
            publish()
        }

        private fun publish() {
            val host = host
            val txt = txt
            if (host == null || txt == null) return
            val allAddresses = addressesByInterface.values.flatten().distinct()
            when {
                allAddresses.isEmpty() -> {
                    if (published != null) {
                        published = null
                        registry.lost(key, ServiceChange.Removed.Reason.Lost)
                    }
                }

                else -> {
                    // A service on this host resolves to its loopback addresses too;
                    // they mean nothing to anyone else on the LAN, so keep them only
                    // when they're all there is (a service bound to lo0 alone).
                    val routable = allAddresses.filterNot(::isLoopback).ifEmpty { allAddresses }
                    val ordered = routable.filter { ':' !in it } + routable.filter { ':' in it }
                    val service = DiscoveredService(type, name, host, port, ordered, txt)
                    if (service != published) {
                        published = service
                        registry.seen(service)
                    }
                }
            }
        }

        fun cancel() {
            resolveRef?.let(::DNSServiceRefDeallocate)
            addressRef?.let(::DNSServiceRefDeallocate)
            resolveRef = null
            addressRef = null
            self?.dispose()
            self = null
        }
    }

    /**
     * Create a dns_sd operation with [create] and attach it to the queue.
     *
     * @throws MdnsError if dns_sd returns an error code.
     */
    private fun startOperation(what: String, create: (CPointer<DNSServiceRefVar>) -> DNSServiceErrorType): DNSServiceRef? =
        memScoped {
            val out = alloc<DNSServiceRefVar>()
            val error = create(out.ptr)
            if (error != kDNSServiceErr_NoError) {
                throw if (error == kDNSServiceErr_PolicyDenied) {
                    MdnsError.PermissionDenied(what)
                } else {
                    MdnsError.PlatformFailed(what, error)
                }
            }
            val ref = out.value
            val queueError = DNSServiceSetDispatchQueue(ref, queue)
            if (queueError != kDNSServiceErr_NoError) {
                ref?.let(::DNSServiceRefDeallocate)
                throw MdnsError.PlatformFailed("$what (dispatch queue)", queueError)
            }
            ref
        }

    private companion object {
        // dns_sd takes plain C function pointers, which can't capture; each
        // callback recovers its Kotlin owner from the context pointer.

        val browseReply =
            staticCFunction {
                _: DNSServiceRef?,
                flags: DNSServiceFlags,
                ifIndex: UInt,
                error: DNSServiceErrorType,
                name: CPointer<ByteVar>?,
                _: CPointer<ByteVar>?,
                domain: CPointer<ByteVar>?,
                context: COpaquePointer?,
                ->
                context?.asStableRef<BrowseOperation>()?.get()?.onReply(
                    flags,
                    ifIndex,
                    error,
                    name?.toKString().orEmpty(),
                    domain?.toKString() ?: LOCAL_DOMAIN,
                )
                Unit
            }

        val resolveReply =
            staticCFunction {
                _: DNSServiceRef?,
                _: DNSServiceFlags,
                _: UInt,
                error: DNSServiceErrorType,
                _: CPointer<ByteVar>?,
                target: CPointer<ByteVar>?,
                port: UShort,
                txtLength: UShort,
                txt: CPointer<UByteVar>?,
                context: COpaquePointer?,
                ->
                val bytes = if (txt != null && txtLength.toInt() > 0) txt.readBytes(txtLength.toInt()) else ByteArray(0)
                context?.asStableRef<Instance>()?.get()?.onResolved(error, target?.toKString().orEmpty(), port, bytes)
                Unit
            }

        val addressReply =
            staticCFunction {
                _: DNSServiceRef?,
                flags: DNSServiceFlags,
                ifIndex: UInt,
                error: DNSServiceErrorType,
                _: CPointer<ByteVar>?,
                address: CPointer<sockaddr>?,
                _: UInt,
                context: COpaquePointer?,
                ->
                context?.asStableRef<Instance>()?.get()?.onAddress(ifIndex, flags, error, address?.let(::numericHost))
                Unit
            }

        /** dns_sd hands ports over in network (big-endian) byte order; swap to host order. */
        @Suppress("MagicNumber") // A byte swap: shift by one byte, mask one byte.
        fun UShort.byteSwapped(): Int = ((toInt() and 0xFF) shl 8) or (toInt() shr 8 and 0xFF)

        /** Whether [address] is a loopback address (`127.0.0.0/8`, `::1`, or any `%lo0`-scoped one). */
        fun isLoopback(address: String): Boolean = address.startsWith("127.") || address == "::1" || address.endsWith("%lo0")

        /** `sockaddr` → numeric host text; IPv6 link-local keeps its `%zone`. */
        fun numericHost(address: CPointer<sockaddr>): String? =
            memScoped {
                val buffer = allocArray<ByteVar>(MAX_HOST)
                val result = getnameinfo(address, address.pointed.sa_len.toUInt(), buffer, MAX_HOST.toUInt(), null, 0u, NI_NUMERICHOST)
                if (result != 0) null else buffer.toKString()
            }
    }
}
