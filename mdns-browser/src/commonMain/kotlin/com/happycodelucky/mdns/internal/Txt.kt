/*
 * mdns — TXT record decoding (RFC 6763 §6), shared by every backend.
 *
 * The JVM querier and Apple's dns_sd hand us raw TXT strings; Android hands us a
 * key → bytes map. Both funnel through here so the decoded map — and therefore
 * service equality — is identical everywhere.
 */
package com.happycodelucky.mdns.internal

/**
 * Decode TXT strings into a key/value map.
 *
 * - `key=value` → value decoded as UTF-8 (malformed bytes become U+FFFD rather
 *   than failing the whole record);
 * - a bare `key` (boolean attribute) and `key=` both map to `""`;
 * - empty strings and strings starting with `=` (no key) are skipped;
 * - the first occurrence of a key wins, compared case-insensitively (§6.4).
 */
internal fun decodeTxtStrings(strings: List<ByteArray>): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    val seen = HashSet<String>()
    // A string that is empty or starts with '=' has no key and is skipped.
    for (s in strings.filter { it.isNotEmpty() && it[0] != '='.code.toByte() }) {
        val eq = s.indexOf('='.code.toByte())
        val key = if (eq < 0) s.decodeToString() else s.decodeToString(0, eq)
        val value = if (eq < 0) "" else s.decodeToString(eq + 1, s.size)
        if (seen.add(key.lowercase())) result[key] = value
    }
    return result
}

/** Decode a platform key → value-bytes map (Android's `NsdServiceInfo.attributes`). */
internal fun decodeTxtAttributes(attributes: Map<String, ByteArray?>): Map<String, String> =
    attributes.entries
        .filter { it.key.isNotEmpty() }
        .associate { (key, value) -> key to (value?.decodeToString() ?: "") }
