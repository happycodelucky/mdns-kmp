/*
 * mdns — androidx.startup Initializer that captures the application Context
 * before Application.onCreate, so `MdnsBrowser()` needs no Context argument.
 * Registered in the library manifest; mirrors ssdp-kmp's SsdpInitializer.
 */
package com.happycodelucky.mdns

import android.content.Context
import androidx.startup.Initializer
import com.happycodelucky.mdns.internal.initAndroidContext

/** Captures the application [Context] for the library at process startup. */
public class MdnsInitializer : Initializer<Context> {
    override fun create(context: Context): Context {
        val app = context.applicationContext
        initAndroidContext(app)
        return app
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()
}
