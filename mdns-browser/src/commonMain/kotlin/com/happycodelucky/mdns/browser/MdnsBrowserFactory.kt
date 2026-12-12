/*
 * mdns — the public platform factory for MdnsBrowser.
 *
 * The expect/actual seam is this one function (CLAUDE.md §4). Each actual picks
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
 * Create an [MdnsBrowser] for the current platform. Nothing is sent until
 * [MdnsBrowser.browse] is called.
 *
 * @param bindInterface optional network interface name (e.g. `en0`) to browse
 *   on; `null` browses on every suitable interface. Honored on Apple and the JVM;
 *   ignored on Android, where the system service picks the network.
 * @param options how services that come and go are reported — the minimum
 *   availability to list, and the grace and retention periods.
 * @throws MdnsError if the platform backend can't be set up.
 */
@Throws(MdnsError::class)
public expect fun MdnsBrowser(bindInterface: String? = null, options: MdnsBrowserOptions = MdnsBrowserOptions()): MdnsBrowser

/**
 * Named factory for Swift and Java callers, who can't call a top-level function as
 * tidily. Overloads instead of default arguments: SKIE doesn't bridge Kotlin
 * defaults, so Swift sees `createBrowser(bindInterface:)` and
 * `createBrowser(bindInterface:options:)`.
 */
public object Mdns {
    /** Create an [MdnsBrowser] with the default [MdnsBrowserOptions]. */
    @Throws(MdnsError::class)
    public fun createBrowser(bindInterface: String? = null): MdnsBrowser = MdnsBrowser(bindInterface)

    /** Create an [MdnsBrowser] with explicit availability [options]. */
    @Throws(MdnsError::class)
    public fun createBrowser(bindInterface: String?, options: MdnsBrowserOptions): MdnsBrowser = MdnsBrowser(bindInterface, options)
}
