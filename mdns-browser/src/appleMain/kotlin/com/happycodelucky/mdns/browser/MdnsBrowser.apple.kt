/*
 * mdns — Apple MdnsBrowser factory: dns_sd over the system mDNSResponder.
 */
@file:OptIn(ExperimentalForeignApi::class)

package com.happycodelucky.mdns.browser

import com.happycodelucky.mdns.MdnsError
import com.happycodelucky.mdns.browser.internal.dnssd.DnsSdMdnsBrowser
import kotlinx.cinterop.ExperimentalForeignApi
import platform.posix.if_nametoindex

@Throws(MdnsError::class)
public actual fun MdnsBrowser(options: MdnsBrowserOptions): MdnsBrowser {
    val bindInterface = options.bindInterface
    // 0 is kDNSServiceInterfaceIndexAny: browse every interface.
    val index = bindInterface?.let { if_nametoindex(it) } ?: 0u
    if (bindInterface != null && index == 0u) throw MdnsError.TransportFailed("no network interface named '$bindInterface'")
    return DnsSdMdnsBrowser(index, options)
}
