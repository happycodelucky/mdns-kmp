---
title: Fix clearServices refill, JVM stopBrowse persistence, and backend lifecycle bugs
change: patch
description: Fixes clearServices() refilling on Apple/Android, keeps services frozen past TTL after stopBrowse() on JVM, eliminates browse-timeout and socket-close races, and fixes Apple StableRef/multi-interface and Android NsdManager resolution bugs.
---

- **Cross-platform lifecycle fixes:** `clearServices()` now restarts active browse/discovery operations on Apple (`dns_sd`) and Android (`NsdManager`) so live services refill the registry as documented; JVM's `QuerierMdnsBrowser` now stops reconciling dropped/stopped types after `stopBrowse()` so last-known services remain frozen past TTL and unsolicited announcements aren't admitted.
- **Concurrency & timeout safety:** Eliminated unsynchronized `timeoutJob` races across all three backends (loop-owned `browseDeadline` on JVM; serialized `browseGeneration` on Apple and Android), fixed a `close()` vs `startIfNeeded()` socket/thread leak and `browse(emptySet())` spurious socket open on JVM, and classified host `A`/`AAAA` TTL-0 goodbyes as `Reason.Goodbye`.
- **Apple (`dns_sd`) & Android (`NsdManager`) hardening:** Prevented `StableRef` leaks on failed `DNSServiceBrowse` starts, checked `DNSServiceSetDispatchQueue` error returns, tracked addresses per `(ifIndex, address)` so removing an address on one interface doesn't drop a live service, guarded stale `Discovery.onServiceLost` callbacks on Android, stopped failed resolutions from permanently blacklisting a service, added a timeout to the API 30–33 `legacyQueue` resolver, and lazily allocated a shutdown-safe API 34+ executor.
- **Dependency & test-fake fixes:** Exposed `kotlinx-coroutines-core` and `androidx-startup-runtime` as `api` dependencies where their types appear in the public API, and tightened `FakeMdnsBrowser` (post-close check, `DROP_OLDEST` buffers, synchronized state).
