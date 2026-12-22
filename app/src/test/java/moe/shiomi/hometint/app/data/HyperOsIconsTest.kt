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
        // (The layers of theirs, and nothing else a folder deeper.)
        assertTrue(HyperOsIcons.replaces("res/drawable-xxhdpi/com.x/0.png", names))
        assertTrue(HyperOsIcons.replaces("nightmode/res/drawable-xxhdpi/com.x/1.png", names))
        assertFalse(HyperOsIcons.replaces("res/drawable-xxhdpi/com.other/0.png", names))
        assertFalse(HyperOsIcons.replaces("res/drawable-xxhdpi/com.x/com.x.png", names))
        assertFalse(HyperOsIcons.replaces("res/drawable-xxhdpi/com.x/a/0.png", names))
        // (Their pictures for dark mode and their live icons in any form go too, others' stay.)
        assertTrue(HyperOsIcons.replaces("nightmode/res/drawable-xxhdpi/com.x.png", names))
        assertTrue(HyperOsIcons.replaces("layer_animating_icons/com.x/0/fancy/manifest.xml", names))
        assertTrue(HyperOsIcons.replaces("nightmode/fancy_icons/com.x/manifest.xml", names))
        assertTrue(HyperOsIcons.replaces("animating_icons/com.x#org.y.Alias/quiet/quietImage.png", names))
        assertFalse(HyperOsIcons.replaces("layer_animating_icons/com.other/config.xml", names))
        assertFalse(HyperOsIcons.replaces("layer_animating_icons/com.x.more/config.xml", names))
    }

    @Test
    fun mergeKeepsThemeAddsPicturesAndMark() {
        val dir = createTempDir()
        try {
            val base = File(dir, "base")
            ZipOutputStream(base.outputStream()).use { z ->
                for ((name, bytes) in listOf(
                    "transform_config.xml" to "<IconTransform><Config name=\"SupportLayerIcon\" value=\"true\" /></IconTransform>".toByteArray(),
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
                // (Layered icons off: HomeTint's pictures are flat. No live icons of HomeTint's: that setting as it was.)
                assertEquals("<IconTransform><Config name=\"SupportLayerIcon\" value=\"false\" /></IconTransform>", String(zip.getInputStream(zip.getEntry("transform_config.xml")).readBytes()))
                assertArrayEquals(a, zip.getInputStream(zip.getEntry("res/drawable-xxhdpi/com.x.png")).readBytes())
                assertTrue(zip.getEntry(HyperOsIcons.MARK).size > 0)
            }
            // (No theme before: the settings, the pictures and the mark only.)
            val alone = File(dir, "alone")
            HyperOsIcons.merge(null, HyperOsIcons.Icons(mapOf("com.x" to a), setOf("com.x"), setOf("com.x")), alone)
            ZipFile(alone).use { zip -> assertEquals(3, zip.size()) }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun settingsTurnLayeredIconsOffAndLiveOnesOn() {
        val config = """
            <IconTransform>
              <Config name="SupportLayerIcon" value="true"/>
              <Config name="ConfigIconMask" value="M 0 0 Z"/>
            </IconTransform>
        """.trimIndent()
        val out = HyperOsIcons.settings(config, live = true)
        assertTrue(out.contains("<Config name=\"SupportLayerIcon\" value=\"false\" />"))
        assertTrue(out.contains("<Config name=\"UseDynamicIcon\" value=\"true\" />"))
        assertTrue(out.contains("<Config name=\"ConfigIconMask\" value=\"M 0 0 Z\"/>"))
        assertEquals(1, Regex("SupportLayerIcon").findAll(out).count())
        assertEquals(out, HyperOsIcons.settings(out, live = true))
        assertTrue(HyperOsIcons.settings("<IconTransform/>", live = true).contains("UseDynamicIcon"))
        assertFalse(HyperOsIcons.settings("<IconTransform/>", live = false).contains("UseDynamicIcon"))
    }

    @Test
    fun settingsReplacePairedAndOtherCaseConfigs() {
        val config = "<IconTransform>\n<config NAME='usedynamicicon' value='false'></config>\n" +
            "<Config name=\"SupportLayerIcon\" value=\"true\"></Config>\n</IconTransform>\n"
        val out = HyperOsIcons.settings(config, live = true)
        assertFalse(out.contains("</config>", ignoreCase = true))
        assertTrue(out.contains("<Config name=\"UseDynamicIcon\" value=\"true\" />"))
        assertTrue(out.contains("<Config name=\"SupportLayerIcon\" value=\"false\" />"))
        assertEquals(2, Regex("<Config ").findAll(out).count())
        javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(out.byteInputStream())
    }

    @Test
    fun liveIconsStandInForTheThemesAndTurnThemOn() {
        val dir = createTempDir()
        try {
            val base = File(dir, "base")
            ZipOutputStream(base.outputStream()).use { z ->
                for ((name, bytes) in listOf(
                    "transform_config.xml" to "<IconTransform>\n</IconTransform>\n".toByteArray(),
                    "layer_animating_icons/com.x/config.xml" to byteArrayOf(5),
                    "nightmode/res/drawable-xxhdpi/com.x.png" to byteArrayOf(6),
                    "fancy_icons/com.keep/manifest.xml" to byteArrayOf(4),
                )) {
                    z.putNextEntry(ZipEntry(name))
                    z.write(bytes)
                    z.closeEntry()
                }
            }
            val days = (1..31).map { byteArrayOf(it.toByte()) }
            val icons = HyperOsIcons.Icons(
                mapOf("com.x" to a, "com.cal" to b), setOf("com.x", "com.cal"), setOf("com.x", "com.cal"),
                darks = mapOf("com.x" to b),
                lives = mapOf("com.cal" to HyperOsLive.Live.Calendar(days, days[0])),
            )
            val out = File(dir, "icons")
            // (com.x has the old form in the theme's dynamicicons too.)
            HyperOsIcons.merge(base, icons, out, mapOf("com.x" to setOf(HyperOsLive.Form.FANCY)))
            ZipFile(out).use { zip ->
                val names = zip.entries().toList().map { it.name }.toSet()
                fun text(n: String) = String(zip.getInputStream(zip.getEntry(n)).readBytes())
                assertTrue(text("transform_config.xml").contains("name=\"UseDynamicIcon\" value=\"true\""))
                // The theme's own live icon and dark picture of com.x are gone; HomeTint's picture stands in for both forms.
                assertArrayEquals(a, zip.getInputStream(zip.getEntry("layer_animating_icons/com.x/0/quiet/quietImage.png")).readBytes())
                assertTrue("fancy_icons/com.x/manifest.xml" in names)
                assertArrayEquals(b, zip.getInputStream(zip.getEntry("nightmode/res/drawable-xxhdpi/com.x.png")).readBytes())
                assertArrayEquals(b, zip.getInputStream(zip.getEntry("nightmode/layer_animating_icons/com.x/0/quiet/quietImage.png")).readBytes())
                // Others' live icons stay; the calendar is HomeTint's own.
                assertTrue("fancy_icons/com.keep/manifest.xml" in names)
                assertTrue(text("layer_animating_icons/com.cal/0/fancy/manifest.xml").contains("srcid=\"#date\""))
                assertTrue("layer_animating_icons/com.cal/0/fancy/num_31.png" in names)
                // (Also as the older form, which a launcher that has layered icons off may ask for.)
                assertTrue("fancy_icons/com.cal/manifest.xml" in names)
                assertTrue("fancy_icons/com.cal/num_31.png" in names)
                assertFalse("animating_icons/com.cal/fancy/manifest.xml" in names)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun liveEntriesAreValidXml() {
        val p = byteArrayOf(1)
        val hands = listOf(HyperOsLive.Hand(p, false, 175.5f, 175.5f, 300f), HyperOsLive.Hand(p, true, 175.5f, 175.5f, 60f))
        val clock = HyperOsLive.Live.Clock(p, hands, p, p)
        val parser = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
        for (form in HyperOsLive.Form.entries) {
            val e = HyperOsLive.entries("com.c", clock, form)
            for ((n, bytes) in e) if (n.endsWith(".xml")) parser.parse(bytes.inputStream())
        }
        val layered = HyperOsLive.entries("com.c", clock, HyperOsLive.Form.LAYERED)
        val hand = String(layered.getValue("layer_animating_icons/com.c/1/fancy/manifest.xml"))
        assertTrue(hand.contains("rotation=\"#hour12 * 30 + #minute / 2 - 300\""))
        assertTrue(hand.contains("rotation=\"#minute * 6 - 60\""))
        assertTrue(hand.contains("pivotX=\"175.50\""))
        assertTrue(String(layered.getValue("layer_animating_icons/com.c/config.xml")).contains("name=\"layer_only_fancy1\" value=\"true\""))
        assertEquals(
            mapOf("com.c" to setOf(HyperOsLive.Form.LAYERED)),
            HyperOsLive.named(layered.keys.asSequence() + sequenceOf("res/drawable-xxhdpi/com.c.png", "layer_animating_icons/../x")),
        )
    }

    @Test
    fun markMatchesThemeGuard() {
        val guard = File("src/main/java/moe/shiomi/hometint/hook/ThemeGuard.java").readText()
        assertTrue(guard.contains("MARK = \"${HyperOsIcons.MARK}\""))
    }

    private fun createTempDir(): File = kotlin.io.path.createTempDirectory("hyperos").toFile()
}
