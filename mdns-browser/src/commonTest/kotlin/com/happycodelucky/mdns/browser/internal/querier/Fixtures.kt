package com.happycodelucky.mdns.browser.internal.querier

import com.happycodelucky.mdns.ServiceTransport
import com.happycodelucky.mdns.ServiceType
import com.happycodelucky.mdns.internal.dns.DnsMessage
import com.happycodelucky.mdns.internal.dns.DnsName
import com.happycodelucky.mdns.internal.dns.DnsRecord
import com.happycodelucky.mdns.internal.dns.DnsType
import com.happycodelucky.mdns.internal.dns.RData
import com.happycodelucky.mdns.internal.dns.decodeMessage
import com.happycodelucky.mdns.internal.dns.encodeMessage
import kotlinx.coroutines.flow.MutableSharedFlow

/** An Apple TV named "Home Theater" advertising `_airplay._tcp`, as real devices do. */
internal object HomeTheater {
    val type = ServiceType("_airplay", ServiceTransport.Tcp)
    val typeName = DnsName.of(type.qualifiedName)
    val instance = typeName.child("Home Theater")
    val host = DnsName.of("Home-Theater.local.")

    fun ptr(ttl: Long = 4500) = DnsRecord(typeName, DnsType.PTR, ttl, RData.Ptr(instance))

    fun srv(ttl: Long = 120, port: Int = 7000) = DnsRecord(instance, DnsType.SRV, ttl, RData.Srv(0, 0, port, host), cacheFlush = true)

    fun txt(ttl: Long = 4500, vararg strings: String = arrayOf("model=AppleTV14,1", "pk=abc123")) =
        DnsRecord(instance, DnsType.TXT, ttl, RData.Txt(strings.map { it.encodeToByteArray() }), cacheFlush = true)

    fun a(ttl: Long = 120, address: String = "192.168.4.31") = DnsRecord(host, DnsType.A, ttl, RData.A(address), cacheFlush = true)

    fun all() = listOf(ptr(), srv(), txt(), a())
}

/** A scriptable [MdnsSocket]: records what the querier sends, injects what it hears. */
internal class FakeMdnsSocket : MdnsSocket {
    override val incoming = MutableSharedFlow<MdnsPacket>(extraBufferCapacity = 64)
    val sent = mutableListOf<DnsMessage>()
    var closed = false
    var nextSendFailure: Throwable? = null

    override suspend fun send(bytes: ByteArray) {
        nextSendFailure?.let {
            nextSendFailure = null
            throw it
        }
        sent += decodeMessage(bytes)
    }

    override fun close() {
        closed = true
    }

    /** Deliver a response carrying [records] as if multicast from a responder on [port]. */
    fun respond(records: List<DnsRecord>, port: Int = MDNS_PORT) {
        val bytes = encodeMessage(DnsMessage(isResponse = true, answers = records))
        check(incoming.tryEmit(MdnsPacket(bytes, port, "192.168.4.31:$port")))
    }

    /** Every question sent so far, flattened. */
    val questions get() = sent.flatMap { it.questions }
}
