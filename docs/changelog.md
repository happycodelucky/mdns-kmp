---
title: Changelog
# Changeset bodies are arbitrary Markdown; don't let mkdocs-macros read a
# `{{ … }}` in one as template syntax.
render_macros: false
---

# Changelog

Every release of mDNS, newest first. Each entry is assembled from
the changesets merged since the previous release, when its release PR is
opened.

<!-- changesets: the Release PR workflow inserts each new release below this line. Keep it. -->

## 0.2.0 — 2026-12-14

### Breaking changes

#### Adopt appcontext and move bindInterface into MdnsBrowserOptions ([#16](https://github.com/happycodelucky/mdns-kmp/pull/16))

Replace MdnsInitializer with appcontext and move bindInterface out of the MdnsBrowser factory into MdnsBrowserOptions

Two Android/factory API cleanups for `:mdns-browser`:

- **Shared Android `AppContext`:** `:mdns-browser` now reads `AppContext.context` from `com.happycodelucky.appcontext:appcontext` instead of shipping `MdnsInitializer`. Consumers that previously initialized `MdnsInitializer` directly should use `AppContextInitializer` or `AppContext.install(context)`. The explicit `MdnsBrowser(context: Context, options: MdnsBrowserOptions = MdnsBrowserOptions())` factory is preserved unchanged.
- **`bindInterface` moved to `MdnsBrowserOptions`:** Removed the top-level `bindInterface` parameter from `MdnsBrowser(...)` and `Mdns.createBrowser(...)` and moved it onto `MdnsBrowserOptions.bindInterface` (and `MdnsBrowserOptions.withSeconds(..., bindInterface = ...)`). Callers now use `MdnsBrowser()` / `MdnsBrowser(options)` in Kotlin and `Mdns.shared.createBrowser()` / `Mdns.shared.createBrowser(options:)` in Swift; pass `MdnsBrowserOptions(bindInterface = "en0")` when pinning to a single interface.

#### Return KotlinResult Result<Unit> from MdnsBrowser.browse ([#22](https://github.com/happycodelucky/mdns-kmp/pull/22))

MdnsBrowser.browse() now returns com.happycodelucky.kotlinresult.Result<Unit> instead of throwing MdnsError, matching wake-kmp and ssdp-kmp.

`MdnsBrowser.browse(types, timeout)` now returns `com.happycodelucky.kotlinresult.Result<Unit>` (from `com.happycodelucky.kotlinresult:kotlinresult:1.1.1`) instead of throwing `MdnsError`:

- **Kotlin:** handle startup failures with `.onFailure { ... }` / `.getOrThrow()` instead of `try`/`catch (e: MdnsError)`. Cancellation still propagates (never wrapped in `Result.failure`).
- **Swift:** call `try await browser.browse(types: ..., timeout: nil).get()`, catching `MdnsError` with an exhaustive `switch onEnum(of: error)` (eliminating `@Throws(MdnsError::class)` from `browse`).
- **KMP Apple frameworks:** `MdnsKit` exports `kotlinresult` with SKIE Swift bundling enabled. Downstream KMP Apple frameworks that link `:mdns-browser` must also `export("com.happycodelucky.kotlinresult:kotlinresult:1.1.1")` and enable SKIE Swift bundling.
- **Factories unchanged:** `MdnsBrowser()`, `MdnsBrowser(options)`, `MdnsBrowser(context, options)`, and `Mdns.createBrowser(...)` keep returning `MdnsBrowser` (`@Throws(MdnsError::class)`).

### Features

#### Optimize ServiceRegistry/querier hot path and harden cache and protocol validation ([#6](https://github.com/happycodelucky/mdns-kmp/pull/6))

Cancels superseded ServiceRegistry timers, caches device-address lookups, skips no-op reconciles, bounds RecordCache, fixes JvmMdnsSocket receive busy-spin, and tightens DNS/IPv6/ServiceType validation.

