/*
 * mdns — the public platform factory for MdnsBrowser.
 *
 * The expect/actual seam is one function (CLAUDE.md §4). Each actual picks
 * its platform's backend:
 *   Apple:   dns_sd over the system mDNSResponder.
 *   Android: NsdManager. Needs a Context — read from `AppContext.context`
 *            (`com.happycodelucky.appcontext:appcontext`), or passed explicitly
 *            to the androidMain `MdnsBrowser(context)`.
 *   JVM:     the built-in querier on a java.net multicast socket.
 */
package com.happycodelucky.mdns.browser

import com.happycodelucky.mdns.MdnsError

/**
 * Create an [MdnsBrowser] for the current platform with default [MdnsBrowserOptions].
 * Nothing is sent until [MdnsBrowser.browse] is called.
 *
 * @throws MdnsError if the platform backend can't be set up.
 */
@Throws(MdnsError::class)
public fun MdnsBrowser(): MdnsBrowser = MdnsBrowser(MdnsBrowserOptions())

/**
 * Create an [MdnsBrowser] for the current platform. Nothing is sent until
 * [MdnsBrowser.browse] is called.
 *
 * @param options browser configuration — availability policy, local-device
 *   filtering, and optional [MdnsBrowserOptions.bindInterface].
 * @throws MdnsError if the platform backend can't be set up.
 */
@Throws(MdnsError::class)
public expect fun MdnsBrowser(options: MdnsBrowserOptions): MdnsBrowser

/**
 * Named factory for Swift and Java callers, who can't call a top-level function as
 * tidily. Overloads instead of default arguments: SKIE doesn't bridge Kotlin
 * defaults, so Swift sees `createBrowser()` and `createBrowser(options:)`.
 */
public object Mdns {
    /** Create an [MdnsBrowser] with the default [MdnsBrowserOptions]. */
    @Throws(MdnsError::class)
    public fun createBrowser(): MdnsBrowser = MdnsBrowser()

    /** Create an [MdnsBrowser] with explicit [options]. */
    @Throws(MdnsError::class)
    public fun createBrowser(options: MdnsBrowserOptions): MdnsBrowser = MdnsBrowser(options)
}
