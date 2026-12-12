/*
 * mdns — Android MdnsBrowser factories over NsdManager.
 *
 *   MdnsBrowser(context)  — explicit Context.
 *   MdnsBrowser()         — the common factory; reads the shared application
 *                           Context from `AppContext.context`
 *                           (`com.happycodelucky.appcontext:appcontext`).
 */
package com.happycodelucky.mdns.browser

import android.content.Context
import com.happycodelucky.appcontext.AppContext
import com.happycodelucky.mdns.MdnsError
import com.happycodelucky.mdns.browser.internal.nsd.NsdMdnsBrowser

/**
 * Create an [MdnsBrowser] backed by the platform NSD service.
 *
 * [MdnsBrowserOptions.bindInterface] is ignored on Android: the system NSD
 * service chooses the network.
 *
 * @param context any Context; its application Context is used.
 * @param options browser configuration.
 */
public fun MdnsBrowser(context: Context, options: MdnsBrowserOptions = MdnsBrowserOptions()): MdnsBrowser =
    NsdMdnsBrowser(context.applicationContext, options)

/**
 * The common factory. Reads the shared application Context from
 * `AppContext.context` (`com.happycodelucky.appcontext:appcontext`).
 * [MdnsBrowserOptions.bindInterface] is ignored: the system NSD service chooses
 * the network.
 */
@Throws(MdnsError::class)
public actual fun MdnsBrowser(options: MdnsBrowserOptions): MdnsBrowser =
    NsdMdnsBrowser(AppContext.context, options)
