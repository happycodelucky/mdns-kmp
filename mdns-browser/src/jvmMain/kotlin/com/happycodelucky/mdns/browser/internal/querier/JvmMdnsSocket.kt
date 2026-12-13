/*
 * mdns — JVM mDNS socket (an IPv4 java.nio DatagramChannel).
 *
 * Binds 5353 *shared* with whatever responder the OS runs (mDNSResponder on
 * macOS, avahi on Linux) and joins the group on every usable IPv4 interface, so
 * a multi-homed host (Wi-Fi + Ethernet) browses every LAN it is on — jmDNS, by
 * contrast, picks one interface.
 *
 * The channel is opened with an explicit IPv4 protocol family (LESSONS N-014).
 * A plain MulticastSocket on a dual-stack JDK is an AF_INET6 socket; on macOS,
 * sending to the IPv4 group from it fails with "No route to host" unless the
 * whole JVM runs with -Djava.net.preferIPv4Stack=true.
 */
package com.happycodelucky.mdns.browser.internal.querier

import com.happycodelucky.mdns.MdnsError
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.StandardProtocolFamily
import java.net.StandardSocketOptions
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.MembershipKey
import kotlin.concurrent.thread

private const val MAX_DATAGRAM = 9_000
private const val MDNS_TTL = 255
private const val RECEIVE_ERROR_BACKOFF_MS = 50L

/**
 * The JVM [MdnsSocket].
 *
 * @param interfaceName restrict browsing to this interface (e.g. `en0`); `null`
 *   uses every up, multicast-capable, non-loopback interface with an IPv4 address.
 * @throws MdnsError.MulticastJoinFailed if the port can't be bound or no
 *   interface joins the group.
 */
internal class JvmMdnsSocket(interfaceName: String?) : MdnsSocket {
    private val groupAddress = InetAddress.getByName(MDNS_IPV4_GROUP)
    private val group = InetSocketAddress(groupAddress, MDNS_PORT)
    private val channel: DatagramChannel
    private val memberships: List<MembershipKey>
    private val running = atomic(true)
    private val sendLock = Mutex()

    override val incoming: Flow<MdnsPacket>
        field =
        MutableSharedFlow<MdnsPacket>(
            extraBufferCapacity = 256,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    init {
        val candidates = selectInterfaces(interfaceName)
        if (candidates.isEmpty()) {
            throw MdnsError.MulticastJoinFailed(
                if (interfaceName != null) "no usable interface named '$interfaceName'" else "no up, multicast-capable IPv4 interface",
            )
        }
        channel =
            runCatching {
                DatagramChannel.open(StandardProtocolFamily.INET).apply {
                    // Share 5353 with the system responder. SO_REUSEADDR is enough
                    // on Linux for multicast; BSD/macOS additionally need
                    // SO_REUSEPORT, which not every JDK/OS pair exposes.
                    setOption(StandardSocketOptions.SO_REUSEADDR, true)
                    if (StandardSocketOptions.SO_REUSEPORT in supportedOptions()) {
                        setOption(StandardSocketOptions.SO_REUSEPORT, true)
                    }
                    bind(InetSocketAddress(MDNS_PORT))
                    setOption(StandardSocketOptions.IP_MULTICAST_TTL, MDNS_TTL)
                }
            }.getOrElse { throw MdnsError.MulticastJoinFailed("can't bind UDP $MDNS_PORT: ${it.message}", it) }
        memberships = candidates.mapNotNull { nif -> runCatching { channel.join(groupAddress, nif) }.getOrNull() }
        if (memberships.isEmpty()) {
            runCatching { channel.close() }
            throw MdnsError.MulticastJoinFailed("joining $MDNS_IPV4_GROUP failed on ${candidates.joinToString { it.name }}")
        }

        // A blocking receive ignores coroutine cancellation, so it runs on its own
        // daemon thread and close() unblocks it by closing the channel.
        thread(name = "mdns-receive", isDaemon = true) {
            val buffer = ByteBuffer.allocate(MAX_DATAGRAM)
            while (running.value) {
                try {
                    buffer.clear()
                    val from = channel.receive(buffer) as? InetSocketAddress
                    if (from != null) {
                        buffer.flip()
                        val bytes = ByteArray(buffer.remaining()).also(buffer::get)
                        incoming.tryEmit(
                            MdnsPacket(
                                bytes = bytes,
                                sourcePort = from.port,
                                source = "${from.address?.hostAddress}:${from.port}",
                            ),
                        )
                    }
                } catch (_: Exception) {
                    // close() surfaces here as an AsynchronousCloseException.
                    if (!running.value || !channel.isOpen) break
                    runCatching { Thread.sleep(RECEIVE_ERROR_BACKOFF_MS) }
                }
            }
        }
    }

    override suspend fun send(bytes: ByteArray) {
        sendLock.withLock {
            if (!running.value) throw MdnsError.TransportFailed("socket is closed")
            withContext(Dispatchers.IO) {
                // One socket, several interfaces: point IP_MULTICAST_IF at each in
                // turn. The query goes out wherever it can; only a total failure
                // is an error.
                val failures =
                    memberships.mapNotNull { membership ->
                        runCatching {
                            channel.setOption(StandardSocketOptions.IP_MULTICAST_IF, membership.networkInterface())
                            channel.send(ByteBuffer.wrap(bytes), group)
                        }.exceptionOrNull()
                    }
                if (failures.size == memberships.size) {
                    throw MdnsError.TransportFailed(failures.first().message ?: "send failed", failures.first())
                }
            }
        }
    }

    override fun close() {
        if (!running.getAndSet(false)) return
        memberships.forEach { runCatching { it.drop() } }
        runCatching { channel.close() }
    }

    private fun selectInterfaces(name: String?): List<NetworkInterface> {
        val all = runCatching { NetworkInterface.networkInterfaces().toList() }.getOrDefault(emptyList())
        return all.filter { nif ->
            runCatching {
                (name == null || nif.name == name) &&
                    nif.isUp &&
                    !nif.isLoopback &&
                    // VPN tunnels (utun) are point-to-point and carry no LAN multicast.
                    !nif.isPointToPoint &&
                    nif.supportsMulticast() &&
                    nif.inetAddresses.toList().any { it is Inet4Address }
            }.getOrDefault(false)
        }
    }
}
