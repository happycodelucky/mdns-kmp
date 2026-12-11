/*
 * mdns — DNS wire codec (RFC 1035 §4).
 *
 * Decoding handles name compression, because every real responder compresses.
 * Encoding never compresses: the querier only sends questions plus a handful of
 * known-answer PTRs, so the packets stay small, and the tests reuse the encoder
 * to build responses.
 */

// Byte widths, shifts, and masks are the wire format itself; naming every 8 and
// 0xFF would make the codec harder to check against RFC 1035, not easier.
@file:Suppress("MagicNumber")

package com.happycodelucky.mdns.internal.dns

private const val HEADER_SIZE = 12
private const val FLAG_RESPONSE = 0x8000
private const val FLAG_AUTHORITATIVE = 0x0400
private const val FLAG_TRUNCATED = 0x0200
private const val TOP_BIT = 0x8000
private const val CLASS_MASK = 0x7FFF
private const val POINTER_MASK = 0xC0
private const val MAX_LABEL = 63
private const val MAX_NAME_LENGTH = 255

// A compression pointer chain longer than this is a loop, not a name.
private const val MAX_POINTER_JUMPS = 128

/**
 * Decode one DNS message.
 *
 * @throws DnsFormatException on a truncated or malformed packet.
 */
internal fun decodeMessage(bytes: ByteArray): DnsMessage {
    val reader = DnsReader(bytes)
    if (bytes.size < HEADER_SIZE) throw DnsFormatException("packet shorter than a DNS header (${bytes.size} bytes)")
    val id = reader.u16()
    val flags = reader.u16()
    val qd = reader.u16()
    val an = reader.u16()
    val ns = reader.u16()
    val ar = reader.u16()
    val questions = List(qd) { reader.question() }
    return DnsMessage(
        id = id,
        isResponse = flags and FLAG_RESPONSE != 0,
        questions = questions,
        answers = List(an) { reader.record() },
        authorities = List(ns) { reader.record() },
        additionals = List(ar) { reader.record() },
        opcode = (flags ushr 11) and 0xF,
        rcode = flags and 0xF,
    )
}

/**
 * Encode [message] without name compression.
 *
 * @param truncated set the TC bit — in an mDNS query it tells responders that
 *   more known answers follow in another packet (RFC 6762 §7.2).
 */
internal fun encodeMessage(message: DnsMessage, truncated: Boolean = false): ByteArray {
    val writer = DnsWriter()
    var flags = if (message.isResponse) FLAG_RESPONSE or FLAG_AUTHORITATIVE else 0
    if (truncated) flags = flags or FLAG_TRUNCATED
    writer.u16(message.id)
    writer.u16(flags)
    writer.u16(message.questions.size)
    writer.u16(message.answers.size)
    writer.u16(message.authorities.size)
    writer.u16(message.additionals.size)
    message.questions.forEach { q ->
        writer.name(q.name)
        writer.u16(q.type)
        writer.u16(if (q.unicastResponse) CLASS_IN or TOP_BIT else CLASS_IN)
    }
    (message.answers + message.authorities + message.additionals).forEach(writer::record)
    return writer.toByteArray()
}

/** Size in bytes of [record] once encoded — lets the querier pack known answers under the MTU. */
internal fun encodedSize(record: DnsRecord): Int = DnsWriter().apply { record(record) }.size

/** Split TXT rdata (a run of length-prefixed strings) into its strings. */
internal fun splitTxtRdata(rdata: ByteArray): List<ByteArray> {
    val strings = mutableListOf<ByteArray>()
    var i = 0
    while (i < rdata.size) {
        val len = rdata[i].toInt() and 0xFF
        val end = minOf(i + 1 + len, rdata.size)
        strings += rdata.copyOfRange(i + 1, end)
        i = end
    }
    return strings
}

private class DnsReader(private val bytes: ByteArray) {
    var pos = 0

    fun u8(): Int {
        if (pos >= bytes.size) throw DnsFormatException("unexpected end of packet at $pos")
        return bytes[pos++].toInt() and 0xFF
    }

    fun u16(): Int = (u8() shl 8) or u8()

    fun u32(): Long = (u16().toLong() shl 16) or u16().toLong()

    fun bytes(count: Int): ByteArray {
        if (count < 0 || pos + count > bytes.size) throw DnsFormatException("field of $count bytes overruns packet at $pos")
        return bytes.copyOfRange(pos, pos + count).also { pos += count }
    }

    fun question(): DnsQuestion {
        val name = name()
        val type = u16()
        val klass = u16()
        return DnsQuestion(name = name, type = type, unicastResponse = klass and TOP_BIT != 0)
    }

