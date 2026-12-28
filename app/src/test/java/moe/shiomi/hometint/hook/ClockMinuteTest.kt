// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class ClockMinuteTest {
    @Test
    fun theNextFullMinute() {
        assertEquals(60_000L, ClockMinute.untilNext(120_000L))
        assertEquals(1L, ClockMinute.untilNext(119_999L))
        assertEquals(59_999L, ClockMinute.untilNext(60_001L))
    }

    @Test
    fun aClockGoesOnInTheTimeZoneSetNow() {
        // (As the launcher's clock: one calendar, set to the time at each turn.)
        val clock = Calendar.getInstance(TimeZone.getTimeZone("Europe/Berlin"))
        val tokyo = TimeZone.getTimeZone("Asia/Tokyo")
        clock.timeInMillis = 0
        assertEquals(1, clock.get(Calendar.HOUR_OF_DAY))
        ClockMinute.setZone(clock, tokyo)
        assertEquals(tokyo, clock.timeZone)
        clock.timeInMillis = 0
        assertEquals(9, clock.get(Calendar.HOUR_OF_DAY))
        ClockMinute.setZone(clock, tokyo)
        assertEquals(0L, clock.timeInMillis)
    }
}
