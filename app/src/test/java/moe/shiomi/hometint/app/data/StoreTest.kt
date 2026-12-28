// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import java.util.zip.CRC32
import moe.shiomi.hometint.app.TestContext
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.format.PngCompress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The store's files: a configuration torn by a crash or a damaged disk never turns into an empty one that is then saved,
 * published and cleaned up after (which once took every icon with it), and the clean-up never takes a file something
 * still needs.
 */
class StoreTest {
    private val ctx = TestContext()
    private val configFile get() = File(ctx.filesDir, "config.json")
    private val hour = 3_600_000L

    private val c1 = Config(rules = linkedMapOf("com.a" to AppRule(Rules.Kind.GENERATED, mode = GenMode.LUMA)))
    private val c2 = Config(rules = linkedMapOf("com.b" to AppRule(Rules.Kind.GENERATED, mode = GenMode.SILHOUETTE)))

    @Before
    fun setUp() {
        Store.init(ctx)
    }

    @After
    fun tearDown() {
        ctx.delete()
    }

    /** Waits for the store thread's saves. */
    private fun flush() = Store.io.submit {}.get()

    /** A file in [dir] named for id [id], last changed an hour ago (old enough to be cleaned up). */
    private fun old(dir: File, id: String, ext: String = ".png") = File(dir, id + ext).apply {
        writeBytes(byteArrayOf(1, 2, 3))
        setLastModified(System.currentTimeMillis() - hour)
    }

    @Test
    fun tornConfigurationFallsBackToItsPreviousCopy() {
        Store.replaceAll(c1)
        Store.replaceAll(c2)
        configFile.writeText(configFile.readText().take(20))
        Store.init(ctx)
        assertEquals(c1, Store.config)
        assertEquals(Store.Problem.FROM_PREVIOUS, Store.problem)
        assertFalse(Store.configUnreadable)
        // (The damaged file is kept aside; saving goes on, the good previous copy stays the previous one.)
        assertTrue(ctx.filesDir.list()!!.any { Durable.isSetAside(it) })
        Store.update { it.copy(scale = 0.9f) }
        flush()
        assertEquals(0.9f, Config.fromJson(org.json.JSONObject(configFile.readText())).scale)
        assertEquals(c1, Config.fromJson(org.json.JSONObject(Durable.previous(configFile).readText())))
        Store.dismissProblem()
        assertNull(Store.problem)
    }

    @Test
    fun unreadableConfigurationIsNeitherSavedOverNorCleanedUpAfter() {
        configFile.writeText("{\"rules\": {\"com.a\": ")
        val icon = old(Store.iconsDir, "i" + "a".repeat(40))
        Store.init(ctx)
        assertEquals(Store.Problem.UNREADABLE, Store.problem)
        assertTrue(Store.damaged)
        assertEquals(Config(), Store.config)

        // Edits stay in memory: the damaged file stays as it is.
        Store.update { it.copy(scale = 0.8f) }
        flush()
        assertEquals("{\"rules\": {\"com.a\": ", configFile.readText())
        // Nothing is cleaned up: what the configuration referred to is unknown.
        Store.collectGarbage(Store.config)
        assertTrue(icon.exists())

        // Restoring a backup (or a reset) replaces it: the damaged file is copied aside first, never deleted.
        Store.replaceAll(c1)
        assertNull(Store.problem)
        assertEquals(c1, Config.fromJson(org.json.JSONObject(configFile.readText())))
        assertEquals("{\"rules\": {\"com.a\": ", ctx.filesDir.listFiles()!!.single { Durable.isSetAside(it.name) }.readText())
    }

