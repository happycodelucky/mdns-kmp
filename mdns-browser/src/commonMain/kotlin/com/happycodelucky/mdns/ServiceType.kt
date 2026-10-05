/*
 * mdns — DNS-SD service type (RFC 6763 §7).
 *
 * A browse target such as `_airplay._tcp`. Modeled as a class rather than a raw
 * string so a malformed type fails at construction, not as a silent empty browse,
 * and so every backend formats the type the same way (`dns_sd` and `NsdManager`
 * want `_airplay._tcp`; the wire needs `_airplay._tcp.local.`).
 */
package com.happycodelucky.mdns

/**
 * A DNS-SD service type: an application protocol name plus its transport, e.g.
 * `_airplay._tcp` or `_googlecast._tcp`.
 *
 * ```kotlin
 * val airplay = ServiceType.parse("_airplay._tcp")
 * val cast = ServiceType("googlecast")              // _googlecast._tcp
 * ```
 *
 * Service names are case-insensitive on the wire (RFC 6763 §7.2), so two types
 * that differ only in case are equal.
 */
public class ServiceType(
    name: String,
    /** The transport the service runs over. */
    public val transport: Transport = Transport.Tcp,
) {
    /** The application protocol name without its leading underscore, e.g. `airplay`. */
    public val name: String = name.removePrefix("_")

    init {
        require(this.name.isNotEmpty() && this.name.length <= MAX_SERVICE_NAME_LENGTH) {
            "Service name must be 1–$MAX_SERVICE_NAME_LENGTH characters: '$name'"
        }
        require(this.name.all { it.isLetterOrDigit() || it == '-' }) {
            "Service name may contain only letters, digits, and hyphens: '$name'"
        }
    }

    /** The browse form every platform API accepts, e.g. `_airplay._tcp`. */
    override fun toString(): String = "_$name.${transport.label}"

    /** The fully qualified wire name in the `local.` domain, e.g. `_airplay._tcp.local.` */
    public val qualifiedName: String get() = "$this.$LOCAL_DOMAIN"

    override fun equals(other: Any?): Boolean =
        other is ServiceType && other.transport == transport && other.name.equals(name, ignoreCase = true)

    override fun hashCode(): Int = 31 * name.lowercase().hashCode() + transport.hashCode()

    /** The transport protocol label of a service type. */
    public enum class Transport(
        /** The wire label, e.g. `_tcp`. */
        public val label: String,
    ) {
        /** `_tcp` — every service that isn't UDP-based. */
        Tcp("_tcp"),

        /** `_udp` — services whose protocol runs over UDP. */
        Udp("_udp"),
    }

    public companion object {
        /** The link-local multicast DNS domain. The only domain this library browses. */
        public const val LOCAL_DOMAIN: String = "local."

        // RFC 6763 §7.2 caps the service name at 15 characters.
        private const val MAX_SERVICE_NAME_LENGTH = 15

        /**
         * Parse a service type written as `_name._tcp` or `_name._udp`. A trailing
         * `.local.` / `.local` / `.` is accepted and ignored.
         *
         * @throws IllegalArgumentException if [value] isn't a valid service type.
         */
        public fun parse(value: String): ServiceType = requireNotNull(parseOrNull(value)) { "Not a DNS-SD service type: '$value'" }

        /** Like [parse], but returns `null` for a malformed type. */
        public fun parseOrNull(value: String): ServiceType? {
            val trimmed =
                value
                    .trim()
                    .removeSuffix(".")
                    .let { if (it.endsWith(".local", ignoreCase = true)) it.dropLast(".local".length) else it }
            val labels = trimmed.split('.')
            val transport =
                labels
                    .takeIf { it.size == 2 && it[0].startsWith("_") }
                    ?.let { Transport.entries.firstOrNull { t -> t.label.equals(labels[1], ignoreCase = true) } }
            return transport?.let { runCatching { ServiceType(labels[0], it) }.getOrNull() }
        }
    }
}
