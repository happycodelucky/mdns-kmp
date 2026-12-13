---
title: Fix JVM browsing on dual-stack macOS without -Djava.net.preferIPv4Stack
change: patch
description: The JVM querier's socket is now an explicit IPv4 DatagramChannel, so queries no longer fail with 'No route to host' on macOS unless the JVM ran with -Djava.net.preferIPv4Stack=true.
---

On a dual-stack JDK, `java.net.MulticastSocket` opens an IPv6 (`AF_INET6`) socket. On macOS, sending to the IPv4 mDNS group (`224.0.0.251`) from that socket fails with `NoRouteToHostException`, so every query failed, `errors` reported `MdnsError.TransportFailed`, and no services were ever found. The workaround was to start the whole JVM with `-Djava.net.preferIPv4Stack=true`.

The JVM backend now opens its socket with `DatagramChannel.open(StandardProtocolFamily.INET)`, so it works with the default JVM settings. The flag is no longer needed and is harmless if you keep it. Behavior is otherwise unchanged: it still shares port 5353 with the OS responder, joins the group on every usable IPv4 interface (or only the one passed as `bindInterface`), and sends QM questions only.
