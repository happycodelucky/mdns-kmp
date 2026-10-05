/*
 * mdns — JVM MdnsBrowser factory: the built-in querier on a java.net socket.
 */
package com.happycodelucky.mdns.browser

import com.happycodelucky.mdns.MdnsError
import com.happycodelucky.mdns.browser.internal.querier.JvmMdnsSocket
import com.happycodelucky.mdns.browser.internal.querier.QuerierMdnsBrowser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.time.TimeSource

@Throws(MdnsError::class)
public actual fun MdnsBrowser(bindInterface: String?, options: MdnsBrowserOptions): MdnsBrowser =
    QuerierMdnsBrowser(
        socketFactory = { JvmMdnsSocket(bindInterface) },
        parentScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        timeSource = TimeSource.Monotonic,
        options = options,
    )
