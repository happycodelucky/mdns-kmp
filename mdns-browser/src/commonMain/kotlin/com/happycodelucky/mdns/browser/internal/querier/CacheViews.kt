/*
 * mdns — DNS-SD views over the record cache.
 *
 * Pure functions from cached records to "what services exist" and "what's still
 * missing". Kept out of QuerierMdnsBrowser so the protocol reasoning is readable
 * on its own and testable without the event loop.
 */
package com.happycodelucky.mdns.browser.internal.querier

import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.ServiceType
import com.happycodelucky.mdns.internal.decodeTxtStrings
import com.happycodelucky.mdns.internal.dns.DnsName
import com.happycodelucky.mdns.internal.dns.DnsQuestion
import com.happycodelucky.mdns.internal.dns.DnsRecord
import com.happycodelucky.mdns.internal.dns.DnsType

/** The wire name of a service type, e.g. `_airplay._tcp.local.`. */
internal val ServiceType.dnsName: DnsName get() = DnsName.of(qualifiedName)

/**
 * [instance] of [type] as a service, or null until its SRV, TXT, and at least one
 * address are all cached — the registry never shows a half-resolved instance.
 */
internal fun RecordCache.resolvedService(type: ServiceType, instance: DnsName): DiscoveredService? {
    // A PTR must point at exactly `<instance>.<type>`; anything else is malformed.
    val wellFormed = instance.parent == type.dnsName && instance.labels.size == type.dnsName.labels.size + 1
    val srv = srv(instance)?.takeIf { wellFormed }
    val txt = txt(instance)
    val addresses = srv?.let { addresses(it.target) }.orEmpty()
    if (srv == null || txt == null || addresses.isEmpty()) return null
    return DiscoveredService(
        type = type,
        name = instance.labels.first(),
        hostname = srv.target.toString(),
        port = srv.port,
        addresses = addresses,
        txt = decodeTxtStrings(txt.strings),
    )
}

/**
 * Instances of [types] still missing SRV or TXT, and SRV hosts missing addresses,
 * keyed by name, each with the questions that would complete it.
 */
internal fun RecordCache.unresolvedNames(types: Collection<ServiceType>): Map<String, List<DnsQuestion>> {
    val wanted = LinkedHashMap<String, List<DnsQuestion>>()
    for (instance in types.flatMap { ptrTargets(it.dnsName) }) {
        val srv = srv(instance)
        val missing =
            listOfNotNull(
                DnsQuestion(instance, DnsType.SRV).takeIf { srv == null },
                DnsQuestion(instance, DnsType.TXT).takeIf { txt(instance) == null },
            )
        if (missing.isNotEmpty()) wanted[instance.key] = missing
        if (srv != null && addresses(srv.target).isEmpty()) {
            wanted[srv.target.key] = listOf(DnsQuestion(srv.target, DnsType.A), DnsQuestion(srv.target, DnsType.AAAA))
        }
    }
    return wanted
}

/** Whether [record] backs a service of one of [types] — and so deserves a TTL refresh. */
internal fun RecordCache.backsServiceOf(record: DnsRecord, types: Collection<ServiceType>): Boolean {
    val names = types.map { it.dnsName }
    return when (record.type) {
        DnsType.PTR -> record.name in names
        DnsType.SRV, DnsType.TXT -> record.name.parent in names
        DnsType.A, DnsType.AAAA -> names.any { type -> ptrTargets(type).any { srv(it)?.target == record.name } }
        else -> false
    }
}
