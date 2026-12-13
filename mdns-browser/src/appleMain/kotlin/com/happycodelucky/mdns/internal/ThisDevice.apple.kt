/*
 * mdns — this device's interface addresses via getifaddrs (iOS and macOS).
 */
@file:OptIn(ExperimentalForeignApi::class)

package com.happycodelucky.mdns.internal

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.NI_NUMERICHOST
import platform.posix.getnameinfo

private const val MAX_HOST = 1025

internal actual fun thisDeviceAddresses(): Set<String> =
    memScoped {
        val list = alloc<CPointerVar<ifaddrs>>()
        if (getifaddrs(list.ptr) != 0) return@memScoped emptySet()
        try {
            val addresses = HashSet<String>()
            val host = allocArray<ByteVar>(MAX_HOST)
            var cursor = list.value
            while (cursor != null) {
                val entry = cursor.pointed
                val address = entry.ifa_addr
                val family = address?.pointed?.sa_family?.toInt()
                if (address != null && (family == AF_INET || family == AF_INET6)) {
                    val length = address.pointed.sa_len.toUInt()
                    if (getnameinfo(address, length, host, MAX_HOST.toUInt(), null, 0u, NI_NUMERICHOST) == 0) {
                        addresses += canonicalAddress(host.toKString())
                    }
                }
                cursor = entry.ifa_next
            }
            addresses
        } finally {
            freeifaddrs(list.value)
        }
    }
