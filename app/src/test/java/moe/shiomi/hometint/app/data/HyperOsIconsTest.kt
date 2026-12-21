// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperOsIconsTest {
    private val a = byteArrayOf(1)
    private val b = byteArrayOf(2)

    @Test
    fun mainEntryTakesPackageNameOthersTheirClass() {
        val (files, replaced) = HyperOsIcons.names(
            mapOf(
                ("com.x" to "com.x.Main") to a,
                ("com.x" to "com.x.Other") to b,
                ("com.x" to "org.y.Alias") to b,
                ("com.z" to "com.z.Same") to a,
            ),
            listOf("com.x" to "com.x.Main", "com.x" to "com.x.Other", "com.x" to "org.y.Alias", "com.x" to "com.x.NoPicture", "com.z" to "com.z.Same"),
        ) { pkg -> if (pkg == "com.x") "com.x.Main" else null }
        assertEquals(setOf("com.x", "com.x.Other", "com.x#org.y.Alias", "com.z"), files.keys)
        assertArrayEquals(a, files["com.x"])
        assertEquals(setOf("com.x", "com.x.Main", "com.x.Other", "com.x#org.y.Alias", "com.x.NoPicture", "com.z", "com.z.Same"), replaced)
    }

    @Test
    fun sameEntryPictureIsNotRepeated() {
        val (files, _) = HyperOsIcons.names(
            mapOf(("com.x" to "com.x.A") to a, ("com.x" to "com.x.B") to a),
            listOf("com.x" to "com.x.A", "com.x" to "com.x.B"),
        ) { null }
        assertEquals(setOf("com.x"), files.keys)
    }

    @Test
    fun replacesOnlyDrawablePicturesOfThoseNames() {
        val names = setOf("com.x", "com.x#org.y.Alias")
        assertTrue(HyperOsIcons.replaces("res/drawable-xxhdpi/com.x.png", names))
        assertTrue(HyperOsIcons.replaces("res/drawable-sw720dp-xxhdpi/com.x.png", names))
        assertTrue(HyperOsIcons.replaces("res/drawable-xhdpi/com.x#org.y.Alias.png", names))
        assertFalse(HyperOsIcons.replaces("res/drawable-xxhdpi/com.other.png", names))
        assertFalse(HyperOsIcons.replaces("res/drawable-xxhdpi/fancy_icons/com.x.png", names))
        assertFalse(HyperOsIcons.replaces("fancy_icons/com.x.png", names))
        assertFalse(HyperOsIcons.replaces("transform_config.xml", names))
    }

    @Test
    fun mergeKeepsThemeAddsPicturesAndMark() {
        val dir = createTempDir()
        try {
            val base = File(dir, "base")
            ZipOutputStream(base.outputStream()).use { z ->
                for ((name, bytes) in listOf(
                    "transform_config.xml" to "<IconTransform/>".toByteArray(),
                    "res/drawable-xxhdpi/com.x.png" to byteArrayOf(9),
                    "res/drawable-xxhdpi/com.keep.png" to byteArrayOf(8),
                    "../evil.png" to byteArrayOf(7),
                    HyperOsIcons.MARK to "old".toByteArray(),
                )) {
                    z.putNextEntry(ZipEntry(name))
                    z.write(bytes)
                    z.closeEntry()
                }
            }
            val out = File(dir, "icons")
            HyperOsIcons.merge(base, HyperOsIcons.Icons(mapOf("com.x" to a), setOf("com.x"), setOf("com.x")), out)
            ZipFile(out).use { zip ->
                val names = zip.entries().toList().map { it.name }
                assertEquals(listOf("transform_config.xml", "res/drawable-xxhdpi/com.keep.png", "res/drawable-xxhdpi/com.x.png", HyperOsIcons.MARK), names)
                assertTrue(String(zip.getInputStream(zip.getEntry("transform_config.xml")).readBytes()).contains("name=\"UseDynamicIcon\" value=\"false\""))
                assertArrayEquals(a, zip.getInputStream(zip.getEntry("res/drawable-xxhdpi/com.x.png")).readBytes())
                assertTrue(zip.getEntry(HyperOsIcons.MARK).size > 0)
            }
            // (No theme before: the pictures and the mark only.)
            val alone = File(dir, "alone")
            HyperOsIcons.merge(null, HyperOsIcons.Icons(mapOf("com.x" to a), setOf("com.x"), setOf("com.x")), alone)
            ZipFile(alone).use { zip -> assertEquals(3, zip.size()) }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun staticOnlyTurnsOffLayeredAndLiveIcons() {
        val config = """
            <IconTransform>
              <Config name="SupportLayerIcon" value="true"/>
              <Config name="ConfigIconMask" value="M 0 0 Z"/>
            </IconTransform>
        """.trimIndent()
        val out = HyperOsIcons.staticOnly(config)
        assertTrue(out.contains("<Config name=\"SupportLayerIcon\" value=\"false\" />"))
        assertTrue(out.contains("<Config name=\"UseDynamicIcon\" value=\"false\" />"))
        assertTrue(out.contains("<Config name=\"ConfigIconMask\" value=\"M 0 0 Z\"/>"))
        assertFalse(out.contains("value=\"true\""))
        assertEquals(out, HyperOsIcons.staticOnly(out))
    }

    @Test
    fun staticOnlyReplacesPairedAndOtherCaseConfigs() {
        val config = "<IconTransform>\n<config NAME='usedynamicicon' value='true'></config>\n" +
            "<Config name=\"SupportLayerIcon\" value=\"true\"></Config>\n</IconTransform>\n"
        val out = HyperOsIcons.staticOnly(config)
        assertFalse(out.contains("</config>", ignoreCase = true))
        assertFalse(out.contains("true"))
        assertEquals(2, Regex("<Config ").findAll(out).count())
        javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(out.byteInputStream())
    }

    @Test
    fun markMatchesThemeGuard() {
        val guard = File("src/main/java/moe/shiomi/hometint/hook/ThemeGuard.java").readText()
        assertTrue(guard.contains("MARK = \"${HyperOsIcons.MARK}\""))
    }

    private fun createTempDir(): File = kotlin.io.path.createTempDirectory("hyperos").toFile()
}
