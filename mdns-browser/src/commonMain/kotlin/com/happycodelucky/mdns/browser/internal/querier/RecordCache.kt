/*
 * mdns — the querier's record cache (RFC 6762 §5.2, §10).
 *
 * Pure and clock-free: every operation takes "now" as a Duration since the
 * querier started, so the tests drive it with virtual time and the querier owns
 * the one TimeSource.
 */
package com.happycodelucky.mdns.browser.internal.querier

import com.happycodelucky.mdns.internal.dns.CLASS_IN
import com.happycodelucky.mdns.internal.dns.DnsName
import com.happycodelucky.mdns.internal.dns.DnsQuestion
import com.happycodelucky.mdns.internal.dns.DnsRecord
import com.happycodelucky.mdns.internal.dns.DnsType
import com.happycodelucky.mdns.internal.dns.RData
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Cached records keyed by (name, type, data), each with its own expiry.
 *
 * Expiry rules:
 * - a record lives for its TTL from the moment it was last received;
 * - a goodbye (TTL 0) doesn't delete at once — the record is kept for one more
 *   second (§10.1) so a goodbye immediately followed by a re-announcement (a
 *   device restarting its responder) doesn't flap the service;
 * - a cache-flush record (§10.2) gives every *other* record of the same name and
 *   type that's older than one second a one-second reprieve, so a host that
 *   changed its address loses the stale one quickly.
 *
 * Refresh: a record the querier cares about is re-queried at 80%, 85%, 90%, and
 * 95% of its TTL (§5.2), so a live service is renewed before it expires even
 * when known-answer suppression stops the device re-sending it unprompted.
 */
internal class RecordCache {
    private class Entry(
        val record: DnsRecord,
        val receivedAt: Duration,
        var expiresAt: Duration,
        var goodbye: Boolean = false,
        var refreshStage: Int = 0,
    ) {
        val ttl: Duration get() = record.ttlSeconds.seconds

        fun refreshAt(stage: Int): Duration = receivedAt + ttl * REFRESH_POINTS[stage]
    }

    private data class Key(val name: DnsName, val type: Int, val data: RData)

    /** A record that left the cache, and whether a goodbye caused it. */
    data class Expired(val record: DnsRecord, val goodbye: Boolean)

    private val entries = LinkedHashMap<Key, Entry>()

    /**
     * Fold a response's records into the cache.
     *
     * @return true if a record that wasn't cached before arrived — the caller
     *   should re-derive its services.
     */
    fun ingest(records: List<DnsRecord>, now: Duration): Boolean {
        val cacheable = records.filter { it.type != DnsType.OPT && it.recordClass == CLASS_IN }
        applyCacheFlush(cacheable, now)
        var changed = false
        for (record in cacheable) {
            if (ingestRecord(record, now)) changed = true
        }
        return changed
    }

    // §10.2: apply cache-flush once per (name, type) per packet, before
    // inserting, so records from this same packet never flush each other or
    // existing records being renewed by this packet.
    private fun applyCacheFlush(records: List<DnsRecord>, now: Duration) {
        val incomingKeys = records.filter { it.ttlSeconds > 0 }.mapTo(HashSet()) { Key(it.name, it.type, it.data) }
        records
            .filter { it.cacheFlush && it.ttlSeconds > 0 }
            .map { it.name to it.type }
            .distinct()
            .forEach { (name, type) ->
                entries.entries
                    .filter { it.key !in incomingKeys }
                    .map { it.value }
                    .filter { it.record.name == name && it.record.type == type && now - it.receivedAt > FLUSH_GRACE }
                    .forEach { it.expiresAt = minOf(it.expiresAt, now + FLUSH_GRACE) }
            }
    }

    private fun ingestRecord(record: DnsRecord, now: Duration): Boolean {
        val key = Key(record.name, record.type, record.data)
        val existing = entries[key]
        return if (record.ttlSeconds == 0L) {
            if (existing != null) {
                existing.goodbye = true
                existing.expiresAt = minOf(existing.expiresAt, now + GOODBYE_GRACE)
            }
            false
        } else {
            if (existing == null && entries.size >= MAX_ENTRIES) {
                entries.entries
                    .minByOrNull { it.value.expiresAt }
                    ?.key
                    ?.let(entries::remove)
            }
            entries[key] = Entry(record = record, receivedAt = now, expiresAt = now + record.ttlSeconds.seconds)
            existing == null
        }
    }

