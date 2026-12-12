---
title: Adopt appcontext and move bindInterface into MdnsBrowserOptions
change: major
description: Replace MdnsInitializer with appcontext and move bindInterface out of the MdnsBrowser factory into MdnsBrowserOptions
---

Two Android/factory API cleanups for `:mdns-browser`:

- **Shared Android `AppContext`:** `:mdns-browser` now reads `AppContext.context` from `com.happycodelucky.appcontext:appcontext` instead of shipping `MdnsInitializer`. Consumers that previously initialized `MdnsInitializer` directly should use `AppContextInitializer` or `AppContext.install(context)`. The explicit `MdnsBrowser(context: Context, options: MdnsBrowserOptions = MdnsBrowserOptions())` factory is preserved unchanged.
- **`bindInterface` moved to `MdnsBrowserOptions`:** Removed the top-level `bindInterface` parameter from `MdnsBrowser(...)` and `Mdns.createBrowser(...)` and moved it onto `MdnsBrowserOptions.bindInterface` (and `MdnsBrowserOptions.withSeconds(..., bindInterface = ...)`). Callers now use `MdnsBrowser()` / `MdnsBrowser(options)` in Kotlin and `Mdns.shared.createBrowser()` / `Mdns.shared.createBrowser(options:)` in Swift; pass `MdnsBrowserOptions(bindInterface = "en0")` when pinning to a single interface.
