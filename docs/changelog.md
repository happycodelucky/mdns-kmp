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
