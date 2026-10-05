/*
 * mdns — Android MdnsBrowser factories over NsdManager.
 *
 *   MdnsBrowser(context)  — explicit Context.
 *   MdnsBrowser()         — the common expect; uses the application Context that
 *                          MdnsInitializer captured at startup (androidx.startup).
 */
package com.happycodelucky.mdns.browser

import android.content.Context
import com.happycodelucky.mdns.MdnsError
import com.happycodelucky.mdns.browser.internal.nsd.NsdMdnsBrowser
import com.happycodelucky.mdns.internal.androidApplicationContext

/**
 * Create an [MdnsBrowser] backed by the platform NSD service.
 *
 * @param context any Context; its application Context is used.
 * @param options how services that come and go are reported.
 */
public fun MdnsBrowser(context: Context, options: MdnsBrowserOptions = MdnsBrowserOptions()): MdnsBrowser =
    NsdMdnsBrowser(context.applicationContext, options)

/**
 * The common factory. [bindInterface] is ignored: the system NSD service chooses
 * the network.
 */
@Throws(MdnsError::class)
public actual fun MdnsBrowser(bindInterface: String?, options: MdnsBrowserOptions): MdnsBrowser =
    NsdMdnsBrowser(androidApplicationContext, options)
