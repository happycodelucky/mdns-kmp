---
title: Return KotlinResult Result<Unit> from MdnsBrowser.browse
change: major
description: MdnsBrowser.browse() now returns com.happycodelucky.kotlinresult.Result<Unit> instead of throwing MdnsError, matching wake-kmp and ssdp-kmp.
---

`MdnsBrowser.browse(types, timeout)` now returns `com.happycodelucky.kotlinresult.Result<Unit>` (from `com.happycodelucky.kotlinresult:kotlinresult:1.1.1`) instead of throwing `MdnsError`:

- **Kotlin:** handle startup failures with `.onFailure { ... }` / `.getOrThrow()` instead of `try`/`catch (e: MdnsError)`. Cancellation still propagates (never wrapped in `Result.failure`).
- **Swift:** call `try await browser.browse(types: ..., timeout: nil).get()`, catching `MdnsError` with an exhaustive `switch onEnum(of: error)` (eliminating `@Throws(MdnsError::class)` from `browse`).
- **KMP Apple frameworks:** `MdnsKit` exports `kotlinresult` with SKIE Swift bundling enabled. Downstream KMP Apple frameworks that link `:mdns-browser` must also `export("com.happycodelucky.kotlinresult:kotlinresult:1.1.1")` and enable SKIE Swift bundling.
- **Factories unchanged:** `MdnsBrowser()`, `MdnsBrowser(options)`, `MdnsBrowser(context, options)`, and `Mdns.createBrowser(...)` keep returning `MdnsBrowser` (`@Throws(MdnsError::class)`).
