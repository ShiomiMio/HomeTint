// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import moe.shiomi.hometint.format.LibraryInfo
import moe.shiomi.hometint.format.LibraryZip
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Installing a library zip: each picture read and stored once however many aliases name it (a theme's icon read once
 * for its colour icon and the Monet icon generated from it), a byte budget that stops
 * the import instead of leaving icons out (or inflating on), at most as many icons as a library holds, and the copy a
 * preview reads kept while the preview is open.
 */
class LibraryImportTest {
    private val dir: File = Files.createTempDirectory("import").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private class Zip(val files: Map<String, ByteArray>) {
        val opened = ArrayList<String>()
        val stored: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())

        fun pictures(budget: Long, maxEntry: Int = 1 shl 20) = Libraries.ZipPictures(
            budget, maxEntry,
            store = { b, color -> stored += String(b); (if (color) "c" else "i") + String(b) },
            generate = { b -> stored += "gen " + String(b); "g" + String(b) },
            open = { path -> files[path]?.let { opened += path; ByteArrayInputStream(it) } },
        )
    }

    @Test
    fun aPictureNamedAgainIsReadOnce() {
        val zip = Zip(mapOf("com.a/monochrome.png" to "aaaa".toByteArray()))
        val p = zip.pictures(budget = 6)
        // (An alias names the same entry again: 5 000 aliases of one picture are one read, not 5 000.)
        repeat(5000) { assertEquals("iaaaa", p.stored("com.a/monochrome.png", color = false)) }
        assertEquals(listOf("com.a/monochrome.png"), zip.opened)
        assertEquals(listOf("aaaa"), zip.stored)
        assertEquals(4L, p.read)
        assertNull(p.stored("com.x/monochrome.png", color = false))
    }

    /** Prepared on several threads first, every picture is found as if read then: nothing is read twice. */
    @Test
    fun picturesPreparedAreFoundAgain() {
        val names = List(300) { "com.a$it/icon.png" }
        val zip = Zip(names.associateWith { it.toByteArray() })
        val p = zip.pictures(budget = 1 shl 20)
        val wants = names.flatMap { listOf(Libraries.ZipPictures.Want(it, color = true, generated = true), Libraries.ZipPictures.Want(it, color = true)) } +
            Libraries.ZipPictures.Want("missing.png", color = true)
        val progress = ArrayList<Pair<Int, Int>>()
        p.prepare(wants) { n, all -> progress += n to all }
        assertEquals((1..601).map { it to 601 }, progress)
        assertEquals(names, zip.opened)
        for (n in names) {
            assertEquals("c$n", p.stored(n, color = true))
            assertEquals("g$n", p.generated(n))
        }
        assertNull(p.stored("missing.png", color = true))
        assertEquals(300, zip.opened.size)
        assertEquals(600, zip.stored.size)
        // (More than the budget stops it here too.)
        assertThrows(Libraries.TooLargeException::class.java) { Zip(zip.files).pictures(budget = 100).prepare(wants) }
    }

    @Test
    fun theBudgetStopsTheImport() {
        val zip = Zip(mapOf("a.png" to "123456".toByteArray(), "b.png" to "123456".toByteArray()))
        val p = zip.pictures(budget = 10)
        assertEquals("i123456", p.stored("a.png", color = false))
        // (Read no further than what is left of the budget, then stopped: not left out quietly.)
        assertThrows(Libraries.TooLargeException::class.java) { p.stored("b.png", color = false) }
    }

    @Test
    fun aThemesIconIsReadOnceForBothKinds() {
        val zip = Zip(mapOf("com.a/icon.png" to "aaaa".toByteArray(), "com.b/icon.png" to "bb".toByteArray()))
        val p = zip.pictures(budget = 6)
        // (Its Monet icon generated from it, its colour icon stored: one read, counted once against the budget.)
        assertEquals("gaaaa", p.generated("com.a/icon.png"))
        assertEquals("caaaa", p.stored("com.a/icon.png", color = true))
        assertEquals("gaaaa", p.generated("com.a/icon.png"))
        assertEquals("gbb", p.generated("com.b/icon.png"))
        assertEquals(listOf("com.a/icon.png", "com.b/icon.png"), zip.opened)
        assertEquals(listOf("gen aaaa", "aaaa", "gen bb"), zip.stored)
        assertEquals(6L, p.read)
    }

    @Test
    fun anEntryPastItsOwnLimitIsLeftOut() {
        val zip = Zip(mapOf("big.png" to "123456".toByteArray(), "ok.png" to "12".toByteArray()))
        val p = zip.pictures(budget = 100, maxEntry = 5)
        assertNull(p.stored("big.png", color = false))
        assertEquals("c12", p.stored("ok.png", color = true))
    }

    private fun item(path: String) = LibraryZip.Item(path, path, LibraryZip.kind(path, true)!!)

    @Test
    fun aliasesFillUpToTheMostALibraryHolds() {
        val scan = LibraryZip.Scan(
            "", LibraryInfo(2, "L", aliases = linkedMapOf("com.b" to "com.a", "com.c" to "com.a")),
            listOf(item("cover.png"), item("com.a/monochrome.png"), item("com.a/icon.png")),
        )
        val all = Libraries.entries(scan, { null })
        assertEquals("cover.png", all.cover)
        assertEquals(listOf("com.a", "com.b", "com.c"), all.mono.map { it.target })
        assertEquals(listOf("com.a", "com.b", "com.c"), all.color.map { it.target })
        assertEquals(0, all.leftOut)
        // (The zip's own icons first, then aliases in order; what doesn't fit is counted, not dropped unseen.)
        val cut = Libraries.entries(scan, { null }, max = 4)
        assertEquals(listOf("com.a", "com.b"), cut.mono.map { it.target })
        assertEquals(listOf("com.a", "com.b"), cut.color.map { it.target })
        assertEquals(2, cut.leftOut)
        // An alias uses the very entry of its app: read once when installed.
        assertEquals("com.a/monochrome.png", cut.mono[1].path)
    }

    @Test
    fun aCopyStaysWhileItsPreviewIsOpen() {
        val old = System.currentTimeMillis() - 2 * 3_600_000L
        val held = File(dir, "held.zip").apply { writeText("z"); setLastModified(old) }
        val left = File(dir, "left.zip").apply { writeText("z"); setLastModified(old) }
        val young = File(dir, "young.zip").apply { writeText("z") }
        val s = Libraries.track(Libraries.Inspection(held, "x", Libraries.Meta(2, "x", "", "", ""), emptyList(), emptyList(), null, 0))
        Libraries.cleanIncoming(dir)
        assertTrue(held.exists())
        assertFalse(left.exists())
        assertTrue(young.exists())
        // Closed without installing: deleted at once.
        Libraries.discard(s)
        assertFalse(held.exists())
        assertFalse(Libraries.inUse(held))
    }
}
