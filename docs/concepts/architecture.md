---
title: Architecture
---

# Architecture

## One API, three backends

`MdnsBrowser` is the whole public surface. Behind it, each platform uses the
most reliable mDNS stack it has, and all three feed one shared registry, so the
`services` / `changes` semantics are identical everywhere:

| Platform | Backend | Notes |
|---|---|---|
| iOS, macOS | `dns_sd` (`DNSServiceBrowse` → `Resolve` → `GetAddrInfo`) | One `appleMain` implementation. mDNSResponder queries, caches, and shares results system-wide. Chosen over `NWBrowser`, which reports endpoints, not host/port/addresses. |
| Android | `NsdManager` | API 34+: `registerServiceInfoCallback` (live updates). API 30–33: serialized one-shot `resolveService`. |
| JVM | Built-in querier | Pure Kotlin in `commonMain` over a small socket seam; only the socket is JVM-specific. |

## Availability

Backends only report two things: a service was *seen* (resolved, re-announced)
or *lost* (with a cause). The shared `ServiceRegistry` turns those into each
service's `Availability` and owns the timers:

| Event | Becomes |
|---|---|
| seen | `Available` |
| lost — goodbye (definite) | `Unavailable`, retention starts |
| lost — expired / platform "lost" (ambiguous) | `Unconfirmed`, grace starts |
| grace elapses | `Unavailable`, retention starts |
| retention elapses | forgotten (`Removed(Retired)`) |

`services` / `changes` are the view at or above `minimumAvailability`, diffed on
every transition, so a service whose availability changes inside the view is an
`Updated`. Only the JVM querier sees goodbyes as such; dns_sd and NsdManager
report every removal the same way, so there every loss is ambiguous.

## The JVM querier

The querier implements the browsing half of RFC 6762 / 6763:

- **Continuous querying** — PTR queries at 1 s, 2 s, 4 s, … (doubling, capped at
  60 min) for as long as the browse runs.
- **Known-answer suppression** — each query lists the PTRs it already has, so
  responders stay quiet about them.
- **Resolution** — instances missing SRV/TXT, and hosts missing addresses, are
  asked for directly (four attempts).
- **Cache maintenance** — records are re-queried at 80/85/90/95% of their TTL;
  goodbyes (TTL 0) and cache-flush records retire stale data after one second.
- **Multicast replies only** — the socket shares port 5353 with the OS
  responder, so it never asks for unicast replies, which only one of the
  sharing sockets would receive.

All protocol state lives in one coroutine fed by a single event channel, and
the whole thing is tested against a fake socket under virtual time.

## Distribution

- **Maven Central** for Gradle / KMP consumers — Android AAR, JVM jar,
  multiplatform metadata, and per-target klibs.
- **GitHub Releases** (via KMMBridge) for SPM consumers — a SKIE-enhanced
  `MdnsKit.xcframework`.
