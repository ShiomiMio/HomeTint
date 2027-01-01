// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.format.ForeignTheme
import moe.shiomi.hometint.format.HwtTheme
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperOsIconsTest {
    private val a = byteArrayOf(1)
    private val b = byteArrayOf(2)

    @Test
    fun handSetIconsAndColourIconsComeBeforeThePack() {
        assertEquals(HyperOsIcons.From.PACK, HyperOsIcons.from(null, null))
        assertEquals(HyperOsIcons.From.PACK, HyperOsIcons.from(Rules.Kind.AUTO, null))
        assertEquals(HyperOsIcons.From.PACK, HyperOsIcons.from(Rules.Kind.NONE, null))
        assertEquals(HyperOsIcons.From.COLOR, HyperOsIcons.from(null, "f:circle"))
        assertEquals(HyperOsIcons.From.THEME, HyperOsIcons.from(null, "-"))
        assertEquals(HyperOsIcons.From.MONET, HyperOsIcons.from(Rules.Kind.FILE, "f:circle"))
    }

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
        assertEquals(setOf("com.x", "com.x.Main", "com.x.Other", "com.x#org.y.Alias", "org.y.Alias", "com.x.NoPicture", "com.z", "com.z.Same"), replaced)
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
    fun entriesWithAnIconOfTheirOwnAreNamedByClassToo() {
        val (files, _, from) = HyperOsIcons.names(
            mapOf(("com.x" to "com.x.A") to a, ("com.x" to "com.x.B") to a, ("com.x" to "com.x2.C") to a),
            listOf("com.x" to "com.x.A", "com.x" to "com.x.B", "com.x" to "com.x2.C"),
            setOf("com.x" to "com.x.A", "com.x" to "com.x2.C"),
        ) { null }
        assertEquals(setOf("com.x", "com.x.A", "com.x2.C"), files.keys)
        assertEquals("com.x" to "com.x2.C", from["com.x2.C"])
    }

    @Test
    fun entriesThatKeepTheThemesIconKeepTheirNames() {
        val all = listOf("com.x" to "com.x.A", "com.x" to "com.x.B", "com.x" to "com.x.C")
        // (Another one than the main entry.)
        val (files, replaced) = HyperOsIcons.names(mapOf(all[0] to a, all[1] to b), all, kept = setOf(all[2])) { "com.x.A" }
        assertEquals(setOf("com.x", "com.x.B"), files.keys)
        assertEquals(setOf("com.x", "com.x.A", "com.x.B"), replaced)
        // (The main entry: the app's name stays the theme's.)
        val (others, gone) = HyperOsIcons.names(mapOf(all[1] to b, all[2] to b), all, kept = setOf(all[0])) { "com.x.A" }
        assertEquals(setOf("com.x.B", "com.x.C"), others.keys)
        assertEquals(setOf("com.x.B", "com.x.C"), gone)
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

    /** With layered icons off the system draws none of the theme's: each goes in as one picture. */
    @Test
    fun theThemesLayeredIconsBecomePictures() {
        val dir = createTempDir()
        try {
            val dir3 = "res/drawable-xxhdpi/"
            fun merged(on: String, name: String): Map<String, String> {
                val base = File(dir, "base")
                ZipOutputStream(base.outputStream()).use { z ->
                    for ((path, text) in listOf(
                        "transform_config.xml" to "<IconTransform>$on</IconTransform>",
                        // (Its layers come before its flat pictures.)
                        "${dir3}com.l/0.png" to "a", "${dir3}com.l/1.png" to "b", "${dir3}com.l/2.png" to "c", "${dir3}com.l/4.png" to "e",
                        "res/drawable-hdpi/com.l/1.png" to "small", "res/drawable-xhdpi/com.l.png" to "flat", "nightmode/${dir3}com.l.png" to "flat",
                        "res/drawable-sw720dp-xxhdpi/com.n/0.png" to "tablet", "${dir3}com.n/0.png" to "d", "${dir3}com.n/1.png" to "e",
                        "nightmode/${dir3}com.n/1.png" to "E",
                        // (HomeTint's own picture, a single layer, one that can't be read.)
                        "${dir3}com.x/0.png" to "x", "${dir3}com.x/1.png" to "y",
                        "${dir3}com.one/0.png" to "o", "${dir3}com.one.png" to "one",
                        "${dir3}com.bad/0.png" to "!", "${dir3}com.bad/1.png" to "b", "${dir3}com.bad.png" to "bad",
                    )) {
                        z.putNextEntry(ZipEntry(path))
                        z.write(text.toByteArray())
                        z.closeEntry()
                    }
                }
                val out = File(dir, name)
                HyperOsIcons.merge(base, HyperOsIcons.Icons(mapOf("com.x" to a), setOf("com.x"), setOf("com.x")), out) { layers ->
                    layers.joinToString("+") { String(it) }.takeIf { "!" !in it }?.toByteArray()
                }
                return ZipFile(out).use { zip -> zip.entries().toList().associate { it.name to String(zip.getInputStream(it).readBytes()) } }
            }
            val on = merged("<Config name=\"SupportLayerIcon\" value=\"true\" />", "on")
            assertEquals("a+b+c", on["${dir3}com.l.png"])
            assertFalse("res/drawable-xhdpi/com.l.png" in on || "nightmode/${dir3}com.l.png" in on)
            assertEquals("d+e", on["${dir3}com.n.png"])
            assertEquals("d+E", on["nightmode/${dir3}com.n.png"])
            assertEquals(String(a), on["${dir3}com.x.png"])
            assertEquals("one", on["${dir3}com.one.png"])
            assertEquals("bad", on["${dir3}com.bad.png"])
            assertEquals("a", on["${dir3}com.l/0.png"])
            // (A theme that has them off shows its flat pictures.)
            for (config in listOf("", "<Config name=\"SupportLayerIcon\" value=\"false\" />")) {
                val off = merged(config, "off")
                assertFalse("${dir3}com.l.png" in off || "${dir3}com.n.png" in off)
                assertEquals("flat", off["res/drawable-xhdpi/com.l.png"])
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun layeredIconsAreOnWhereTheLastWordIs() {
        assertTrue(HyperOsIcons.isOn("SupportLayerIcon", "<IconTransform><Config name=\"SupportLayerIcon\" value=\"true\"/></IconTransform>"))
        assertTrue(HyperOsIcons.isOn("SupportLayerIcon", "<config name='supportlayericon' value='TRUE'></config>"))
        assertFalse(HyperOsIcons.isOn("SupportLayerIcon", "<Config name=\"SupportLayerIcon\" value=\"true\"/><Config name=\"SupportLayerIcon\" value=\"false\"/>"))
        assertFalse(HyperOsIcons.isOn("SupportLayerIcon", "<Config name=\"UseModIcon\" value=\"true\"/>"))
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
        assertFalse(HyperOsIcons.settings("<IconTransform/>", live = null).contains("UseDynamicIcon"))
        assertTrue(HyperOsIcons.settings(out, live = false).contains("<Config name=\"UseDynamicIcon\" value=\"false\" />"))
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
            // (com.x has both forms: the layered one in the theme's dynamicicons too.)
            val dynamic = zipOf(File(dir, "dynamicicons"), "layer_animating_icons/com.x/0/quiet/quietImage.png", "layer_animating_icons/com.other/config.xml")
            HyperOsIcons.merge(base, icons, out, listOf(dynamic), fit = ::fit)
            ZipFile(out).use { zip ->
                val names = zip.entries().toList().map { it.name }.toSet()
                fun text(n: String) = String(zip.getInputStream(zip.getEntry(n)).readBytes())
                assertTrue(text("transform_config.xml").contains("name=\"UseDynamicIcon\" value=\"true\""))
                // The theme's own live icon and dark picture of com.x are gone; HomeTint's picture stands in, in no layers.
                assertTrue("fancy_icons/com.x/manifest.xml" in names)
                assertArrayEquals(fit(a), zip.getInputStream(zip.getEntry("fancy_icons/com.x/bg.png")).readBytes())
                assertArrayEquals(b, zip.getInputStream(zip.getEntry("nightmode/res/drawable-xxhdpi/com.x.png")).readBytes())
                assertArrayEquals(fit(b), zip.getInputStream(zip.getEntry("nightmode/fancy_icons/com.x/bg.png")).readBytes())
                // Others' live icons stay (the launcher reads the dynamicicons itself); the calendar is HomeTint's own.
                assertTrue("fancy_icons/com.keep/manifest.xml" in names)
                assertTrue(text("fancy_icons/com.cal/manifest.xml").contains("srcid=\"#date\""))
                assertTrue("fancy_icons/com.cal/num_31.png" in names)
                assertFalse("animating_icons/com.cal/fancy/manifest.xml" in names)
                assertTrue(names.none { it.contains("layer_animating_icons/") })
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * HyperOS 1 to 3: the system adds the built-in live icons file by file, so a layer of one went over HomeTint's picture
     * (a user's phone, 2027-01-02). None is added now, and the other apps' are in HomeTint's file.
     */
    @Test
    fun noBuiltInLayerGoesOverAnIconOnOlderLaunchers() {
        val dir = createTempDir()
        try {
            val dynamic = zipOf(
                File(dir, "dynamicicons"),
                "layer_animating_icons/com.x/config.xml", "layer_animating_icons/com.x/1/quiet/quietImage.png",
                "layer_animating_icons/com.cal/2/quiet/quietImage.png", "layer_animating_icons/com.other/config.xml",
                "layer_animating_icons/com.other/1/quiet/quietImage.png", "layer_animating_icons/../../x", "res/com.other.png",
            )
            val days = (1..31).map { byteArrayOf(it.toByte()) }
            val icons = HyperOsIcons.Icons(
                mapOf("com.x" to a, "com.cal" to b), setOf("com.x", "com.cal"), setOf("com.x", "com.cal"),
                lives = mapOf("com.cal" to HyperOsLive.Live.Calendar(days, days[0])),
            )
            // (What the theme's dynamicicons lacks comes from the built-in one.)
            val builtIn = zipOf(File(dir, "default"), "layer_animating_icons/com.x/2/quiet/quietImage.png", "layer_animating_icons/com.more/config.xml")
            fun made(config: String, live: ByteArray = dynamic.readBytes()): Pair<Set<String>, String> {
                val base = File(dir, "base")
                ZipOutputStream(base.outputStream()).use { z ->
                    z.putNextEntry(ZipEntry("transform_config.xml"))
                    z.write(config.toByteArray())
                    z.closeEntry()
                    // (The theme's own calendar, in the form the launcher asks for before HomeTint's and shows as a still.)
                    z.putNextEntry(ZipEntry("animating_icons/com.cal/fancy/manifest.xml"))
                    z.closeEntry()
                }
                val dyn = File(dir, "dyn").apply { writeBytes(live) }
                val out = File(dir, "icons")
                HyperOsIcons.merge(base, icons, out, listOf(dyn, builtIn), older = true, fit = ::fit)
                return ZipFile(out).use { zip ->
                    zip.entries().toList().map { it.name }.toSet() to
                        String(zip.getInputStream(zip.getEntry("transform_config.xml")).readBytes())
                }
            }
            val on = "<IconTransform>\n<Config name=\"UseDynamicIcon\" value=\"true\" />\n</IconTransform>\n"
            val (names, config) = made(on)
            assertFalse(HyperOsIcons.isOn("UseDynamicIcon", config))
            assertEquals(
                setOf("layer_animating_icons/com.other/config.xml", "layer_animating_icons/com.other/1/quiet/quietImage.png",
                    "layer_animating_icons/com.more/config.xml"),
                names.filter { it.startsWith("layer_animating_icons/") }.toSet(),
            )
            assertTrue("res/drawable-xxhdpi/com.x.png" in names && "res/com.other.png" !in names)
            // No live icon of com.x at all (its flat picture shows); the calendar is HomeTint's own.
            assertEquals(setOf("com.cal"), names.filter { it.startsWith("fancy_icons/") }.map { it.split('/')[1] }.toSet())
            assertTrue(names.none { it.startsWith("animating_icons/") })
            // A theme with live icons off gets none of them; of damaged ones the built-in theme's stay.
            val (off, offConfig) = made("<IconTransform>\n</IconTransform>\n")
            assertTrue(off.none { it.startsWith("layer_animating_icons/") } && "fancy_icons/com.cal/manifest.xml" in off)
            assertFalse(HyperOsIcons.isOn("UseDynamicIcon", offConfig))
            val (damaged, _) = made(on, byteArrayOf(1, 2, 3))
            assertEquals(listOf("layer_animating_icons/com.more/config.xml"), damaged.filter { it.startsWith("layer_animating_icons/") })
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun zipOf(file: File, vararg names: String): File = file.also {
        ZipOutputStream(it.outputStream()).use { z ->
            for (n in names) {
                z.putNextEntry(ZipEntry(n))
                z.write(7)
                z.closeEntry()
            }
        }
    }

    /** The launcher asks for Security's and Theme Store's icons under the names of their second apps first, which have no entry on Chinese builds. */
    @Test
    fun anIconGoesUnderTheNameTheLauncherAsksForFirst() {
        val live = HyperOsLive.Live.Still(a)
        val icons = HyperOsIcons.Icons(
            mapOf("com.miui.securitymanager" to a, "com.miui.themestore" to b, "com.x" to b), setOf("com.miui.securitymanager", "com.miui.themestore", "com.x"),
            setOf("com.miui.securitymanager", "com.miui.themestore", "com.x"), darks = mapOf("com.miui.securitymanager" to b),
            lives = mapOf("com.miui.securitymanager" to live),
        )
        val none = setOf("com.miui.securitymanager", "com.miui.themestore", "com.x")
        assertEquals(setOf("com.miui.securitycenter", "com.android.thememanager"), HyperOsIcons.aliasesReplaced(icons.files.keys, none))
        val out = HyperOsIcons.run { icons.withAliases(none) }
        assertArrayEquals(a, out.files["com.miui.securitycenter"])
        assertArrayEquals(b, out.darks["com.miui.securitycenter"])
        assertTrue(out.lives["com.miui.securitycenter"] === live)
        assertArrayEquals(b, out.files["com.android.thememanager"])
        // (Where the second app is in the launcher as well, its icon is its own, also while it is left to the theme.)
        val both = none + "com.miui.securitycenter"
        assertEquals(setOf("com.android.thememanager"), HyperOsIcons.aliasesReplaced(icons.files.keys, both))
        assertFalse("com.miui.securitycenter" in HyperOsIcons.run { icons.withAliases(both) }.files)
        assertFalse("com.miui.securitycenter" in HyperOsIcons.run { icons.withAliases(both) }.darks)
    }

    @Test
    fun appsOfOtherProfilesAloneGetIconsToo() {
        val own = listOf("com.x" to "com.x.A", "com.y" to "com.y.Main")
        val there = listOf(
            // (In both; another entry of an app that is here; an app of the work profile alone, listed for a clone as well; one without an entry.)
            "com.x" to "com.x.A", "com.x" to "com.x.B", "com.work" to "com.work.Main", "com.work" to "com.work.Main",
            "com.none" to "android.app.AppDetailsActivity",
        )
        assertEquals(listOf("com.x" to "com.x.B", "com.work" to "com.work.Main"), HyperOsIcons.missing(own, there) { it })
        assertEquals(emptyList<Pair<String, String>>(), HyperOsIcons.missing(own, own) { it })
    }

    @Test
    fun darkModesIconsTakeThePlaceOfTheOthers() {
        val day = HyperOsLive.Live.Still(byteArrayOf(1))
        val night = HyperOsLive.Live.Still(byteArrayOf(2))
        val icons = HyperOsIcons.Icons(
            mapOf("com.a" to byteArrayOf(1), "com.b" to byteArrayOf(3)), setOf("com.a", "com.b"), setOf("com.a", "com.b"),
            darks = mapOf("com.a" to byteArrayOf(2)), lives = mapOf("com.a" to day, "com.b" to day), darkLives = mapOf("com.a" to night),
        )
        val dark = icons.inDark()
        assertArrayEquals(byteArrayOf(2), dark.files.getValue("com.a"))
        assertArrayEquals(byteArrayOf(3), dark.files.getValue("com.b"))
        assertTrue(dark.lives.getValue("com.a") === night && dark.lives.getValue("com.b") === day)
        assertTrue(dark.darks.isEmpty() && dark.darkLives.isEmpty())
        assertEquals(icons.replaced, dark.replaced)
        assertEquals(icons.packages, dark.packages)
    }

    @Test
    fun iconsAreWrittenAgainOnlyForWhatChangesThem() {
        fun hash(day: Int, dark: Boolean, dayIcons: Boolean, modeIcons: Boolean) = HyperOsIcons.Inputs("x", day, dark).hash(dayIcons, modeIcons)
        assertEquals(hash(1, dark = false, dayIcons = false, modeIcons = false), hash(2, dark = true, dayIcons = false, modeIcons = false))
        assertTrue(hash(1, dark = false, dayIcons = true, modeIcons = true) != hash(2, dark = false, dayIcons = true, modeIcons = true))
        assertTrue(hash(1, dark = false, dayIcons = true, modeIcons = true) != hash(1, dark = true, dayIcons = true, modeIcons = true))
    }

    @Test
    fun onlyTheAppsOnTheHomeScreenAndTheirVersionsCount() {
        val versions = mapOf("com.x" to "1 100", "com.y" to "7 200")
        fun text(vararg entries: Pair<String, String>, v: Map<String, String> = versions) = HyperOsIcons.appsText(entries.toList()) { v[it].orEmpty() }
        val now = text("com.x" to "com.x.A", "com.x" to "com.x.B", "com.y" to "com.y.Main")
        // (The order the system lists them in, by name in the phone's language, changes nothing.)
        assertEquals(now, text("com.y" to "com.y.Main", "com.x" to "com.x.B", "com.x" to "com.x.A"))
        assertTrue(now != text("com.x" to "com.x.A", "com.y" to "com.y.Main"))
        assertTrue(now != text("com.x" to "com.x.A", "com.x" to "com.x.B"))
        assertTrue(now != text("com.x" to "com.x.A", "com.x" to "com.x.B", "com.y" to "com.y.Main", v = versions + ("com.y" to "7 201")))
        assertTrue(now != text("com.x" to "com.x.A", "com.x" to "com.x.B", "com.y" to "com.y.Main", v = versions + ("com.x" to "2 100")))
    }

    @Test
    fun theSameIconsGiveTheSameFile() {
        val dir = createTempDir()
        val zone = java.util.TimeZone.getDefault()
        try {
            val base = File(dir, "base")
            ZipOutputStream(base.outputStream()).use { z ->
                for (name in listOf("res/", "res/drawable-xxhdpi/com.keep.png", "fancy_icons/com.a/manifest.xml")) {
                    z.putNextEntry(ZipEntry(name))
                    if (!name.endsWith("/")) z.write(a)
                    z.closeEntry()
                }
            }
            val pictures = mapOf("com.b" to b, "com.a" to a, "com.c" to b)
            val still = HyperOsLive.Live.Still(a)
            fun made(name: String, names: List<String>, zoneId: String): ByteArray {
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zoneId))
                val out = File(dir, name)
                fun <V> inOrder(m: Map<String, V>) = LinkedHashMap<String, V>().also { for (n in names) it[n] = m.getValue(n) }
                HyperOsIcons.merge(
                    base, HyperOsIcons.Icons(inOrder(pictures), names.toSet(), names.toSet(), inOrder(pictures), inOrder(pictures.mapValues { still }), inOrder(pictures.mapValues { still })),
                    out, fit = ::fit,
                )
                return out.readBytes()
            }
            val first = made("1", listOf("com.a", "com.b", "com.c"), "Asia/Tokyo")
            assertArrayEquals(first, made("2", listOf("com.c", "com.a", "com.b"), "America/New_York"))
        } finally {
            java.util.TimeZone.setDefault(zone)
            dir.deleteRecursively()
        }
    }

    @Test
    fun packRefreshJobLeavesJobsForDarkMode() {
        val hour = 3600_000L
        // (UsageStatsManager's buckets: active 10, working set 20, frequent 30, rare 40.)
        assertEquals(3 * hour, HyperOsIconsJob.refreshPeriod(icons = true, days = false, bucket = 10))
        assertEquals(3 * hour, HyperOsIconsJob.refreshPeriod(icons = true, days = false, bucket = 20))
        assertEquals(24 * hour, HyperOsIconsJob.refreshPeriod(icons = true, days = false, bucket = 30))
        assertEquals(24 * hour, HyperOsIconsJob.refreshPeriod(icons = true, days = false, bucket = 40))
        // (The job after midnight does its work.)
        assertEquals(7 * 24 * hour, HyperOsIconsJob.refreshPeriod(icons = true, days = true, bucket = 40))
        assertEquals(3 * hour, HyperOsIconsJob.refreshPeriod(icons = true, days = true, bucket = 10))
        assertEquals(6 * hour, HyperOsIconsJob.refreshPeriod(icons = false, days = false, bucket = 40, module = true))
        assertEquals(3 * hour, HyperOsIconsJob.refreshPeriod(icons = false, days = false, bucket = 40, module = false))
    }

    @Test
    fun theDaysIconsAreDrawnJustAfterMidnight() {
        val minute = 60_000L
        val tokyo = java.time.ZoneId.of("Asia/Tokyo")
        assertEquals(minute + minute, HyperOsIconsJob.untilTomorrow(java.time.ZonedDateTime.of(2026, 12, 29, 23, 59, 0, 0, tokyo)))
        assertEquals(24 * 60 * minute + minute, HyperOsIconsJob.untilTomorrow(java.time.ZonedDateTime.of(2026, 12, 29, 0, 0, 0, 0, tokyo)))
        // (Clocks go back an hour that day.)
        val berlin = java.time.ZoneId.of("Europe/Berlin")
        assertEquals(25 * 60 * minute + minute, HyperOsIconsJob.untilTomorrow(java.time.ZonedDateTime.of(2026, 10, 25, 0, 0, 0, 0, berlin)))
    }

    @Test
    fun liveEntriesAreValidXml() {
        val p = byteArrayOf(1)
        val hands = listOf(HyperOsLive.Hand(p, false, 175.5f, 100f, 300f), HyperOsLive.Hand(p, true, 175.5f, 175.5f, 60f))
        val clock = HyperOsLive.Live.Clock(p, hands, p)
        val parser = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
        for (form in HyperOsLive.Form.entries) {
            val e = HyperOsLive.entries("com.c", clock, form, ::fit)
            for ((n, bytes) in e) if (n.endsWith(".xml")) parser.parse(bytes.inputStream())
        }
        val whole = HyperOsLive.entries("com.c", clock, HyperOsLive.Form.FANCY, ::fit)
        val hand = String(whole.getValue("fancy_icons/com.c/manifest.xml"))
        assertTrue(hand.contains("rotation=\"#hour12 * 30 + #minute / 2 - 300\""))
        assertTrue(hand.contains("rotation=\"#minute * 6 - 60\""))
        assertTrue(hand.contains("pivotX=\"175.50\"") && hand.contains("pivotY=\"100\""))
        assertArrayEquals(fit(p), whole.getValue("fancy_icons/com.c/hand0.png"))
        assertTrue(HyperOsLive.entries("com.c", clock, HyperOsLive.Form.LAYERED, ::fit).isEmpty())
        assertEquals(
            mapOf("com.c" to setOf(HyperOsLive.Form.FANCY), "com.d" to setOf(HyperOsLive.Form.LAYERED)),
            HyperOsLive.named(whole.keys.asSequence() + sequenceOf("res/drawable-xxhdpi/com.c.png", "layer_animating_icons/../x", "layer_animating_icons/com.d/config.xml")),
        )
    }

    @Test
    fun aCalendarsTextsKeepTheirPlaceInTheIcon() {
        val text = HyperOsLive.Live.TextCalendar(byteArrayOf(1), 0xFF102030.toInt(), 0x80405060.toInt(), byteArrayOf(2))
        // (Half as large again as the built-in theme's in a layer, whose middle two thirds show.)
        val whole = String(HyperOsLive.entries("com.c", text, HyperOsLive.Form.FANCY, ::fit).getValue("fancy_icons/com.c/manifest.xml"))
        assertTrue(whole.contains("+ 27\"") && whole.contains("size=\"225\"") && whole.contains("#102030"))
        assertTrue(whole.contains("- 108\"") && whole.contains("size=\"66\"") && whole.contains("min(1,285/") && whole.contains("#80405060"))
        // At the app's glyph size, about the middle.
        val small = HyperOsLive.Live.TextCalendar(byteArrayOf(1), 0, 0, byteArrayOf(2), 0.5f)
        val half = String(HyperOsLive.entries("com.c", small, HyperOsLive.Form.FANCY, ::fit).getValue("fancy_icons/com.c/manifest.xml"))
        assertTrue(half.contains("+ 13.50\"") && half.contains("size=\"112.50\""))
    }

    @Test
    fun itsOwnLiveIconsAreReadBack() {
        fun png(side: Int) = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52,
            0, 0, (side shr 8).toByte(), side.toByte(), 0, 0, (side shr 8).toByte(), side.toByte(), 8, 6, 0, 0, 0, 0, 0, 0)
        val p = png(HyperOsLive.SIZE)
        val clock = HyperOsLive.Live.Clock(p, listOf(HyperOsLive.Hand(p, false, 175.5f, 175.5f, 300f), HyperOsLive.Hand(p, true, 175.5f, 175.5f, 0f)), p)
        val days = HyperOsLive.Live.Calendar(List(31) { p }, p)
        val drawn = ArrayList<Pair<Int, Double>>()
        val pictures = object : HwtTheme.Pictures {
            override fun flat(foreground: ByteArray?, background: ByteArray?): ByteArray? = null
            override fun square(hand: ByteArray): ByteArray = hand
            override fun fallback(backs: List<ByteArray>, mask: ByteArray?, border: ByteArray?): HwtTheme.Fallback? = null
            override fun plate(plate: ByteArray, mask: ByteArray?, upon: ByteArray?): ByteArray? = null
            override fun drawn(width: Int, height: Int, layers: List<HwtTheme.Layer>): ByteArray =
                png(width).also { layers.forEach { l -> drawn += width to l.left } }
        }
        val dir = createTempDir()
        try {
            for (form in listOf(HyperOsLive.Form.FANCY, HyperOsLive.Form.ANIMATING)) {
                val theme = File(dir, "theme.mtz")
                val module = java.io.ByteArrayOutputStream()
                ZipOutputStream(module).use { z ->
                    val files = HyperOsLive.entries("com.clock", clock, form) { b -> b } + HyperOsLive.entries("com.cal", days, form) { b -> b }
                    for ((n, b) in files + ("res/drawable-xxhdpi/com.x.png" to p)) {
                        z.putNextEntry(ZipEntry(n))
                        z.write(b)
                        z.closeEntry()
                    }
                }
                ZipOutputStream(theme.outputStream()).use { z ->
                    z.putNextEntry(ZipEntry("icons"))
                    z.write(module.toByteArray())
                    z.closeEntry()
                }
                drawn.clear()
                val out = java.io.ByteArrayOutputStream()
                ZipFile(theme).use { ForeignTheme.toHwt(it, ForeignTheme.Kind.HYPEROS, out, 64L shl 20, dir, pictures) }
                // The clock's face, hands and layers, and the calendar's background and 31 days: all as they show.
                assertEquals(setOf(HyperOsLive.SIZE to 0.0), drawn.toSet())
                assertTrue(drawn.size > 31)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Stands in for the picture fitted to the canvas: marked, so a test tells. */
    private fun fit(png: ByteArray): ByteArray = png + 98

    @Test
    fun markMatchesThemeGuard() {
        val guard = File("src/main/java/moe/shiomi/hometint/hook/ThemeGuard.java").readText()
        assertTrue(guard.contains("MARK = \"${HyperOsIcons.MARK}\""))
    }

    /** New apps are told of only while HomeTint's icons are in place: by the record it keeps then. */
    @Test
    fun theRecordIsWhereTheModuleLooks() {
        val guard = File("src/main/java/moe/shiomi/hometint/hook/ThemeGuard.java").readText()
        val record = Regex("RECORD = \"(.*)/icons\\.sha256\"").find(guard)!!.groupValues[1]
        assertTrue(HyperOsIcons.INSTALL.contains("record\n") && HyperOsIcons.READ_STATE.contains("S=$record\n"))
    }

    private fun createTempDir(): File = kotlin.io.path.createTempDirectory("hyperos").toFile()
}
