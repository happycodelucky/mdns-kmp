package com.happycodelucky.mdns.browser.internal.querier

import com.happycodelucky.mdns.internal.dns.DnsName
import com.happycodelucky.mdns.internal.dns.DnsQuestion
import com.happycodelucky.mdns.internal.dns.DnsRecord
import com.happycodelucky.mdns.internal.dns.DnsType
import com.happycodelucky.mdns.internal.dns.RData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class RecordCacheTest {
    private val cache = RecordCache()

    @Test
    fun expiresRecordsAtTheirTtl() {
        assertTrue(cache.ingest(listOf(HomeTheater.a(ttl = 120)), 0.seconds))
        assertEquals(listOf("192.168.4.31"), cache.addresses(HomeTheater.host))
        assertTrue(cache.expire(119.seconds).isEmpty())
        assertEquals(1, cache.expire(120.seconds).size)
        assertTrue(cache.addresses(HomeTheater.host).isEmpty())
    }

    @Test
    fun reReceivingARecordRenewsIt() {
        cache.ingest(listOf(HomeTheater.a(ttl = 120)), 0.seconds)
        assertTrue(!cache.ingest(listOf(HomeTheater.a(ttl = 120)), 100.seconds), "a renewal is not a new record")
        assertTrue(cache.expire(150.seconds).isEmpty())
    }

    @Test
    fun goodbyeKeepsTheRecordForOneSecondThenReportsIt() {
        cache.ingest(listOf(HomeTheater.ptr()), 0.seconds)
        cache.ingest(listOf(HomeTheater.ptr(ttl = 0)), 10.seconds)
        assertEquals(listOf(HomeTheater.instance), cache.ptrTargets(HomeTheater.typeName))
        assertTrue(cache.expire(10.seconds + 999.milliseconds).isEmpty())
        val expired = cache.expire(11.seconds).single()
        assertTrue(expired.goodbye)
    }

    @Test
    fun cacheFlushRetiresOlderRecordsOfTheSameNameAndType() {
        cache.ingest(listOf(HomeTheater.a(address = "192.168.4.31")), 0.seconds)
        cache.ingest(listOf(HomeTheater.a(address = "192.168.4.99")), 5.seconds)
        assertEquals(listOf("192.168.4.31", "192.168.4.99"), cache.addresses(HomeTheater.host))
        cache.expire(6.seconds)
        assertEquals(listOf("192.168.4.99"), cache.addresses(HomeTheater.host))
    }

    @Test
    fun cacheFlushSparesRecordsFromTheSamePacket() {
        cache.ingest(listOf(HomeTheater.a(address = "192.168.4.31"), HomeTheater.a(address = "10.0.0.2")), 0.seconds)
        cache.expire(5.seconds)
        assertEquals(2, cache.addresses(HomeTheater.host).size)
    }

    @Test
    fun refreshesInterestingRecordsAt80To95PercentOfTtl() {
        cache.ingest(listOf(HomeTheater.srv(ttl = 100)), 0.seconds)
        val question = DnsQuestion(HomeTheater.instance, DnsType.SRV)
        assertTrue(cache.dueRefreshes(79.seconds) { true }.isEmpty())
        assertEquals(80.seconds, cache.nextRefresh { true })
        assertEquals(listOf(question), cache.dueRefreshes(80.seconds) { true })
        assertTrue(cache.dueRefreshes(80.seconds) { true }.isEmpty())
        assertEquals(85.seconds, cache.nextRefresh { true })
        // A long gap skips past missed stages instead of asking several times.
        assertEquals(listOf(question), cache.dueRefreshes(96.seconds) { true })
        assertNull(cache.nextRefresh { true })
        assertTrue(cache.dueRefreshes(80.seconds) { false }.isEmpty())
    }

    @Test
    fun knownAnswersCarryRemainingTtlAndSkipHalfExpiredRecords() {
        cache.ingest(listOf(HomeTheater.ptr(ttl = 100)), 0.seconds)
        val known = cache.knownAnswers(HomeTheater.typeName, DnsType.PTR, 30.seconds).single()
        assertEquals(70, known.ttlSeconds)
        assertEquals(RData.Ptr(HomeTheater.instance), known.data)
        assertTrue(cache.knownAnswers(HomeTheater.typeName, DnsType.PTR, 50.seconds).isEmpty())
    }

    @Test
    fun ignoresOptPseudoRecordsAndNonInClassRecords() {
        val opt = DnsRecord(DnsName(emptyList()), DnsType.OPT, 4500, RData.Other(ByteArray(0)))
        val chaos = DnsRecord(HomeTheater.host, DnsType.A, 120, RData.A("192.168.4.31"), recordClass = 3)
        assertFalse(cache.ingest(listOf(opt, chaos), 0.seconds))
        assertNull(cache.nextExpiry())
        assertTrue(cache.addresses(HomeTheater.host).isEmpty())
    }
}
