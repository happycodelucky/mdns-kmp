---
title: Fix a crash on close and accept long service names
change: patch
description: Closing the JVM browser no longer crashes its query loop, and service types longer than RFC 6763's 15 characters (Google TV's _androidtvremote2._tcp) are accepted.
---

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
