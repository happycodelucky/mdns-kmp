/*
 * mdns — JVM MdnsClient factory: the built-in querier on a java.net socket.
 */
package com.happycodelucky.mdns

import com.happycodelucky.mdns.internal.querier.JvmMdnsSocket
import com.happycodelucky.mdns.internal.querier.QuerierMdnsClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.time.TimeSource

@Throws(MdnsError::class)
public actual fun MdnsClient(bindInterface: String?): MdnsClient =
    QuerierMdnsClient(
        socketFactory = { JvmMdnsSocket(bindInterface) },
        parentScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        timeSource = TimeSource.Monotonic,
    )
