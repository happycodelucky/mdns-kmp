package com.happycodelucky.mdns

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ServiceTypeTest {
    @Test
    fun parsesBrowseFormAndQualifiedForms() {
        val expected = ServiceType("airplay", ServiceType.Transport.Tcp)
        assertEquals(expected, ServiceType.parse("_airplay._tcp"))
        assertEquals(expected, ServiceType.parse("_airplay._tcp."))
        assertEquals(expected, ServiceType.parse("_airplay._tcp.local."))
        assertEquals(expected, ServiceType.parse("_AirPlay._TCP.local"))
    }

    @Test
    fun formatsForPlatformsAndTheWire() {
        val type = ServiceType.parse("_companion-link._tcp")
        assertEquals("_companion-link._tcp", type.toString())
        assertEquals("_companion-link._tcp.local.", type.qualifiedName)
        assertEquals("_sleep-proxy._udp", ServiceType("_sleep-proxy", ServiceType.Transport.Udp).toString())
    }

    @Test
    fun rejectsMalformedTypes() {
        assertNull(ServiceType.parseOrNull("airplay._tcp"))
        assertNull(ServiceType.parseOrNull("_airplay"))
        assertNull(ServiceType.parseOrNull("_airplay._sctp"))
        assertNull(ServiceType.parseOrNull("_a.b._tcp"))
        assertFailsWith<IllegalArgumentException> { ServiceType("this-name-is-too-long") }
        assertFailsWith<IllegalArgumentException> { ServiceType("bad name") }
    }

    @Test
    fun serviceKeyEscapesDotsAndIgnoresCase() {
        val type = ServiceType.parse("_airplay._tcp")
        assertEquals("paul's mac\\.local._airplay._tcp.local.", serviceKey("Paul's Mac.local", type))
        assertEquals(serviceKey("HOME THEATER", type), serviceKey("Home Theater", type))
    }
}
