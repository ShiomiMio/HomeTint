// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import java.util.zip.ZipFile
import moe.shiomi.hometint.app.TestContext
import moe.shiomi.hometint.format.LibraryZip
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A library zip as HomeTint writes it: an app whose icons are all the same as an earlier app's becomes an alias of it
 * (no second copy), and a reader finds every app again.
 */
class LibraryZipWriteTest {
    private val ctx = TestContext()

    @Before
    fun setUp() {
        Store.init(ctx)
    }

    @After
    fun tearDown() {
        ctx.delete()
    }

    private fun z(path: String, file: String, color: Boolean = false) = Libraries.ZipIcon(path, file, color)

    @Test
    fun appsAlikeInEveryIconBecomeAliases() {
        val (aliases, kept) = Libraries.dedupe(listOf(
            z("com.a/monochrome.png", "i1"),
            z("com.b/monochrome.png", "i1"),
            z("com.c/com.c.Main_monochrome.png", "i1"),
            // The same Monet icon as com.a but a colour icon of its own: not alike in every icon.
            z("com.d/monochrome.png", "i1"), z("com.d/icon.png", "c1", color = true),
            z("com.e/monochrome.png", "i1"), z("com.e/icon.png", "c1", color = true),
            z("com.f/monochrome.png", "i2"),
            // Without an app: always a file of its own.
            z("icons/star.png", "i1"),
        ))
        assertEquals(mapOf("com.b" to "com.a", "com.c/com.c.Main" to "com.a", "com.e" to "com.d"), aliases)
        assertEquals(listOf("com.a/monochrome.png", "com.d/monochrome.png", "com.d/icon.png", "com.f/monochrome.png", "icons/star.png"),
            kept.map { it.path })
    }

    @Test
    fun aliasesStopBeforeTheInfoFileGrowsTooLarge() {
        val long = "x".repeat(150)
        val entries = (0 until 4000).map { z("com.$long.a$it/monochrome.png", "i1") }
        val (aliases, kept) = Libraries.dedupe(entries)
        val bytes = aliases.entries.sumOf { it.key.length + it.value.length + 6 }
        assertTrue("$bytes bytes of aliases", bytes < LibraryZip.MAX_INFO_BYTES - (64 shl 10))
        assertTrue(aliases.size in 1 until 3999)
        // Every app is still there: as an alias, or with its own file.
        assertEquals(4000, aliases.size + kept.size)
    }

    @Test
    fun aReaderFindsEveryAppAgain() {
        val png = ByteArray(40) { it.toByte() }.also { it[0] = 0x89.toByte() }
        File(Store.iconsDir, "i1.png").writeBytes(png)
        File(Store.iconsDir, "i2.png").writeBytes(png + 1)
        Store.writeLibrary("L1", listOf(
            LibIcon("a", "i1", "com.a"), LibIcon("b", "i1", "com.b"), LibIcon("c", "i1", "com.c/com.c.Main"), LibIcon("d", "i2", "com.d"),
        ))
        val f = File(ctx.cacheDir, "out.zip")
        val n = f.outputStream().use { Libraries.writeZip(LibraryRef("L1", "One", true, 4, 4), it) }
        assertEquals(4, n)
        ZipFile(f).use { zip ->
            val names = zip.entries().toList().map { it.name }.toSet()
            assertEquals(setOf(LibraryZip.INFO, "com.a/monochrome.png", "com.d/monochrome.png"), names)
            val scan = LibraryZip.scan(zip) { true }
            val apps = scan.items.mapNotNull(LibraryZip::target) + LibraryZip.aliased(scan).map { it.first }
            assertEquals(setOf("com.a", "com.b", "com.c/com.c.Main", "com.d"), apps.toSet())
        }
    }

    @Test
    fun colourIconsForNoAppAreReadBackWhateverTheirNames() {
        // (A name starting with "_" or "." would make "._…", which readers skip as a macOS resource file.)
        for (name in listOf("_star", "*star", "..x", "._y", "___", "plain")) {
            val path = Libraries.zipPath(LibIcon(name, "c1", null, color = true), emptySet())!!
            assertTrue(path, LibraryZip.pickColorName(path) != null)
        }
    }

    @Test
    fun monetIconsForNoAppAreReadBackAsIconsForNoApp() {
        // (Not left out as a widget's size variant, nor read as an icon of the app a package-like name would give.)
        // (The last a package once cut to the 80 characters a name is kept to.)
        for (name in listOf("weather_4x2", "com.y/com.y.Main_monochrome", "com.example.app", "plain", "a.b", "com.example." + "a".repeat(68) + " x")) {
            val path = Libraries.zipPath(LibIcon(name, "m1", null, color = false), emptySet())!!
            assertEquals(path, LibraryZip.Kind.MONO, LibraryZip.kind(path, described = true))
            assertNull(path, LibraryZip.monoTarget(path))
        }
        // A colour icon's name as it is: a dot file is read as neither.
        val color = Libraries.zipPath(LibIcon("weather_4x2", "c1", null, color = true), emptySet())!!
        assertEquals("icons/.weather_4x2_icon.png", color)
        assertEquals(LibraryZip.Kind.COLOR, LibraryZip.kind(color, described = true))
    }
}
