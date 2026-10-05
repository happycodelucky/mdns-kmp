/*
 * mdns — the public platform factory for MdnsClient.
 *
 * The expect/actual seam is this one function (CLAUDE.md §4). Each actual picks
 * its platform's backend:
 *   Apple:   dns_sd over the system mDNSResponder.
 *   Android: NsdManager. Needs a Context — captured at startup by
 *            MdnsInitializer, or passed to the androidMain `MdnsClient(context)`.
 *   JVM:     the built-in querier on a java.net multicast socket.
 */
package com.happycodelucky.mdns

/**
 * Create an [MdnsClient] for the current platform. Nothing is sent until
 * [MdnsClient.browse] is called.
 *
 * @param bindInterface optional network interface name (e.g. `en0`) to browse
 *   on; `null` browses on every suitable interface. Honored on Apple and the JVM;
 *   ignored on Android, where the system service picks the network.
 * @throws MdnsError if the platform backend can't be set up.
 */
@Throws(MdnsError::class)
public expect fun MdnsClient(bindInterface: String? = null): MdnsClient

/** Named factory for Swift and Java callers, who can't call a top-level function as tidily. */
public object Mdns {
    /** Create an [MdnsClient]; see the top-level `MdnsClient` factory. */
    @Throws(MdnsError::class)
    public fun createClient(bindInterface: String? = null): MdnsClient = MdnsClient(bindInterface)
}
