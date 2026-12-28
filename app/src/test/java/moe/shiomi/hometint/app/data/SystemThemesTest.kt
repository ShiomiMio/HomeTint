// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import moe.shiomi.hometint.format.HwtTheme
import moe.shiomi.hometint.format.LibraryZip
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Theme folders read with root: the tar they come in, as toybox writes it. */
class SystemThemesTest {
    private val dir: File = Files.createTempDirectory("system-themes").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun entry(name: String, size: Long, type: Char = '0') = ByteArray(512).also { h ->
        name.toByteArray().copyInto(h)
        "%011o".format(size).toByteArray().copyInto(h, 124)
        h[156] = type.code.toByte()
    }

    private fun tar(vararg files: Pair<String, ByteArray>): File {
        val out = ByteArrayOutputStream()
        for ((name, bytes) in files) {
            out.write(entry(name, bytes.size.toLong()))
            out.write(bytes)
            out.write(ByteArray((512 - bytes.size % 512) % 512))
        }
        out.write(ByteArray(1024))
        return File(dir, "t.tar").apply { writeBytes(out.toByteArray()) }
    }

    private fun zipped(tar: File): Map<String, ByteArray> {
        val zip = File(dir, "t.zip")
        SystemThemes.tarToZip(tar, zip)
        return ZipFile(zip).use { z -> z.entries().asSequence().associate { it.name to z.getInputStream(it).readBytes() } }
    }

    @Test
    fun themesOwnIconsComeInPlaceOfHomeTints() {
        val own = ByteArray(700) { it.toByte() }
        val got = zipped(tar("./description.xml" to byteArrayOf(1), "./.runtime/hometint/icons.orig" to own, "./res/a.png" to ByteArray(512)))
        assertEquals(setOf("description.xml", HwtTheme.ICONS, "res/a.png"), got.keys)
        assertArrayEquals(own, got[HwtTheme.ICONS])
    }

    /** An icons file larger than one picture may be is read; such a picture is left out, and what follows both is found. */
    @Test
    fun largeIconsFileIsRead() {
        val large = 70L shl 20
        val tar = File(dir, "large.tar")
        tar.outputStream().buffered().use { o ->
            for (name in listOf("./icons", "./big.png")) {
                o.write(entry(name, large))
                val block = ByteArray(1 shl 20)
                repeat((large shr 20).toInt()) { o.write(block) }
            }
            o.write(entry("./last.png", 3))
            o.write(byteArrayOf(1, 2, 3))
            o.write(ByteArray(509 + 1024))
        }
        val sizes = LinkedHashMap<String, Long>()
        SystemThemes.readTar(tar) { name, bytes -> sizes[name] = if (name == "./icons") bytes.skip(5) else bytes.readBytes().size.toLong() }
        assertEquals(mapOf("./icons" to 5L, "./last.png" to 3L), sizes)
    }

    @Test
    fun cutOffOrTooManyIsSaid() {
        val whole = tar("./icons" to ByteArray(2000)).readBytes()
        val cut = File(dir, "cut.tar").apply { writeBytes(whole.copyOf(1500)) }
        assertThrows(EOFException::class.java) { zipped(cut) }
        val many = File(dir, "many.tar").apply {
            outputStream().buffered().use { o -> for (i in 0..LibraryZip.MAX_ENTRIES) o.write(entry("$i.png", 0)) }
        }
        assertThrows(Libraries.TooLargeException::class.java) { SystemThemes.readTar(many) { _, _ -> } }
    }
}
