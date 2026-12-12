package com.happycodelucky.mdns.browser

import com.happycodelucky.mdns.Availability
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class MdnsBrowserOptionsTest {
    @Test
    fun defaultsLeaveBindInterfaceNull() {
        val options = MdnsBrowserOptions()
        assertEquals(Availability.Available, options.minimumAvailability)
        assertNull(options.bindInterface)
    }

    @Test
    fun withSecondsForwardsBindInterfaceAndValueEquality() {
        val fromPrimary =
            MdnsBrowserOptions(
                minimumAvailability = Availability.Stale,
                grace = 30.seconds,
                retention = 120.seconds,
                excludeThisDevice = true,
                bindInterface = "en0",
            )
        val fromSeconds =
            MdnsBrowserOptions.withSeconds(
                minimumAvailability = Availability.Stale,
                graceSeconds = 30.0,
                retentionSeconds = 120.0,
                excludeThisDevice = true,
                bindInterface = "en0",
            )
        assertEquals(fromPrimary, fromSeconds)
        assertEquals(fromPrimary.hashCode(), fromSeconds.hashCode())
        assertEquals("en0", fromSeconds.bindInterface)
        assertNotEquals(fromPrimary, MdnsBrowserOptions.withSeconds(bindInterface = "en1"))
    }
}
