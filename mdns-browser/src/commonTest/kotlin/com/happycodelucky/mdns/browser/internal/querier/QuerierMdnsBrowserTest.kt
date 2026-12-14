@file:OptIn(ExperimentalCoroutinesApi::class)

package com.happycodelucky.mdns.browser.internal.querier

import app.cash.turbine.test
import com.happycodelucky.mdns.Availability
import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.MdnsError
import com.happycodelucky.mdns.ServiceChange
import com.happycodelucky.mdns.ServiceTransport
import com.happycodelucky.mdns.ServiceType
import com.happycodelucky.mdns.browser.MdnsBrowserOptions
import com.happycodelucky.mdns.internal.dns.DnsName
import com.happycodelucky.mdns.internal.dns.DnsQuestion
import com.happycodelucky.mdns.internal.dns.DnsRecord
import com.happycodelucky.mdns.internal.dns.DnsType
import com.happycodelucky.mdns.internal.dns.RData
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class QuerierMdnsBrowserTest {
    private val socket = FakeMdnsSocket()
    private val ptrQuestion = DnsQuestion(HomeTheater.typeName, DnsType.PTR)

    private fun TestScope.browser(minimum: Availability = Availability.Available) =
        QuerierMdnsBrowser(
            socketFactory = { socket },
            parentScope = backgroundScope,
            timeSource = testScheduler.timeSource,
            options = MdnsBrowserOptions(minimumAvailability = minimum),
            random = MinimumJitter,
        )

    /** Always picks the low end of a range, so the first query goes out at exactly 20 ms. */
    private object MinimumJitter : Random() {
        override fun nextBits(bitCount: Int): Int = 0

        override fun nextLong(from: Long, until: Long): Long = from
    }

    private fun TestScope.advance(by: Duration) {
        advanceTimeBy(by)
        runCurrent()
    }

    private val expected =
        DiscoveredService(
            type = HomeTheater.type,
            name = "Home Theater",
            hostname = "Home-Theater.local.",
            port = 7000,
            addresses = listOf("192.168.4.31"),
            txt = mapOf("model" to "AppleTV14,1", "pk" to "abc123"),
        )

    @Test
    fun keepsQueryingOnADoublingBackoff() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            runCurrent()
            assertTrue(socket.sent.isEmpty(), "the first query waits 20–120 ms")
            advance(20.milliseconds)
            assertEquals(1, socket.questions.count { it == ptrQuestion })
            // Gaps of 1 s, 2 s, 4 s, 8 s: queries keep coming, so a device that
            // missed the first one is still asked again.
            for ((gap, total) in listOf(1 to 2, 2 to 3, 4 to 4, 8 to 5)) {
                advance(gap.seconds - 1.milliseconds)
                assertEquals(total - 1, socket.questions.count { it == ptrQuestion })
                advance(1.milliseconds)
                assertEquals(total, socket.questions.count { it == ptrQuestion })
            }
            assertTrue(socket.sent.none { it.questions.any { q -> q.unicastResponse } }, "never asks for unicast replies")
            browser.close()
        }

    @Test
    fun publishesAServiceOnceFullyResolved() =
        runTest {
            val browser = browser()
            browser.changes.test {
                browser.browse(setOf(HomeTheater.type))
                runCurrent()
                socket.respond(HomeTheater.all())
                runCurrent()
                assertEquals(ServiceChange.Found(expected), awaitItem())
                assertEquals(mapOf(expected.key to expected), browser.services.value)
            }
            browser.close()
        }

    @Test
    fun resolvesMissingRecordsByAsking() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            advance(120.milliseconds)
            socket.respond(listOf(HomeTheater.ptr()))
            advance(200.milliseconds)
            assertTrue(DnsQuestion(HomeTheater.instance, DnsType.SRV) in socket.questions)
            assertTrue(DnsQuestion(HomeTheater.instance, DnsType.TXT) in socket.questions)

            socket.respond(listOf(HomeTheater.srv(), HomeTheater.txt()))
            advance(200.milliseconds)
            assertTrue(DnsQuestion(HomeTheater.host, DnsType.A) in socket.questions)
            assertTrue(browser.services.value.isEmpty(), "not published without an address")

            socket.respond(listOf(HomeTheater.a()))
            runCurrent()
            assertEquals(
                listOf(expected),
                browser.services.value.values
                    .toList(),
            )
            browser.close()
        }

    @Test
    fun givesUpResolvingAfterTheRetries() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            advance(120.milliseconds)
            socket.respond(listOf(HomeTheater.ptr()))
            advance(20.seconds)
            // 200 ms, then 1 s, 2 s, 4 s later: four attempts, then silence.
            assertEquals(4, socket.questions.count { it == DnsQuestion(HomeTheater.instance, DnsType.SRV) })
            browser.close()
        }

    @Test
    fun goodbyeRemovesTheServiceAfterItsGraceSecond() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            runCurrent()
            socket.respond(HomeTheater.all())
            runCurrent()
            browser.changes.test {
                socket.respond(listOf(HomeTheater.ptr(ttl = 0)))
                advance(999.milliseconds)
                expectNoEvents()
                advance(1.milliseconds)
                val removed = assertIs<ServiceChange.Removed>(awaitItem())
                assertEquals(ServiceChange.Removed.Reason.Goodbye, removed.reason)
            }
            browser.close()
        }

    @Test
    fun goodbyeIsDefiniteButExpiryIsOnlyStale() =
        runTest {
            val browser = browser(minimum = Availability.Unavailable)
            browser.browse(setOf(HomeTheater.type))
            runCurrent()
            socket.respond(HomeTheater.all())
            runCurrent()
            // Nobody refreshes the 120 s SRV/A records: ambiguous, so only Stale.
            advance(120.seconds)
            assertEquals(
                Availability.Stale,
                browser.services.value.values
                    .single()
                    .availability,
            )
            // It comes back, then says goodbye: definite, so Unavailable without a grace period.
            socket.respond(HomeTheater.all())
            runCurrent()
            assertEquals(
                Availability.Available,
                browser.services.value.values
                    .single()
                    .availability,
            )
            socket.respond(listOf(HomeTheater.ptr(ttl = 0)))
            advance(1.seconds)
            assertEquals(
                Availability.Unavailable,
                browser.services.value.values
                    .single()
                    .availability,
            )
            browser.close()
        }

    @Test
    fun refreshesShortLivedRecordsBeforeTheyExpire() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            runCurrent()
            socket.respond(HomeTheater.all())
            runCurrent()
            socket.sent.clear()
            // SRV and A carry a 120 s TTL: asked about at 80% (96 s).
            advance(96.seconds)
            assertTrue(DnsQuestion(HomeTheater.instance, DnsType.SRV) in socket.questions)
            assertTrue(DnsQuestion(HomeTheater.host, DnsType.A) in socket.questions)
            socket.respond(listOf(HomeTheater.srv(), HomeTheater.a()))
            advance(60.seconds)
            assertEquals(1, browser.services.value.size, "refreshed records keep the service alive")
            browser.close()
        }

    @Test
    fun expiresAServiceNobodyRefreshes() =
        runTest {
            val browser = browser()
            browser.changes.test {
                browser.browse(setOf(HomeTheater.type))
                runCurrent()
                socket.respond(HomeTheater.all())
                runCurrent()
                assertIs<ServiceChange.Found>(awaitItem())
                advance(120.seconds)
                val removed = assertIs<ServiceChange.Removed>(awaitItem())
                assertEquals(ServiceChange.Removed.Reason.Expired, removed.reason)
            }
            browser.close()
        }

    @Test
    fun includesKnownAnswersInLaterQueries() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            advance(120.milliseconds)
            socket.respond(HomeTheater.all())
            advance(1.seconds)
            val query = socket.sent.last { ptrQuestion in it.questions }
            assertEquals(listOf(RData.Ptr(HomeTheater.instance)), query.answers.map { it.data })
            browser.close()
        }

    @Test
    fun ignoresResponsesFromPortsOtherThan5353() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            runCurrent()
            socket.respond(HomeTheater.all(), port = 49_152)
            runCurrent()
            assertTrue(browser.services.value.isEmpty())
            browser.close()
        }

    @Test
    fun updatesWhenTxtChanges() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            runCurrent()
            socket.respond(HomeTheater.all())
            runCurrent()
            advance(5.seconds)
            browser.changes.test {
                socket.respond(listOf(HomeTheater.txt(4500, "model=AppleTV14,1", "pk=rotated")))
                advance(1.seconds)
                val updated = assertIs<ServiceChange.Updated>(awaitItem())
                assertEquals("rotated", updated.service.txtValue("PK"))
                assertEquals("abc123", updated.previous.txtValue("pk"))
            }
            browser.close()
        }

    @Test
    fun clearEmptiesTheRegistryAndRefillsFromNewResponses() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            runCurrent()
            socket.respond(HomeTheater.all())
            runCurrent()
            browser.changes.test {
                browser.clearServices()
                val removed = assertIs<ServiceChange.Removed>(awaitItem())
                assertEquals(ServiceChange.Removed.Reason.Cleared, removed.reason)
                socket.respond(HomeTheater.all())
                runCurrent()
                assertIs<ServiceChange.Found>(awaitItem())
            }
            browser.close()
        }

    @Test
    fun stopBrowseStopsQueryingButKeepsServices() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            advance(120.milliseconds)
            socket.respond(HomeTheater.all())
            runCurrent()
            browser.stopBrowse()
            val sent = socket.sent.size
            advance(30.seconds)
            assertEquals(sent, socket.sent.size)
            assertEquals(1, browser.services.value.size)
            browser.close()
        }

    @Test
    fun rebrowsingAfterStopDetectsServicesExpiredWhileStopped() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            advance(120.milliseconds)
            socket.respond(HomeTheater.all())
            runCurrent()
            assertEquals(1, browser.services.value.size)

            browser.stopBrowse()
            // Advance well past SRV/A TTL (120s) while stopped — service stays frozen in the registry.
            advance(200.seconds)
            assertEquals(1, browser.services.value.size)

            // Re-browsing the same type detects that the expired service is gone.
            browser.changes.test {
                browser.browse(setOf(HomeTheater.type))
                runCurrent()
                val removed = assertIs<ServiceChange.Removed>(awaitItem())
                assertEquals(ServiceChange.Removed.Reason.Expired, removed.reason)
            }
            assertTrue(browser.services.value.isEmpty())
            browser.close()
        }

    @Test
    fun browseTimeoutStopsQuerying() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type), timeout = 5.seconds)
            advance(5.seconds)
            val sent = socket.sent.size
            advance(60.seconds)
            assertEquals(sent, socket.sent.size)
            browser.close()
        }

    @Test
    fun closeClosesTheSocket() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            browser.close()
            assertTrue(socket.closed)
        }

    @Test
    fun closeWhileBrowsingStopsCleanlyAndLaterCallsFail() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            advance(20.milliseconds)
            browser.close()
            // A response arriving after close must not reach a closed channel.
            socket.respond(HomeTheater.all())
            advance(10.seconds)
            assertFailsWith<IllegalStateException> { browser.browse(setOf(HomeTheater.type)) }
            browser.stopBrowse()
        }

    @Test
    fun stopBrowseKeepsServicesPastTtlAndIgnoresLaterAnnouncements() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            advance(120.milliseconds)
            socket.respond(HomeTheater.all())
            runCurrent()
            browser.stopBrowse()

            // Advance well past the 120s SRV/A TTL: services must stay frozen
            // at last-known state (matching Apple dns_sd and Android NsdManager).
            advance(300.seconds)
            assertEquals(1, browser.services.value.size)

            // Unsolicited announcements for a second service after stopBrowse
            // must not mutate the registry either.
            val otherInstance = HomeTheater.typeName.child("Bedroom")
            val otherHost = DnsName.of("Bedroom.local.")
            socket.respond(
                listOf(
                    DnsRecord(HomeTheater.typeName, DnsType.PTR, 4500, RData.Ptr(otherInstance)),
                    DnsRecord(otherInstance, DnsType.SRV, 120, RData.Srv(0, 0, 7000, otherHost)),
                    DnsRecord(otherInstance, DnsType.TXT, 4500, RData.Txt(emptyList())),
                    DnsRecord(otherHost, DnsType.A, 120, RData.A("192.168.4.32")),
                ),
            )
            runCurrent()
            assertEquals(setOf(expected.key), browser.services.value.keys)
            browser.close()
        }

    @Test
    fun hostAddressGoodbyeIsClassifiedAsGoodbyeNotExpired() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            runCurrent()
            socket.respond(HomeTheater.all())
            runCurrent()

            browser.changes.test {
                socket.respond(listOf(HomeTheater.a(ttl = 0)))
                advance(1.seconds)
                val removed = assertIs<ServiceChange.Removed>(awaitItem())
                assertEquals(ServiceChange.Removed.Reason.Goodbye, removed.reason)
            }
            browser.close()
        }

    @Test
    fun browseEmptySetBeforeStartDoesNotOpenSocket() =
        runTest {
            var opened = 0
            val browser =
                QuerierMdnsBrowser(
                    socketFactory = {
                        opened++
                        socket
                    },
                    parentScope = backgroundScope,
                    timeSource = testScheduler.timeSource,
                    random = MinimumJitter,
                )
            browser.browse(emptySet())
            assertEquals(0, opened)
            browser.close()
            assertFailsWith<IllegalStateException> { browser.browse(emptySet()) }
        }

    @Test
    fun newerBrowseReplacesEarlierTimeoutCleanly() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type), timeout = 2.seconds)
            advance(1.seconds)
            // Replace with a longer 10s timeout before the 2s timeout fires.
            browser.browse(setOf(HomeTheater.type), timeout = 10.seconds)
            advance(2.seconds)
            val sentAtThreeSeconds = socket.sent.size
            // Still browsing at t=3s (past the original 2s timeout).
            advance(4.seconds)
            assertTrue(socket.sent.size > sentAtThreeSeconds)
            // After t=11s (1s + 10s), the new timeout stops querying.
            advance(5.seconds)
            val sentAfterNewTimeout = socket.sent.size
            advance(60.seconds)
            assertEquals(sentAfterNewTimeout, socket.sent.size)
            browser.close()
        }

    @Test
    fun replacingTypesKeepsOverlapStopsDroppedAndStartsAdded() =
        runTest {
            val hap = ServiceType("_hap", ServiceTransport.Tcp)
            val hapQuestion = DnsQuestion(DnsName.of(hap.qualifiedName), DnsType.PTR)
            val browser = browser()

            browser.browse(setOf(HomeTheater.type))
            advance(20.milliseconds)
            assertEquals(1, socket.questions.count { it == ptrQuestion })

            browser.browse(setOf(hap))
            advance(20.milliseconds)
            val airplayCountAfterDrop = socket.questions.count { it == ptrQuestion }
            assertEquals(1, socket.questions.count { it == hapQuestion })

            advance(5.seconds)
            assertEquals(airplayCountAfterDrop, socket.questions.count { it == ptrQuestion })
            assertTrue(socket.questions.count { it == hapQuestion } > 1)
            browser.close()
        }

    @Test
    fun sendFailureReportsOnErrorsFlowAndLoopKeepsRunning() =
        runTest {
            val browser = browser()
            browser.errors.test {
                socket.nextSendFailure = MdnsError.TransportFailed("network unreachable")
                browser.browse(setOf(HomeTheater.type))
                advance(20.milliseconds)
                assertIs<MdnsError.TransportFailed>(awaitItem())

                // Next scheduled query still goes out and responses still resolve.
                advance(1.seconds)
                assertTrue(socket.questions.contains(ptrQuestion))
                socket.respond(HomeTheater.all())
                runCurrent()
                assertEquals(1, browser.services.value.size)
            }
            browser.close()
        }

    @Test
    fun socketFactoryFailureReturnsFailureFromBrowse() =
        runTest {
            val browser =
                QuerierMdnsBrowser(
                    socketFactory = { throw MdnsError.MulticastJoinFailed("no multicast interface") },
                    parentScope = backgroundScope,
                    timeSource = testScheduler.timeSource,
                    random = MinimumJitter,
                )
            val result = browser.browse(setOf(HomeTheater.type))
            assertTrue(result.isFailure)
            assertIs<MdnsError.MulticastJoinFailed>(result.exceptionOrNull())
            browser.close()
        }

    @Test
    fun closeDuringSocketFactoryClosesSocketAndPreventsLeak() =
        runTest {
            lateinit var browser: QuerierMdnsBrowser
            browser =
                QuerierMdnsBrowser(
                    socketFactory = {
                        // Simulate close() racing in before socketFactory() returns.
                        browser.close()
                        socket
                    },
                    parentScope = backgroundScope,
                    timeSource = testScheduler.timeSource,
                    random = MinimumJitter,
                )
            assertFailsWith<IllegalStateException> { browser.browse(setOf(HomeTheater.type)) }
            assertTrue(socket.closed)
        }

    @Test
    fun ignoresResponsesWithNonZeroRcodeOrOpcode() =
        runTest {
            val browser = browser()
            browser.browse(setOf(HomeTheater.type))
            runCurrent()
            val raw =
                com.happycodelucky.mdns.internal.dns.encodeMessage(
                    com.happycodelucky.mdns.internal.dns
                        .DnsMessage(isResponse = true, answers = HomeTheater.all()),
                )
            // Set RCODE = 3 (NXDOMAIN) in header flags byte 3 (RFC 6762 §18.3 requires ignoring).
            val badRcode = raw.copyOf().apply { this[3] = (this[3].toInt() or 0x03).toByte() }
            socket.incoming.tryEmit(MdnsPacket(badRcode, MDNS_PORT, "192.168.4.31:5353"))
            // Set OPCODE = 1 (IQUERY) in header flags byte 2.
            val badOpcode = raw.copyOf().apply { this[2] = (this[2].toInt() or 0x08).toByte() }
            socket.incoming.tryEmit(MdnsPacket(badOpcode, MDNS_PORT, "192.168.4.31:5353"))
            runCurrent()

            assertTrue(browser.services.value.isEmpty())
            browser.close()
        }
}
