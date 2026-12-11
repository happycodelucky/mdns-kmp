@file:OptIn(ExperimentalCoroutinesApi::class)

package com.happycodelucky.mdns.browser.internal

import app.cash.turbine.test
import com.happycodelucky.mdns.Availability
import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.ServiceChange
import com.happycodelucky.mdns.ServiceChange.Removed.Reason
import com.happycodelucky.mdns.ServiceTransport
import com.happycodelucky.mdns.ServiceType
import com.happycodelucky.mdns.browser.MdnsBrowserOptions
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ServiceRegistryTest {
    private val appleTv =
        DiscoveredService(
            type = ServiceType("_airplay", ServiceTransport.Tcp),
            name = "Home Theater",
            hostname = "Home-Theater.local.",
            port = 7000,
            addresses = listOf("192.168.4.31"),
            txt = mapOf("pk" to "abc"),
        )

    private fun TestScope.registry(
        minimum: Availability = Availability.Available,
        grace: Duration = 60.seconds,
        retention: Duration? = 30.minutes,
        excludeThisDevice: Boolean = false,
        thisDevice: () -> Set<String> = { setOf("127.0.0.1", "192.168.4.10", "fe80::aaaa") },
    ) = ServiceRegistry(
        MdnsBrowserOptions(minimum, grace, retention, excludeThisDevice),
        backgroundScope,
        thisDevice,
        testScheduler.timeSource,
    )

    private fun TestScope.advance(by: Duration) {
        advanceTimeBy(by)
        runCurrent()
    }

    private fun DiscoveredService.at(availability: Availability) = copy(availability = availability)

    @Test
    fun ambiguousLossLeavesTheDefaultViewButComesBackAsAnUpdate() =
        runTest {
            val registry = registry(minimum = Availability.Stale)
            registry.changes.test {
                registry.seen(appleTv)
                assertEquals(ServiceChange.Found(appleTv), awaitItem())
                registry.lost(appleTv.key, Reason.Expired)
                assertEquals(ServiceChange.Updated(appleTv.at(Availability.Stale), appleTv), awaitItem())
                advance(30.seconds)
                registry.seen(appleTv)
                // Back within grace: one update, no Removed/Found flap.
                assertEquals(ServiceChange.Updated(appleTv, appleTv.at(Availability.Stale)), awaitItem())
                advance(5.minutes)
                expectNoEvents()
            }
        }

    @Test
    fun atTheDefaultLevelAnAmbiguousLossIsARemovalAndAReturnIsAFind() =
        runTest {
            val registry = registry()
            registry.changes.test {
                registry.seen(appleTv)
                awaitItem()
                registry.lost(appleTv.key, Reason.Lost)
                assertEquals(ServiceChange.Removed(appleTv.at(Availability.Stale), Reason.Lost), awaitItem())
                registry.seen(appleTv)
                assertEquals(ServiceChange.Found(appleTv), awaitItem())
            }
        }

    @Test
    fun graceElapsingMakesTheServiceUnavailable() =
        runTest {
            val registry = registry(minimum = Availability.Stale, grace = 10.seconds)
            registry.seen(appleTv)
            registry.lost(appleTv.key, Reason.Expired)
            registry.changes.test {
                advance(10.seconds - 1.milliseconds)
                expectNoEvents()
                advance(1.milliseconds)
                assertEquals(ServiceChange.Removed(appleTv.at(Availability.Unavailable), Reason.Expired), awaitItem())
            }
        }

    @Test
    fun goodbyeIsDefiniteAndSkipsTheGracePeriod() =
        runTest {
            val registry = registry(minimum = Availability.Unavailable)
            registry.seen(appleTv)
            registry.changes.test {
                registry.lost(appleTv.key, Reason.Goodbye)
                assertEquals(ServiceChange.Updated(appleTv.at(Availability.Unavailable), appleTv), awaitItem())
            }
            assertEquals(
                Availability.Unavailable,
                registry.services.value
                    .getValue(appleTv.key)
                    .availability,
            )
        }

    @Test
    fun goodbyeWhileStaleSettlesItAtOnce() =
        runTest {
            val registry = registry(minimum = Availability.Unavailable)
            registry.seen(appleTv)
            registry.lost(appleTv.key, Reason.Expired)
            registry.lost(appleTv.key, Reason.Goodbye)
            assertEquals(
                Availability.Unavailable,
                registry.services.value
                    .getValue(appleTv.key)
                    .availability,
            )
        }

    @Test
    fun unavailableServicesAreRetiredAfterRetention() =
        runTest {
            val registry = registry(minimum = Availability.Unavailable, retention = 5.minutes)
            registry.seen(appleTv)
            registry.lost(appleTv.key, Reason.Goodbye)
            registry.changes.test {
                advance(5.minutes)
                assertEquals(ServiceChange.Removed(appleTv.at(Availability.Unavailable), Reason.Retired), awaitItem())
            }
            assertTrue(registry.services.value.isEmpty())
            // Forgotten: a later sighting is a brand-new arrival.
            registry.changes.test {
                registry.seen(appleTv)
                assertIs<ServiceChange.Found>(awaitItem())
            }
        }

    @Test
    fun nullRetentionRemembersUnavailableServices() =
        runTest {
            val registry = registry(minimum = Availability.Unavailable, retention = null)
            registry.seen(appleTv)
            registry.lost(appleTv.key, Reason.Goodbye)
            advance((24 * 60).minutes)
            assertEquals(1, registry.services.value.size)
        }

    @Test
    fun aReturnCancelsThePendingGraceTimer() =
        runTest {
            val registry = registry(minimum = Availability.Stale, grace = 10.seconds)
            registry.seen(appleTv)
            registry.lost(appleTv.key, Reason.Expired)
            advance(5.seconds)
            registry.seen(appleTv)
            advance(30.seconds)
            assertEquals(
                Availability.Available,
                registry.services.value
                    .getValue(appleTv.key)
                    .availability,
            )
        }

    @Test
    fun repeatedAmbiguousLossDoesNotRestartGrace() =
        runTest {
            val registry = registry(minimum = Availability.Stale, grace = 10.seconds)
            registry.seen(appleTv)
            registry.lost(appleTv.key, Reason.Expired)
            advance(8.seconds)
            registry.lost(appleTv.key, Reason.Lost)
            advance(2.seconds)
            assertTrue(registry.services.value.isEmpty(), "grace runs from the first loss")
        }

    @Test
    fun anUnchangedSightingIsSilent() =
        runTest {
            val registry = registry()
            registry.seen(appleTv)
            registry.changes.test {
                registry.seen(appleTv)
                expectNoEvents()
            }
        }

    @Test
    fun clearForgetsEverythingWhateverItsAvailability() =
        runTest {
            val registry = registry(minimum = Availability.Unavailable)
            val other = appleTv.copy(name = "Game Room")
            registry.seen(appleTv)
            registry.seen(other)
            registry.lost(other.key, Reason.Goodbye)
            registry.changes.test {
                registry.clear(Reason.Cleared)
                val reasons = listOf(awaitItem(), awaitItem()).map { (it as ServiceChange.Removed).reason }
                assertEquals(listOf(Reason.Cleared, Reason.Cleared), reasons)
            }
            assertTrue(registry.services.value.isEmpty())
        }

    @Test
    fun excludeThisDeviceSkipsServicesAtOneOfOurAddresses() =
        runTest {
            val registry = registry(excludeThisDevice = true)
            // Java spells IPv6 long-hand with a zone; it still matches fe80::aaaa.
            val ours = appleTv.copy(name = "This Mac", addresses = listOf("192.168.4.200", "fe80:0:0:0:0:0:0:aaaa%en0"))
            registry.changes.test {
                registry.seen(ours)
                registry.seen(appleTv)
                assertEquals(ServiceChange.Found(appleTv), awaitItem())
                expectNoEvents()
            }
            assertEquals(setOf(appleTv.key), registry.services.value.keys)
        }

    @Test
    fun servicesOnThisDeviceAreListedByDefault() =
        runTest {
            val registry = registry()
            registry.seen(appleTv.copy(addresses = listOf("192.168.4.10")))
            assertEquals(1, registry.services.value.size)
        }

    @Test
    fun aServiceThatMovesOntoThisDeviceIsDropped() =
        runTest {
            val registry = registry(excludeThisDevice = true)
            registry.seen(appleTv)
            registry.changes.test {
                registry.seen(appleTv.copy(addresses = listOf("192.168.4.10")))
                assertEquals(ServiceChange.Removed(appleTv, Reason.Lost), awaitItem())
            }
        }

    @Test
    fun excludeThisDeviceCachesInterfaceLookupAcrossBurstSightings() =
        runTest {
            var probes = 0
            val registry =
                registry(
                    excludeThisDevice = true,
                    thisDevice = {
                        probes++
                        setOf("192.168.4.10")
                    },
                )
            repeat(20) { i -> registry.seen(appleTv.copy(name = "Device-$i")) }
            assertEquals(1, probes)

            // Past the 5s cache TTL, a fresh lookup occurs.
            advance(6.seconds)
            registry.seen(appleTv.copy(name = "Device-21"))
            assertEquals(2, probes)
        }
}
