// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core

import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The colours behind the clear corners of a picture cut to a squarer shape. */
class EdgeFillTest {
    private val n = 96
    private val average = 0xFF336699.toInt()

    /** A disc of [colour] on a clear square. */
    private fun disc(colour: (Int, Int) -> Int) = IntArray(n * n) { i ->
        val x = i % n
        val y = i / n
        if (hypot(x + 0.5 - n / 2, y + 0.5 - n / 2) <= n / 2) colour(x, y) else 0
    }

    private fun grey(v: Int) = 0xFF000000.toInt() or v * 0x010101

    private fun assertNear(expected: Int, was: Int, by: Int) {
        for (s in intArrayOf(0, 8, 16)) assertTrue("${Integer.toHexString(expected)} ${Integer.toHexString(was)}", abs((expected shr s and 0xFF) - (was shr s and 0xFF)) <= by)
        assertEquals(0xFF, was ushr 24)
    }

    @Test
    fun gradientsGoOnIntoTheCorners() {
        for (colour in listOf<(Int, Int) -> Int>({ _, y -> grey(40 + y) }, { x, _ -> grey(40 + x) })) {
            val out = EdgeFill.behind(disc(colour), n, n, average)
            // (A few steps in, where a rounded square ends; the very corner is far from any edge.)
            for ((x, y) in listOf(10 to 10, n - 11 to 10, 10 to n - 11, n - 11 to n - 11)) assertNear(colour(x, y), out[y * n + x], 4)
        }
    }

    @Test
    fun severalColoursGiveOne() {
        val out = EdgeFill.behind(disc { x, _ -> if (x < n / 2) 0xFFFF0000.toInt() else 0xFF00FF00.toInt() }, n, n, average)
        assertTrue(out.all { it == average })
    }

    @Test
    fun nothingPaintedOrNothingClear() {
        assertTrue(EdgeFill.behind(IntArray(n * n), n, n, average).all { it == average })
        assertTrue(EdgeFill.behind(IntArray(n * n) { grey(9) }, n, n, average).all { it == average })
    }

    @Test
    fun aHoleInsideTakesTheAverage() {
        val px = IntArray(n * n) { grey(90) }
        px[n / 2 * n + n / 2] = 0
        assertEquals(average, EdgeFill.behind(px, n, n, average)[n / 2 * n + n / 2])
    }

    @Test
    fun onlyAboveAndBelow() {
        // A wide picture: rows with nothing painted take the colour of the row nearest to them.
        val px = IntArray(n * n) { if (it / n in 20..70) grey(100 + it / n) else 0 }
        val out = EdgeFill.behind(px, n, n, average)
        assertEquals(grey(120), out[5 * n + 40])
        assertEquals(grey(170), out[90 * n + 40])
    }
}
