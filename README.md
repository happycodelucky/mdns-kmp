# mDNS

![iOS 18+](https://img.shields.io/badge/iOS-18%2B-blue.svg?style=for-the-badge&logo=apple)
![macOS 15+](https://img.shields.io/badge/macOS-15%2B-blue.svg?style=for-the-badge&logo=apple)
![Android 11+](https://img.shields.io/badge/Android-11%2B-3DDC84.svg?style=for-the-badge&logo=android&logoColor=white)
![JVM 21+](https://img.shields.io/badge/JVM-21%2B-orange.svg?style=for-the-badge&logo=openjdk&logoColor=white)
![Kotlin 2.4](https://img.shields.io/badge/Kotlin-2.4-7F52FF.svg?style=for-the-badge&logo=kotlin&logoColor=white)
![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg?style=for-the-badge)

A Kotlin Multiplatform **mDNS / DNS-SD service browser** for iOS, macOS,
Android, and the JVM. Browse for `_airplay._tcp`, `_googlecast._tcp`, or any
other DNS-SD type and get a live registry of *resolved* services — name, host,
port, addresses, and TXT record — as a `StateFlow`, with the deltas as a change
stream.

Browse only: mDNS never advertises services.

| Platform | Backend | Why |
|---|---|---|
| iOS, macOS | `dns_sd` → system **mDNSResponder** | The OS's own continuously-querying mDNS stack. No multicast entitlement. |
| Android | **`NsdManager`** (the platform mDNS service) | No multicast lock; live updates on Android 14+. *(Requires a physical device for LAN discovery — see below.)* |
| JVM | Built-in **RFC 6762 querier** | Keeps querying with backoff for as long as the browse runs, so a device that slept through the first queries is still found — unlike jmDNS's single burst. |

UI is out of scope — mDNS is the headless `:mdns-browser` KMP module
(see [`CLAUDE.md`](CLAUDE.md) §1). See [`apps/`](apps/) for samples on every
platform.

## Modules

| Module | Coordinate | What it is |
|--------|-----------|-----------|
| `:mdns-browser` | `com.happycodelucky.mdns:mdns-browser` | The service browser (`MdnsBrowser`). |
| `:mdns-browser-testing` | `com.happycodelucky.mdns:mdns-browser-testing` | `FakeMdnsBrowser` for consumer tests. |

Modules are split by use, so an app depends only on what it does: a responder
(advertising) module may follow. Swift consumers always import one `MdnsKit`
framework, whichever modules it carries.

## Install

### Gradle (KMP / Android / JVM)

<!-- x-release-version-start -->
```kotlin
// gradle/libs.versions.toml
[libraries]
mdns-browser = { module = "com.happycodelucky.mdns:mdns-browser", version = "0.2.0" }

// build.gradle.kts (commonMain)
implementation(libs.mdns.browser)
```
<!-- x-release-version-end -->

If your KMP project exports an Apple framework that links `:mdns-browser`, also
`export("com.happycodelucky.kotlinresult:kotlinresult:1.1.1")` and enable SKIE
Swift bundling on that framework so KotlinResult's Swift helpers (`try r.get()`,
`r.result(as:)`) compile in.

### Swift (SPM)

Add this repository as a package dependency, pinned to a release tag. The
XCFramework ships as a GitHub Release asset (see
[`.github/PUBLISHING.md`](.github/PUBLISHING.md)).

<!-- x-release-version-start -->
```swift
.package(url: "https://github.com/happycodelucky/mdns-kmp.git", from: "0.2.0")
```
<!-- x-release-version-end -->

### Platform requirements (before your first browse)

- **iOS (`Info.plist` & Simulator):** No multicast entitlement is needed (`dns_sd` uses the system `mDNSResponder`), **but** your app's `Info.plist` must declare:
  - `NSBonjourServices` listing **every** service type you browse (e.g. `_airplay._tcp`) — any unlisted type fails with `MdnsError.PermissionDenied`.
  - `NSLocalNetworkUsageDescription` for the Local Network prompt (a denial arrives on `browser.errors` as `MdnsError.PermissionDenied`).
  - *(The iOS Simulator shares the macOS network stack and does not enforce `NSBonjourServices` or the Local Network prompt the same way — always verify on a physical device.)*
- **macOS (App Sandbox):** Same `Info.plist` keys (`NSBonjourServices` + `NSLocalNetworkUsageDescription`), plus `com.apple.security.network.client` for sandboxed apps.
- **Android (permissions & emulators):** The library manifest contributes `INTERNET`, no `WifiManager.MulticastLock` is needed (`NsdManager` owns the socket), and `MdnsBrowser()` reads the shared application `Context` from `appcontext` (or pass `MdnsBrowser(context)`). **Android emulators sit behind user-mode NAT and do not receive LAN multicast mDNS traffic from your physical network** — `NsdManager` on an emulator only sees services local to the emulator itself, so use a physical Android device to discover real devices on your LAN.

## Quick example

Browse, then render the live list — `services` always holds the current set of
resolved services, so a UI just collects it:

```kotlin
import com.happycodelucky.mdns.Availability
import com.happycodelucky.mdns.ServiceTransport
import com.happycodelucky.mdns.ServiceType
import com.happycodelucky.mdns.browser.MdnsBrowser
import com.happycodelucky.mdns.browser.MdnsBrowserOptions

val browser =
    MdnsBrowser(   // Android: MdnsBrowser(context), or rely on AppContext
        options = MdnsBrowserOptions(minimumAvailability = Availability.Stale),
    )

browser.browse(
    setOf(
        ServiceType("_airplay", ServiceTransport.Tcp),
        ServiceType("_googlecast", ServiceTransport.Tcp),
    ),
).getOrThrow()

browser.services.collect { services ->
    services.values
        .sortedBy { it.name }
        .forEach { service ->
            val badge = if (service.availability == Availability.Stale) " (may be offline)" else ""
            println("${service.name}$badge — ${service.type} at ${service.preferredAddress}:${service.port}")
        }
}
```

```text
Game Room — _airplay._tcp at 192.168.0.234:7000
Living Room TV (may be offline) — _googlecast._tcp at 192.168.0.40:8009
```

Prefer deltas? `changes` streams the same list as events:

```kotlin
browser.changes.collect { change ->
    when (change) {
        is ServiceChange.Found -> println("+ ${change.service.name}")
        is ServiceChange.Updated -> println("~ ${change.service.name} (${change.service.availability})")
        is ServiceChange.Removed -> println("- ${change.service.name} (${change.reason})")
    }
}
```

Call `browser.close()` when done; `stopBrowse()` stops querying but keeps the list.

Swift (via SKIE):

```swift
let browser = try Mdns.shared.createBrowser()
defer { browser.close() }
try await browser.browse(types: [ServiceType(name: "_airplay", transport: ServiceTransport.Tcp.shared)], timeout: nil).get()
for await services in browser.services {
    for service in services.values.sorted(by: { $0.name < $1.name }) {
        print("\(service.name) \(service.preferredAddress):\(service.port) \(service.availability)")
    }
}
```

### Services that come and go

mDNS services flap: a device dozing in Wi-Fi power save misses a refresh, a TTL
lapses between announcements, a platform reports "lost" and then "found" again.
The browser tracks each service's `availability` so you don't have to debounce:

| Availability | Meaning |
|---|---|
| `Available` | Resolved and recently confirmed. |
| `Stale` | Lost for an ambiguous reason (records expired, platform reported it lost) and within the `grace` period — it may come back, and if it does that's an `Updated`, not a new `Found`. |
| `Unavailable` | Known gone: it sent an mDNS goodbye, or stayed stale for the whole grace period. Remembered for `retention`, then `Removed(Retired)`. |

`services` and `changes` list only services at or above the browser's
`minimumAvailability`:

```kotlin
// A stable device list: keep services through short gaps, badge them while stale.
val browser = MdnsBrowser(options = MdnsBrowserOptions(minimumAvailability = Availability.Stale))
```

Defaults: minimum `Available`, grace 60 s, retention 30 min (`null` = until
cleared).

### Only other devices

A Mac advertises its own AirPlay receiver, and an app may advertise itself; set
`excludeThisDevice = true` to leave out every service hosted on this device. A
service counts as this device's when any of its addresses belongs to one of this
device's network interfaces.

```kotlin
val browser = MdnsBrowser(options = MdnsBrowserOptions(excludeThisDevice = true))
```
 Only the JVM can tell a goodbye from an expiry; dns_sd and NsdManager
report one "removed", so on Apple and Android every loss starts the grace period.
From Swift, build options with `MdnsBrowserOptions.companion.withSeconds(…)`.

### Platform setup

- **iOS / macOS:** `NSBonjourServices` + `NSLocalNetworkUsageDescription` in
  `Info.plist` (plus `com.apple.security.network.client` for sandboxed macOS
  apps); see [Platform requirements](#platform-requirements-before-your-first-browse).
- **Android:** `INTERNET` is merged by the library manifest; `MdnsBrowser()`
  reads `AppContext` (or pass `MdnsBrowser(context)`). Use a physical device for
  LAN discovery — the Android emulator's user-mode NAT blocks inbound LAN mDNS.
- **JVM:** the process binds UDP 5353 shared with the OS responder; a
  multi-homed host browses on every up IPv4 interface (or pass
  `MdnsBrowserOptions(bindInterface = "en0")`).

Try it on your LAN: `./gradlew :jvm-cli:run --args="_airplay._tcp --timeout 10"`.

## Development

Everything runs through [mise](https://mise.jdx.dev):

```bash
brew install mise
mise trust && mise install

mise run check         # ktlint + detekt + every test target — the done gate
mise run test:jvm      # fast inner loop
mise run open:macos    # build XCFramework + xcodegen + open Xcode (or open:ios / open:android)
mise tasks             # full task list
```

See [`CLAUDE.md`](CLAUDE.md) for conventions and [`CONTRIBUTING.md`](CONTRIBUTING.md)
to get started.

### One-time CI setup

- **GitHub Pages (docs site):** the Docs workflow deploys `docs/` to Pages
  after each successful release (pushes to `main` only build it). It
  auto-enables Pages on first run (`configure-pages` with `enablement: true`),
  which needs **Settings → Actions → General → Workflow permissions → Read and
  write**. If your org blocks auto-enablement, enable it manually:
  **Settings → Pages → Source: GitHub Actions**.
- **Releases:** set the four Maven Central credentials on the
  `continuous-deployment` environment, and let the release PR be opened:
  **Settings → Actions → General → Allow GitHub Actions to create and approve
  pull requests** (or configure a GitHub App) — see
  [`.github/PUBLISHING.md`](.github/PUBLISHING.md). Every PR then carries a
  changeset (`mise run changeset`; [`.changeset/README.md`](.changeset/README.md)).

## License

[Apache 2.0](LICENSE)
