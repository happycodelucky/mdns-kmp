/*
 * mdns — how an MdnsBrowser treats services that come and go.
 */
package com.happycodelucky.mdns.browser

import com.happycodelucky.mdns.Availability
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

/**
 * Availability policy for an [MdnsBrowser].
 *
 * ```kotlin
 * // A stable device list: keep services through short gaps, show them as stale.
 * MdnsBrowser(options = MdnsBrowserOptions(minimumAvailability = Availability.Stale))
 * ```
 *
 * From Swift, use [withSeconds] — `Duration` doesn't bridge to Swift.
 */
public class MdnsBrowserOptions(
    /**
     * The least certain [Availability] a service may have and still be listed in
     * `services` / `changes`. The default, [Availability.Available], lists only
     * services confirmed right now — so one that flaps also blinks in and out of
     * the list. [Availability.Stale] keeps it listed through [grace];
     * [Availability.Unavailable] also lists known-gone services until [retention].
     */
    public val minimumAvailability: Availability = Availability.Available,
    /**
     * How long an ambiguously lost service stays [Availability.Stale] before
     * it's declared [Availability.Unavailable]. Long enough to ride out advertising
     * gaps and power-save naps; short enough that a UI isn't left showing a device
     * that's really gone.
     */
    public val grace: Duration = DEFAULT_GRACE,
    /**
     * How long an [Availability.Unavailable] service is remembered before it's
     * dropped (`Removed` with `Retired`). `null` remembers it until
     * `clearServices()` or `close()`.
     */
    public val retention: Duration? = DEFAULT_RETENTION,
    /**
     * Leave out services hosted on this device — a Mac's own AirPlay receiver, an
     * app on this phone advertising itself — so only other devices are listed.
     * A service counts as this device's when any of its addresses belongs to one
     * of this device's network interfaces (loopback included).
     */
    public val excludeThisDevice: Boolean = false,
) {
    init {
        require(!grace.isNegative()) { "grace must not be negative: $grace" }
        require(retention?.isNegative() != true) { "retention must not be negative: $retention" }
    }

    override fun toString(): String =
        "MdnsBrowserOptions(minimumAvailability=$minimumAvailability, grace=$grace, retention=$retention, " +
            "excludeThisDevice=$excludeThisDevice)"

    public companion object {
        /** Default [grace]: covers typical re-announce intervals and Wi-Fi power-save gaps. */
        public val DEFAULT_GRACE: Duration = 60.seconds

        /** Default [retention]. */
        public val DEFAULT_RETENTION: Duration = 30.minutes

        /**
         * Build options with plain seconds — the Swift-friendly form.
         *
         * @param retentionSeconds `null` remembers unavailable services until cleared.
         */
        public fun withSeconds(
            minimumAvailability: Availability = Availability.Available,
            graceSeconds: Double = DEFAULT_GRACE.toDouble(DurationUnit.SECONDS),
            retentionSeconds: Double? = DEFAULT_RETENTION.toDouble(DurationUnit.SECONDS),
            excludeThisDevice: Boolean = false,
        ): MdnsBrowserOptions =
            MdnsBrowserOptions(
                minimumAvailability = minimumAvailability,
                grace = graceSeconds.seconds,
                retention = retentionSeconds?.seconds,
                excludeThisDevice = excludeThisDevice,
            )
    }
}
