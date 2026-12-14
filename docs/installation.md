---
title: Installation
---

# Installation

mDNS is distributed two ways: through Maven Central for Gradle / KMP
consumers, and through GitHub Releases (as an XCFramework) for pure-Swift Swift
Package Manager consumers.

## Gradle

Add the dependency directly:

```kotlin
dependencies {
    implementation("com.happycodelucky.mdns:mdns-browser:{{ version }}")
}
```

Or, with a version catalog (`gradle/libs.versions.toml`):

```kotlin
[versions]
mdns = "{{ version }}"

[libraries]
mdns-browser = { module = "com.happycodelucky.mdns:mdns-browser", version.ref = "mdns" }
```

```kotlin
dependencies {
    implementation(libs.mdns.browser)
}
```

If your KMP project exports an Apple framework that links `:mdns-browser`, also
`export("com.happycodelucky.kotlinresult:kotlinresult:1.1.1")` and enable SKIE
Swift bundling on that framework so KotlinResult's Swift helpers (`try r.get()`,
`r.result(as:)`) compile in.

## Swift Package Manager

Add this repository as a package dependency, pinned to a release tag:

```swift
dependencies: [
    .package(url: "https://github.com/happycodelucky/mdns-kmp.git", from: "{{ version }}")
]
```

The tagged `Package.swift` references a prebuilt `MdnsKit.xcframework`
release asset by URL + checksum — no Gradle build and no authentication required.

## Platform requirements (entitlements, permissions, & emulators)

Configure these platform prerequisites right after installing so your first browse works on real devices:

- **iOS:**
  - **No multicast entitlement needed** (`dns_sd` goes through the system `mDNSResponder`).
  - **`Info.plist` (required):** Declare `NSBonjourServices` with **every** service type you browse (e.g. `_airplay._tcp` — missing types fail with `MdnsError.PermissionDenied`) and `NSLocalNetworkUsageDescription` for the Local Network prompt.
  - **iOS Simulator:** Shares the host macOS network stack and does not enforce `NSBonjourServices` or the Local Network prompt the same way — always test on a physical iOS device.
  - Full details: [iOS platform guide](platforms/ios.md).
- **macOS:**
  - Same `Info.plist` keys (`NSBonjourServices` + `NSLocalNetworkUsageDescription`), plus `com.apple.security.network.client` for sandboxed apps.
  - Full details: [macOS platform guide](platforms/macos.md).
- **Android:**
  - **Permissions:** The library manifest contributes `INTERNET`; no `WifiManager.MulticastLock` is needed (`NsdManager` owns the socket). `MdnsBrowser()` reads `AppContext` automatically (or pass `MdnsBrowser(context)` if `androidx.startup` is disabled).
  - **Android emulators:** Android emulators sit behind user-mode NAT and do **not** receive LAN multicast mDNS traffic from your physical network — `NsdManager` on an emulator only sees services advertised inside the emulator itself. Use a physical Android device to discover real devices on your LAN.
  - Full details: [Android platform guide](platforms/android.md).

