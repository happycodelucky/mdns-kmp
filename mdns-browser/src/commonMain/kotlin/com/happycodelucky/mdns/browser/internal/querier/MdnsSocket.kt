/*
 * mdns — the querier's transport seam.
 *
 * Everything protocol-shaped (caching, scheduling, resolution) lives in common
 * code and talks only to this interface, so it is tested against a fake socket
 * under virtual time. Today only the JVM supplies a real one; Apple and Android
 * use their system daemons instead of the querier.
 */
package com.happycodelucky.mdns.browser.internal.querier

import kotlinx.coroutines.flow.Flow

/** The mDNS group and port (RFC 6762 §3). */
internal const val MDNS_IPV4_GROUP = "224.0.0.251"
internal const val MDNS_PORT = 5353

/** One received UDP datagram. */
internal class MdnsPacket(
    val bytes: ByteArray,
    /** The sender's UDP port. RFC 6762 §11: a response from any port but 5353 is ignored. */
    val sourcePort: Int,
    /** The sender as `host:port`, for logging. */
    val source: String,
)

/**
 * A socket joined to the mDNS group on one or more interfaces.
 *
 * Bound to port 5353 shared with any system responder, so it sees every
 * multicast response on the link — including unsolicited announcements and
 * goodbyes — not only replies to its own queries.
 */
internal interface MdnsSocket {
    /** Every datagram the socket receives, our own looped-back queries included. */
    val incoming: Flow<MdnsPacket>

    /**
     * Multicast [bytes] to the group on every joined interface.
     *
     * @throws com.happycodelucky.mdns.MdnsError.TransportFailed if no interface could send.
     */
    suspend fun send(bytes: ByteArray)

    /** Leave the group and stop receiving. Idempotent. */
    fun close()
}
