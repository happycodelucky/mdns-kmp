---
title: Getting started
---

# Getting started

Create a browser, browse one or more service types, and read the registry:

```kotlin
import com.happycodelucky.mdns.browser.MdnsBrowser
import com.happycodelucky.mdns.ServiceTransport
import com.happycodelucky.mdns.ServiceType
import kotlin.time.Duration.Companion.seconds

suspend fun main() {
    MdnsBrowser().use { browser ->
        browser.browse(setOf(ServiceType("_airplay", ServiceTransport.Tcp)), timeout = 10.seconds).getOrThrow()
        browser.services.collect { services ->
            services.values.forEach { println("${it.name} ${it.preferredAddress}:${it.port} ${it.txt}") }
        }
    }
}
```

- `services` is a `StateFlow` of every **resolved** service, keyed by its fully
  qualified instance name. A service appears only once its host, port, TXT
  record, and at least one address are known.
- `changes` streams `Found` / `Updated` / `Removed` deltas.
- `errors` carries failures that happen after `browse` returned — on Apple, a
  denied Local Network permission.
- After the `timeout` (or `stopBrowse()`), the registry keeps its last-known
  services. `clearServices()` empties it.

## Services that come and go

Each `DiscoveredService` carries an `availability` — `Available`, `Stale`
(lost for an ambiguous reason, inside the grace period), or `Unavailable`
(it said goodbye, or grace ran out). Pick what `services` lists with
`MdnsBrowserOptions`:

```kotlin
val browser =
    MdnsBrowser(
        options = MdnsBrowserOptions(
            minimumAvailability = Availability.Stale, // ride out short gaps
            grace = 60.seconds,
            retention = 30.minutes,
        ),
    )
```

`excludeThisDevice = true` leaves out services hosted on this device (matched by
address against its network interfaces), so only other devices are listed.

A service that comes back while it's still remembered arrives as `Updated`
(its availability rising back to `Available`), never as a second `Found`.

On Android, construct the browser with `MdnsBrowser(context)` to supply an
explicit `Context`, or call `MdnsBrowser()` to use the shared application
`Context` from `com.happycodelucky.appcontext:appcontext`.
