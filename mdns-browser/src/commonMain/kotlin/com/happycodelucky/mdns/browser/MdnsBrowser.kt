/*
 * mdns — public browser API.
 *
 * Shaped like ssdp-kmp's SsdpClient so the two LAN-discovery libraries read the
 * same: a live registry as a StateFlow, deltas as a SharedFlow, a suspend
 * `browse` that replaces the active set, and an idempotent `close`. SKIE turns
 * the flows into AsyncSequences and the sealed types into exhaustive enums.
 */
package com.happycodelucky.mdns.browser

import com.happycodelucky.kotlinresult.Result
import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.MdnsError
import com.happycodelucky.mdns.ServiceChange
import com.happycodelucky.mdns.ServiceTransport
import com.happycodelucky.mdns.ServiceType
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration

/**
 * A DNS-SD browser over multicast DNS: finds service instances of the browsed
 * types on the local network, resolves each to a host, port, TXT record, and
 * addresses, and keeps a live registry of them.
 *
 * Browse only — this library never advertises services.
 *
 * ```kotlin
 * val browser = MdnsBrowser()                       // platform factory
 * browser.browse(setOf(ServiceType("_airplay", ServiceTransport.Tcp)))
 * browser.services.collect { byKey -> render(byKey.values) }
 * ```
 *
 * ### Backends
 *
 * Each platform uses the most reliable resolver it has:
 * - **Apple (iOS, macOS):** the system `mDNSResponder` through `dns_sd`. No
 *   multicast entitlement; the host app needs `NSBonjourServices` listing every
 *   browsed type plus `NSLocalNetworkUsageDescription`.
 * - **Android:** the system NSD service through `NsdManager`.
 * - **JVM:** a built-in RFC 6762 querier on a multicast socket, which keeps
 *   querying for as long as the browse runs, so a device that missed the first
 *   queries (for example one dozing in Wi-Fi power save) is still found.
 *
 * ### Lifecycle
 *
 * [services] holds only resolved instances, keyed by [DiscoveredService.key].
 * A service leaves the registry when the device says goodbye, when its records
 * expire, when the platform reports it lost, or when [clearServices] is called.
 * After [stopBrowse] (or the browse timeout) the registry keeps its last-known
 * services. Call [close] when done; it is idempotent.
 */
public interface MdnsBrowser : AutoCloseable {
    /** The always-current set of resolved services, keyed by [DiscoveredService.key]. */
    public val services: StateFlow<Map<String, DiscoveredService>>

    /**
     * Live additions, updates, and removals to [services]. `replay = 0`: a late
     * collector reads [services] for current state and receives only later deltas.
     */
    public val changes: SharedFlow<ServiceChange>

    /**
     * Failures from a running browse that surface after [browse] returned — on
     * Apple, the Local Network permission being denied arrives this way. The
     * browse of the affected type stops; others continue.
     */
    public val errors: SharedFlow<MdnsError>

    /**
     * Begin (or replace) browsing for [types]. Types already being browsed keep
     * running undisturbed; types dropped from the set stop. An empty set is
     * equivalent to [stopBrowse].
     *
     * Returns once browsing has started — results arrive on [services] and
     * [changes].
     *
     * @param timeout stop browsing automatically after this long; resolved
     *   services stay in the registry. `null` (the default) browses until
     *   [stopBrowse] or [close].
     * @return success once browsing has started, or a failure holding an [MdnsError]
     *   if browsing can't start. Cancellation propagates rather than returning a failure.
     */
    public suspend fun browse(types: Set<ServiceType>, timeout: Duration? = null): Result<Unit>

    /** Stop browsing every type. The registry keeps its last-known services. */
    public suspend fun stopBrowse()

    /**
     * Drop every service from the registry, emitting [ServiceChange.Removed] with
     * [ServiceChange.Removed.Reason.Cleared] for each. A running browse keeps
     * going and the registry refills as services resolve again.
     */
    public suspend fun clearServices()

    /** Stop browsing and release platform resources. Idempotent. */
    override fun close()

    public companion object
}
