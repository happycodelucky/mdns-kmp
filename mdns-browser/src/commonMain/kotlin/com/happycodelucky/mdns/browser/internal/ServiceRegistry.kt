/*
 * mdns — the registry every backend feeds.
 *
 * The Apple, Android, and JVM backends discover services in very different ways,
 * but all of them end up saying "this instance now resolves to X" or "this
 * instance is gone". This class turns those statements into the public
 * StateFlow + change stream, so diffing and change semantics are identical on
 * every platform.
 */
package com.happycodelucky.mdns.browser.internal

import com.happycodelucky.mdns.DiscoveredService
import com.happycodelucky.mdns.ServiceChange
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Thread-safe registry of resolved services.
 *
 * Callers may be on any thread (a dispatch queue on Apple, an executor on
 * Android, the querier's coroutine on the JVM). Mutations are short, non-suspending
 * critical sections, so they run under an atomicfu lock rather than a `Mutex`.
 * Changes are emitted with `tryEmit` into a buffered flow while the lock is held,
 * which keeps the change order identical to the state order.
 */
internal class ServiceRegistry {
    private val lock = SynchronizedObject()

    val services: StateFlow<Map<String, DiscoveredService>>
        field = MutableStateFlow<Map<String, DiscoveredService>>(emptyMap())

    val changes: SharedFlow<ServiceChange>
        field =
        MutableSharedFlow<ServiceChange>(
            extraBufferCapacity = CHANGE_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    /** Add [service] or replace the tracked record under its key, emitting Found / Updated. */
    fun upsert(service: DiscoveredService) {
        synchronized(lock) {
            val current = services.value
            val previous = current[service.key]
            if (previous == service) return
            services.value = current + (service.key to service)
            changes.tryEmit(if (previous == null) ServiceChange.Found(service) else ServiceChange.Updated(service, previous))
        }
    }

    /** Remove the service under [key], if tracked, emitting Removed with [reason]. */
    fun remove(key: String, reason: ServiceChange.Removed.Reason) {
        synchronized(lock) {
            val current = services.value
            val previous = current[key] ?: return
            services.value = current - key
            changes.tryEmit(ServiceChange.Removed(previous, reason))
        }
    }

    /** Remove every service, emitting Removed with [reason] for each. */
    fun clear(reason: ServiceChange.Removed.Reason) {
        synchronized(lock) {
            val current = services.value
            if (current.isEmpty()) return
            services.value = emptyMap()
            current.values.forEach { changes.tryEmit(ServiceChange.Removed(it, reason)) }
        }
    }

    private companion object {
        // Generous: a busy LAN resolves a few dozen services in a burst, and a
        // slow collector should lose the oldest deltas, never block a backend.
        const val CHANGE_BUFFER = 256
    }
}
