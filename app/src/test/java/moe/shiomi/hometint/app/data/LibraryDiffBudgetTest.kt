// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import moe.shiomi.hometint.app.TestContext
import moe.shiomi.hometint.format.bestEffort
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Comparing a zip with an installed library reads no more of it than installing would, on however many threads. */
class LibraryDiffBudgetTest {
    private val ctx = TestContext()

    @After
    fun tearDown() {
        ctx.delete()
    }

    @Test
    fun readsTakeTheirShareAndGiveBackTheRest() {
        val b = LibraryDiff.ByteBudget(10, maxEntry = 100)
        assertEquals("123456", String(b.read(6) { max -> "123456".toByteArray().takeIf { it.size <= max } }!!))
        assertEquals(4L, b.remaining)
        // (Declared larger than what is left: stopped before anything is read.)
        var read = false
        assertThrows(Libraries.TooLargeException::class.java) { b.read(6) { read = true; ByteArray(6) } }
        assertTrue(!read)
        assertEquals(4L, b.remaining)
        // Larger than it said: left out, its share given back.
        assertNull(b.read(2) { max -> ByteArray(6).takeIf { it.size <= max } })
        assertEquals(4L, b.remaining)
    }

    @Test
    fun threadsTogetherNeverReadPastIt() {
        val b = LibraryDiff.ByteBudget(1000, maxEntry = 100)
        val total = AtomicLong()
        val pool = Executors.newFixedThreadPool(16)
        repeat(16) {
            pool.execute {
                bestEffort { while (true) b.read(10) { max -> ByteArray(minOf(10, max)).also { total.addAndGet(it.size.toLong()) } } }
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
        assertEquals(1000L, total.get())
    }

    @Test
    fun aZipPastTheBudgetIsNotComparedInPart() {
        Store.init(ctx)
        val zip = File(ctx.cacheDir, "lib.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            for (p in listOf("com.a/monochrome.png", "com.b/monochrome.png")) {
                z.putNextEntry(ZipEntry(p))
                z.write(ByteArray(100) { 1 })
                z.closeEntry()
            }
        }
        val s = Libraries.Inspection(
            zip, "L", Libraries.Meta(2, "L", "", "", ""),
            listOf(Libraries.Entry("com.a/monochrome.png", "a", "com.a"), Libraries.Entry("com.b/monochrome.png", "b", "com.b")),
            emptyList(), null, 0,
        )
        val lib = LibraryRef("L1", "L", true, 0, 0)
        assertThrows(Libraries.TooLargeException::class.java) { LibraryDiff.ofInspection(s, lib, budgetBytes = 150) }
        // (Within it the comparison goes on: here every picture counts as unreadable, see BackupTest.)
        LibraryDiff.ofInspection(s, lib, budgetBytes = 200)
    }
}
