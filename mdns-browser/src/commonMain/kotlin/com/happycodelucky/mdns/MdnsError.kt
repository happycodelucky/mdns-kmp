/*
 * mdns — error type.
 *
 * A sealed exception hierarchy (not kotlin.Result) so Swift consumers can
 * `switch` exhaustively via SKIE, and so `@Throws`-annotated suspend functions
 * surface typed failures. Platform error codes are carried as text in `details`
 * because native error types aren't portable across the KMP targets.
 */
package com.happycodelucky.mdns

/**
 * Errors raised by mdns. Thrown synchronously from `MdnsBrowser.browse` and the
 * platform factories, and delivered on `MdnsBrowser.errors` when a running browse
 * fails later.
 */
public sealed class MdnsError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** Sending or receiving on the network failed (socket setup, UDP send). */
    public class TransportFailed(public val details: String, cause: Throwable? = null) :
        MdnsError("mDNS transport failed: $details", cause)

    /**
     * Joining the mDNS multicast group (`224.0.0.251:5353`) failed — no usable
     * multicast interface, or the port couldn't be shared. JVM only; the Apple and
     * Android backends go through the system daemon and never join the group.
     */
    public class MulticastJoinFailed(public val details: String, cause: Throwable? = null) :
        MdnsError("mDNS multicast join failed: $details", cause)

    /**
     * The platform refused local-network access. On iOS and macOS: the user denied
     * the Local Network prompt, or the host app's `NSBonjourServices` doesn't list
     * the browsed type (`kDNSServiceErr_PolicyDenied`).
     */
    public class PermissionDenied(public val details: String) : MdnsError("mDNS local-network access denied: $details")

    /**
     * The platform discovery service failed or isn't running (`mDNSResponder` on
     * Apple, the NSD service on Android). [code] is the platform's error code.
     */
    public class PlatformFailed(public val details: String, public val code: Int) :
        MdnsError("mDNS platform discovery failed ($code): $details")
}
