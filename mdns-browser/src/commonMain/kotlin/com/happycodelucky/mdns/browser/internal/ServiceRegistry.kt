/*
 * mdns — the registry every backend feeds, and the availability state machine.
 *
 * The Apple, Android, and JVM backends discover services in very different ways,
 * but all of them end up saying "this instance resolves to X" (seen) or "this
 * instance is gone, and here's how I know" (lost). This class turns those
 * statements into availability — Available → Stale → Unavailable → retired —
 * and into the public StateFlow + change stream, so debouncing and change
 * semantics are identical on every platform.
 */
package com.happycodelucky.mdns.browser.internal

import com.happycodelucky.mdns.Availability
import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.ServiceChange
import com.happycodelucky.mdns.browser.MdnsBrowserOptions
import com.happycodelucky.mdns.internal.canonicalAddress
import com.happycodelucky.mdns.internal.thisDeviceAddresses
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration

/**
 * Thread-safe registry of services with their availability.
 *
 * Transitions:
 * - [seen] → `Available` (from any state — a returning service is an update, not
 *   a new arrival, as long as it's still remembered);
 * - [lost] with `Goodbye` → `Unavailable` at once: the service said it's leaving;
 * - [lost] with any other cause → `Stale`, then `Unavailable` once
 *   [MdnsBrowserOptions.grace] passes without a [seen];
 * - `Unavailable` for [MdnsBrowserOptions.retention] → forgotten (`Retired`).
 *
 * [services] and [changes] show only services at or above
 * [MdnsBrowserOptions.minimumAvailability]; every mutation diffs that view.
 *
 * Callers may be on any thread (a dispatch queue on Apple, an executor on
 * Android, the querier's coroutine on the JVM). Mutations are short, non-suspending
 * critical sections, so they run under an atomicfu lock rather than a `Mutex`.
 * Changes are emitted with `tryEmit` while the lock is held, which keeps the
 * change order identical to the state order.
 *
 * With [MdnsBrowserOptions.excludeThisDevice], a service whose addresses include
 * one of [thisDeviceAddresses] is never recorded.
 *
 * @param scope runs the grace and retention timers; the owning browser's scope,
 *   so [close][kotlinx.coroutines.CoroutineScope] cancels them.
 * @param thisDeviceAddresses this device's interface addresses in canonical form
 *   (see `canonicalAddress`). Called per sighting, not cached: DHCP and network
 *   changes move them, and listing interfaces is cheap next to a resolve.
 */
internal class ServiceRegistry(
    private val options: MdnsBrowserOptions,
    private val scope: CoroutineScope,
    private val thisDeviceAddresses: () -> Set<String> = ::thisDeviceAddresses,
) {
    private val lock = SynchronizedObject()

    /** Every remembered service, whatever its availability. */
    private val entries = LinkedHashMap<String, Entry>()

    /** Bumped on every transition, so a timer armed for an older state does nothing. */
    private var generation = 0L

    private class Entry(
        val service: DiscoveredService,
        /** What started the service's departure; null while it's available. */
        val cause: ServiceChange.Removed.Reason?,
        val generation: Long,
    )

    val services: StateFlow<Map<String, DiscoveredService>>
        field = MutableStateFlow<Map<String, DiscoveredService>>(emptyMap())

    val changes: SharedFlow<ServiceChange>
        field =
        MutableSharedFlow<ServiceChange>(
            extraBufferCapacity = CHANGE_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    /** [service] is resolved and confirmed right now: record it as `Available`. */
    fun seen(service: DiscoveredService) {
        if (options.excludeThisDevice && isOnThisDevice(service)) {
            // Normally never recorded; drop one that became this device's (an
            // address moved here) as an ambiguous loss.
            mutate(retiredReason = ServiceChange.Removed.Reason.Lost) { entries.remove(service.key) }
            return
        }
        val available = service.copy(availability = Availability.Available)
        mutate(retiredReason = null) {
            val current = entries[available.key]
            if (current?.service != available) entries[available.key] = Entry(available, cause = null, generation = ++generation)
        }
    }

    /**
     * The service under [key] is gone, as far as the backend can tell. A `Goodbye`
     * is definite; every other [cause] is ambiguous and starts the grace period.
     * No-op for an unknown key, or one that's already further gone.
     */
    fun lost(key: String, cause: ServiceChange.Removed.Reason) {
        mutate(retiredReason = null) {
            val entry = entries[key] ?: return@mutate
            val definite = cause == ServiceChange.Removed.Reason.Goodbye
            when {
                definite && entry.service.availability != Availability.Unavailable -> {
                    markUnavailable(key, entry.service, cause)
                }

                !definite && entry.service.availability == Availability.Available -> {
                    val next = Entry(entry.service.copy(availability = Availability.Stale), cause, ++generation)
                    entries[key] = next
                    after(options.grace, key, next.generation) { markUnavailable(key, next.service, cause) }
                }
            }
        }
    }

    /** Forget every service, emitting `Removed` with [reason] for each listed one. */
    fun clear(reason: ServiceChange.Removed.Reason) {
        mutate(retiredReason = reason) {
            entries.clear()
            generation++
        }
    }

    //
    // Internals
    //

    private fun isOnThisDevice(service: DiscoveredService): Boolean {
        val mine = thisDeviceAddresses()
        return service.addresses.any { canonicalAddress(it) in mine }
    }

    /** Record [service] as `Unavailable` (with [cause]) and arm its retention timer. Call with [lock] held. */
    private fun markUnavailable(key: String, service: DiscoveredService, cause: ServiceChange.Removed.Reason?) {
        val next = Entry(service.copy(availability = Availability.Unavailable), cause, ++generation)
        entries[key] = next
        options.retention?.let { retention -> after(retention, key, next.generation) { entries.remove(key) } }
    }

    /**
     * Run [action] under the lock after [delay], unless the service under [key] has
     * moved on (a newer [generation]) in the meantime.
     */
    private fun after(delay: Duration, key: String, armedAt: Long, action: () -> Unit) {
        scope.launch {
            delay(delay)
            mutate(retiredReason = ServiceChange.Removed.Reason.Retired) {
                if (entries[key]?.generation == armedAt) action()
            }
        }
    }

    /**
     * Apply [change] to [entries] and publish the difference in the visible view.
     *
     * A service that leaves the view while still remembered reports its own
     * departure cause; one that leaves because it was dropped from [entries]
     * reports [retiredReason] (`Retired` for a retention timer, the caller's
     * reason for [clear]).
     */
    private inline fun mutate(retiredReason: ServiceChange.Removed.Reason?, change: () -> Unit) {
        synchronized(lock) {
            val before = services.value
            change()
            val after = visible()
            if (after == before) return
            services.value = after
            for ((key, old) in before) {
                if (key in after) continue
                val entry = entries[key]
                val reason = entry?.cause ?: retiredReason ?: ServiceChange.Removed.Reason.Lost
                changes.tryEmit(ServiceChange.Removed(entry?.service ?: old, reason))
            }
            for ((key, service) in after) {
                val old = before[key]
                when {
                    old == null -> changes.tryEmit(ServiceChange.Found(service))
                    old != service -> changes.tryEmit(ServiceChange.Updated(service, old))
                }
            }
        }
    }

    private fun visible(): Map<String, DiscoveredService> =
        entries.entries
            .filter {
                it.value.service.availability
                    .isAtLeast(options.minimumAvailability)
            }.associate { it.key to it.value.service }

    private companion object {
        // Generous: a busy LAN resolves a few dozen services in a burst, and a
        // slow collector should lose the oldest deltas, never block a backend.
        const val CHANGE_BUFFER = 256
    }
}
