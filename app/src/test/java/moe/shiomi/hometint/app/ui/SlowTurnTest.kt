// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlowTurnTest {
    @Test
    fun `turns evenly, slows down and rests`() {
        assertEquals(0f, turned(0f), 0f)
        assertEquals(90f, turned(5_000f), 0.01f)
        assertEquals(1080f, turned(TURNING_MS), 0.01f)
        // (Without a jump where it starts to slow down, never backwards, and at rest from its end on.)
        val step = turned(TURNING_MS) - turned(TURNING_MS - 25f)
        assertEquals(step, turned(TURNING_MS + 25f) - turned(TURNING_MS), 0.01f)
        val end = TURNING_MS + SLOWING_MS
        for (i in 0 until 200) assertTrue(turned(TURNING_MS + i * 25f) <= turned(TURNING_MS + (i + 1) * 25f))
        assertEquals(0f, turned(end) - turned(end - 25f), 0.01f)
        assertEquals(turned(end), turned(end + 10_000f), 0f)
    }
}
