package com.happycodelucky.mdns.browser.internal.querier

import com.happycodelucky.mdns.internal.dns.DnsName
import com.happycodelucky.mdns.internal.dns.DnsQuestion
import com.happycodelucky.mdns.internal.dns.DnsRecord
import com.happycodelucky.mdns.internal.dns.DnsType
import com.happycodelucky.mdns.internal.dns.RData
import com.happycodelucky.mdns.internal.dns.encodeMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QueryPackingTest {
    @Test
    fun emptyQuestionsProduceNoPackets() {
        assertEquals(emptyList(), packQueries(emptyList(), maxPacketSize = 1400))
    }

    @Test
    fun packsMultipleQuestionsAndKnownAnswersIntoOnePacketWhenTheyFit() {
        val q1 = DnsQuestion(HomeTheater.typeName, DnsType.PTR)
        val q2 = DnsQuestion(DnsName.of("_hap._tcp.local."), DnsType.PTR)
        val packets = packQueries(listOf(q1 to listOf(HomeTheater.ptr()), q2 to emptyList()), maxPacketSize = 1400)

        assertEquals(1, packets.size)
        assertEquals(listOf(q1, q2), packets.single().questions)
        assertEquals(listOf(HomeTheater.ptr()), packets.single().answers)
        assertTrue(encodeMessage(packets.single()).size <= 1400)
    }

    @Test
    fun splitsQuestionsAcrossPacketsAtMaxPacketSize() {
        val questions =
            (1..20).map { i ->
                DnsQuestion(DnsName.of("_service$i._tcp.local."), DnsType.PTR) to emptyList<DnsRecord>()
            }
        val packets = packQueries(questions, maxPacketSize = 120)

        assertTrue(packets.size > 1)
        assertEquals(questions.map { it.first }, packets.flatMap { it.questions })
        packets.forEach { packet ->
            assertTrue(encodeMessage(packet).size <= 120, "packet exceeded maxPacketSize")
        }
    }

    @Test
    fun dropsOverflowingKnownAnswersWithoutExceedingMaxPacketSize() {
        val q = DnsQuestion(HomeTheater.typeName, DnsType.PTR)
        val known =
            (1..30).map { i ->
                DnsRecord(HomeTheater.typeName, DnsType.PTR, 4500, RData.Ptr(HomeTheater.typeName.child("Device-$i")))
            }
        val packets = packQueries(listOf(q to known), maxPacketSize = 200)

        assertEquals(1, packets.size)
        assertTrue(packets.single().answers.isNotEmpty())
        assertTrue(packets.single().answers.size < known.size)
        assertTrue(encodeMessage(packets.single()).size <= 200)
    }
}
