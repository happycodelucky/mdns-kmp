/*
 * mdns — JVM mDNS socket (java.net.MulticastSocket).
 *
 * Binds 5353 *shared* with whatever responder the OS runs (mDNSResponder on
 * macOS, avahi on Linux) and joins the group on every usable IPv4 interface, so
 * a multi-homed host (Wi-Fi + Ethernet) browses every LAN it is on — jmDNS, by
 * contrast, picks one interface.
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
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.StandardSocketOptions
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
    private val group = InetSocketAddress(InetAddress.getByName(MDNS_IPV4_GROUP), MDNS_PORT)
    private val socket: MulticastSocket
    private val interfaces: List<NetworkInterface>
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
        socket =
            runCatching {
                MulticastSocket(null).apply {
                    // Share 5353 with the system responder. SO_REUSEADDR is enough
                    // on Linux for multicast; BSD/macOS additionally need
                    // SO_REUSEPORT, which not every JDK/OS pair exposes.
                    reuseAddress = true
                    if (StandardSocketOptions.SO_REUSEPORT in supportedOptions()) {
                        setOption(StandardSocketOptions.SO_REUSEPORT, true)
                    }
                    bind(InetSocketAddress(MDNS_PORT))
                    setOption(StandardSocketOptions.IP_MULTICAST_TTL, MDNS_TTL)
                }
            }.getOrElse { throw MdnsError.MulticastJoinFailed("can't bind UDP $MDNS_PORT: ${it.message}", it) }
        interfaces = candidates.filter { nif -> runCatching { socket.joinGroup(group, nif) }.isSuccess }
        if (interfaces.isEmpty()) {
            socket.close()
            throw MdnsError.MulticastJoinFailed("joining $MDNS_IPV4_GROUP failed on ${candidates.joinToString { it.name }}")
        }

        // A blocking receive ignores coroutine cancellation, so it runs on its own
        // daemon thread and close() unblocks it by closing the socket.
        thread(name = "mdns-receive", isDaemon = true) {
            val buffer = ByteArray(MAX_DATAGRAM)
            while (running.value) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    incoming.tryEmit(
                        MdnsPacket(
                            bytes = packet.data.copyOfRange(packet.offset, packet.offset + packet.length),
                            sourcePort = packet.port,
                            source = "${packet.address?.hostAddress}:${packet.port}",
                        ),
                    )
                } catch (_: Exception) {
                    if (!running.value || socket.isClosed) break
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
                    interfaces.mapNotNull { nif ->
                        runCatching {
                            socket.setOption(StandardSocketOptions.IP_MULTICAST_IF, nif)
                            socket.send(DatagramPacket(bytes, bytes.size, group))
                        }.exceptionOrNull()
                    }
                if (failures.size == interfaces.size) {
                    throw MdnsError.TransportFailed(failures.first().message ?: "send failed", failures.first())
                }
            }
        }
    }

    override fun close() {
        if (!running.getAndSet(false)) return
        interfaces.forEach { runCatching { socket.leaveGroup(group, it) } }
        runCatching { socket.close() }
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
