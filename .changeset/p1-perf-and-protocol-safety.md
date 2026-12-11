---
title: Optimize ServiceRegistry/querier hot path and harden cache and protocol validation
change: patch
description: Cancels superseded ServiceRegistry timers, caches device-address lookups, skips no-op reconciles, bounds RecordCache, fixes JvmMdnsSocket receive busy-spin, and tightens DNS/IPv6/ServiceType validation.
---

- **`ServiceRegistry` & querier performance:** Cancels superseded grace/retention timers per key instead of leaving zombie coroutines running for up to 30 minutes, caches `thisDeviceAddresses()` for 5 seconds, skips `visible()` map rebuilds on no-op sightings, and skips `QuerierMdnsBrowser.reconcile()` on packets that didn't change the cache.
- **JVM socket & `RecordCache` hardening:** Breaks on closed sockets and backs off on persistent receive errors in `JvmMdnsSocket` instead of spinning at 100% CPU; rejects `send()` after `close()`; bounds `RecordCache` size (`MAX_ENTRIES = 4096`) and skips `EDNS0 OPT` pseudo-RRs and non-`CLASS_IN` records.
- **Protocol & model validation:** Ignores mDNS responses with non-zero `OPCODE` or `RCODE` (RFC 6762 §18.3), fixes `DnsCodec` `MAX_NAME_LENGTH` off-by-one, enforces non-empty `DiscoveredService.addresses`, ranks unzoned `fe80::/10` link-local IPv6 addresses behind routable IPv6 in `preferredAddress`, restricts `ServiceType`/`ServiceTransport` labels to ASCII, and implements `equals`/`hashCode` on `MdnsBrowserOptions`.