    @Test
    fun restoreOverAnUnreadableConfigurationLeavesAGoodPreviousCopy() {
        configFile.writeText("{\"rules\": ")
        Durable.previous(configFile).writeText("{\"scale\": ")
        Store.init(ctx)
        assertEquals(Store.Problem.UNREADABLE, Store.problem)
        Store.replaceAll(c1)
        // Both damaged copies are kept aside; damage before the next save falls back to the restored configuration.
        assertEquals(2, ctx.filesDir.list()!!.count { Durable.isSetAside(it) })
        configFile.writeText("{")
        Store.init(ctx)
        assertEquals(Store.Problem.FROM_PREVIOUS, Store.problem)
        assertEquals(c1, Store.config)
    }

    @Test
    fun unreadableLibraryHoldsTheCleanUpAndIsKeptAside() {
        Store.replaceAll(Config(libraries = listOf(LibraryRef("L1", "One", true, 1, 0))))
        val lib = File(Store.librariesDir, "L1.json").apply { writeText("{\"icons\": [") }
        val icon = old(Store.iconsDir, "i" + "b".repeat(40))
        assertTrue(Store.libraryIcons("L1").isEmpty())
        assertEquals(setOf("L1"), Store.unreadableLibraries)
        assertTrue(Store.damaged)
        Store.collectGarbage(Store.config)
        assertTrue(icon.exists())

        // Written anew (an update, a restore): the unreadable file goes aside first.
        Store.writeLibrary("L1", listOf(LibIcon("x", "i" + "b".repeat(40), "com.x")))
        assertTrue(Store.unreadableLibraries.isEmpty())
        assertEquals(1, Store.libraryIcons("L1").size)
        assertEquals("{\"icons\": [", Store.librariesDir.listFiles()!!.single { Durable.isSetAside(it.name) }.readText())
        assertTrue(lib.isFile)
    }

    /** What a library keeps beside its icons is guarded like its icon list: its pictures stay, and so does its file. */
    @Test
    fun unreadablePackExtrasHoldTheCleanUpAndAreKeptAside() {
        val dark = "c" + "d".repeat(40)
        Store.replaceAll(Config(libraries = listOf(LibraryRef("L1", "One", true, 1, 0))))
        Store.writeLibrary("L1", listOf(LibIcon("x", "c" + "e".repeat(40), "com.x", color = true)))
        val file = File(Store.librariesDir, "L1.pack").apply { writeText("{\"darks\": {") }
        val picture = old(Store.colorsDir, dark)
        assertNull(Store.packExtras("L1"))
        assertEquals(setOf("L1"), Store.unreadableLibraries)
        assertTrue(Store.damaged)
        Store.collectGarbage(Store.config)
        assertTrue(picture.exists())

        // An Undo leaves the file as it is, and the library still counts as unreadable.
        Store.restore(Store.reset())
        assertEquals("{\"darks\": {", file.readText())
        assertNull(Store.packExtras("L1"))
        assertTrue(Store.damaged)

        // Written anew: the damaged one goes aside.
        val extras = PackExtras(darks = mapOf("c" + "e".repeat(40) to dark))
        Store.writePackExtras("L1", extras)
        assertFalse(Store.damaged)
        assertEquals(extras, Store.packExtras("L1"))
        assertEquals("{\"darks\": {", Store.librariesDir.listFiles()!!.single { Durable.isSetAside(it.name) }.readText())
    }

    @Test
    fun undoLeavesALibraryThatCannotBeReadAsItIs() {
        Store.replaceAll(Config(libraries = listOf(LibraryRef("L1", "One", true, 1, 0), LibraryRef("L2", "Two", true, 1, 0))))
        val good = listOf(LibIcon("x", "i" + "b".repeat(40), "com.x"))
        Store.writeLibrary("L2", good)
        val lib = File(Store.librariesDir, "L1.json").apply { writeText("{\"icons\": [") }
        val before = Store.config
        val undo = Store.reset()
        assertEquals(Config(), Store.config)
        Store.restore(undo)
        assertEquals(before, Store.config)
        assertEquals("{\"icons\": [", lib.readText())
        assertTrue(Store.libraryIcons("L1").isEmpty())
        assertEquals(setOf("L1"), Store.unreadableLibraries)
        assertEquals(good, Store.libraryIcons("L2"))
    }