- **`ServiceRegistry` & querier performance:** Cancels superseded grace/retention timers per key instead of leaving zombie coroutines running for up to 30 minutes, caches `thisDeviceAddresses()` for 5 seconds, skips `visible()` map rebuilds on no-op sightings, and skips `QuerierMdnsBrowser.reconcile()` on packets that didn't change the cache.
- **JVM socket & `RecordCache` hardening:** Breaks on closed sockets and backs off on persistent receive errors in `JvmMdnsSocket` instead of spinning at 100% CPU; rejects `send()` after `close()`; bounds `RecordCache` size (`MAX_ENTRIES = 4096`) and skips `EDNS0 OPT` pseudo-RRs and non-`CLASS_IN` records.
- **Protocol & model validation:** Ignores mDNS responses with non-zero `OPCODE` or `RCODE` (RFC 6762 §18.3), fixes `DnsCodec` `MAX_NAME_LENGTH` off-by-one, ranks unzoned `fe80::/10` link-local IPv6 addresses behind routable IPv6 in `preferredAddress`, restricts `ServiceType`/`ServiceTransport` labels to ASCII, and implements `equals`/`hashCode` on `MdnsBrowserOptions`.

### Fixes

#### Fix clearServices refill, JVM stopBrowse persistence, and backend lifecycle bugs ([#5](https://github.com/happycodelucky/mdns-kmp/pull/5))

Fixes clearServices() refilling on Apple/Android, keeps services frozen past TTL after stopBrowse() on JVM, eliminates browse-timeout and socket-close races, and fixes Apple StableRef/multi-interface and Android NsdManager resolution bugs.

- **Cross-platform lifecycle fixes:** `clearServices()` now restarts active browse/discovery operations on Apple (`dns_sd`) and Android (`NsdManager`) so live services refill the registry as documented; JVM's `QuerierMdnsBrowser` now stops reconciling dropped/stopped types after `stopBrowse()` so last-known services remain frozen past TTL and unsolicited announcements aren't admitted.
- **Concurrency & timeout safety:** Eliminated unsynchronized `timeoutJob` races across all three backends (loop-owned `browseDeadline` on JVM; serialized `browseGeneration` on Apple and Android), fixed a `close()` vs `startIfNeeded()` socket/thread leak and `browse(emptySet())` spurious socket open on JVM, and classified host `A`/`AAAA` TTL-0 goodbyes as `Reason.Goodbye`.
- **Apple (`dns_sd`) & Android (`NsdManager`) hardening:** Prevented `StableRef` leaks on failed `DNSServiceBrowse` starts, checked `DNSServiceSetDispatchQueue` error returns, tracked addresses per `(ifIndex, address)` so removing an address on one interface doesn't drop a live service, guarded stale `Discovery.onServiceLost` callbacks on Android, stopped failed resolutions from permanently blacklisting a service, added a timeout to the API 30–33 `legacyQueue` resolver, and lazily allocated a shutdown-safe API 34+ executor.
- **Dependency & test-fake fixes:** Exposed `kotlinx-coroutines-core` and `androidx-startup-runtime` as `api` dependencies where their types appear in the public API, and tightened `FakeMdnsBrowser` (post-close check, `DROP_OLDEST` buffers, synchronized state).

#### Fix JVM browsing on dual-stack macOS without -Djava.net.preferIPv4Stack ([#18](https://github.com/happycodelucky/mdns-kmp/pull/18))

The JVM querier's socket is now an explicit IPv4 DatagramChannel, so queries no longer fail with 'No route to host' on macOS unless the JVM ran with -Djava.net.preferIPv4Stack=true.

On a dual-stack JDK, `java.net.MulticastSocket` opens an IPv6 (`AF_INET6`) socket. On macOS, sending to the IPv4 mDNS group (`224.0.0.251`) from that socket fails with `NoRouteToHostException`, so every query failed, `errors` reported `MdnsError.TransportFailed`, and no services were ever found. The workaround was to start the whole JVM with `-Djava.net.preferIPv4Stack=true`.

The JVM backend now opens its socket with `DatagramChannel.open(StandardProtocolFamily.INET)`, so it works with the default JVM settings. The flag is no longer needed and is harmless if you keep it. Behavior is otherwise unchanged: it still shares port 5353 with the OS responder, joins the group on every usable IPv4 interface (or only the one passed as `bindInterface`), and sends QM questions only.

#### Update Gradle toolchain and dependencies to latest safe stable versions ([#19](https://github.com/happycodelucky/mdns-kmp/pull/19))

Routine toolchain and dependency refresh (Kotlin 2.4.21, Gradle 9.9.4, SKIE 0.10.16, Dokka 2.3.1, Kermit 2.2.1, Kotest 6.2.7); no breaking API changes.

Updates build tooling and dependencies to the latest safe stable releases:

