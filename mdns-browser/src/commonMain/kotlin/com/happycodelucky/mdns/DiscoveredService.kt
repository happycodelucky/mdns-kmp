/*
 * mdns — a resolved DNS-SD service instance.
 *
 * The registry only ever holds *resolved* instances: a browse hit (PTR) that has
 * also produced its SRV (host + port), TXT, and at least one address. Consumers
 * therefore never see a half-built service and never have to resolve one
 * themselves — the step every platform API makes separate and easy to forget.
 */
package com.happycodelucky.mdns

/**
 * One resolved service instance, e.g. the `Home Theater` instance of
 * `_airplay._tcp`.
 */
public data class DiscoveredService(
    /** The service type this instance was browsed under. */
    val type: ServiceType,
    /** The instance name as the device advertises it, e.g. `Home Theater`. Unescaped. */
    val name: String,
    /**
     * The host the service runs on (the SRV target), e.g. `Home-Theater.local.`,
     * or `null` when the platform doesn't report it (Android's `NsdManager`).
     */
    val hostname: String?,
    /** The TCP/UDP port from the SRV record. */
    val port: Int,
    /**
     * The host's addresses, IPv4 first, then IPv6. IPv6 link-local addresses carry
     * a zone suffix when the platform reports one (`fe80::1%en0`). Never empty.
     */
    val addresses: List<String>,
    /**
     * TXT key/value pairs (RFC 6763 §6). A key present without `=` maps to an
     * empty string. Values are decoded as UTF-8. Keys keep the device's case; use
     * [txtValue] for the case-insensitive lookup DNS-SD specifies.
     */
    val txt: Map<String, String>,
    /**
     * How sure the browser is that the service is still reachable. Only services at
     * or above the browser's minimum availability are listed.
     */
    val availability: Availability = Availability.Available,
) {
    init {
        require(addresses.isNotEmpty()) { "DiscoveredService must have at least one address" }
    }

    /**
     * The registry key: the fully qualified, escaped instance name, lowercased,
     * e.g. `home theater._airplay._tcp.local.` — unique per instance on a LAN.
     */
    val key: String get() = serviceKey(name, type)

    /** Look up a TXT value, ignoring key case (RFC 6763 §6.4). */
    public fun txtValue(key: String): String? = txt[key] ?: txt.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

    /** The address to connect to: the first IPv4, else a routable IPv6, else any. */
    val preferredAddress: String
        get() =
            addresses.firstOrNull { ':' !in it }
                ?: addresses.firstOrNull { !isLinkLocalIpv6(it) }
                ?: addresses.first()
}

/** True for an IPv6 link-local address (`fe80::/10` or any `%zone`-scoped literal). */
@Suppress("MagicNumber")
private fun isLinkLocalIpv6(address: String): Boolean = '%' in address || (address.substringBefore(':').toIntOrNull(16) in 0xFE80..0xFEBF)

/**
 * The registry key for an instance [name] of [type]: the escaped fully qualified
 * name, lowercased because DNS names compare case-insensitively.
 */
internal fun serviceKey(name: String, type: ServiceType): String = "${escapeLabel(name)}.${type.qualifiedName}".lowercase()

/** Escape `.` and `\` in a single DNS label so the dotted form stays unambiguous (RFC 6763 §4.3). */
internal fun escapeLabel(label: String): String = label.replace("\\", "\\\\").replace(".", "\\.")
