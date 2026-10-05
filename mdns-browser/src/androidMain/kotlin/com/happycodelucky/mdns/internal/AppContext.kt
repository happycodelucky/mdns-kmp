/*
 * mdns — Android application-Context holder, filled by MdnsInitializer at process
 * startup so the Context-free `MdnsBrowser()` factory can reach NsdManager.
 * Mirrors ssdp-kmp's AppContext.
 */
package com.happycodelucky.mdns.internal

import android.content.Context

private var captured: Context? = null

/**
 * The application Context captured by `MdnsInitializer`.
 *
 * @throws IllegalStateException if the consumer disabled androidx.startup's
 *   `InitializationProvider`; use `MdnsBrowser(context)` instead.
 */
internal val androidApplicationContext: Context
    get() =
        captured
            ?: error(
                "Android Context not initialized. MdnsInitializer (androidx.startup) captures it at startup; " +
                    "if you disabled InitializationProvider, use MdnsBrowser(context) instead.",
            )

/** Capture the application Context. Called by `MdnsInitializer`; idempotent. */
internal fun initAndroidContext(context: Context) {
    captured = context.applicationContext
}
