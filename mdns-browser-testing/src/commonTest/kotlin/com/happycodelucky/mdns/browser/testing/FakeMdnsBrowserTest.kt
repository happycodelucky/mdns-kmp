@file:OptIn(ExperimentalCoroutinesApi::class)

package com.happycodelucky.mdns.browser.testing

import app.cash.turbine.test
import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.MdnsError
import com.happycodelucky.mdns.ServiceChange
import com.happycodelucky.mdns.ServiceTransport
import com.happycodelucky.mdns.ServiceType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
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
            val failed = fake.browse(setOf(airplay))
            assertTrue(failed.isFailure)
            assertIs<MdnsError.PermissionDenied>(failed.exceptionOrNull())
            assertTrue(fake.browse(setOf(airplay)).isSuccess)
            assertEquals(setOf(airplay), fake.browsedTypes.value)
        }

    @Test
    fun clearServicesEmitsClearedAndEmptiesRegistry() =
        runTest {
            val fake = FakeMdnsBrowser()
            fake.found(appleTv)
            fake.changes.test {
                fake.clearServices()
                val removed = assertIs<ServiceChange.Removed>(awaitItem())
                assertEquals(ServiceChange.Removed.Reason.Cleared, removed.reason)
                assertEquals(appleTv, removed.service)
            }
            assertTrue(fake.services.value.isEmpty())
        }

    @Test
    fun failDeliversOnErrorsFlow() =
        runTest {
            val fake = FakeMdnsBrowser()
            fake.errors.test {
                fake.fail(MdnsError.PermissionDenied("denied"))
                assertIs<MdnsError.PermissionDenied>(awaitItem())
            }
        }

    @Test
    fun closeStopsBrowsingAndRejectsFutureBrowse() =
        runTest {
            val fake = FakeMdnsBrowser()
            fake.browse(setOf(airplay))
            fake.close()
            assertTrue(fake.isClosed)
            assertTrue(fake.browsedTypes.value.isEmpty())
            assertFailsWith<IllegalStateException> { fake.browse(setOf(airplay)) }
        }

    @Test
    fun removeUnknownServiceIsNoOpAndLargeBurstsDoNotSuspend() =
        runTest {
            val fake = FakeMdnsBrowser()
            fake.remove(appleTv)
            repeat(100) { i ->
                fake.found(appleTv.copy(name = "Device-$i"))
            }
            assertEquals(100, fake.services.value.size)
        }

    @Test
    fun burstOfMoreThan64ChangesDeliversEveryEventToCollector() =
        runTest {
            val fake = FakeMdnsBrowser()
            val received = mutableListOf<ServiceChange>()
            val collector = launch { fake.changes.collect { received += it } }
            runCurrent()
            val producer =
                launch {
                    repeat(100) { i ->
                        fake.found(appleTv.copy(name = "Device-$i"))
                    }
                }
            producer.join()
            runCurrent()
            collector.cancel()
            assertEquals(100, received.size)
            assertTrue(received.all { it is ServiceChange.Found })
        }
}