    /** Remove every record whose time is up. */
    fun expire(now: Duration): List<Expired> {
        val gone = entries.filterValues { it.expiresAt <= now }
        gone.keys.forEach(entries::remove)
        return gone.values.map { Expired(it.record, it.goodbye) }
    }

    /** When the next record expires, or null for an empty cache. */
    fun nextExpiry(): Duration? = entries.values.minOfOrNull { it.expiresAt }

    /**
     * Questions for every [interesting] record that has reached its next refresh
     * point. Each record advances one stage per call, so it is asked about at
     * most four times per TTL.
     */
    fun dueRefreshes(now: Duration, interesting: (DnsRecord) -> Boolean): List<DnsQuestion> =
        entries.values
            .filter { !it.goodbye && it.refreshStage < REFRESH_POINTS.size && it.refreshAt(it.refreshStage) <= now }
            .filter { interesting(it.record) }
            .onEach { entry ->
                // Skip stages that already passed (a long gap between wakes) so the
                // record is asked about once now, not several times in a burst.
                while (entry.refreshStage < REFRESH_POINTS.size && entry.refreshAt(entry.refreshStage) <= now) entry.refreshStage++
            }.map { DnsQuestion(it.record.name, it.record.type) }
            .distinct()

    /** When the next [interesting] refresh falls due, or null if none is pending. */
    fun nextRefresh(interesting: (DnsRecord) -> Boolean): Duration? =
        entries.values
            .filter { !it.goodbye && it.refreshStage < REFRESH_POINTS.size && interesting(it.record) }
            .minOfOrNull { it.refreshAt(it.refreshStage) }

    /** Instance names a browse PTR for [serviceType] currently points to. */
    fun ptrTargets(serviceType: DnsName): List<DnsName> =
        live(serviceType, DnsType.PTR).map { (it.record.data as RData.Ptr).target }.distinct()

    /** The newest SRV for [instance], or null. */
    fun srv(instance: DnsName): RData.Srv? = live(instance, DnsType.SRV).newest()?.record?.data as RData.Srv?

    /** The newest TXT for [instance], or null. */
    fun txt(instance: DnsName): RData.Txt? = live(instance, DnsType.TXT).newest()?.record?.data as RData.Txt?

    /** Addresses of [host]: IPv4 first, then IPv6, each in arrival order. */
    fun addresses(host: DnsName): List<String> =
        live(host, DnsType.A).map { (it.record.data as RData.A).address } +
            live(host, DnsType.AAAA).map { (it.record.data as RData.Aaaa).address }

    /**
     * Known answers to include with a query for [name]/[type] (§7.1): records with
     * more than half their TTL left, with the TTL rewritten to what remains so
     * responders compare like with like.
     */
    fun knownAnswers(name: DnsName, type: Int, now: Duration): List<DnsRecord> =
        live(name, type)
            .filter { !it.goodbye && it.expiresAt - now > it.ttl / 2 }
            .map { it.record.copy(ttlSeconds = (it.expiresAt - now).inWholeSeconds, cacheFlush = false) }

    /** Drop everything. */
    fun clear() = entries.clear()

    // Records still answering for [name]/[type]. A record waiting out its goodbye
    // grace second still counts: removing it at once would flap a service whose
    // responder says goodbye and re-announces in the same breath.
    private fun live(name: DnsName, type: Int): List<Entry> = entries.values.filter { it.record.type == type && it.record.name == name }

    // The most recently received entry. Ties (two records in one packet, or a
    // replacement within the same instant) go to the later-inserted one, since a
    // new key is appended to the map's iteration order.
    private fun List<Entry>.newest(): Entry? = maxOfOrNull { it.receivedAt }?.let { newest -> last { it.receivedAt == newest } }

    private companion object {
        val GOODBYE_GRACE = 1.seconds
        val FLUSH_GRACE = 1.seconds
        val REFRESH_POINTS = doubleArrayOf(0.80, 0.85, 0.90, 0.95)
        const val MAX_ENTRIES = 4_096
    }
}
