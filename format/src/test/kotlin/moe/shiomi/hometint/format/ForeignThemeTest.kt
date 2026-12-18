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

/** HyperOS (.mtz), OriginOS (.itz) and ColorOS (.ctd) themes, rewritten as Huawei themes and read from there as libraries. */
class ForeignThemeTest {
    private val dir: File = Files.createTempDirectory("foreign").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun png(side: Int = 192) = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52,
        0, 0, (side shr 8).toByte(), side.toByte(), 0, 0, (side shr 8).toByte(), side.toByte(), 8, 6, 0, 0, 0, 0, 0, 0)

    private fun zipBytes(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }

    private fun file(entries: List<Pair<String, ByteArray>>) = File.createTempFile("theme", ".zip", dir).apply { writeBytes(zipBytes(entries)) }

    /** [f] as a Huawei theme, then as a library: the icons module's names and the library's icons. */
    private fun convert(f: File): Pair<List<String>, LibraryZip.Scan> {
        val hwt = File.createTempFile("hwt", ".hwt", dir)
        ZipFile(f).use { z ->
            val kind = ForeignTheme.kindOf(z)!!
            hwt.outputStream().use { ForeignTheme.toHwt(z, kind, it, 64L shl 20, File(dir, "tmp")) }
        }
        val names = ZipFile(hwt).use { z -> HwtTheme.icons(z, 64L shl 20) }
        val lib = File.createTempFile("lib", ".zip", dir)
        ZipFile(hwt).use { z -> lib.outputStream().use { HwtTheme.toLibrary(z, it, 64L shl 20, { null }) } }
        return names to ZipFile(lib).use { z -> LibraryZip.scan(z) { e -> z.getInputStream(e).use(ImageHeader::usable) } }
    }

    private val miui = """<?xml version="1.0" encoding="UTF-8"?>
        <theme><title>Pure</title><designer>D</designer><author>A</author><version>1.0.2</version><description>Clean</description></theme>""".toByteArray()

    @Test
    fun hyperOsIconsTakeTheLargestDensityAndNames() {
        val f = file(listOf(
            "description.xml" to miui,
            "icons" to zipBytes(listOf(
                "transform_config.xml" to "<IconTransform/>".toByteArray(),
                "res/drawable-xhdpi/com.a.png" to png(96),
                "res/drawable-xxhdpi/com.a.png" to png(144),
                "res/drawable-sw720dp-xxhdpi/com.a.png" to png(100),
                "res/drawable-xxhdpi/com.b#com.b.Main.png" to png(),
                "res/drawable-xxhdpi/com.c#.Start.png" to png(),
                "res/drawable-xxhdpi/com.android.gallery.png" to png(),
                "res/drawable-xxhdpi/icon_mask.png" to png(),
                "nightmode/res/drawable-xxhdpi/com.d.png" to png(),
                "res/drawable-xxhdpi/not a name.png" to png(),
            )),
            "dynamicicons" to zipBytes(listOf(
                "layer_animating_icons/com.android.calendar/0/fancy/bg.png" to png(),
                "layer_animating_icons/com.android.deskclock/0/quiet/quietImage.png" to png(),
            )),
        ))
        ZipFile(f).use { assertEquals(ForeignTheme.Kind.HYPEROS, ForeignTheme.kindOf(it)) }
        val (names, lib) = convert(f)
        assertEquals(setOf("com.a", "com.b.Main", "com.c.Start", "com.android.gallery", "com.miui.gallery", "com.android.deskclock"), names.toSet())
        assertEquals("Pure", lib.info.name)
        assertEquals("1.0.2", lib.info.version)
    }

    @Test
    fun originOsIconsAndDescription() {
        val vivo = """<?xml version="1.0" encoding="utf-8"?>
            <theme><version><![CDATA[3.0.0]]></version>
            <titles><title locale="zh_CN"><![CDATA[默认版]]></title><title locale="en_US"><![CDATA[Default]]></title></titles>
            <authors><author locale="zh_CN"><![CDATA[vivo]]></author></authors></theme>""".toByteArray()
        val f = file(listOf(
            "description.xml" to vivo,
            "icons/com.a.png" to png(),
            "icons/com.a_1x1.png" to png(),
            "icons/com.b.ui.Main.png" to png(),
            "launcher/icon_mask.png" to png(),
            "launcher/icon_bg.png" to png(),
            "themeicon/icons.zip" to zipBytes(listOf("com.c.png" to png(), "com.a.png" to png(10))),
        ))
        ZipFile(f).use { assertEquals(ForeignTheme.Kind.ORIGINOS, ForeignTheme.kindOf(it)) }
        val d = ForeignTheme.description(vivo)
        assertEquals("Default", d.title)
        assertEquals("默认版", d.titleCn)
        assertEquals("vivo", d.author)
        assertEquals("3.0.0", d.version)
        val (names, _) = convert(f)
        assertEquals(setOf("com.a", "com.b.ui.Main", "com.c"), names.toSet())
    }

    @Test
    fun colorOsStoreThemeReadsItsIconsModule() {
        val allApps = """<?xml version="1.0" encoding="UTF-8"?>
            <iconinfo>
                <icon name="ic_launcher_calc.png"  package="com.android.calculator2"/>
                <icon name="ic_launcher_calc.png" package="com.coloros.calculator"/>
                <icon package="com.a" name="a.png"/>
                <icon name="../x.png" package="com.b"/>
                <icon name="missing.png" package="com.c"/>
            </iconinfo>""".toByteArray()
        val info = "<OppoSmartPhoneThemeInfo><Author>OPPO</Author><Summary>默认版</Summary><VersionName>6.0.0</VersionName></OppoSmartPhoneThemeInfo>".toByteArray()
        val f = file(listOf(
            "resources/wallpaper" to ByteArray(64) { it.toByte() },
            "resources/icons" to zipBytes(listOf(
                "allApps.xml" to allApps,
                "res/drawable-xxhdpi/ic_launcher_calc.png" to png(),
                "res/drawable-xhdpi/a.png" to png(),
            )),
            "descriptions/icons.json" to "{}".toByteArray(),
            "themeInfo.xml" to info,
        ))
        ZipFile(f).use { assertEquals(ForeignTheme.Kind.COLOROS, ForeignTheme.kindOf(it)) }
        val (names, lib) = convert(f)
        assertEquals(setOf("com.android.calculator2", "com.coloros.calculator", "com.a"), names.toSet())
        assertEquals("默认版", lib.info.name)
        assertEquals("6.0.0", lib.info.version)
    }

    @Test
    fun paidColorOsThemeHasNoIcons() {
        val f = file(listOf("resources/icons" to ByteArray(512) { (it * 7).toByte() }, "descriptions/icons.json" to "{}".toByteArray()))
        ZipFile(f).use { z ->
            assertEquals(ForeignTheme.Kind.COLOROS, ForeignTheme.kindOf(z))
            val e = assertThrows(ForeignTheme.EmptyException::class.java) {
                ByteArrayOutputStream().use { ForeignTheme.toHwt(z, ForeignTheme.Kind.COLOROS, it, 64L shl 20, File(dir, "tmp")) }
            }
            assertTrue(e.locked)
        }
    }

    @Test
    fun huaweiThemesAndLibrariesAreNotForeign() {
        val hw = file(listOf("description.xml" to "<HwTheme><title>T</title></HwTheme>".toByteArray(), "icons" to zipBytes(listOf("com.a.png" to png()))))
        ZipFile(hw).use { assertNull(ForeignTheme.kindOf(it)) }
        val lib = file(listOf(LibraryZip.INFO to "{}".toByteArray(), "description.xml" to miui, "icons" to ByteArray(4)))
        ZipFile(lib).use { assertNull(ForeignTheme.kindOf(it)) }
    }

    @Test
    fun themeWithoutIconsIsRefused() {
        val f = file(listOf("description.xml" to miui, "icons" to zipBytes(listOf("transform_config.xml" to ByteArray(3)))))
        ZipFile(f).use { z ->
            assertThrows(ForeignTheme.EmptyException::class.java) {
                ByteArrayOutputStream().use { ForeignTheme.toHwt(z, ForeignTheme.Kind.HYPEROS, it, 64L shl 20, File(dir, "tmp")) }
            }
        }
        assertTrue(File(dir, "tmp").listFiles().orEmpty().isEmpty())
    }

    /** [f]'s index and what it is, read as the themes page reads a document (its directory and small entries only). */
    private fun identify(f: File): ForeignTheme.Identity? = Files.newByteChannel(f.toPath()).use { c ->
        val index = ZipIndex.read(c) ?: return null
        ForeignTheme.identify(index.names) { n, max -> index.read(n, max) }
    }

    @Test
    fun identifiesEachSystemFromItsIndex() {
        val mtz = file(listOf("description.xml" to miui, "icons" to zipBytes(listOf("res/drawable-xxhdpi/com.a.png" to png())),
            "preview/preview_launcher_0.jpg" to png(), "preview/preview_cover_0.jpg" to png()))
        identify(mtz)!!.let {
            assertEquals(ForeignTheme.System.HYPEROS, it.system)
            assertEquals("Pure", it.description.title)
            assertEquals("preview/preview_cover_0.jpg", it.cover)
        }
        val ctd = file(listOf("themeInfo.xml" to "<OppoSmartPhoneThemeInfo><Summary>Sea</Summary><Author>B</Author></OppoSmartPhoneThemeInfo>".toByteArray(),
            "resources/icons" to zipBytes(listOf("allApps.xml" to "<x/>".toByteArray())), "previews/a.jpg" to png()))
        identify(ctd)!!.let {
            assertEquals(ForeignTheme.System.COLOROS, it.system)
            assertEquals("Sea", it.description.title)
            assertEquals("previews/a.jpg", it.cover)
        }
        val itz = file(listOf("description.xml" to "<theme><titles><title locale=\"en_US\"><![CDATA[Leaf]]></title></titles></theme>".toByteArray(),
            "icons/com.a.png" to png()))
        assertEquals(ForeignTheme.System.ORIGINOS, identify(itz)!!.system)
        val hwt = file(listOf("description.xml" to "<HwTheme><title>H</title></HwTheme>".toByteArray(), "icons" to zipBytes(listOf("com.a.png" to png()))))
        identify(hwt)!!.let {
            assertEquals(ForeignTheme.System.HUAWEI, it.system)
            assertEquals("H", it.description.title)
        }
        val apk = file(listOf("AndroidManifest.xml" to byteArrayOf(0), "assets/themes.json" to "{\"header\":{\"title\":\"Night \\\"Sky\\\"\",\"x\":1}}".toByteArray()))
        identify(apk)!!.let {
            assertEquals(ForeignTheme.System.ONEUI, it.system)
            assertEquals("Night \"Sky\"", it.description.title)
        }
        // A library, or a zip that is no theme: nothing.
        assertNull(identify(file(listOf(LibraryZip.INFO to "{}".toByteArray()))))
        assertNull(identify(file(listOf("a.txt" to "x".toByteArray()))))
        // Not a zip at all.
        assertNull(identify(File.createTempFile("not-zip", ".bin", dir).apply { writeBytes(ByteArray(100) { 1 }) }))
    }
}
