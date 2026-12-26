// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

/** What import previews hold: read once for a page, let go when it closes, without the main thread ever waiting for a file. */
class HeldByPageTest {
    private val discarded = java.util.Collections.synchronizedList(ArrayList<String>())
    private val held = HeldByPage<String>(discarded::add)
    private val pool = Executors.newCachedThreadPool()

    @After
    fun tearDown() {
        pool.shutdownNow()
    }

    @Test
    fun aRotationReadsNothingAgain() {
        val first = held.get("a") { "zip" }
        assertSame(first, held.get("a") { error("read twice") })
        held.drop("a")
        assertEquals(listOf("zip"), discarded)
        held.drop("a")
        assertEquals(1, discarded.size)
    }

    @Test
    fun aFailureIsTriedAgain() {
        assertThrows(IllegalStateException::class.java) { held.get("a") { error("unreadable") } }
        assertEquals("zip", held.get("a") { "zip" })
    }

    @Test
    fun whatIsInstalledIsNotDiscarded() {
        held.get("a") { "zip" }
        held.take("a")
        held.drop("a")
        assertEquals(emptyList<String>(), discarded)
    }

    @Test
    fun closingAPageWhoseFileIsBeingReadDoesNotWait() {
        val reading = CountDownLatch(1)
        val go = CountDownLatch(1)
        val a = pool.submit<String> {
            held.get("a") {
                reading.countDown()
                go.await()
                "large"
            }
        }
        reading.await()
        // The page closes, and another one opens a file of its own: neither waits for the first file.
        pool.submit { held.drop("a") }.get(10, TimeUnit.SECONDS)
        assertEquals("small", pool.submit<String> { held.get("b") { "small" } }.get(10, TimeUnit.SECONDS))
        assertEquals(emptyList<String>(), discarded)
        go.countDown()
        a.get(10, TimeUnit.SECONDS)
        assertEquals(listOf("large"), discarded)
    }
}
