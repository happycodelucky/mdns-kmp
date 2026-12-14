/*
 * mdns — JVM CLI sample and live-LAN harness.
 *
 * Browses the given service types with the JVM querier and prints every change
 * as it happens — the quickest way to check discovery against real devices.
 *
 * Run: ./gradlew :jvm-cli:run --args="_airplay._tcp _companion-link._tcp --timeout 10"
 *   --timeout <seconds>   stop after this long (default 10; 0 = until Ctrl-C)
 *   --interface <name>    browse on one interface only (e.g. en0)
 *   --minimum <level>     list services at least this available: available (default),
 *                         stale, or unavailable
 *   --grace <seconds>     how long a lost service stays stale (default 60)
 *   --exclude-this-device leave out services hosted on this machine
 */
package com.happycodelucky.mdns.cli

import com.happycodelucky.mdns.Availability
import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.browser.MdnsBrowser
import com.happycodelucky.mdns.browser.MdnsBrowserOptions
import com.happycodelucky.mdns.ServiceChange
import com.happycodelucky.mdns.ServiceType
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.system.exitProcess
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private val DEFAULT_TYPES = listOf("_airplay._tcp", "_companion-link._tcp", "_googlecast._tcp", "_hap._tcp")

fun main(args: Array<String>) {
    var timeoutSeconds = 10L
    var bindInterface: String? = null
    var minimum = Availability.Available
    var graceSeconds = MdnsBrowserOptions.DEFAULT_GRACE.inWholeSeconds.toDouble()
    var excludeThisDevice = false
    val typeArgs = mutableListOf<String>()
    val iterator = args.iterator()
    while (iterator.hasNext()) {
        when (val arg = iterator.next()) {
            "--timeout" -> timeoutSeconds = iterator.next().toLong()
            "--interface" -> bindInterface = iterator.next()
            "--minimum" -> {
                val level = iterator.next()
                minimum = Availability.entries.firstOrNull { it.name.equals(level, ignoreCase = true) }
                    ?: error("--minimum must be one of ${Availability.entries.joinToString { it.name.lowercase() }}")
            }
            "--grace" -> graceSeconds = iterator.next().toDouble()
            "--exclude-this-device" -> excludeThisDevice = true
            else -> typeArgs += arg
        }
    }
    val types =
        typeArgs.ifEmpty { DEFAULT_TYPES }.map {
            ServiceType.parseOrNull(it) ?: run {
                System.err.println("Not a service type: $it (expected e.g. _airplay._tcp)")
                exitProcess(2)
            }
        }

    val started = TimeSource.Monotonic.markNow()
    val options = MdnsBrowserOptions.withSeconds(
            minimumAvailability = minimum,
            graceSeconds = graceSeconds,
            excludeThisDevice = excludeThisDevice,
            bindInterface = bindInterface,
        )
    MdnsBrowser(options).use { browser ->
        runBlocking {
            browser.changes
                    .onEach { change ->
                        val at = "%6.2fs".format(started.elapsedNow().inWholeMilliseconds / 1000.0)
                        when (change) {
                            is ServiceChange.Found -> println("$at  +  ${describe(change.service)}")
                            is ServiceChange.Updated -> println("$at  ~  ${describe(change.service)}")
                            is ServiceChange.Removed ->
                                println("$at  -  ${change.service.name} [${change.service.type}] (${change.reason})")
                        }
                    }.launchIn(this)
            browser.errors.onEach { System.err.println("error: ${it.message}") }.launchIn(this)
            browser.browse(types.toSet()).getOrThrow()
            System.err.println("Browsing ${types.joinToString()}…")
            withTimeoutOrNull(if (timeoutSeconds > 0) timeoutSeconds.seconds else Duration.INFINITE) { awaitCancellation() }
            System.err.println("${browser.services.value.size} service(s) resolved.")
            coroutineContext.cancelChildren()
        }
    }
}

private fun describe(service: DiscoveredService): String =
    "${service.name} [${service.type}] ${service.availability} ${service.hostname}:${service.port} " +
        "${service.addresses.joinToString(",")} ${service.txt.entries.joinToString(" ") { "${it.key}=${it.value}" }}"
