// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook

import org.junit.Assert.assertEquals
import org.junit.Test

class ClockMinuteTest {
    @Test
    fun theNextFullMinute() {
        assertEquals(60_000L, ClockMinute.untilNext(120_000L))
        assertEquals(1L, ClockMinute.untilNext(119_999L))
        assertEquals(59_999L, ClockMinute.untilNext(60_001L))
    }
}
