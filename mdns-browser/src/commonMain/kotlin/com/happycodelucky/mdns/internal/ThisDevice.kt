/*
 * mdns — this device's own addresses, to tell its services from other devices'.
 *
 * Address matching is the one test every backend can apply the same way: dns_sd,
 * NsdManager, and the JVM querier all hand back a service's addresses, but none
 * of them says "this one is yours". Both sides go through [canonicalAddress] so
 * Java's long IPv6 form, getnameinfo's compressed form, and zone suffixes all
 * compare equal.
 */
package com.happycodelucky.mdns.internal

import com.happycodelucky.mdns.internal.dns.formatIpv6
import com.happycodelucky.mdns.internal.dns.parseIpv6

/**
 * The addresses of every network interface on this device, loopback included,
 * each in [canonicalAddress] form. Empty if the platform won't list them.
 */
internal expect fun thisDeviceAddresses(): Set<String>

/**
 * One text form per address: the zone (`%en0`) dropped, IPv6 in RFC 5952 form
 * (`fe80:0:0:0:0:0:0:1` → `fe80::1`), lowercase. Text that isn't an address
 * comes back lowercased.
 */
internal fun canonicalAddress(address: String): String {
    val bare = address.substringBefore('%').lowercase()
    return if (':' in bare) runCatching { formatIpv6(parseIpv6(bare)) }.getOrDefault(bare) else bare
}
