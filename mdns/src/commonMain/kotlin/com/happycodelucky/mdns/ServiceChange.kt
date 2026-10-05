/*
 * mdns — registry change events.
 *
 * Emitted on [com.happycodelucky.mdns.MdnsClient.changes]. Sealed so SKIE renders
 * it as an exhaustive Swift enum — Swift consumers `switch` over it with no
 * `default` branch.
 */
package com.happycodelucky.mdns

/**
 * A change to the service registry.
 *
 * [MdnsClient.services] exposes the full current set as a `StateFlow`;
 * [ServiceChange] is the event-stream complement for consumers that want deltas.
 */
public sealed interface ServiceChange {
    /** The service the change concerns (the post-change record for [Updated]). */
    public val service: DiscoveredService

    /** A service resolved for the first time and joined the registry. */
    public data class Found(override val service: DiscoveredService) : ServiceChange

    /**
     * A tracked service changed: new TXT values, a new port, a moved host, or a
     * changed address set. [service] is the new record; [previous] the old one.
     */
    public data class Updated(override val service: DiscoveredService, val previous: DiscoveredService) : ServiceChange

    /** A service left the registry. [reason] says why. */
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

            /** The consumer cleared the registry with [MdnsClient.clearServices]. */
            Cleared,
        }
    }
}
