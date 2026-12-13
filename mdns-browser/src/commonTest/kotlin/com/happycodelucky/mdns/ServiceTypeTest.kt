package com.happycodelucky.mdns

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

class ServiceTypeTest {
    private val airplay = ServiceType("_airplay", ServiceTransport.Tcp)

    @Test
    fun everyConstructorFormBuildsTheSameType() {
        assertEquals(airplay, ServiceType("_airplay", "_tcp"))
        assertEquals(airplay, ServiceType("airplay", "tcp"))
        assertEquals(airplay, ServiceType("airplay"))
        assertEquals(airplay, ServiceType("_AirPlay", "_TCP"))
        assertEquals("airplay", airplay.name)
        assertEquals("_airplay", airplay.label)
    }

    @Test
    fun acceptsRealWorldNamesLongerThanTheRfcLimit() {
        // 16 characters: over RFC 6763's 15, but what Google TV actually advertises.
        assertEquals("_androidtvremote2._tcp", ServiceType.parse("_androidtvremote2._tcp").toString())
        assertEquals(62, ServiceType("x".repeat(62)).name.length)
    }

    @Test
    fun parsesStringForms() {
        assertEquals(airplay, ServiceType.parse("_airplay._tcp"))
        assertEquals(airplay, ServiceType.parse("_airplay._tcp."))
        assertEquals(airplay, ServiceType.parse("_airplay._tcp.local."))
        assertEquals(airplay, ServiceType.parse("_AirPlay._TCP.local"))
    }

    @Test
    fun formatsForPlatformsAndTheWire() {
        val type = ServiceType("_companion-link", ServiceTransport.Tcp)
        assertEquals("_companion-link._tcp", type.toString())
        assertEquals("_companion-link._tcp.local.", type.qualifiedName)
        assertEquals("_sleep-proxy._udp", ServiceType("_sleep-proxy", ServiceTransport.Udp).toString())
    }

    @Test
    fun transportLabelsResolveToTheKnownTransports() {
        assertSame<ServiceTransport>(ServiceTransport.Tcp, ServiceTransport.of("_tcp"))
        assertSame<ServiceTransport>(ServiceTransport.Udp, ServiceTransport.of("UDP"))
        assertIs<ServiceTransport.Custom>(ServiceTransport.of("_sctp"))
        assertEquals<ServiceTransport>(ServiceTransport.Tcp, ServiceTransport.Custom("_TCP"))
    }

    @Test
    fun customTransportsAreSupported() {
        val sctp = ServiceType("_diameter", ServiceTransport.Custom("sctp"))
        assertEquals("_diameter._sctp", sctp.toString())
        assertEquals(sctp, ServiceType.parse("_diameter._sctp"))
        assertEquals(sctp, ServiceType("_diameter", "_sctp"))
    }

    @Test
    fun rejectsMalformedTypes() {
        assertNull(ServiceType.parseOrNull("airplay._tcp"))
        assertNull(ServiceType.parseOrNull("_airplay"))
        assertNull(ServiceType.parseOrNull("_airplay.tcp"))
        assertNull(ServiceType.parseOrNull("_a.b._tcp"))
        assertFailsWith<IllegalArgumentException> { ServiceType("x".repeat(63)) }
        assertFailsWith<IllegalArgumentException> { ServiceType("bad name") }
        assertFailsWith<IllegalArgumentException> { ServiceType("café") }
        assertFailsWith<IllegalArgumentException> { ServiceTransport.Custom("bad label") }
        assertFailsWith<IllegalArgumentException> { ServiceTransport.Custom("tçp") }
        assertFailsWith<IllegalArgumentException> { ServiceTransport.Custom("_") }
    }

    @Test
    fun serviceKeyEscapesDotsAndIgnoresCase() {
        assertEquals("paul's mac\\.local._airplay._tcp.local.", serviceKey("Paul's Mac.local", airplay))
        assertEquals(serviceKey("HOME THEATER", airplay), serviceKey("Home Theater", airplay))
    }
}
