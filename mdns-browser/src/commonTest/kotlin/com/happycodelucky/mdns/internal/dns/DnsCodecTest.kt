package com.happycodelucky.mdns.internal.dns

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DnsCodecTest {
    private val type = DnsName.of("_airplay._tcp.local.")
    private val instance = type.child("Home Theater")
    private val host = DnsName.of("Home-Theater.local.")

    @Test
    fun roundTripsEveryRecordType() {
        val message =
            DnsMessage(
                isResponse = true,
                answers = listOf(DnsRecord(type, DnsType.PTR, 4500, RData.Ptr(instance))),
                additionals =
                    listOf(
                        DnsRecord(instance, DnsType.SRV, 120, RData.Srv(0, 0, 7000, host), cacheFlush = true),
                        DnsRecord(instance, DnsType.TXT, 4500, RData.Txt(listOf("pk=abc".encodeToByteArray())), cacheFlush = true),
                        DnsRecord(host, DnsType.A, 120, RData.A("192.168.4.31"), cacheFlush = true),
                        DnsRecord(host, DnsType.AAAA, 120, RData.Aaaa("fe80::1c2b:3a4d:5e6f:7081"), cacheFlush = true),
                    ),
            )
        assertEquals(message, decodeMessage(encodeMessage(message)))
    }

    @Test
    fun roundTripsQueriesWithKnownAnswers() {
        val query =
            DnsMessage(
                isResponse = false,
                questions = listOf(DnsQuestion(type, DnsType.PTR)),
                answers = listOf(DnsRecord(type, DnsType.PTR, 3000, RData.Ptr(instance))),
            )
        assertEquals(query, decodeMessage(encodeMessage(query)))
    }

    @Test
    fun keepsDotsInsideAnInstanceLabel() {
        val dotted = type.child("Paul's Mac.local")
        val message = DnsMessage(isResponse = true, answers = listOf(DnsRecord(type, DnsType.PTR, 10, RData.Ptr(dotted))))
        val decoded = decodeMessage(encodeMessage(message)).answers.single().data as RData.Ptr
        assertEquals(listOf("Paul's Mac.local", "_airplay", "_tcp", "local"), decoded.target.labels)
    }

    @Test
    fun decodesCompressedNames() {
        // Header (response, 1 question, 1 answer), question `_airplay._tcp.local` at
        // offset 12, then a PTR answer whose owner is a pointer to 12 and whose
        // target is "Home Theater" + a pointer to 12 — how every responder packs it.
        val bytes =
            bytes(0, 0, 0x84, 0, 0, 1, 0, 1, 0, 0, 0, 0) +
                label("_airplay") + label("_tcp") + label("local") + bytes(0) +
                bytes(0, 12, 0, 1) +
                bytes(0xC0, 12, 0, 12, 0, 1, 0, 0, 0x11, 0x94) +
                bytes(0, 15) + label("Home Theater") + bytes(0xC0, 12)
        val message = decodeMessage(bytes)
        assertTrue(message.isResponse)
        val answer = message.answers.single()
        assertEquals(type, answer.name)
        assertEquals(4500, answer.ttlSeconds)
        assertEquals(RData.Ptr(instance), answer.data)
    }

    @Test
    fun rejectsPointerLoopsAndTruncation() {
        val loop = bytes(0, 0, 0x84, 0, 0, 1, 0, 0, 0, 0, 0, 0) + bytes(0xC0, 12, 0, 12, 0, 1)
        assertFailsWith<DnsFormatException> { decodeMessage(loop) }
        assertFailsWith<DnsFormatException> { decodeMessage(bytes(0, 0, 0x84)) }
        val truncated =
            encodeMessage(DnsMessage(isResponse = true, answers = listOf(DnsRecord(type, DnsType.PTR, 10, RData.Ptr(instance)))))
        assertFailsWith<DnsFormatException> { decodeMessage(truncated.copyOf(truncated.size - 3)) }
    }

    @Test
    fun keepsUnknownRecordTypesOpaque() {
        val nsec = DnsRecord(instance, DnsType.NSEC, 120, RData.Other(bytes(0xC0, 12, 0, 5, 0, 0, 0x80, 0, 0x40)))
        assertEquals(nsec, decodeMessage(encodeMessage(DnsMessage(isResponse = true, answers = listOf(nsec)))).answers.single())
    }

    @Test
    fun formatsAddresses() {
        assertEquals("192.168.4.31", formatIpv4(parseIpv4("192.168.4.31")))
        assertEquals("fe80::1", formatIpv6(parseIpv6("fe80:0:0:0:0:0:0:1")))
        assertEquals("2001:db8::1:0:0:1", formatIpv6(parseIpv6("2001:db8:0:0:1:0:0:1")))
        assertEquals("2001:db8:0:1:1:1:1:1", formatIpv6(parseIpv6("2001:db8:0:1:1:1:1:1")))
        assertEquals("::", formatIpv6(ByteArray(16)))
        assertContentEquals(ByteArray(16).also { it[15] = 1 }, parseIpv6("::1"))
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun label(text: String) = byteArrayOf(text.length.toByte()) + text.encodeToByteArray()
}
