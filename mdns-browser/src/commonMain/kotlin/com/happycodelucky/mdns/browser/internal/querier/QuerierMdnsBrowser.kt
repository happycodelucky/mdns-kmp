/*
 * mdns — the built-in RFC 6762 querier: an MdnsBrowser over a raw mDNS socket.
 *
 * Used where the OS offers no mDNS daemon API (the JVM). It exists because the
 * usual JVM choice, jmDNS, sends one burst of three queries per browse and then
 * only listens: a device that misses that burst (asleep in Wi-Fi power save)
 * stays invisible for the whole scan. This querier keeps querying on the RFC's
 * backoff for as long as the browse runs, resolves instances itself, and renews
 * records before their TTL runs out.
 *
 * Concurrency: one loop coroutine owns all protocol state (cache, schedules), fed
 * by a single event channel carrying both received packets and API commands, so
 * none of that state needs a lock. Only the registry is shared, and it locks
 * itself.
 */
package com.happycodelucky.mdns.browser.internal.querier

import co.touchlab.kermit.Logger
import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.MdnsError
import com.happycodelucky.mdns.ServiceChange
import com.happycodelucky.mdns.ServiceType
import com.happycodelucky.mdns.browser.MdnsBrowser
import com.happycodelucky.mdns.browser.MdnsBrowserOptions
import com.happycodelucky.mdns.browser.internal.ServiceRegistry
import com.happycodelucky.mdns.internal.dns.DnsQuestion
import com.happycodelucky.mdns.internal.dns.DnsRecord
import com.happycodelucky.mdns.internal.dns.DnsType
import com.happycodelucky.mdns.internal.dns.RData
import com.happycodelucky.mdns.internal.dns.decodeMessage
import com.happycodelucky.mdns.internal.dns.encodeMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Tunables for [QuerierMdnsBrowser]. Defaults follow RFC 6762 §5.2. */
internal data class QuerierConfig(
    /** The gap between the first and second browse query; it doubles after each query. */
    val initialQueryInterval: Duration = 1.seconds,
    /** The cap on the doubling gap. The RFC allows capping at 60 minutes. */
    val maxQueryInterval: Duration = 60.minutes,
    /** How long after a browse hit to ask for missing SRV/TXT/addresses (responders usually volunteer them). */
    val resolveDelay: Duration = 200.milliseconds,
    /** Gaps between resolve retries after [resolveDelay]; the querier gives up after the last. */
    val resolveRetries: List<Duration> = listOf(1.seconds, 2.seconds, 4.seconds),
    /** Largest datagram the querier sends; keeps a query inside one Ethernet frame. */
    val maxPacketSize: Int = 1_400,
)

/**
 * [MdnsBrowser] implemented by the built-in querier over an [MdnsSocket].
 *
 * @param socketFactory opens the socket on the first [browse]. It stays open —
 *   passively caching every announcement on the link — until [close].
 * @param parentScope the browser roots its own [SupervisorJob] under this scope, so
 *   [close] cancels only the browser's work. Tests pass their `backgroundScope`.
 * @param timeSource the clock for TTLs and query schedules; tests pass the test
 *   scheduler's so `now` and `delay` advance together.
 * @param options the availability policy handed to the registry.
 * @param random jitter for the first query (RFC 6762 §5.2: 20–120 ms).
 */
