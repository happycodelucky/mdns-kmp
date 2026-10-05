---
title: Overview
---

# mDNS

mDNS is a Kotlin Multiplatform **DNS-SD service browser** for iOS, macOS,
Android, and the JVM. Ask for one or more service types and it keeps a live
registry of resolved services — name, host, port, addresses, and TXT record —
using the most reliable mDNS stack each platform has:

- **iOS / macOS:** `dns_sd`, backed by the system mDNSResponder.
- **Android:** `NsdManager`, the platform mDNS service.
- **JVM:** a built-in RFC 6762 querier.

It only browses; it never advertises services.

## Install

```kotlin
dependencies {
    implementation("com.happycodelucky.mdns:mdns-browser:{{ version }}")
}
```

See [Installation](installation.md) for the full Gradle and Swift Package Manager
instructions, and [Getting started](getting-started.md) for a first browse.
