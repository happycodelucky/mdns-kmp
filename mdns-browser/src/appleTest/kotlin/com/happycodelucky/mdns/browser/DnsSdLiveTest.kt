@file:OptIn(ExperimentalForeignApi::class)

package com.happycodelucky.mdns.browser

import com.happycodelucky.mdns.ServiceTransport
import com.happycodelucky.mdns.ServiceType
import com.happycodelucky.mdns.internal.canonicalAddress
import com.happycodelucky.mdns.internal.thisDeviceAddresses
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import platform.posix.getenv
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Browses the real LAN through dns_sd. Opt-in, since it needs a network with an
 * AirPlay device on it: `MDNS_LIVE_TESTS=true ./gradlew :mdns-browser:macosArm64Test`.
 */
class DnsSdLiveTest {
    private val enabled = getenv("MDNS_LIVE_TESTS")?.toKString() == "true"

    @Test
    fun resolvesAirPlayDevicesOnTheLan() {
        if (!enabled) return
        runBlocking {
            MdnsBrowser().use { browser ->
                browser.browse(setOf(ServiceType("_airplay", ServiceTransport.Tcp)))
                assertNotNull(withTimeoutOrNull(10.seconds) { browser.services.first { it.isNotEmpty() } })
                // Give the rest of the LAN a moment, then check every resolved service.
                delay(4.seconds)
                browser.services.value.values.forEach { service ->
                    println("live: ${service.name} ${service.hostname}:${service.port} ${service.addresses}")
                    assertTrue(service.port > 0)
                    assertTrue(service.addresses.isNotEmpty())
                    assertTrue(service.addresses.none { it == "::1" || it == "127.0.0.1" }, "loopback address for ${service.name}")
                    assertTrue(service.hostname?.endsWith(".local.") == true)
                }
            }
        }
    }

    @Test
    fun excludeThisDeviceDropsThisMacsOwnServices() {
        if (!enabled) return
        runBlocking {
            val options = MdnsBrowserOptions(excludeThisDevice = true)
            MdnsBrowser(null, options).use { browser ->
                browser.browse(setOf(ServiceType("_airplay", ServiceTransport.Tcp)))
                delay(6.seconds)
                val mine = thisDeviceAddresses()
                browser.services.value.values
                    .forEach { println("live (others only): ${it.name} ${it.addresses}") }
                assertTrue(
                    browser.services.value.values
                        .none { s -> s.addresses.any { canonicalAddress(it) in mine } },
                )
            }
        }
    }
}
