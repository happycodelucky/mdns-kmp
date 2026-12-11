/*
 * mdns — the transport label of a DNS-SD service type (RFC 6763 §7).
 */
package com.happycodelucky.mdns

/**
 * The second label of a service type: the transport protocol the service runs
 * over — `_tcp`, `_udp`, or (rarely) something else.
 *
 * RFC 6763 §7 allows only `_tcp` and `_udp`: `_udp` covers every application
 * protocol that doesn't run over TCP. [Custom] exists for the occasional
 * non-conforming advertiser, and only the JVM querier can browse one —
 * mDNSResponder (Apple) and NsdManager (Android) reject any other label, which
 * surfaces as an [MdnsError] from `browse`.
 *
 * Labels compare case-insensitively, so `Custom("_TCP") == Tcp`.
 */
public sealed class ServiceTransport(label: String) {
    /** The wire label, with its leading underscore, e.g. `_tcp`. */
    public val label: String = "_" + label.removePrefix("_")

    init {
        val bare = this.label.drop(1)
        require(
            bare.isNotEmpty() && bare.length < MAX_LABEL_LENGTH,
        ) { "Transport label must be 1–${MAX_LABEL_LENGTH - 1} characters: '$label'" }
        require(
            bare.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' },
        ) { "Transport label may contain only ASCII letters, digits, and hyphens: '$label'" }
    }

    /** `_tcp` — every service whose protocol runs over TCP. */
    public object Tcp : ServiceTransport("_tcp")

    /** `_udp` — every service whose protocol doesn't run over TCP (RFC 6763 §7). */
    public object Udp : ServiceTransport("_udp")

    /**
     * Any other transport label, e.g. `_sctp`. The leading underscore is optional.
     * Browsable on the JVM only — see [ServiceTransport].
     */
    public class Custom(label: String) : ServiceTransport(label)

    final override fun equals(other: Any?): Boolean = other is ServiceTransport && other.label.equals(label, ignoreCase = true)

    final override fun hashCode(): Int = label.lowercase().hashCode()

    final override fun toString(): String = label

    public companion object {
        // A DNS label is at most 63 bytes, underscore included.
        private const val MAX_LABEL_LENGTH = 63

        /** The transport for [label] (`"_tcp"`, `"udp"`, …): [Tcp] or [Udp] when it is one, else [Custom]. */
        public fun of(label: String): ServiceTransport =
            when ("_" + label.removePrefix("_").lowercase()) {
                Tcp.label -> Tcp
                Udp.label -> Udp
                else -> Custom(label)
            }
    }
}
