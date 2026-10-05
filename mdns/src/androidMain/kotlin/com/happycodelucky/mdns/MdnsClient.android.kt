/*
 * mdns — Android MdnsClient factories over NsdManager.
 *
 *   MdnsClient(context)  — explicit Context.
 *   MdnsClient()         — the common expect; uses the application Context that
 *                          MdnsInitializer captured at startup (androidx.startup).
 */
package com.happycodelucky.mdns

import android.content.Context
import com.happycodelucky.mdns.internal.androidApplicationContext
import com.happycodelucky.mdns.internal.nsd.NsdMdnsClient

/**
 * Create an [MdnsClient] backed by the platform NSD service.
 *
 * @param context any Context; its application Context is used.
 */
public fun MdnsClient(context: Context): MdnsClient = NsdMdnsClient(context.applicationContext)

/**
 * The common factory. [bindInterface] is ignored: the system NSD service chooses
 * the network.
 */
@Throws(MdnsError::class)
public actual fun MdnsClient(bindInterface: String?): MdnsClient = NsdMdnsClient(androidApplicationContext)
