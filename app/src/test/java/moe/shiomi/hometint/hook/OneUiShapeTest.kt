// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2027 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A Galaxy theme's icon shape: how it is told, and the size a glyph has in it. */
class OneUiShapeTest {
    private val n = 72
    private val c = (n - 1) / 2f

    private fun area(inside: (Float, Float) -> Boolean) = IntArray(n * n) { if (inside(it % n - c, it / n - c)) 255 else 0 }

    private val circle = area { x, y -> hypot(x, y) <= n / 2f }
    private val diamond = area { x, y -> abs(x) + abs(y) <= n / 2f }

    @Test
    fun `a round or square shape has room for the whole glyph`() {
        val round = area { x, y -> max(abs(x), abs(y)) <= n / 2f && (min(abs(x), abs(y)) <= 20 || hypot(abs(x) - 20, abs(y) - 20) <= 16) }
        for (shape in listOf(circle, round, area { _, _ -> true })) assertArrayEquals(floatArrayOf(0.5f, 0.5f, 0.5f), OneUiShape.room(shape, n), 0f)
    }

    @Test
    fun `in another the glyph goes where the most room is`() {
        val (x, y, half) = OneUiShape.room(diamond, n)
        assertEquals(0.5f, x, 0.03f)
        assertEquals(0.5f, y, 0.03f)
        assertEquals(0.354f * 72 / 66, half, 0.03f)
        // A drop, its tip at the bottom: the circle is in its upper part.
        val drop = OneUiShape.room(area { a, b -> hypot(a, b + 12) <= 24 || b > 0 && abs(a) + b <= 30 }, n)
        assertEquals((n / 2f - 12) / n, drop[1], 0.03f)
        assertEquals(24f / n * 72 / 66, drop[2], 0.03f)
    }

    @Test
    fun `a picture cut to a shape is told from one on a tray`() {
        val magenta = 0xFFFF00FF.toInt()
        assertTrue(OneUiShape.cutTo(IntArray(circle.size) { if (circle[it] > 0) magenta else 0 }))
        // A white tray around it, and a picture that fills the whole square: the tray can't be told from either.
        assertFalse(OneUiShape.cutTo(IntArray(circle.size) { if (diamond[it] > 0) magenta else if (circle[it] > 0) -1 else 0 }))
        assertFalse(OneUiShape.cutTo(IntArray(circle.size) { magenta }))
    }

    @Test
    fun `a see-through tray is a whole shape, its shadow none`() {
        assertArrayEquals(intArrayOf(0, 0, 255, 255), OneUiShape.solid(intArrayOf(0, 20, 100, 90)))
        assertNull(OneUiShape.solid(intArrayOf(0, 10, 31)))
    }
}
