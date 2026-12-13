/*
 * mdns — DNS-SD service type (RFC 6763 §7).
 *
 * A browse target such as `_airplay._tcp`. Modeled as a class rather than a raw
 * string so a malformed type fails at construction, not as a silent empty browse,
 * and so every backend formats the type the same way (`dns_sd` and `NsdManager`
 * want `_airplay._tcp`; the wire needs `_airplay._tcp.local.`).
 */
@file:OptIn(ExperimentalObjCName::class)

package com.happycodelucky.mdns

import kotlin.experimental.ExperimentalObjCName
import kotlin.native.ObjCName

/**
 * A DNS-SD service type: a service name plus the transport it runs over.
 *
 * ```kotlin
 * ServiceType("_airplay", ServiceTransport.Tcp)
 * ServiceType("_airplay", "_tcp")
 * ServiceType("airplay")                       // leading "_" optional; transport defaults to Tcp
 * ServiceType.parse("_airplay._tcp")           // for types that arrive as one string
 * ```
 *
 * Service names compare case-insensitively (RFC 6763 §7.2), so two types that
 * differ only in case are equal.
 *
 * @param name the service name, with or without its leading underscore.
 * @param transport the transport label; [ServiceTransport.Tcp] unless the service
 *   runs over UDP.
 */
public class ServiceType(
    name: String,
    /** The transport the service runs over. */
    public val transport: ServiceTransport = ServiceTransport.Tcp,
) {
    /**
     * Build a type from its two labels as written, e.g. `ServiceType("_airplay", "_tcp")`.
     * From Swift this is `ServiceType(name:transportLabel:)`.
     */
    public constructor(
        name: String,
        @ObjCName("transportLabel") transport: String,
    ) : this(name, ServiceTransport.of(transport))

    /** The service name without its leading underscore, e.g. `airplay` (the RFC 6335 name). */
    public val name: String = name.removePrefix("_")

    /** The service name's wire label, e.g. `_airplay`. */
    public val label: String get() = "_$name"

    init {
        require(this.name.isNotEmpty() && this.name.length <= MAX_SERVICE_NAME_LENGTH) {
            "Service name must be 1–$MAX_SERVICE_NAME_LENGTH characters: '$name'"
        }
        require(this.name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }) {
            "Service name may contain only ASCII letters, digits, and hyphens: '$name'"
        }
    }

    /** The browse form every platform API accepts, e.g. `_airplay._tcp`. */
    override fun toString(): String = "$label.${transport.label}"

    /** The fully qualified wire name in the `local.` domain, e.g. `_airplay._tcp.local.` */
    public val qualifiedName: String get() = "$this.$LOCAL_DOMAIN"

    override fun equals(other: Any?): Boolean =
        other is ServiceType && other.transport == transport && other.name.equals(name, ignoreCase = true)

    override fun hashCode(): Int = 31 * name.lowercase().hashCode() + transport.hashCode()

    public companion object {
        /** The link-local multicast DNS domain. The only domain this library browses. */
        public const val LOCAL_DOMAIN: String = "local."

        // RFC 6763 §7.2 caps the service name at 15 characters, but real devices
        // exceed it — Google TV advertises `_androidtvremote2._tcp` (16), and
        // mDNSResponder and NsdManager browse it fine — so only the DNS label
        // limit (63 bytes, underscore included) is enforced.
        private const val MAX_SERVICE_NAME_LENGTH = 62

        /**
         * Parse a service type written as one string, `_name._transport`. A trailing
         * `.local.` / `.local` / `.` is accepted and ignored. Prefer the constructor
         * when you have the parts.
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
            val wellFormed = labels.size == 2 && labels.all { it.startsWith("_") }
            return if (wellFormed) runCatching { ServiceType(labels[0], ServiceTransport.of(labels[1])) }.getOrNull() else null
        }
    }
}
