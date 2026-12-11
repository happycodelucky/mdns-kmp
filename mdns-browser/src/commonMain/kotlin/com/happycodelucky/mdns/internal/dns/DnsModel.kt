/*
 * mdns — the DNS message model the JVM querier speaks (RFC 1035 + RFC 6762).
 *
 * Only what a DNS-SD browser needs: questions, and A / AAAA / PTR / SRV / TXT
 * records. Anything else (NSEC, HINFO, …) decodes to [RData.Other] so a packet
 * that carries it still parses.
 */
package com.happycodelucky.mdns.internal.dns

import com.happycodelucky.mdns.escapeLabel

/** DNS resource-record type codes used by DNS-SD. */
internal object DnsType {
    const val A = 1
    const val PTR = 12
    const val TXT = 16
    const val AAAA = 28
    const val SRV = 33
    const val OPT = 41
    const val NSEC = 47
}

/** The Internet class. mDNS reuses the top bit as the cache-flush / unicast-response flag. */
internal const val CLASS_IN = 1

/**
 * A domain name as its list of labels, e.g. `["Home Theater", "_airplay", "_tcp", "local"]`.
 *
 * Labels are kept separate because DNS-SD instance names may contain dots
 * (`Paul's Mac.local` is a legal *single* label): a dotted string would make
 * `a.b._airplay._tcp.local.` ambiguous. Equality is case-insensitive, as DNS
 * requires.
 */
internal class DnsName(val labels: List<String>) {
    /** Canonical lowercase escaped form, used for equality and map keys. */
    val key: String = labels.joinToString(".") { escapeLabel(it).lowercase() } + "."

    /** The name one level up, e.g. `_airplay._tcp.local.` for an instance name. */
    val parent: DnsName get() = DnsName(labels.drop(1))

    /** Prepend [label], e.g. an instance name onto its service type. */
    fun child(label: String): DnsName = DnsName(listOf(label) + labels)

    override fun equals(other: Any?): Boolean = other is DnsName && other.key == key

    override fun hashCode(): Int = key.hashCode()

    override fun toString(): String = labels.joinToString(".") { escapeLabel(it) } + "."

    companion object {
        /**
         * Parse a dotted name whose labels contain no dots themselves — service
         * types and host names (`_airplay._tcp.local.`, `Home-Theater.local.`).
         * Instance names must be built with [child] instead.
         */
        fun of(dotted: String): DnsName = DnsName(dotted.removeSuffix(".").split('.').filter { it.isNotEmpty() })
    }
}

/** A question: "who has records of [type] for [name]?". */
internal data class DnsQuestion(
    val name: DnsName,
    val type: Int,
    /** RFC 6762 §5.4 QU bit: ask for a unicast reply. The querier never sets it — see [encodeMessage]. */
    val unicastResponse: Boolean = false,
)

/** A resource record. [ttlSeconds] of `0` is an mDNS goodbye (RFC 6762 §10.1). */
internal data class DnsRecord(
    val name: DnsName,
    val type: Int,
    val ttlSeconds: Long,
    val data: RData,
    /** RFC 6762 §10.2: this record replaces every older record of the same name and type. */
    val cacheFlush: Boolean = false,
    /** DNS class with the cache-flush bit masked off (normally [CLASS_IN]). */
    val recordClass: Int = CLASS_IN,
)

/** Record data, decoded for the types DNS-SD needs. */
internal sealed interface RData {
    /** PTR: a service type → instance name pointer (the browse result). */
    data class Ptr(val target: DnsName) : RData

    /** SRV: where an instance runs. */
    data class Srv(val priority: Int, val weight: Int, val port: Int, val target: DnsName) : RData

    /** TXT: the instance's key/value strings, still as raw bytes. */
    class Txt(val strings: List<ByteArray>) : RData {
        override fun equals(other: Any?): Boolean =
            other is Txt && other.strings.size == strings.size && strings.indices.all { other.strings[it].contentEquals(strings[it]) }

        override fun hashCode(): Int = strings.fold(0) { acc, s -> 31 * acc + s.contentHashCode() }
    }

    /** A: an IPv4 address in dotted-quad form. */
    data class A(val address: String) : RData

    /** AAAA: an IPv6 address in RFC 5952 form. */
    data class Aaaa(val address: String) : RData

    /** Any other record type, kept as opaque bytes. */
    class Other(val bytes: ByteArray) : RData {
        override fun equals(other: Any?): Boolean = other is Other && other.bytes.contentEquals(bytes)

        override fun hashCode(): Int = bytes.contentHashCode()
    }
}

/** A whole DNS message. mDNS ignores [id] (always 0) for multicast traffic. */
internal data class DnsMessage(
    val isResponse: Boolean,
    val questions: List<DnsQuestion> = emptyList(),
    val answers: List<DnsRecord> = emptyList(),
    val authorities: List<DnsRecord> = emptyList(),
    val additionals: List<DnsRecord> = emptyList(),
    val id: Int = 0,
    val opcode: Int = 0,
    val rcode: Int = 0,
) {
    /** Every record in the message; mDNS caches answer and additional records alike. */
    val records: List<DnsRecord> get() = answers + authorities + additionals
}

/** A packet that isn't well-formed DNS. */
internal class DnsFormatException(message: String) : Exception(message)