- **Toolchain:** Gradle wrapper + `mise.toml` `9.7.1` → `9.9.4`, Kotlin `2.4.10` → `2.4.21` (Kotlin `2.5.0` remains held on `touchlab/SKIE#215`), SKIE `0.10.14` → `0.10.16`, Dokka `2.2.0` → `2.3.1` (fixes CVE-2026-84939 and CVE-2026-110879).
- **Runtime & test/sample dependencies:** Kermit `2.2.0` → `2.2.1`, `androidx-lifecycle-runtime-compose` `2.11.0` → `2.11.1`, Kotest `6.2.5` → `6.2.7`.
- **ABI dumps:** adds `mdns-browser/api/android/mdns-browser.api` and `mdns-browser-testing/api/android/mdns-browser-testing.api` generated by Kotlin 2.4.20+'s ABI validation (KT-85950), and records the additive zero-arg JVM constructor `MdnsBrowserOptions.<init>()V` synthesized by Kotlin 2.4.20+.

## 0.1.1 — 2026-10-06

### Fixes

#### Fix a crash on close and accept long service names ([#3](https://github.com/happycodelucky/mdns-kmp/pull/3))

Closing the JVM browser no longer crashes its query loop, and service types longer than RFC 6763's 15 characters (Google TV's _androidtvremote2._tcp) are accepted.

Two fixes that missed 0.1.0, both found by running tvctl's scan against the release candidate:

- **No crash when a JVM browser closes mid-browse.** `close()` closed the querier's
  event channel as well as cancelling it; caught between suspension points, the loop
  then threw `ClosedReceiveChannelException` on a worker thread. `close()` now only
  cancels. `browse()` on a closed browser throws `IllegalStateException`;
  `stopBrowse()` and `clearServices()` on a closed browser do nothing.
- **Long service names.** `ServiceType` enforced RFC 6763's 15-character service-name
  limit, which rejected Google TV's `_androidtvremote2._tcp` (16) — making Android TV
  discovery impossible. Only the DNS label limit (63 bytes) is enforced now;
  mDNSResponder and NsdManager browse such types fine.

## 0.1.0 — 2026-10-05

### Features

#### mDNS service browser: dns_sd, NsdManager, and an RFC 6762 JVM querier ([#1](https://github.com/happycodelucky/mdns-kmp/pull/1))

First API: MdnsBrowser browses DNS-SD service types and keeps a live registry of resolved services on iOS, macOS, Android, and the JVM.

Replaces the template's placeholder `Greeter` with the library's first real API, published as
`com.happycodelucky.mdns:mdns-browser` (and `mdns-browser-testing`); Swift imports `MdnsKit`.

- **`MdnsBrowser`** — `browse(types, timeout)`, `stopBrowse()`, `clearServices()`,
  `close()`; `services` (a `StateFlow` of resolved services), `changes`
  (`Found` / `Updated` / `Removed`), and `errors`. Create one with
  `MdnsBrowser()` / `Mdns.createBrowser()`; on Android also `MdnsBrowser(context)`.
- **`ServiceType`** — built from its parts, `ServiceType("_airplay", ServiceTransport.Tcp)`
  or `ServiceType("_airplay", "_tcp")`; `ServiceType.parse("_airplay._tcp")` for
  single strings. **`ServiceTransport`** is `Tcp`, `Udp`, or `Custom(label)`
  (custom transports browse on the JVM only).
- **`DiscoveredService`** (name, hostname, port, addresses,
  TXT), **`ServiceChange`**, **`MdnsError`**.
- **Availability:** each service carries `Available` / `Stale` /
  `Unavailable`. An ambiguous loss (expired records, a platform "lost") gets a
  grace period before it counts as gone, and a service that returns is an
  `Updated`, not a second `Found`; a goodbye is definite. `MdnsBrowserOptions`
  sets the minimum availability listed (default `Available`), the grace period
  (60 s), and how long unavailable services are remembered (30 min).
- **`excludeThisDevice`:** an option that leaves out services hosted on this
  device (matched by address against its own network interfaces).
- **Backends:** `dns_sd` on iOS and macOS, `NsdManager` on Android, and a
  built-in RFC 6762 querier on the JVM that keeps querying with backoff, so a
  device that misses the first queries is still found.
- **`mdns-browser-testing`:** `FakeMdnsBrowser` for scripting discovery in consumer tests.

Apple apps must list browsed types under `NSBonjourServices` and set
`NSLocalNetworkUsageDescription`.
