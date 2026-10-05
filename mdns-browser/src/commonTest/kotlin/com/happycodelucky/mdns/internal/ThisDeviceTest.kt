package com.happycodelucky.mdns.internal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThisDeviceTest {
    @Test
    fun canonicalFormIgnoresZonesCaseAndIpv6Spelling() {
        assertEquals("fe80::1c:44c1:7737:54bb", canonicalAddress("fe80:0:0:0:1c:44c1:7737:54bb%en0"))
        assertEquals("fe80::1c:44c1:7737:54bb", canonicalAddress("FE80::1C:44C1:7737:54BB%wlan0"))
        assertEquals("::1", canonicalAddress("0:0:0:0:0:0:0:1"))
        assertEquals("192.168.4.31", canonicalAddress("192.168.4.31"))
    }

    @Test
    fun listsThisDevicesLoopbackAddress() {
        // Every test host has loopback, so this proves the platform listing works.
        val mine = thisDeviceAddresses()
        assertTrue("127.0.0.1" in mine || "::1" in mine, "no loopback address in $mine")
    }
}
