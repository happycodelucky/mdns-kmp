/*
 * mdns — how sure we are that a service is still there.
 *
 * mDNS services come and go: a device dozing in Wi-Fi power save misses a refresh,
 * a TTL lapses between announcements, a platform reports "lost" and then "found"
 * seconds later. Rather than make every consumer debounce that, the registry
 * tracks each service's availability and only declares it gone once it's sure.
 */
package com.happycodelucky.mdns

/**
 * A service's availability, from most to least certain it can be reached.
 *
 * The order is meaningful: a browser configured with a minimum availability
 * lists every service at that level *or above* (see [isAtLeast]).
 */
public enum class Availability {
    /** Resolved and recently confirmed: announced, re-announced, or answering queries. */
    Available,

    /**
     * Was [Available], but its last confirmation has gone stale: its records
     * expired, or the platform reported it gone without saying why. Inside the
     * grace period it may well come back (an advertising gap, a device waking from
     * power save), and if it does it returns to [Available] as an update, not a new
     * arrival.
     */
    Stale,

    /**
     * Known to be gone: it announced its departure (an mDNS goodbye), or it stayed
     * [Stale] for the whole grace period. Kept for the retention period, so
     * a UI can show it as offline, and then forgotten.
     */
    Unavailable,
    ;

    /** Whether this level is [level] or more certain, e.g. `Available.isAtLeast(Stale)` is true. */
    public fun isAtLeast(level: Availability): Boolean = ordinal <= level.ordinal
}
