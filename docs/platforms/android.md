---
title: Android
---

# Android

The Android backend is `NsdManager`, the platform mDNS service. The library
manifest contributes the only permission it needs (`INTERNET`, normal
protection — no runtime prompt), and the Context-free `MdnsBrowser()`
factory reads the shared application `Context` from
`com.happycodelucky.appcontext:appcontext` (`AppContext.context`). If your
app disables `androidx.startup`'s `InitializationProvider`, call
`AppContext.install(context)` once in `Application.onCreate()` or use the
explicit `MdnsBrowser(context)` factory.

No `WifiManager.MulticastLock` is needed: the system service owns the socket.

**Android emulators:** Although `NsdManager` runs on the emulator without a
`MulticastLock`, the Android emulator sits behind user-mode NAT and does **not**
receive LAN multicast mDNS traffic from your physical network. An emulator can
only discover services advertised inside the emulator itself — test against a
physical Android device on the same Wi-Fi network to discover real LAN devices.

- **Android 14+ (API 34):** services update live — TXT, port, and address
  changes arrive as `ServiceChange.Updated`.
- **Android 11–13 (API 30–33):** each service is resolved once (resolves run one
  at a time, a platform limit); later TXT changes aren't reported.

`DiscoveredService.hostname` is always `null` on Android: `NsdManager` doesn't
expose the SRV host. Minimum SDK: 30.
