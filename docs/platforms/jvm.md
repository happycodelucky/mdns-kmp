---
title: JVM
---

# JVM

The JVM has no mDNS daemon API, so mDNS runs its own RFC 6762 querier on a
IPv4 `java.nio` `DatagramChannel` (no `-Djava.net.preferIPv4Stack` needed). It binds UDP 5353 *shared* with any OS
responder (mDNSResponder on macOS, avahi on Linux) and joins `224.0.0.251` on
every up, multicast-capable, non-loopback IPv4 interface; pass
`MdnsBrowser(MdnsBrowserOptions(bindInterface = "en0"))` to use just one.

The socket opens on the first `browse` and listens until `close()`, so the
registry also picks up unsolicited announcements and goodbyes. IPv6 multicast
(`ff02::fb`) isn't joined yet, though AAAA records are resolved.
