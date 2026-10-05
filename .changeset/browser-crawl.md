---
title: "mDNS service browser: dns_sd, NsdManager, and an RFC 6762 JVM querier"
change: minor
description: "First API: MdnsBrowser browses DNS-SD service types and keeps a live registry of resolved services on iOS, macOS, Android, and the JVM."
---

Replaces the template's placeholder `Greeter` with the library's first real API, published as
`com.happycodelucky.mdns:mdns-browser` (and `mdns-browser-testing`); Swift imports `MdnsKit`.

- **`MdnsBrowser`** — `browse(types, timeout)`, `stopBrowse()`, `clearServices()`,
  `close()`; `services` (a `StateFlow` of resolved services), `changes`
  (`Found` / `Updated` / `Removed`), and `errors`. Create one with
  `MdnsBrowser()` / `Mdns.createBrowser()`; on Android also `MdnsBrowser(context)`.
- **`ServiceType`**, **`DiscoveredService`** (name, hostname, port, addresses,
  TXT), **`ServiceChange`**, **`MdnsError`**.
- **Backends:** `dns_sd` on iOS and macOS, `NsdManager` on Android, and a
  built-in RFC 6762 querier on the JVM that keeps querying with backoff, so a
  device that misses the first queries is still found.
- **`mdns-browser-testing`:** `FakeMdnsBrowser` for scripting discovery in consumer tests.

Apple apps must list browsed types under `NSBonjourServices` and set
`NSLocalNetworkUsageDescription`.
