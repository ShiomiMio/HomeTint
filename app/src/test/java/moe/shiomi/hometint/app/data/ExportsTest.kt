// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import moe.shiomi.hometint.app.TestContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What killed work left in the cache goes at the next start, and nothing a page or this run still reads. */
class ExportsTest {
    private val ctx = TestContext()

    @After
    fun tearDown() {
        ctx.delete()
    }

    private fun put(path: String, age: Long = 0) = File(ctx.cacheDir, path).apply {
        parentFile!!.mkdirs()
        writeText(path)
        if (age > 0) setLastModified(System.currentTimeMillis() - age)
    }

    /** Waits for the thread deleting in the background. */
    private fun deleted() {
        val trash = File(ctx.cacheDir, "trash")
        val end = System.nanoTime() + 10_000_000_000L
        while (trash.exists() && System.nanoTime() < end) Thread.sleep(5)
        assertFalse(trash.exists())
    }

    private fun left() = ctx.cacheDir.walkTopDown().filter { it.isFile }.map { it.relativeTo(ctx.cacheDir).invariantSeparatorsPath }.sorted().toList()

    @Test
    fun leftoversOfKilledWorkGo() {
        listOf(
            "exports/export-1", "incoming/a.zip", "convert/out-1.hwt", "iconpack/com.x.pack-3/files", "iconpack/com.x.pack-3/pack.apk",
            "themes/out-1.hwt", "themes/base-1.hwt", "verify/pack.apk", "library12.zip", "project7.tmp", "foreign-9/theme.xml",
            "hwt-icons123.zip", "hwt-library4.zip", "hwt55.part", "trash/1-pack.apk",
        ).forEach { put(it) }
        // (Opened pack files, shared files, pictures being cropped and what is kept to be quick stay.)
        val kept = listOf(
            "packs/pack-1.apk", "shared/library.zip", "shared/packs/pack.apk", "community/files/list.json", "crops/1.png",
            "png-min-2/a.png", "iconpack-template/template.apk", "hwt.txt",
        ).onEach { put(it) }
        Exports.cleanUp(ctx)
        deleted()
        assertEquals(kept.sorted(), left())
    }

    @Test
    fun aThemeCopyStaysForAnHour() {
        put("system-themes/oneui-1.apk", age = 2 * 3_600_000L)
        put("system-themes/oneui-2.apk", age = 600_000L)
        Exports.cleanUp(ctx)
        deleted()
        assertEquals(listOf("system-themes/oneui-2.apk"), left())
    }

    @Test
    fun whatThisRunWritesInTheSamePlaceStays() {
        repeat(200) { put("iconpack/com.x.pack-3/res/$it") }
        Exports.cleanUp(ctx)
        // (The same pack made again at once: its folder is free, and the clean-up still running doesn't touch it.)
        assertFalse(File(ctx.cacheDir, "iconpack/com.x.pack-3").exists())
        put("iconpack/com.x.pack-3/files")
        deleted()
        assertEquals(listOf("iconpack/com.x.pack-3/files"), left())
    }

    @Test
    fun nothingLeftMakesNoFolder() {
        Exports.cleanUp(ctx)
        assertTrue(ctx.cacheDir.list()!!.isEmpty())
    }
}
