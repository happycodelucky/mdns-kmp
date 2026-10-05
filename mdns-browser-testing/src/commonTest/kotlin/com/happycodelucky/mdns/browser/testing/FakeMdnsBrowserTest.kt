package com.happycodelucky.mdns.browser.testing

import app.cash.turbine.test
import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.MdnsError
import com.happycodelucky.mdns.ServiceChange
import com.happycodelucky.mdns.ServiceTransport
import com.happycodelucky.mdns.ServiceType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FakeMdnsBrowserTest {
    private val airplay = ServiceType("_airplay", ServiceTransport.Tcp)
    private val appleTv =
        DiscoveredService(airplay, "Home Theater", "Home-Theater.local.", 7000, listOf("192.168.4.31"), mapOf("pk" to "a"))

    @Test
    fun recordsBrowseCalls() =
        runTest {
            val fake = FakeMdnsBrowser()
            fake.browse(setOf(airplay))
            assertEquals(setOf(airplay), fake.browsedTypes.value)
            assertEquals(listOf(setOf(airplay) to null), fake.browseCalls)
            fake.stopBrowse()
            assertTrue(fake.browsedTypes.value.isEmpty())
        }

    @Test
    fun scriptsFoundUpdatedAndRemoved() =
        runTest {
            val fake = FakeMdnsBrowser()
            fake.changes.test {
                fake.found(appleTv)
                assertEquals(ServiceChange.Found(appleTv), awaitItem())
                val moved = appleTv.copy(addresses = listOf("192.168.4.40"))
                fake.update(moved)
                assertEquals(ServiceChange.Updated(moved, appleTv), awaitItem())
                fake.remove(moved)
                assertIs<ServiceChange.Removed>(awaitItem())
            }
            assertTrue(fake.services.value.isEmpty())
        }

    @Test
    fun failsTheNextBrowseOnRequest() =
        runTest {
            val fake = FakeMdnsBrowser()
            fake.browseFailure = MdnsError.PermissionDenied("test")
            assertFailsWith<MdnsError.PermissionDenied> { fake.browse(setOf(airplay)) }
            fake.browse(setOf(airplay))
            assertEquals(setOf(airplay), fake.browsedTypes.value)
        }
}