    @Test
    fun whatCannotBeReadIsNotMadeAgain() {
        Store.replaceAll(Config(libraries = listOf(LibraryRef("L1", "One", true, 1, 0), LibraryRef("L2", "Two", false, 1, 0))))
        assertFalse(Store.cannotRead())
        // (One that isn't applied gives no icons: only what is made of it alone waits.)
        File(Store.librariesDir, "L2.pack").writeText("{")
        Store.init(ctx)
        assertFalse(Store.cannotRead())
        assertTrue(Store.cannotRead("L2"))
        assertFalse(Store.cannotRead("L1"))
        File(Store.librariesDir, "L1.json").writeText("{")
        Store.init(ctx)
        assertTrue(Store.cannotRead())
        configFile.writeText("{")
        Durable.previous(configFile).delete()
        Store.init(ctx)
        assertTrue(Store.cannotRead())
    }

    @Test
    fun onlyWhatTheLauncherHasntGotIsSent() {
        val values = mapOf<String, Any>("rules" to "a", "library" to "b", "scale" to 1f, "debug" to false, "rebuild" to 0L)
        assertEquals(values, Store.unsent(values, emptyMap<String, Any>()))
        assertEquals(emptyMap<String, Any>(), Store.unsent(values, values + ("stamp" to 5L)))
        assertEquals(mapOf<String, Any>("scale" to 1f), Store.unsent(values, values + ("scale" to 0.9f)))
    }

    @Test
    fun filesCutShortAreSentAgain() {
        val asked = ArrayList<String>()
        val sent = Store.toSend(setOf("new", "cut", "short", "whole"), remote = setOf("cut", "short", "whole", "other"), cut = setOf("cut", "other")) {
            asked += it
            it != "short"
        }
        assertEquals(setOf("new", "cut", "short"), sent)
        // (Opening a file that isn't there would make it: only files there are looked at.)
        assertEquals(listOf("short", "whole"), asked)
    }

    @Test
    fun cleanUpTakesOnlyOldFilesNothingNeeds() {
        val kept = "i" + "1".repeat(40)
        Store.replaceAll(Config(rules = linkedMapOf("com.a" to AppRule(Rules.Kind.FILE, arg = kept))))
        val used = old(Store.iconsDir, kept)
        val unused = old(Store.iconsDir, "i" + "2".repeat(40))
        val young = File(Store.iconsDir, "i" + "3".repeat(40) + ".png").apply { writeBytes(byteArrayOf(1)) }
        val aside = old(Store.librariesDir, "L9", ".json.broken-1")
        val gone = old(Store.librariesDir, "L9")
        // (The smaller copies exports made: with their picture, or when not used for a month.)
        val small = File(ctx.cacheDir, "png-min-2").apply { mkdirs() }
        val copies = listOf(used, unused).map { File(small, it.name).apply { writeBytes(byteArrayOf(1)) } }
        val drawn = listOf(29, 31).map { days -> File(small, "x$days.png").apply { writeBytes(byteArrayOf(1)); setLastModified(System.currentTimeMillis() - days * 24 * hour) } }
        Store.init(ctx)
        Store.collectGarbage(Store.config)
        assertEquals(listOf(true, false, true, false), (copies + drawn).map(File::exists))
        assertTrue(used.exists())
        assertFalse(unused.exists())
        assertTrue(young.exists())
        assertTrue(aside.exists())
        assertFalse(gone.exists())
    }

    @Test
    fun fileFoundAgainByAnImportIsNotCleanedUp() {
        // (A mask already here from long ago, saved again by an import that refers to it only when it is done.)
        val bytes = byteArrayOf(9, 8, 7)
        val id = Store.idOf('i', bytes)
        val f = old(Store.iconsDir, id)
        f.writeBytes(bytes)
        f.setLastModified(System.currentTimeMillis() - hour)
        assertEquals(id, Store.saveMask(bytes))
        Store.collectGarbage(Store.config)
        assertTrue(f.exists())
    }