internal class QuerierMdnsBrowser(
    private val socketFactory: () -> MdnsSocket,
    parentScope: CoroutineScope,
    timeSource: TimeSource,
    options: MdnsBrowserOptions = MdnsBrowserOptions(),
    private val random: Random = Random.Default,
    private val config: QuerierConfig = QuerierConfig(),
) : MdnsBrowser {
    private val log = Logger.withTag("mdns")
    private val job = SupervisorJob(parentScope.coroutineContext[Job])
    private val scope = CoroutineScope(parentScope.coroutineContext + job)
    private val registry = ServiceRegistry(options, scope)
    private val events = Channel<Event>(Channel.UNLIMITED)
    private val startLock = Mutex()
    private val started = timeSource.markNow()
    private var socket: MdnsSocket? = null
    private var timeoutJob: Job? = null

    // --- Loop-owned state: touched only by the loop coroutine -----------------
    private val cache = RecordCache()

    /** Types being actively queried, with their query schedule. */
    private val queries = LinkedHashMap<ServiceType, QuerySchedule>()

    /** Types whose services the registry reflects: active ones plus any stopped since the last clear. */
    private val tracked = LinkedHashSet<ServiceType>()

    /** Pending resolution of an instance or host, keyed by `DnsName.key`. */
    private val resolves = HashMap<String, ResolveSchedule>()

    /** Instances whose records left through a goodbye, so the registry hears a definite loss. */
    private val goodbyes = HashSet<String>()

    /** Keys resolved at the last reconcile — the services this querier currently vouches for. */
    private var present: Set<String> = emptySet()

    override val services: StateFlow<Map<String, DiscoveredService>> get() = registry.services
    override val changes: SharedFlow<ServiceChange> get() = registry.changes

    override val errors: SharedFlow<MdnsError>
        field = MutableSharedFlow<MdnsError>(extraBufferCapacity = ERROR_BUFFER)

    private val now: Duration get() = started.elapsedNow()

    /** Whether a cached record backs an actively browsed service, and so deserves a TTL refresh. */
    private val isInteresting: (DnsRecord) -> Boolean = { cache.backsServiceOf(it, queries.keys) }

    //
    // Public functions
    //

    override suspend fun browse(types: Set<ServiceType>, timeout: Duration?) {
        startIfNeeded()
        command { Event.SetTypes(types, it) }
        timeoutJob?.cancel()
        timeoutJob =
            timeout?.let {
                scope.launch {
                    delay(it)
                    events.send(Event.SetTypes(emptySet(), CompletableDeferred()))
                }
            }
    }

    override suspend fun stopBrowse() {
        timeoutJob?.cancel()
        // Stopping a closed browser is a no-op: it has already stopped.
        if (socket != null && job.isActive) command { Event.SetTypes(emptySet(), it) }
    }

    override suspend fun clearServices() {
        if (socket != null && job.isActive) command { Event.Clear(it) } else registry.clear(ServiceChange.Removed.Reason.Cleared)
    }

    override fun close() {
        // Cancel only. Closing [events] as well raced the loop: caught between
        // suspension points, its next receive() threw ClosedReceiveChannelException
        // (an uncaught crash) instead of observing the cancellation.
        job.cancel()
        socket?.close()
    }

    //
    // Internals
    //

    private sealed interface Event {
        class Packet(val packet: MdnsPacket) : Event

        class SetTypes(val types: Set<ServiceType>, val done: CompletableDeferred<Unit>) : Event

        class Clear(val done: CompletableDeferred<Unit>) : Event
    }

    private class QuerySchedule(var nextAt: Duration, var interval: Duration)

    private class ResolveSchedule(var nextAt: Duration, var attempt: Int = 0)

    /** Open the socket and start the loop on the first browse. Throws the socket's [MdnsError]. */
    private suspend fun startIfNeeded() {
        startLock.withLock {
            check(job.isActive) { "MdnsBrowser is closed" }
            if (socket != null) return
            val opened = socketFactory()
            socket = opened
            scope.launch { opened.incoming.collect { events.send(Event.Packet(it)) } }
            scope.launch { runLoop(opened) }
        }
    }

    /**
     * Hand an API call to the loop and wait for it. Releases the caller if the
     * browser is closed meanwhile (the loop would never complete [done]).
     *
     * @throws IllegalStateException if the browser is already closed.
     */
    private suspend fun command(build: (CompletableDeferred<Unit>) -> Event) {
        check(job.isActive) { "MdnsBrowser is closed" }
        val done = CompletableDeferred<Unit>()
        val release = job.invokeOnCompletion { done.complete(Unit) }
        try {
            events.send(build(done))
            done.await()
        } finally {
            release.dispose()
        }
    }

    private suspend fun runLoop(socket: MdnsSocket) {
        while (true) {
            val questions = processDeadlines()
            send(socket, questions)
            reconcile()
            val wait = nextWake()?.let { (it - now).coerceAtLeast(Duration.ZERO) } ?: Duration.INFINITE
            val event = withTimeoutOrNull(wait) { events.receive() } ?: continue
            handle(event)
        }
    }

    private fun handle(event: Event) {
        when (event) {
            is Event.Packet -> {
                ingest(event.packet)
            }

            is Event.SetTypes -> {
                queries.keys.retainAll(event.types)
                for (type in event.types - queries.keys) {
                    // §5.2: delay the first query 20–120 ms so hosts starting
                    // together don't query in lockstep.
                    val jitter = random.nextLong(FIRST_QUERY_JITTER_MS.first, FIRST_QUERY_JITTER_MS.last + 1).milliseconds
                    queries[type] = QuerySchedule(nextAt = now + jitter, interval = config.initialQueryInterval)
                }
                tracked += event.types
                event.done.complete(Unit)
            }

            is Event.Clear -> {
                cache.clear()
                resolves.clear()
                goodbyes.clear()
                tracked.retainAll(queries.keys)
                present = emptySet()
                registry.clear(ServiceChange.Removed.Reason.Cleared)
                // Restart the fast cadence so the emptied registry refills promptly.
                queries.values.forEach {
                    it.nextAt = now
                    it.interval = config.initialQueryInterval
                }
                event.done.complete(Unit)
            }
        }
    }

    private fun ingest(packet: MdnsPacket) {
        // §11: genuine mDNS responses always come from port 5353; anything else
        // is a legacy unicast reply or spoofing and must not enter the cache.
        if (packet.sourcePort != MDNS_PORT) return
        val message =
            runCatching { decodeMessage(packet.bytes) }
                .onFailure { log.d { "Ignoring malformed packet from ${packet.source}: ${it.message}" } }
                .getOrNull()
        // Queries (ours looped back, or other hosts') carry nothing to cache.
        if (message?.isResponse == true) cache.ingest(message.records, now)
    }

    /** Expire records, then collect every question that's due now. */
    private fun processDeadlines(): List<Pair<DnsQuestion, List<DnsRecord>>> {
        val at = now
        // Remember which instances left by goodbye, so their removal says so.
        cache.expire(at).filter { it.goodbye }.forEach { expired ->
            val data = expired.record.data
            goodbyes += if (data is RData.Ptr) data.target.key else expired.record.name.key
        }
        val due = browseQueries(at) + resolveQueries(at) + cache.dueRefreshes(at, isInteresting).map { it to emptyList() }
        return due.distinctBy { it.first }
    }

    /** PTR queries for every browsed type whose next query is due, advancing each schedule. */
    private fun browseQueries(at: Duration): List<Pair<DnsQuestion, List<DnsRecord>>> {
        val due = mutableListOf<Pair<DnsQuestion, List<DnsRecord>>>()
        for ((type, schedule) in queries) {
            if (schedule.nextAt > at) continue
            val name = type.dnsName
            // §7.1 known-answer suppression: list what we already know so
            // responders that see their own record don't repeat it.
            due += DnsQuestion(name, DnsType.PTR) to cache.knownAnswers(name, DnsType.PTR, at)
            schedule.nextAt = at + schedule.interval
            schedule.interval = minOf(schedule.interval * 2, config.maxQueryInterval)
        }
        return due
    }

    /** Questions that would complete half-resolved instances, on each one's retry schedule. */
    private fun resolveQueries(at: Duration): List<Pair<DnsQuestion, List<DnsRecord>>> {
        val wanted = cache.unresolvedNames(queries.keys)
        resolves.keys.retainAll(wanted.keys)
        val due = mutableListOf<Pair<DnsQuestion, List<DnsRecord>>>()
        for ((key, questions) in wanted) {
            val schedule = resolves.getOrPut(key) { ResolveSchedule(nextAt = at + config.resolveDelay) }
            if (schedule.attempt <= config.resolveRetries.size && schedule.nextAt <= at) {
                questions.forEach { due += it to emptyList() }
                schedule.nextAt = at + (config.resolveRetries.getOrNull(schedule.attempt) ?: Duration.INFINITE)
                schedule.attempt++
            }
        }
        return due
    }

    private fun nextWake(): Duration? =
        listOfNotNull(
            queries.values.minOfOrNull { it.nextAt },
            resolves.values.filter { it.attempt <= config.resolveRetries.size }.minOfOrNull { it.nextAt },
            cache.nextExpiry(),
            cache.nextRefresh(isInteresting),
        ).minOrNull()

    /** Send [due] questions, packed into as few datagrams as fit; a failed send is reported, not fatal. */
    private suspend fun send(socket: MdnsSocket, due: List<Pair<DnsQuestion, List<DnsRecord>>>) {
        for (packet in packQueries(due, config.maxPacketSize)) {
            runCatching { socket.send(encodeMessage(packet)) }
                .onFailure { e ->
                    if (e !is MdnsError) throw e
                    log.w(e) { "mDNS query send failed" }
                    errors.tryEmit(e)
                }
        }
    }

    /** Re-derive the resolved services from the cache and sync the registry. */
    private fun reconcile() {
        val resolved = LinkedHashMap<String, DiscoveredService>()
        for (type in tracked) {
            cache.ptrTargets(type.dnsName).mapNotNull { cache.resolvedService(type, it) }.forEach { resolved[it.key] = it }
        }
        // A goodbye is definite; a lapsed TTL is ambiguous (the device may simply have
        // missed a refresh), so the registry treats the two differently.
        for (key in present - resolved.keys) {
            val cause = if (key in goodbyes) ServiceChange.Removed.Reason.Goodbye else ServiceChange.Removed.Reason.Expired
            registry.lost(key, cause)
        }
        resolved.values.forEach(registry::seen)
        present = resolved.keys
        goodbyes.clear()
    }

    private companion object {
        // §5.2: the first query waits a random 20–120 ms.
        val FIRST_QUERY_JITTER_MS = 20L..120L
        const val ERROR_BUFFER = 16
    }
}
