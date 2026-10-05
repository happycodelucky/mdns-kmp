---
title: macOS
---

# macOS

macOS shares the iOS backend (`dns_sd` over mDNSResponder) and its `Info.plist`
requirements: `NSBonjourServices` and `NSLocalNetworkUsageDescription`. A
sandboxed app also needs `com.apple.security.network.client`. Minimum
deployment target: macOS 15.
