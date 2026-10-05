---
title: Getting started
---

# Getting started

Create a client, browse one or more service types, and read the registry:

```kotlin
import com.happycodelucky.mdns.MdnsClient
import com.happycodelucky.mdns.ServiceType
import kotlin.time.Duration.Companion.seconds

suspend fun main() {
    MdnsClient().use { client ->
        client.browse(setOf(ServiceType.parse("_airplay._tcp")), timeout = 10.seconds)
        client.services.collect { services ->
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

On Android, construct the client with `MdnsClient(context)`, or call
`MdnsClient()` and let the bundled `MdnsInitializer` supply the Context.
