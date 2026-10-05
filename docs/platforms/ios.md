---
title: iOS
---

# iOS

The iOS backend is `dns_sd` over the system mDNSResponder: no multicast
entitlement is needed. The host app must declare, in `Info.plist`:

- `NSBonjourServices` — every type you browse, e.g. `_airplay._tcp`. A type
  missing from the list fails with `MdnsError.PermissionDenied`.
- `NSLocalNetworkUsageDescription` — the text of the Local Network prompt shown
  on the first browse.

If the user denies the prompt, the denial arrives on `browser.errors` as
`MdnsError.PermissionDenied`. Minimum deployment target: iOS 18.
