---
title: Adopt appcontext for Android application Context capture
change: major
description: Replace MdnsInitializer with com.happycodelucky.appcontext:appcontext while preserving MdnsBrowser(context)
---

`:mdns-browser` now reads the shared Android application `Context` from `com.happycodelucky.appcontext:appcontext` (`AppContext.context`) instead of shipping its own `androidx.startup` `MdnsInitializer`.

- **Removed `MdnsInitializer`:** Consumers that previously initialized or referenced `MdnsInitializer` directly should use `AppContextInitializer` or `AppContext.install(context)` from `com.happycodelucky.appcontext:appcontext` instead.
- **Explicit factory preserved:** `MdnsBrowser(context: Context, options: MdnsBrowserOptions = MdnsBrowserOptions())` remains available unchanged for callers that want to pass a custom `Context`.
- **Context-free factory unchanged:** `MdnsBrowser()` continues to work without a `Context` argument on Android via `AppContext.context`.