    @Test
    fun noCleanUpWhileAnImportHoldsFiles() {
        val f = old(Store.iconsDir, "i" + "4".repeat(40))
        Store.holdingFiles { Store.collectGarbage(Store.config) }
        assertTrue(f.exists())
        Store.collectGarbage(Store.config)
        assertFalse(f.exists())
    }

    /** A PNG of one 1x1 picture: [depth] bits a channel, with an [extra] chunk before its pixels and [after] after them. */
    private fun png(depth: Int, extra: Pair<String, ByteArray>? = null, after: Pair<String, ByteArray>? = null): ByteArray {
        fun chunk(type: String, data: ByteArray): ByteArray {
            val body = type.toByteArray() + data
            val crc = CRC32().apply { update(body) }.value.toInt()
            fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
            return int(data.size) + body + int(crc)
        }
        val ihdr = byteArrayOf(0, 0, 0, 1, 0, 0, 0, 1, depth.toByte(), 6, 0, 0, 0)
        val signature = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10)
        return signature + chunk("IHDR", ihdr) + (extra?.let { chunk(it.first, it.second) } ?: ByteArray(0)) +
            chunk("IDAT", byteArrayOf(1, 2, 3)) + (after?.let { chunk(it.first, it.second) } ?: ByteArray(0)) + chunk("IEND", ByteArray(0))
    }

    @Test
    fun aPictureMadeSmallerIsNotKeptAsItsFileWas() {
        val file = PngCompress.encode(64, 64, IntArray(64 * 64) { 0x40112233 })
        assertTrue(Libraries.keepsBytes(file, 64, 64))
        assertFalse("read at half its size", Libraries.keepsBytes(file, 32, 32))
        assertFalse("with more than its pixels", Libraries.keepsBytes(png(8, "tEXt" to "Author\u0000someone".toByteArray()), 1, 1))
    }

    @Test
    fun picturesWithTheirOwnProfileLeaveAsTheyAreWithoutMetadata() {
        val text = "tEXt" to "Author\u0000someone".toByteArray()
        // (What 1.0.4 made, cached where it kept it.)
        val plain = png(8)
        File(ctx.cacheDir, "png-min").apply { mkdirs() }.resolve(Store.idOf('c', plain) + ".png").writeBytes(byteArrayOf(8))
        val profile = "iCCP" to "P3\u0000\u0000".toByteArray() + byteArrayOf(0x78, 0x01)
        // (A picture with its own profile, with a text chunk: kept without it.)
        for ((kept, given) in listOf(png(8, profile) to png(8, profile, text))) {
            assertTrue(kept.contentEquals(Store.smallest(given, 'c')))
            // Cached as made.
            assertTrue(kept.contentEquals(File(File(ctx.cacheDir, "png-min-2"), Store.idOf('c', given) + ".png").readBytes()))
            assertTrue(kept.contentEquals(Store.smallest(given, 'c')))
        }
        // The cache answers before the file is read; what 1.0.4 cached is gone.
        File(File(ctx.cacheDir, "png-min-2"), Store.idOf('c', plain) + ".png").writeBytes(byteArrayOf(9))
        assertTrue(byteArrayOf(9).contentEquals(Store.smallest(plain, 'c')))
        assertFalse(File(ctx.cacheDir, "png-min").exists())
    }

    @Test
    fun emptyFileIsWrittenAgain() {
        // (A file a crash left empty under its content's name would otherwise stand for the picture for good.)
        val bytes = byteArrayOf(5, 6, 7)
        val id = Store.idOf('c', bytes)
        File(Store.colorsDir, "$id.png").writeBytes(ByteArray(0))
        Store.saveColor(bytes)
        assertEquals(3L, File(Store.colorsDir, "$id.png").length())
    }
}
