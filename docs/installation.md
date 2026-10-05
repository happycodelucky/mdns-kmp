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

## Swift Package Manager

Add this repository as a package dependency, pinned to a release tag:

```swift
dependencies: [
    .package(url: "https://github.com/happycodelucky/mdns-kmp.git", from: "{{ version }}")
]
```

The tagged `Package.swift` references a prebuilt `MdnsKit.xcframework`
release asset by URL + checksum — no Gradle build and no authentication required.
