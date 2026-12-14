---
title: Find Apple TVs
---

# Find Apple TVs

An Apple TV advertises both `_airplay._tcp` and `_companion-link._tcp` under the
same instance name, and its Companion TXT record carries the model (`rpMd`).
Browse both and join them by name:

```kotlin
val airplay = ServiceType("_airplay", ServiceTransport.Tcp)
val companion = ServiceType("_companion-link", ServiceTransport.Tcp)

browser.browse(setOf(airplay, companion), timeout = 10.seconds).getOrThrow()
browser.services
    .map { services ->
        val byName = services.values.groupBy { it.name }
        byName.values.mapNotNull { records ->
            val c = records.firstOrNull { it.type == companion } ?: return@mapNotNull null
            records.firstOrNull { it.type == airplay } ?: return@mapNotNull null
            c.takeIf { it.txtValue("rpMd")?.startsWith("AppleTV") == true }
        }
    }.collect { appleTvs -> render(appleTvs) }
```

TXT keys are case-insensitive in DNS-SD, so use `txtValue(key)` rather than
indexing `txt` directly.
