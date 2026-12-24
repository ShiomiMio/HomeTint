// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pictures worked on by several threads: their order kept, and only a few in memory at a time. */
class InOrderTest {
    @Test
    fun resultsComeInTheItemsOrder() {
        val got = ArrayList<Pair<Int, Int>>()
        InOrder.run((0 until 500).asSequence(), work = { n -> Thread.sleep((n % 3).toLong()); n * 2 }) { n, r -> got += n to r }
        assertEquals((0 until 500).map { it to it * 2 }, got)
    }

    @Test
    fun onlyAFewLargeItemsAreHeldAtOnce() {
        val size = 8 shl 20
        val taken = AtomicInteger()
        val done = AtomicInteger()
        var most = 0
        InOrder.run(generateSequence { taken.incrementAndGet() }.take(60), weight = { size }, work = { it }) { _, _ ->
            most = maxOf(most, taken.get() - done.getAndIncrement())
        }
        assertEquals(60, done.get())
        // (24 MB in all, and the one just taken.)
        assertTrue("$most held", most <= 4)
    }

    @Test
    fun aFailureStopsIt() {
        val taken = AtomicInteger()
        assertThrows(IOException::class.java) {
            InOrder.run(generateSequence { taken.incrementAndGet() }.take(10_000), work = { if (it == 5) throw IOException("bad") else it }) { _, _ -> }
        }
        assertTrue("${taken.get()} taken", taken.get() < 200)
    }

    @Test
    fun nothingToDo() {
        InOrder.run(emptySequence<Int>(), work = { it }) { _, _ -> error("nothing was given") }
    }
}
