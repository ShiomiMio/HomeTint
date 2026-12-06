// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Entry names (§2.3): one name given twice refuses the whole zip (the entry checked and the one later read by name
 * could otherwise differ), "\" counts as "/" there too, and a top folder zipped on Windows still has its info file.
 */
class ZipNamesTest {
    private val dir: File = Files.createTempDirectory("zipnames").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** The first bytes of a PNG of [side] px (all a reader looks at before decoding). */
    private fun png(side: Int) = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52,
        0, 0, (side shr 8).toByte(), side.toByte(), 0, 0, (side shr 8).toByte(), side.toByte(), 8, 6, 0, 0, 0, 0, 0, 0)

    private fun zipBytes(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }

    /** [b] with every [from] (ASCII, as long as [to]) written as [to]: two entries given one name, as no zip tool writes. */
    private fun renamed(b: ByteArray, from: String, to: String): ByteArray {
        require(from.length == to.length)
        val f = from.toByteArray()
        val out = b.copyOf()
        var i = 0
        while (i <= out.size - f.size) {
            if ((f.indices).all { out[i + it] == f[it] }) to.toByteArray().copyInto(out, i)
            i++
        }
        return out
    }

    private fun file(bytes: ByteArray) = File.createTempFile("zip", ".zip", dir).apply { writeBytes(bytes) }

    private fun scan(f: File) = ZipFile(f).use { z -> LibraryZip.scan(z) { e -> z.getInputStream(e).use(ImageHeader::usable) } }

    private val info = """{"format":2,"name":"L","license":"x"}""".toByteArray()

    @Test
    fun aNameGivenTwiceRefusesTheZip() {
        // A small cover checked, a 9000 px one under the same name read later (getEntry takes one of them): refused.
        val twice = renamed(zipBytes(listOf(LibraryZip.INFO to info, "cover.png" to png(64), "covex.png" to png(9000), "com.a/icon.png" to png(64))),
            "covex.png", "cover.png")
        ZipFile(file(twice)).use { z -> assertEquals(2, z.entries().asSequence().count { it.name == "cover.png" }) }
        val e = assertThrows(LibraryZip.DuplicateEntryException::class.java) { scan(file(twice)) }
        // (Readers that refuse unsafe archives refuse this one the same way.)
        assertTrue(e is Safe.UnsafeZipException)
        // The info file twice: two readers could read two different libraries.
        val infoTwice = renamed(zipBytes(listOf(LibraryZip.INFO to info, "hometint-library.jsox" to "{}".toByteArray(), "com.a/icon.png" to png(64))),
            "hometint-library.jsox", LibraryZip.INFO)
        assertThrows(LibraryZip.DuplicateEntryException::class.java) { scan(file(infoTwice)) }
    }

    @Test
    fun backslashesCountAsSlashesForTwiceToo() {
        val f = file(zipBytes(listOf(LibraryZip.INFO to info, "com.a/icon.png" to png(64), "com.a\\icon.png" to png(9000))))
        assertThrows(LibraryZip.DuplicateEntryException::class.java) { scan(f) }
        // (One of each is fine: the same image once.)
        val once = scan(file(zipBytes(listOf(LibraryZip.INFO to info, "com.a\\icon.png" to png(64), "com.b/icon.png" to png(64)))))
        assertEquals(listOf("com.a/icon.png", "com.b/icon.png"), once.items.map { it.path })
        assertEquals("com.a\\icon.png", once.items.first().raw)
    }

    @Test
    fun aTopFolderZippedOnWindowsKeepsItsInfo() {
        val f = file(zipBytes(listOf("Sea Salt\\" + LibraryZip.INFO to info, "Sea Salt\\com.a\\icon.png" to png(64), "Sea Salt\\icons\\star.png" to png(64))))
        val s = scan(f)
        assertEquals("Sea Salt/", s.base)
        assertEquals("L", s.info.name)
        assertEquals(listOf("com.a/icon.png" to LibraryZip.Kind.COLOR, "icons/star.png" to LibraryZip.Kind.MONO), s.items.map { it.path to it.kind })
        ZipFile(f).use { z -> assertEquals("Sea Salt/", LibraryZip.baseFolder(z)) }
        // (The same with "/": unchanged.)
        val slash = scan(file(zipBytes(listOf("Sea Salt/" + LibraryZip.INFO to info, "Sea Salt/com.a/icon.png" to png(64)))))
        assertEquals("Sea Salt/", slash.base)
        assertEquals("L", slash.info.name)
        // An empty folder beside the top one is no file: still the top folder (§2.2 "all files").
        val withDir = scan(file(zipBytes(listOf("Sea Salt/" + LibraryZip.INFO to info, "Sea Salt/com.a/icon.png" to png(64), "Extras/" to ByteArray(0)))))
        assertEquals("Sea Salt/", withDir.base)
        assertEquals(listOf("com.a/icon.png" to LibraryZip.Kind.COLOR), withDir.items.map { it.path to it.kind })
        // A folder without the info file is no top folder.
        val plain = scan(file(zipBytes(listOf("x\\com.a\\monochrome.png" to png(64)))))
        assertEquals("", plain.base)
        assertNull(plain.info.name)
    }
}