    fun record(): DnsRecord {
        val name = name()
        val type = u16()
        val klass = u16()
        val ttl = u32()
        val length = u16()
        val end = pos + length
        if (end > bytes.size) throw DnsFormatException("rdata of $length bytes overruns packet at $pos")
        val data =
            when (type) {
                DnsType.PTR -> RData.Ptr(name())
                DnsType.SRV -> RData.Srv(priority = u16(), weight = u16(), port = u16(), target = name())
                DnsType.TXT -> RData.Txt(splitTxtRdata(bytes(length)))
                DnsType.A -> RData.A(formatIpv4(bytes(length)))
                DnsType.AAAA -> RData.Aaaa(formatIpv6(bytes(length)))
                else -> RData.Other(bytes(length))
            }
        // Skip anything the typed decode didn't consume (or reject an rdata that lied about its length).
        if (pos > end) throw DnsFormatException("rdata of type $type overran its declared length")
        pos = end
        val recordClass = klass and CLASS_MASK
        return DnsRecord(
            name = name,
            type = type,
            ttlSeconds = ttl,
            data = data,
            cacheFlush = klass and TOP_BIT != 0 && recordClass == CLASS_IN,
            recordClass = recordClass,
        )
    }

    /** Read a possibly-compressed name, leaving [pos] just past it. */
    @Suppress("ThrowsCount") // One distinct, diagnosable failure per way a name can be malformed.
    fun name(): DnsName {
        val labels = mutableListOf<String>()
        var cursor = pos
        var resumeAt = -1
        var jumps = 0
        var length = 0
        while (true) {
            if (cursor >= bytes.size) throw DnsFormatException("name runs past end of packet")
            val len = bytes[cursor].toInt() and 0xFF
            when {
                len == 0 -> {
                    cursor += 1
                    break
                }

                len and POINTER_MASK == POINTER_MASK -> {
                    if (cursor + 1 >= bytes.size) throw DnsFormatException("truncated compression pointer")
                    if (++jumps > MAX_POINTER_JUMPS) throw DnsFormatException("compression pointer loop")
                    if (resumeAt < 0) resumeAt = cursor + 2
                    cursor = ((len and 0x3F) shl 8) or (bytes[cursor + 1].toInt() and 0xFF)
                }

                len and POINTER_MASK != 0 -> {
                    throw DnsFormatException("unsupported label type 0x${len.toString(16)}")
                }

                else -> {
                    val start = cursor + 1
                    if (start + len > bytes.size) throw DnsFormatException("label overruns packet")
                    length += len + 1
                    // Reserve 1 byte for the terminating root 0x00 label (RFC 1035 §2.3.4).
                    if (length >= MAX_NAME_LENGTH) throw DnsFormatException("name longer than $MAX_NAME_LENGTH bytes")
                    labels += bytes.decodeToString(start, start + len)
                    cursor = start + len
                }
            }
        }
        pos = if (resumeAt >= 0) resumeAt else cursor
        return DnsName(labels)
    }
}

private class DnsWriter {
    private val out = ArrayList<Byte>(512)

    val size: Int get() = out.size

    fun u8(value: Int) {
        out += value.toByte()
    }

    fun u16(value: Int) {
        u8(value ushr 8)
        u8(value)
    }

    fun u32(value: Long) {
        u16((value ushr 16).toInt())
        u16(value.toInt())
    }

    fun bytes(value: ByteArray) {
        value.forEach { out += it }
    }

    fun name(name: DnsName) {
        name.labels.forEach { label ->
            val encoded = label.encodeToByteArray()
            require(encoded.size in 1..MAX_LABEL) { "DNS label must be 1–$MAX_LABEL bytes: '$label'" }
            u8(encoded.size)
            bytes(encoded)
        }
        u8(0)
    }

    fun record(record: DnsRecord) {
        name(record.name)
        u16(record.type)
        u16(if (record.cacheFlush) CLASS_IN or TOP_BIT else CLASS_IN)
        u32(record.ttlSeconds)
        val rdata = DnsWriter()
        when (val data = record.data) {
            is RData.Ptr -> {
                rdata.name(data.target)
            }

            is RData.Srv -> {
                rdata.u16(data.priority)
                rdata.u16(data.weight)
                rdata.u16(data.port)
                rdata.name(data.target)
            }

            is RData.Txt -> {
                data.strings.forEach {
                    rdata.u8(it.size)
                    rdata.bytes(it)
                }
            }

            is RData.A -> {
                rdata.bytes(parseIpv4(data.address))
            }

            is RData.Aaaa -> {
                rdata.bytes(parseIpv6(data.address))
            }

            is RData.Other -> {
                rdata.bytes(data.bytes)
            }
        }
        u16(rdata.size)
        bytes(rdata.toByteArray())
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}
