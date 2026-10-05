/*
 * mdns — this device's interface addresses via java.net.NetworkInterface.
 *
 * getNetworkInterfaces() (an Enumeration), not the Stream-returning
 * networkInterfaces(): the latter needs Android API 33 and minSdk is 30.
 */
package com.happycodelucky.mdns.internal

import java.net.NetworkInterface

internal actual fun thisDeviceAddresses(): Set<String> =
    runCatching {
        NetworkInterface
            .getNetworkInterfaces()
            .toList()
            .flatMap { it.inetAddresses.toList() }
            .mapNotNull { it.hostAddress?.let(::canonicalAddress) }
            .toSet()
    }.getOrDefault(emptySet())
