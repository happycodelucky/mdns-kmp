/*
 * mdns-browser-testing — a scriptable MdnsBrowser for consumer tests.
 *
 * Lets an app's discovery layer be tested under `runTest` without a network:
 * the test decides which services "appear", "change", and "leave", and asserts
 * what the code under test asked to browse.
 */
package com.happycodelucky.mdns.browser.testing

import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.MdnsError
import com.happycodelucky.mdns.ServiceChange
import com.happycodelucky.mdns.ServiceTransport
import com.happycodelucky.mdns.ServiceType
import com.happycodelucky.mdns.browser.MdnsBrowser
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration

/**
 * A fake [MdnsBrowser]. Nothing resolves on its own: call [found], [update],
 * [remove], and [fail] to script the network.
 *
 * ```kotlin
 * val mdns = FakeMdnsBrowser()
 * val scanner = MyScanner(mdns)
 * scanner.start()
 * assertEquals(setOf(ServiceType("_airplay", ServiceTransport.Tcp)), mdns.browsedTypes.value)
 * mdns.found(appleTv)
 * ```
 *
 * Unlike a real browser, [found] publishes whether or not the service's type is
 * being browsed — tests usually want the event regardless.
 */
public class FakeMdnsBrowser : MdnsBrowser {
    private val lock = SynchronizedObject()
    private val calls = mutableListOf<Pair<Set<ServiceType>, Duration?>>()

    override val services: StateFlow<Map<String, DiscoveredService>>
        field = MutableStateFlow<Map<String, DiscoveredService>>(emptyMap())

    override val changes: SharedFlow<ServiceChange>
        field = MutableSharedFlow<ServiceChange>(extraBufferCapacity = 64)

    override val errors: SharedFlow<MdnsError>
        field = MutableSharedFlow<MdnsError>(extraBufferCapacity = 16)

    /** The types the code under test is currently browsing. */
    public val browsedTypes: StateFlow<Set<ServiceType>>
        field = MutableStateFlow<Set<ServiceType>>(emptySet())

    /** Every [browse] call's arguments, in order. */
    public val browseCalls: List<Pair<Set<ServiceType>, Duration?>> get() = synchronized(lock) { calls.toList() }

    /** Whether [close] has been called. */
    public var isClosed: Boolean = false
        private set

    /** When non-null, the next [browse] throws this instead of browsing. */
    public var browseFailure: MdnsError? = null

    override suspend fun browse(types: Set<ServiceType>, timeout: Duration?) {
        browseFailure?.let {
            browseFailure = null
            throw it
        }
        synchronized(lock) { calls += types to timeout }
        browsedTypes.value = types
    }

    override suspend fun stopBrowse() {
        browsedTypes.value = emptySet()
    }

    override suspend fun clearServices() {
        val current = services.value
        services.value = emptyMap()
        current.values.forEach { changes.emit(ServiceChange.Removed(it, ServiceChange.Removed.Reason.Cleared)) }
    }

    override fun close() {
        isClosed = true
        browsedTypes.value = emptySet()
    }

    /** Publish [service] as newly found (or, if its key is already tracked, as updated). */
    public suspend fun found(service: DiscoveredService) {
        val previous = services.value[service.key]
        services.value += service.key to service
        changes.emit(if (previous == null) ServiceChange.Found(service) else ServiceChange.Updated(service, previous))
    }

    /** Publish a new version of a tracked service. Same as [found] for a tracked key. */
    public suspend fun update(service: DiscoveredService): Unit = found(service)

    /** Remove [service] with [reason]. No-op if it isn't tracked. */
    public suspend fun remove(service: DiscoveredService, reason: ServiceChange.Removed.Reason = ServiceChange.Removed.Reason.Goodbye) {
        val previous = services.value[service.key] ?: return
        services.value -= service.key
        changes.emit(ServiceChange.Removed(previous, reason))
    }

    /** Deliver [error] on [errors], as a running browse failure would. */
    public suspend fun fail(error: MdnsError) {
        errors.emit(error)
    }
}
