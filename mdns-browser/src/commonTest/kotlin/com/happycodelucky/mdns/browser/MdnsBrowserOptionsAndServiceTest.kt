package com.happycodelucky.mdns.browser

import com.happycodelucky.mdns.Availability
import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.ServiceTransport
import com.happycodelucky.mdns.ServiceType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class MdnsBrowserOptionsAndServiceTest {
    private val airplay = ServiceType("_airplay", ServiceTransport.Tcp)

    @Test
    fun optionsRejectNegativeGraceOrRetention() {
        assertFailsWith<IllegalArgumentException> { MdnsBrowserOptions(grace = (-1).seconds) }
        assertFailsWith<IllegalArgumentException> { MdnsBrowserOptions(retention = (-1).seconds) }
    }

    @Test
    fun withSecondsBuildsEquivalentOptionsIncludingNullRetention() {
        val opts =
            MdnsBrowserOptions.withSeconds(
                minimumAvailability = Availability.Stale,
                graceSeconds = 45.0,
                retentionSeconds = null,
                excludeThisDevice = true,
            )
        assertEquals(Availability.Stale, opts.minimumAvailability)
        assertEquals(45.seconds, opts.grace)
        assertNull(opts.retention)
        assertEquals(true, opts.excludeThisDevice)
    }

    @Test
    fun preferredAddressPicksIpv4ThenUnzonedIpv6ThenLinkLocal() {
        val dual =
            DiscoveredService(
                type = airplay,
                name = "TV",
                hostname = "tv.local.",
                port = 7000,
                addresses = listOf("fe80::1%en0", "2001:db8::1", "192.168.1.5"),
                txt = mapOf("Model" to "AppleTV"),
            )
        assertEquals("192.168.1.5", dual.preferredAddress)

        val ipv6Only = dual.copy(addresses = listOf("fe80::1%en0", "2001:db8::1"))
        assertEquals("2001:db8::1", ipv6Only.preferredAddress)

        val linkLocalOnly = dual.copy(addresses = listOf("fe80::1%en0"))
        assertEquals("fe80::1%en0", linkLocalOnly.preferredAddress)

        assertEquals("AppleTV", dual.txtValue("model"))
        assertEquals("AppleTV", dual.txtValue("MODEL"))
        assertNull(dual.txtValue("missing"))
    }
}
