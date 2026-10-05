/*
 * mdns — Apple MdnsClient factory: dns_sd over the system mDNSResponder.
 */
@file:OptIn(ExperimentalForeignApi::class)

package com.happycodelucky.mdns

import com.happycodelucky.mdns.internal.dnssd.DnsSdMdnsClient
import kotlinx.cinterop.ExperimentalForeignApi
import platform.posix.if_nametoindex

@Throws(MdnsError::class)
public actual fun MdnsClient(bindInterface: String?): MdnsClient {
    // 0 is kDNSServiceInterfaceIndexAny: browse every interface.
    val index = bindInterface?.let { if_nametoindex(it) } ?: 0u
    if (bindInterface != null && index == 0u) throw MdnsError.TransportFailed("no network interface named '$bindInterface'")
    return DnsSdMdnsClient(index)
}
