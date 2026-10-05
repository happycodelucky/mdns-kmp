/*
 * mdns — IP address text forms for A / AAAA rdata.
 *
 * Common code can't use java.net.InetAddress, and the registry wants one
 * canonical text form per address so the same host seen twice compares equal.
 */

// Byte widths, shifts, and masks are the wire format itself; naming every 8 and
// 0xFF would make the codec harder to check against RFC 1035, not easier.
@file:Suppress("MagicNumber")

package com.happycodelucky.mdns.internal.dns

private const val IPV4_BYTES = 4
private const val IPV6_BYTES = 16
private const val IPV6_GROUPS = 8

/** Dotted-quad form of a 4-byte A rdata. */
internal fun formatIpv4(bytes: ByteArray): String {
    if (bytes.size != IPV4_BYTES) throw DnsFormatException("A rdata must be $IPV4_BYTES bytes, got ${bytes.size}")
    return bytes.joinToString(".") { (it.toInt() and 0xFF).toString() }
}

/** RFC 5952 form of a 16-byte AAAA rdata: lowercase hex, the longest zero run (≥ 2 groups) as `::`. */
internal fun formatIpv6(bytes: ByteArray): String {
    if (bytes.size != IPV6_BYTES) throw DnsFormatException("AAAA rdata must be $IPV6_BYTES bytes, got ${bytes.size}")
    val groups = IntArray(IPV6_GROUPS) { ((bytes[2 * it].toInt() and 0xFF) shl 8) or (bytes[2 * it + 1].toInt() and 0xFF) }
    var bestStart = -1
    var bestLength = 0
    var runStart = -1
    for (i in 0..IPV6_GROUPS) {
        if (i < IPV6_GROUPS && groups[i] == 0) {
            if (runStart < 0) runStart = i
        } else if (runStart >= 0) {
            val length = i - runStart
            if (length > bestLength) {
                bestStart = runStart
                bestLength = length
            }
            runStart = -1
        }
    }
    if (bestLength < 2) return groups.joinToString(":") { it.toString(16) }
    val head = groups.copyOfRange(0, bestStart).joinToString(":") { it.toString(16) }
    val tail = groups.copyOfRange(bestStart + bestLength, IPV6_GROUPS).joinToString(":") { it.toString(16) }
    return "$head::$tail"
}

/** Parse a dotted-quad IPv4 address into 4 bytes. */
internal fun parseIpv4(address: String): ByteArray {
    val parts = address.split('.')
    require(parts.size == IPV4_BYTES) { "Not an IPv4 address: '$address'" }
    return ByteArray(IPV4_BYTES) { i ->
        val value = requireNotNull(parts[i].toIntOrNull()) { "Not an IPv4 address: '$address'" }
        require(value in 0..0xFF) { "Not an IPv4 address: '$address'" }
        value.toByte()
    }
}

/** Parse an IPv6 address (with or without `::`, without a zone) into 16 bytes. */
internal fun parseIpv6(address: String): ByteArray {
    val halves = address.split("::")
    require(halves.size <= 2) { "Not an IPv6 address: '$address'" }

    fun groups(part: String): List<Int> =
        if (part.isEmpty()) {
            emptyList()
        } else {
            part.split(':').map { requireNotNull(it.toIntOrNull(16)?.takeIf { g -> g in 0..0xFFFF }) { "Not an IPv6 address: '$address'" } }
        }
    val head = groups(halves[0])
    val tail = if (halves.size == 2) groups(halves[1]) else emptyList()
    val fill = IPV6_GROUPS - head.size - tail.size
    require(if (halves.size == 2) fill >= 1 else fill == 0) { "Not an IPv6 address: '$address'" }
    val all = head + List(fill) { 0 } + tail
    return ByteArray(IPV6_BYTES) { i -> if (i % 2 == 0) (all[i / 2] shr 8).toByte() else all[i / 2].toByte() }
}
