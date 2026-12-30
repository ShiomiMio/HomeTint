// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one shape and size of all colour icons: when there is one, how the launcher is told, and how far icons can grow. */
class ColorLookTest {
    private val square = "M0,0 L100,0 L100,100 L0,100 Z"

    @Test
    fun nothingSetIsNoLook() {
        assertNull(ColorLook.of(null, 1f, false))
        assertNull(ColorLook.of("", 1f, false))
        assertNotNull(ColorLook.of(null, 0.9f, false))
        assertNotNull(ColorLook.of(square, 1f, false))
        assertNotNull(ColorLook.of(null, 1f, true))
    }

    /** The launcher cuts icons to its own shape itself, as long as they are as large as they come. */
    @Test
    fun fillingTheShapeAloneIsTheLaunchers() {
        assertEquals("", ColorLook.text(ColorLook.of(null, 1f, true)))
        assertEquals("", ColorLook.text(null))
        assertNull(ColorLook.parse("", true))
        assertNull(ColorLook.parse(null, true))
    }

    @Test
    fun theLauncherReadsWhatTheAppWrote() {
        val shaped = ColorLook.parse(ColorLook.text(ColorLook.of(square, 0.9f, false)), true)
        assertEquals(square, shaped?.shape)
        assertEquals(0.9f, shaped?.size)
        // (Its own shape: not the launcher's as well.)
        assertFalse(shaped!!.fill)
        val sized = ColorLook.parse(ColorLook.text(ColorLook.of(null, 1.2f, true)), true)
        assertNull(sized?.shape)
        assertEquals(1.2f, sized?.size)
        assertTrue(sized!!.fill)
        assertFalse(ColorLook.parse("1.2|", false)!!.fill)
    }

    @Test
    fun whatCannotBeReadIsNoLook() {
        assertNull(ColorLook.parse("0.9", false))
        assertNull(ColorLook.parse("x|", false))
        assertNull(ColorLook.parse("NaN|", false))
        assertEquals(Keys.MAX_SCALE, ColorLook.parse("40|", false)?.size)
    }

    @Test
    fun anIconGrowsUntilItReachesTheEdge() {
        assertEquals(2f, ColorLook.room(25, 75, 100), 0.001f)
        assertEquals(1f, ColorLook.room(0, 100, 100), 0.001f)
        // Off the middle: the nearer side counts.
        assertEquals(1.25f, ColorLook.room(10, 60, 100), 0.001f)
        assertEquals(1f, ColorLook.largest(true), 0f)
    }
}
