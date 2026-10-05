/*
 * mdns — registry change events.
 *
 * Emitted on `MdnsBrowser.changes`. Sealed so SKIE renders
 * it as an exhaustive Swift enum — Swift consumers `switch` over it with no
 * `default` branch.
 */
package com.happycodelucky.mdns

/**
 * A change to the browser's list of services.
 *
 * `MdnsBrowser.services` exposes the current list as a `StateFlow`; [ServiceChange]
 * is the event-stream complement. Both describe the same view: the services at or
 * above the browser's minimum [Availability]. A service moving between levels
 * inside that view is an [Updated]; crossing out of it is a [Removed].
 */
public sealed interface ServiceChange {
    /** The service the change concerns (the post-change record for [Updated]). */
    public val service: DiscoveredService

    /** A service entered the list: newly resolved, or back above the minimum availability. */
    public data class Found(override val service: DiscoveredService) : ServiceChange

    /**
     * A listed service changed: new TXT values, a new port, a moved host, a changed
     * address set, or a different [Availability]. [service] is the new record;
     * [previous] the old one.
     */
    public data class Updated(override val service: DiscoveredService, val previous: DiscoveredService) : ServiceChange

    /**
     * A service left the list. [service] is its last record, carrying the
     * availability it fell to; [reason] says what started its departure.
     */
    public data class Removed(override val service: DiscoveredService, val reason: Reason) : ServiceChange {
        /** Why a service was removed. */
        public enum class Reason {
            /** The device announced the service's departure (a TTL-0 "goodbye" record). */
            Goodbye,

            /** The service's records reached their TTL without being refreshed. */
            Expired,

            /**
             * The platform reported the service gone without saying whether it was a
             * goodbye or an expiry (Apple's `dns_sd`, Android's `NsdManager`).
             */
            Lost,

            /** The consumer cleared the registry with `MdnsBrowser.clearServices`. */
            Cleared,

            /**
             * The service stayed [Availability.Unavailable] for the browser's whole
             * retention period and was forgotten.
             */
            Retired,
        }
    }
}
