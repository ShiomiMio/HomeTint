// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Huawei / Honor themes: read as a library of colour icons (names told apart as packages and activities, the
 * description read as text, the icons module within the limits a library has) and written back with every entry the
 * theme managers look for.
 */
class HwtThemeTest {
    private val dir: File = Files.createTempDirectory("hwt").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** The first bytes of a PNG of [side] px (all a reader looks at before decoding), [pad] bytes more after them. */
    private fun png(side: Int = 192, pad: Int = 0) = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52,
        0, 0, (side shr 8).toByte(), side.toByte(), 0, 0, (side shr 8).toByte(), side.toByte(), 8, 6, 0, 0, 0, 0, 0, 0) + ByteArray(pad)

    /** A PNG header [w] by [h] px: a clock's hand as Huawei's themes have it, a strip as tall as the clock. */
    private fun strip(w: Int, h: Int) = png(h).also { it[18] = (w shr 8).toByte(); it[19] = w.toByte() }

    private fun zipBytes(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }

    private fun file(bytes: ByteArray) = File.createTempFile("theme", ".hwt", dir).apply { writeBytes(bytes) }

    private val description = """
        ﻿<?xml version="1.0" encoding="UTF-8"?>
        <HwTheme>
            <title>DarkClean</title>
            <title-cn>暗干净</title-cn>
            <author>Lizard &amp; Co</author>
            <designer>Someone</designer>
            <screen>FHD</screen>
            <version>10.1.100</version>
            <briefinfo><![CDATA[简单 <干净>]]></briefinfo>
        </HwTheme>
    """.trimIndent().toByteArray()

    private fun theme(icons: List<Pair<String, ByteArray>>, desc: ByteArray = description) = file(zipBytes(listOf(
        "description.xml" to desc,
        "icons" to zipBytes(icons),
        "preview/cover.jpg" to ByteArray(10),
    )))

    @Test
    fun whatAThemeWrittenHereSaysForNoOneIsLeftOutOfItsLibrary() {
        fun info(author: String, designer: String) = scan(libraryOf(theme(listOf("com.a.png" to png()),
            "<HwTheme><title>T</title><author>$author</author><designer>$designer</designer></HwTheme>".toByteArray())).second).info
        // A library naming no one, written as a theme and read back: still no one.
        assertEquals("" to "", info(HwtTheme.WRITER, HwtTheme.WRITER).let { it.author to it.designer })
        // An author written as the designer too, read back: the author alone.
        assertEquals("A" to "", info("A", "A").let { it.author to it.designer })
        assertEquals("A" to "B", info("A", "B").let { it.author to it.designer })
        // A library naming a designer alone: the designer alone again.
        assertEquals("" to "B", info(HwtTheme.WRITER, "B").let { it.author to it.designer })
        // A theme naming no author: its designer as the library's author.
        assertEquals("B" to "", info("", "B").let { it.author to it.designer })
    }

    private fun libraryOf(f: File, installed: (String) -> String? = { null }): Pair<HwtTheme.Converted, File> {
        val out = File.createTempFile("lib", ".zip", dir)
        val c = ZipFile(f).use { z -> out.outputStream().use { HwtTheme.toLibrary(z, it, 64L shl 20, installed) } }
        return c to out
    }

    private fun scan(f: File) = ZipFile(f).use { z -> LibraryZip.scan(z) { e -> z.getInputStream(e).use(ImageHeader::usable) } }

    @Test
    fun descriptionIsReadAsText() {
        val d = HwtTheme.description(description)
        assertEquals("DarkClean", d.title)
        assertEquals("暗干净", d.titleCn)
        assertEquals("Lizard & Co", d.author)
        assertEquals("10.1.100", d.version)
        assertEquals("简单 <干净>", d.brief)
    }

    @Test
    fun entitiesDeclaredInTheDescriptionAreNotFollowed() {
        val d = HwtTheme.description("""<!DOCTYPE t [<!ENTITY a SYSTEM "file:///etc/passwd">]><HwTheme><title>&a;x</title></HwTheme>""".toByteArray())
        assertEquals("&a;x", d.title)
        assertEquals("", d.author)
    }

    @Test
    fun utf16DescriptionsAreRead() {
        val text = "<HwTheme><title>主题</title></HwTheme>"
        assertEquals("主题", HwtTheme.description(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)).title)
    }

    @Test
    fun aDescriptionInTheCharsetItDeclaresIsRead() {
        val gbk = java.nio.charset.Charset.forName("GBK")
        fun of(declared: String, bytes: java.nio.charset.Charset) =
            HwtTheme.description("<?xml version=\"1.0\" encoding=\"$declared\"?><HwTheme><title>主题</title></HwTheme>".toByteArray(bytes)).title
        assertEquals("主题", of("GBK", gbk))
        assertEquals("主题", of("UTF-8", Charsets.UTF_8))
        // Declared wrongly: what the bytes are counts.
        assertEquals("主题", of("UTF-16", Charsets.UTF_8))
        assertEquals("主题", of("no-such-charset", Charsets.UTF_8))
    }

    @Test
    fun themesAreToldFromLibraries() {
        assertTrue(ZipFile(theme(listOf("com.a.png" to png()))).use(HwtTheme::isTheme))
        // The icons module as a folder.
        assertTrue(ZipFile(file(zipBytes(listOf("description.xml" to description, "icons/com.a.png" to png())))).use(HwtTheme::isTheme))
        assertFalse(ZipFile(file(zipBytes(listOf("hometint-library.json" to "{}".toByteArray(), "com.a/icon.png" to png())))).use(HwtTheme::isTheme))
        assertFalse(ZipFile(file(zipBytes(listOf("description.xml" to description)))).use(HwtTheme::isTheme))
        // A library with an "icons" folder of its own (and a file named like a theme's) stays a library.
        assertFalse(ZipFile(file(zipBytes(listOf("hometint-library.json" to "{}".toByteArray(), "description.xml" to description,
            "icons/a.png" to png())))).use(HwtTheme::isTheme))
    }

    @Test
    fun iconsBecomeColourIconsOfTheirApps() {
        val f = theme(listOf(
            "com.tencent.mm.png" to png(),
            "com.huawei.android.FMRadio.png" to png(),
            // An activity of an app installed here, and of one that isn't.
            "com.android.stk.png" to png(),
            "com.android.stk.StkLauncherActivity.png" to png(),
            "com.android.stk.StkLauncherActivity2.png" to png(),
            "com.android.contacts.activities.DialtactsActivity.png" to png(),
            // The theme's own assets, other folders, and what isn't an image.
            "icon_mask.png" to png(),
            "icon_background_01.png" to png(),
            "dynamic_icons/com.huawei.android.totemweather/a.png" to png(),
            "com.bad.png" to "not a picture".toByteArray(),
            "com.small.png" to png(side = 8),
            "readme.txt" to "x".toByteArray(),
        ))
        val installed = mapOf(
            "com.tencent.mm" to "com.tencent.mm",
            "com.android.stk.StkLauncherActivity" to "com.android.stk/com.android.stk.StkLauncherActivity",
        )
        val (c, lib) = libraryOf(f) { installed[it] }
        val s = scan(lib)
        assertEquals("DarkClean", s.info.name)
        assertEquals("Lizard & Co", s.info.author)
        assertEquals("10.1.100", s.info.version)
        assertEquals("简单 <干净>", s.info.description)
        assertEquals("暗干净", s.info.translations["zh"]?.name)
        val targets = s.items.map { it.kind to LibraryZip.appOf(it) }
        assertEquals(listOf(
            LibraryZip.Kind.COLOR to "com.tencent.mm",
            LibraryZip.Kind.COLOR to "com.huawei.android.FMRadio",
            LibraryZip.Kind.COLOR to "com.android.stk",
            LibraryZip.Kind.COLOR to "com.android.stk/com.android.stk.StkLauncherActivity",
            // (Not here, but an entry point of a package the theme has an icon for.)
            LibraryZip.Kind.COLOR to "com.android.stk/com.android.stk.StkLauncherActivity2",
            // (A weather icon's picture, kept but not an icon: §2.11.)
            LibraryZip.Kind.DYNAMIC to null,
        ), targets)
        assertEquals(5, c.icons)
        // Dialtacts: an activity of an app not here, its package not in the theme.
        assertEquals(1, c.skipped)
    }

    @Test
    fun aNameGivenTwiceCountsOnce() {
        // (The same name in another case: a zip tool refuses one name twice.)
        val (c, lib) = libraryOf(theme(listOf("com.a.png" to png(), "com.a.PNG" to png(side = 64))))
        assertEquals(1, c.icons)
        assertEquals(1, scan(lib).items.size)
    }

    @Test
    fun theIconsModuleKeepsALibrarysLimits() {
        // Past the budget: refused, not cut short.
        val big = theme(listOf("com.a.png" to png(pad = 600_000), "com.b.png" to png(pad = 600_000)))
        assertThrows(HwtTheme.TooLargeException::class.java) {
            ZipFile(big).use { z -> HwtTheme.icons(z, 1_000_000) }
        }
        // One picture past a library's own limit: left out.
        val one = theme(listOf("com.a.png" to png(pad = LibraryZip.MAX_ENTRY_BYTES), "com.b.png" to png()))
        assertEquals(listOf("com.b"), ZipFile(one).use { z -> HwtTheme.icons(z, 64L shl 20) })
        // Files skipped in the module count too (getting past them inflates them).
        val junk = theme(listOf("readme.txt" to ByteArray(900_000), "com.a.png" to png(pad = 200_000)))
        assertThrows(HwtTheme.TooLargeException::class.java) {
            ZipFile(junk).use { z -> HwtTheme.icons(z, 1_000_000) }
        }
        // And folders (an entry with data is inflated all the same).
        val folder = theme(listOf("x/" to ByteArray(900_000), "com.a.png" to png(pad = 200_000)))
        assertThrows(HwtTheme.TooLargeException::class.java) {
            ZipFile(folder).use { z -> HwtTheme.icons(z, 1_000_000) }
        }
        // Bytes taken from the module count apart from what its entries hold: empty entries with large extra fields
        // give nothing and still cost reading.
        val module = ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { z ->
                for (i in 0 until 10) {
                    val extra = ByteArray(60_000).also { b -> b[0] = 0xFE.toByte(); b[1] = 0xCA.toByte(); b[2] = (59_996 and 0xFF).toByte(); b[3] = (59_996 shr 8).toByte() }
                    z.putNextEntry(ZipEntry("x$i.txt").apply { setExtra(extra) })
                    z.closeEntry()
                }
            }
        }.toByteArray()
        val padded = file(zipBytes(listOf("description.xml" to description, "icons" to module)))
        assertEquals(emptyList<String>(), ZipFile(padded).use { z -> HwtTheme.icons(z, 2_000_000) })
        assertThrows(HwtTheme.TooLargeException::class.java) {
            ZipFile(padded).use { z -> HwtTheme.icons(z, 200_000) }
        }
    }

    @Test
    fun namesLeavingTheModuleAreRefused() {
        val bad = theme(listOf("../com.a.png" to png(), "com.b.png" to png()))
        assertThrows(Safe.UnsafeZipException::class.java) {
            ZipFile(bad).use { z -> HwtTheme.icons(z, 64L shl 20) }
        }
    }

    @Test
    fun aDescriptionOfUnclosedTagsIsReadQuickly() {
        val text = ("<HwTheme>" + "<title> <title-cn x=\"1\"><![CDATA[".repeat(3000)).toByteArray()
        val start = System.nanoTime()
        val d = HwtTheme.description(text)
        assertEquals("", d.title)
        assertTrue((System.nanoTime() - start) < 2_000_000_000L)
        // Attributes, spaces before the end tag's ">", and a name that only starts the same.
        val ok = HwtTheme.description("<HwTheme><title-cn>中</title-cn><title lang=\"en\">A</title ><author>B</author${"\n"}></HwTheme>".toByteArray())
        assertEquals("A", ok.title)
        assertEquals("中", ok.titleCn)
        assertEquals("B", ok.author)
    }

    @Test
    fun namesAreToldApart() {
        assertEquals("com.a", HwtTheme.stemOf("com.a.png"))
        assertEquals("com.a.Main", HwtTheme.stemOf("com.a.Main.PNG"))
        assertNull(HwtTheme.stemOf("icon_mask.png"))
        assertNull(HwtTheme.stemOf("a/com.a.png"))
        assertNull(HwtTheme.stemOf("..\\com.a.png"))
        assertNull(HwtTheme.stemOf("com.a.jpg"))
        assertNull(HwtTheme.stemOf("com a.png"))
        val stems = setOf("com.a", "com.a.Second")
        assertEquals("com.a", HwtTheme.target("com.a", stems) { null })
        // (An entry point of a package the theme has an icon for, as HomeTint writes one: that package's.)
        assertEquals("com.a/com.a.Second", HwtTheme.target("com.a.Second", stems) { null })
        assertEquals("com.a/com.a.ui.MainActivity", HwtTheme.target("com.a.ui.MainActivity", stems) { null })
        assertNull(HwtTheme.target("com.b.MainActivity", stems) { null })
        assertEquals("com.a/com.a.Second", HwtTheme.target("com.a.Second", stems) { "com.a/com.a.Second" })
        // A package that adds parts to another's name is still a package (TikTok Lite beside TikTok).
        val apps = setOf("com.zhiliaoapp.musically", "com.zhiliaoapp.musically.go", "com.huawei.himovie", "com.huawei.himovie.overseas")
        assertEquals("com.zhiliaoapp.musically.go", HwtTheme.target("com.zhiliaoapp.musically.go", apps) { null })
        assertEquals("com.huawei.himovie.overseas", HwtTheme.target("com.huawei.himovie.overseas", apps) { null })
        assertEquals("com.UCMobile", HwtTheme.target("com.UCMobile", stems) { null })
    }

    @Test
    fun writtenThemesHaveWhatThemeManagersLookFor() {
        val pictures = HwtTheme.PICTURES.keys.associateWith { byteArrayOf(1, 2, 3) }
        val theme = HwtTheme.Theme(
            HwtTheme.Description(title = "Mine <1>", titleCn = "我的", author = "A", version = HwtTheme.version("v2.1"), brief = "Icons"),
            listOf("com.a.png" to png(), "com.a.Main.png" to png(), "com.a.png" to png(side = 64)),
            pictures,
        )
        val f = File(dir, "out.hwt")
        f.outputStream().use { HwtTheme.write(theme, it) }
        ZipFile(f).use { z ->
            val names = z.entries().asSequence().map { it.name }.toList()
            for (n in listOf("unlock/", "wallpaper/", "preview/", "description.xml", "unlock/theme.xml", "icons") + HwtTheme.PICTURES.keys) {
                assertTrue(n, n in names)
            }
            assertTrue(z.getEntry("preview/").isDirectory)
            val d = HwtTheme.description(z.getInputStream(z.getEntry("description.xml")).readBytes())
            assertEquals("Mine <1>", d.title)
            assertEquals("我的", d.titleCn)
            // (The theme engine's version, not the library's; no screen.)
            assertEquals(HwtTheme.THEME_VERSION, d.version)
            val xml = String(z.getInputStream(z.getEntry("description.xml")).readBytes())
            assertFalse(xml.contains("<screen>"))
            // (The description as Huawei's theme app reads it and as Honor's does.)
            assertTrue(xml.contains("<briefinfo>Icons</briefinfo>") && xml.contains("<briefInfo>Icons</briefInfo>"))
            assertEquals("Icons", d.brief)
            // The lock screen as every official theme of both has it.
            val unlock = String(z.getInputStream(z.getEntry("unlock/theme.xml")).readBytes())
            assertTrue(unlock.contains("style=\"magazine\"") && unlock.contains("wallpaper=\"unlock_wallpaper_0.jpg\""))
            // Previews first, the description next to the icons at the end.
            assertEquals("preview/", names.first())
            assertEquals(listOf("description.xml", "icons"), names.takeLast(2))
            val module = z.getInputStream(z.getEntry("icons")).readBytes()
            val inner = ZipInputStream(module.inputStream()).use { i ->
                generateSequence { i.nextEntry }.map { it.name }.toList()
            }
            assertEquals(listOf("com.a.png", "com.a.Main.png"), inner)
            assertTrue(HwtTheme.isTheme(z))
            assertFullHeaders(module)
        }
        assertFullHeaders(f.readBytes())
        // Read back as a library.
        val (c, _) = libraryOf(f) { if (it == "com.a.Main") "com.a/com.a.Main" else null }
        assertEquals(2, c.icons)
    }

    /** Honor's description ("briefInfo") is read as Huawei's ("briefinfo"). */
    @Test
    fun honorsDescriptionIsRead() {
        assertEquals("Hi", HwtTheme.description("<HwTheme><title>T</title><briefInfo>Hi</briefInfo></HwTheme>".toByteArray()).brief)
    }

    /**
     * An icons module has at most [HwtTheme.MODULE_ENTRIES] entries, folders counted (the theme apps unzip no more):
     * icons past that are left out, an icon with layers whole or not at all.
     */
    @Test
    fun iconsModulesStopAtWhatThemeAppsUnzip() {
        val picture = png()
        val theme = HwtTheme.Theme(HwtTheme.Description(title = "Many"),
            (0 until HwtTheme.MODULE_ENTRIES - 1).map { "com.p$it.png" to picture } +
                listOf("com.x/foreground.png" to picture, "com.y.png" to picture, "com.z.png" to picture), emptyMap())
        val f = File(dir, "many.hwt")
        f.outputStream().use { HwtTheme.write(theme, it) }
        ZipFile(f).use { z ->
            val inner = ZipInputStream(z.getInputStream(z.getEntry("icons"))).use { i -> generateSequence { i.nextEntry }.map { it.name }.toList() }
            assertEquals(HwtTheme.MODULE_ENTRIES, inner.size)
            // (The layer needed its folder too: two entries where one was left.)
            assertFalse("com.x/" in inner || "com.x/foreground.png" in inner)
            assertTrue("com.y.png" in inner)
            assertFalse("com.z.png" in inner)
        }
        // Written over: an icon added past the limit is said to be refused; one the theme has is not added again.
        val out = File(dir, "many2.hwt")
        val r = ZipFile(f).use { z ->
            out.outputStream().use { o ->
                HwtTheme.rewrite(z, o, 1L shl 30, { null }) { put -> for (n in listOf("com.y.png", "com.w.png")) { val _ = put(n, picture) } }
            }
        }
        assertEquals(setOf("com.w.png"), r.refused)
        assertEquals(0, r.added)
    }

    /**
     * Every entry of zip [bytes] has its CRC and sizes in its local header and no data descriptor (each entry's data
     * starts the next header), folders are stored and empty.
     */
    private fun assertFullHeaders(bytes: ByteArray) {
        fun u16(at: Int) = (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)
        fun u32(at: Int) = u16(at).toLong() or (u16(at + 2).toLong() shl 16)
        var at = 0
        var n = 0
        while (u32(at) == 0x04034b50L) {
            val flags = u16(at + 6)
            val method = u16(at + 8)
            val csize = u32(at + 18)
            val size = u32(at + 22)
            val name = String(bytes, at + 30, u16(at + 26))
            assertEquals(name, 0, flags and 8)
            if (name.endsWith("/")) {
                assertEquals(name, 0, method)
                assertEquals(name, 0L, size)
            } else assertTrue(name, size > 0 && csize > 0 && u32(at + 14) != 0L)
            at += 30 + u16(at + 26) + u16(at + 28) + csize.toInt()
            n++
        }
        assertEquals(0x02014b50L, u32(at))
        assertTrue(n > 0)
    }

    @Test
    fun rewritingCanRetitleTheTheme() {
        val f = theme(listOf("com.a.png" to png()))
        val out = File.createTempFile("retitled", ".hwt", dir)
        ZipFile(f).use { z -> out.outputStream().use { o -> HwtTheme.rewrite(z, o, 64L shl 20, { null }, titles = "New & <1>" to "新") { } } }
        ZipFile(out).use { z ->
            val d = HwtTheme.description(z.getInputStream(z.getEntry("description.xml")).readBytes())
            assertEquals("New & <1>", d.title)
            assertEquals("新", d.titleCn)
            assertEquals(listOf("com.a.png"), moduleOf(z).keys.toList())
        }
        assertFullHeaders(out.readBytes())
        // A title the description lacks is added; its other fields stay; written as UTF-8.
        val bom = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
            "<?xml version=\"1.0\" encoding=\"UTF-16\"?><HnTheme><author>Me</author></HnTheme>".toByteArray(Charsets.UTF_16BE)
        val r = HwtTheme.retitled(bom, "T", "")
        val d = HwtTheme.description(r)
        assertEquals("T" to "T", d.title to d.titleCn)
        assertEquals("Me", d.author)
        assertTrue(String(r, Charsets.UTF_8).contains("encoding=\"UTF-8\""))
        // Not a description: as it was.
        assertArrayEquals(byteArrayOf(1, 2), HwtTheme.retitled(byteArrayOf(1, 2), "T", "T"))
        // In the charset its declaration names; text that isn't what it says it is stays as it was.
        val gbk = "<?xml version=\"1.0\" encoding=\"GBK\"?><HwTheme><title>旧</title><author>作者</author></HwTheme>".toByteArray(charset("GBK"))
        val g = HwtTheme.description(HwtTheme.retitled(gbk, "新", "新"))
        assertEquals("新" to "作者", g.title to g.author)
        val wrong = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><HwTheme><title>旧</title><author>作者</author></HwTheme>".toByteArray(charset("GBK"))
        assertArrayEquals(wrong, HwtTheme.retitled(wrong, "新", "新"))
    }

    @Test
    fun aDescriptionTooLongToBeOneIsCopiedAsItIs() {
        // (Unpacking to far more than a description: copied through, never read whole.)
        val long = "<HwTheme><title>Old</title>".toByteArray() + ByteArray(1 shl 20) { ' '.code.toByte() } + "</HwTheme>".toByteArray()
        val f = theme(listOf("com.a.png" to png()), desc = long)
        val out = File.createTempFile("long", ".hwt", dir)
        ZipFile(f).use { z -> out.outputStream().use { o -> HwtTheme.rewrite(z, o, 64L shl 20, { null }, titles = "New" to "新") { } } }
        ZipFile(out).use { z -> assertArrayEquals(long, z.getInputStream(z.getEntry("description.xml")).readBytes()) }
    }

    @Test
    fun fileNamesVersionsAndIconNames() {
        assertEquals("HomeTint_Pixel_Icons.hwt", HwtTheme.fileName("Pixel Icons!", "x"))
        assertEquals("HomeTint_Cafe.hwt", HwtTheme.fileName("Café", "x"))
        assertEquals("HomeTint_Cafe.hnt", HwtTheme.fileName("Café", "x", ".hnt"))
        assertEquals("HomeTint_20261205.hwt", HwtTheme.fileName("莫奈图标", "20261205"))
        assertEquals("1.2.3", HwtTheme.version("1.2.3"))
        assertEquals("1.0.0", HwtTheme.version("2026-12"))
        assertEquals("1.0.0", HwtTheme.version(""))
        assertEquals("com.a.png", HwtTheme.iconName("com.a"))
        assertEquals("com.a.ui.Main.png", HwtTheme.iconName("com.a/.ui.Main"))
        assertNull(HwtTheme.iconName("not a target"))
    }

    private fun bytesOf(z: ZipFile, name: String) = z.getInputStream(z.getEntry(name)).use { it.readBytes() }

    private fun moduleOf(z: ZipFile): LinkedHashMap<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(z.getInputStream(z.getEntry("icons"))).use { i ->
            while (true) {
                val e = i.nextEntry ?: break
                out[e.name] = i.readBytes()
            }
        }
        return out
    }

    private fun rewritten(f: File, budget: Long = 64L shl 20, replace: (String) -> ByteArray?, extra: List<Pair<String, ByteArray>>): Pair<HwtTheme.Rewritten, File> {
        val out = File.createTempFile("rewritten", ".hwt", dir)
        val r = ZipFile(f).use { z -> out.outputStream().use { o -> HwtTheme.rewrite(z, o, budget, replace) { put -> for ((n, b) in extra) { val _ = put(n, b) } } } }
        return r to out
    }

    @Test
    fun coloursATimeAlreadyGivesLeaveItsLauncherModuleAsItIs() {
        val xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n<color name=\"calendar_dynamic_date\">#46403B</color>\n<color name=\"calendar_dynamic\">#7F4E43</color>\n</resources>\n".toByteArray()
        val same = LibraryZip.CalendarText(0xFF7F4E43.toInt(), 0xFF46403B.toInt(), null)
        assertTrue(HwtTheme.recoloured(xml, same) === xml)
        val module = zipBytes(listOf("res/" to ByteArray(0), "theme.xml" to xml))
        assertTrue(HwtTheme.withCalendarText(module, same, "resources") === module)
        val other = HwtTheme.recoloured(xml, LibraryZip.CalendarText(0xFF000000.toInt(), 0xFF46403B.toInt(), null))!!.decodeToString()
        assertTrue(other.contains("<color name=\"calendar_dynamic\">#FF000000</color>"))
        assertTrue(other.contains("<color name=\"calendar_dynamic_date\">#46403B</color>"))
    }

    @Test
    fun aMagicOsCalendarPlateIsTheThemesOwnCalendar() {
        val f = theme(listOf("com.android.calendar.png" to png(), "dynamic_icons/com.android.calendar/ic_calendar_background.png" to png()))
        val s = ZipFile(f).use { z -> HwtTheme.survey(z, 64L shl 20, { false }) { _, _ -> false } }
        assertEquals(setOf("com.android.calendar"), s.calendars)
    }

    @Test
    fun aThemeWithoutIconsGetsAModuleOnlyForIconsAdded() {
        val f = file(zipBytes(listOf("description.xml" to description, "wallpaper/home_wallpaper_0.jpg" to ByteArray(40) { 7 })))
        val (_, none) = rewritten(f, replace = { null }, extra = emptyList())
        assertEquals(listOf("description.xml", "wallpaper/home_wallpaper_0.jpg"), ZipFile(none).use { z -> z.entries().asSequence().map { it.name }.toList() })
        val (r, some) = rewritten(f, replace = { null }, extra = listOf("com.a.png" to png()))
        assertEquals(1, r.added)
        assertEquals(listOf("com.a.png"), ZipFile(some).use { z -> moduleOf(z).keys.toList() })
    }

    @Test
    fun rewritingChangesOnlyTheIcons() {
        val wallpaper = ByteArray(5000) { (it % 251).toByte() }
        val module = listOf("icon_mask.png" to png(), "com.a.png" to png(), "com.b.webp" to png(), "com.c.png" to png())
        val f = file(zipBytes(listOf(
            "description.xml" to description,
            "unlock/theme.xml" to "<x/>".toByteArray(),
            "wallpaper/home_wallpaper_0.jpg" to wallpaper,
            "icons" to zipBytes(module),
            "fonts/x.ttf" to byteArrayOf(9, 9),
        )))
        val new = png(side = 64)
        val (r, out) = rewritten(f, replace = { if (it == "com.a" || it == "com.b") new else null },
            extra = listOf("com.a.png" to new, "com.d.png" to new))
        assertEquals(2, r.replaced)
        assertEquals(1, r.added)
        ZipFile(out).use { z ->
            // (Its folders as the theme has them: entries of their own only where it has them. The module last.)
            assertEquals(listOf("description.xml", "unlock/theme.xml", "wallpaper/home_wallpaper_0.jpg", "fonts/x.ttf", "icons"),
                z.entries().asSequence().map { it.name }.toList())
            assertArrayEquals(description, bytesOf(z, "description.xml"))
            assertArrayEquals(wallpaper, bytesOf(z, "wallpaper/home_wallpaper_0.jpg"))
            assertArrayEquals(byteArrayOf(9, 9), bytesOf(z, "fonts/x.ttf"))
            val m = moduleOf(z)
            assertEquals(listOf("icon_mask.png", "com.a.png", "com.b.webp", "com.c.png", "com.d.png"), m.keys.toList())
            assertArrayEquals(new, m["com.a.png"])
            assertArrayEquals(new, m["com.b.webp"])
            assertArrayEquals(png(), m["com.c.png"])
            assertArrayEquals(png(), m["icon_mask.png"])
            assertTrue(HwtTheme.isTheme(z))
        }
    }

    @Test
    fun aFolderModuleStaysAFolderAndAThemeWithoutOneGetsOne() {
        val new = png(side = 64)
        val folder = file(zipBytes(listOf("description.xml" to description, "icons/com.a.png" to png(), "icons/readme.txt" to "x".toByteArray())))
        val (r, out) = rewritten(folder, replace = { if (it == "com.a") new else null }, extra = listOf("com.b.png" to new))
        assertEquals(1, r.replaced)
        assertEquals(1, r.added)
        ZipFile(out).use { z ->
            assertEquals(listOf("description.xml", "icons/com.a.png", "icons/readme.txt", "icons/", "icons/com.b.png"), z.entries().asSequence().map { it.name }.toList())
            assertArrayEquals(new, bytesOf(z, "icons/com.a.png"))
        }
        val bare = file(zipBytes(listOf("description.xml" to description, "preview/cover.jpg" to ByteArray(3))))
        val (r2, out2) = rewritten(bare, replace = { null }, extra = listOf("com.b.png" to new, "com.b.png" to new))
        assertEquals(1, r2.added)
        ZipFile(out2).use { z ->
            // (With "preview/" as an entry of its own, which theme apps list a theme by.)
            assertEquals(listOf("description.xml", "preview/cover.jpg", "preview/", "icons"), z.entries().asSequence().map { it.name }.toList())
            assertEquals(listOf("com.b.png"), moduleOf(z).keys.toList())
        }
    }

    @Test
    fun rewritingKeepsTheLimits() {
        val escaping = file(zipBytes(listOf("description.xml" to description, "../evil.txt" to ByteArray(1), "icons" to zipBytes(listOf("com.a.png" to png())))))
        assertThrows(Safe.UnsafeZipException::class.java) { rewritten(escaping, replace = { null }, extra = emptyList()) }
        val big = file(zipBytes(listOf("description.xml" to description, "wallpaper/w.jpg" to ByteArray(2_000_000), "icons" to zipBytes(listOf("com.a.png" to png())))))
        assertThrows(HwtTheme.TooLargeException::class.java) { rewritten(big, budget = 1_000_000, replace = { null }, extra = emptyList()) }
    }

    /** Picture work as HomeTint's (HwtPictures), told apart by size: a flat icon 128 px, a squared hand 160, the fallback as it is, scale 0.8. */
    private val pictures = object : HwtTheme.Pictures {
        val asked = ArrayList<String>()
        override fun flat(foreground: ByteArray?, background: ByteArray?): ByteArray = png(side = 128).also { asked += "flat ${foreground != null} ${background != null}" }
        override fun square(hand: ByteArray): ByteArray = png(side = 160)
        override fun fallback(backs: List<ByteArray>, mask: ByteArray?, border: ByteArray?): HwtTheme.Fallback {
            asked += "fallback ${backs.size} ${mask != null} ${border != null}"
            return HwtTheme.Fallback(backs, mask, border, 0.8f)
        }
        override fun plate(plate: ByteArray, mask: ByteArray?, upon: ByteArray?): ByteArray =
            png(side = 170 + (upon?.let { 1 } ?: 0)).also { asked += "plate ${mask != null} ${upon != null}" }
        override fun drawn(width: Int, height: Int, layers: List<HwtTheme.Layer>): ByteArray = png(side = width)
    }

    @Test
    fun magicOsPlatesAreCutToTheMask() {
        val f = theme(listOf(
            "dynamic_icons/com.android.calendar/calendar_background.png" to png(side = 203),
            "dynamic_icons/com.android.calendar/ic_calendar_background.png" to png(side = 218),
            "dynamic_icons/com.hihonor.deskclock/ic_deskclock_background.png" to png(side = 219),
            "dynamic_icons/com.hihonor.deskclock/ic_deskclock_dial.png" to png(side = 200),
            "dynamic_icons/com.hihonor.deskclock/ic_deskclock_hour.png" to png(side = 201),
            // (The mask after the plates, as MagicOS's themes have it.)
            "icon_mask.png" to png(side = 207),
        ))
        val (_, lib) = ZipFile(f).use { z ->
            val out = File.createTempFile("lib", ".zip", dir)
            out.outputStream().use { HwtTheme.toLibrary(z, it, 64L shl 20, { null }, pictures) } to out
        }
        assertEquals(listOf("plate true false", "plate true true", "fallback 0 true false"), pictures.asked)
        val s = scan(lib)
        fun bytes(path: String) = ZipFile(lib).use { z -> bytesOf(z, path) }
        // The calendar: its plate (the launcher takes it first), not the background.
        assertArrayEquals(png(side = 170), bytes(LibraryZip.dateBackgrounds(s).getValue("com.android.calendar").path))
        // The clock: the dial on its plate, then the hand.
        val clock = LibraryZip.clocks(s).single()
        assertEquals(listOf(LibraryZip.ClockRole.BACKGROUND, LibraryZip.ClockRole.HOUR), clock.layers.map { it.first })
        assertArrayEquals(png(side = 171), bytes(clock.layers[0].second.path))

        // Without pictures: the plates left out, the calendar's background kept.
        val (_, plain) = libraryOf(f)
        assertArrayEquals(png(side = 203), ZipFile(plain).use { z -> bytesOf(z, "com.android.calendar/.calendar_background.png") })
    }

    @Test
    fun whatAThemeHasBesidesIconsIsKept() {
        val f = theme(listOf(
            "com.a.png" to png(),
            "com.a/foreground.png" to png(side = 288),
            "com.a/background.png" to png(side = 289),
            // A layered icon without a picture of its own.
            "com.b/background.png" to png(side = 290),
            "com.b/foreground.png" to png(side = 291),
            "dynamic_icons/com.huawei.deskclock/ic_deskclock_dial.png" to png(side = 200),
            "dynamic_icons/com.huawei.deskclock/ic_deskclock_minute.png" to png(side = 201),
            "dynamic_icons/com.huawei.deskclock/ic_deskclock_hour.png" to strip(12, 202),
            "dynamic_icons/com.android.calendar/calendar_background.png" to png(side = 203),
            "dynamic_icons/com.android.calendar/unknown.png" to png(),
            ":CAMERA.png" to png(side = 204),
            ":camera.png" to png(),
            "icon_background_01.png" to png(side = 205),
            "icon_background_02.png" to png(side = 206),
            "icon_mask.png" to png(side = 207),
            "icon_border.png" to png(side = 208),
        ))
        val (c, lib) = ZipFile(f).use { z ->
            val out = File.createTempFile("lib", ".zip", dir)
            out.outputStream().use { HwtTheme.toLibrary(z, it, 64L shl 20, { null }, pictures) } to out
        }
        assertEquals(2, c.icons)
        assertEquals(listOf("flat true true", "fallback 2 true true"), pictures.asked)
        val s = scan(lib)
        assertEquals("Someone", s.info.designer)
        assertEquals(0.8f, s.info.fallbackScale)
        fun bytes(path: String) = ZipFile(lib).use { z -> bytesOf(z, path) }
        assertArrayEquals(png(side = 128), bytes("com.b/icon.png"))
        val layered = LibraryZip.layered(s).associate { it.icon.path to (it.foreground?.path to it.background?.path) }
        assertEquals(mapOf(
            "com.a/icon.png" to ("com.a/.icon_foreground.png" to "com.a/.icon_background.png"),
            "com.b/icon.png" to ("com.b/.icon_foreground.png" to "com.b/.icon_background.png"),
        ), layered)
        assertArrayEquals(png(side = 291), bytes("com.b/.icon_foreground.png"))
        // The clock: the dial, then the hands in their order, pointing at 12 (a strip narrower than a picture a library
        // takes among them).
        val clock = LibraryZip.clocks(s).single()
        assertEquals("com.huawei.deskclock", clock.target)
        assertEquals(listOf(LibraryZip.ClockRole.BACKGROUND, LibraryZip.ClockRole.HOUR, LibraryZip.ClockRole.MINUTE), clock.layers.map { it.first })
        assertEquals(Triple(0, 0, 0), Triple(clock.clock.hour, clock.clock.minute, clock.clock.second))
        assertArrayEquals(png(side = 200), bytes(clock.layers[0].second.path))
        assertArrayEquals(png(side = 160), bytes(clock.layers[1].second.path))
        assertEquals(mapOf("com.android.calendar" to "com.android.calendar/.calendar_background.png"), LibraryZip.dateBackgrounds(s).mapValues { it.value.path })
        // The keyword's icon: a colour icon of no app.
        val camera = LibraryZip.special(s)[":CAMERA"]!!.single()
        assertEquals(LibraryZip.Kind.COLOR, camera.kind)
        assertNull(LibraryZip.appOf(camera))
        assertArrayEquals(png(side = 204), bytes(camera.path))
        val fallback = LibraryZip.fallback(s)!!
        assertEquals(listOf(".iconback_1.png", ".iconback_2.png"), fallback.backs.map { it.path })
        assertEquals(".iconmask.png", fallback.mask?.path)
        assertEquals(".iconupon.png", fallback.upon?.path)
    }

    @Test
    fun anIconsPlateHasTheMakersRoomAroundIt() {
        assertEquals(172, HwtTheme.plateSide(HwtTheme.ICON_SIDE))
        // (The same share of any side, the room on both sides whole pixels.)
        for (side in listOf(192, 256, 320, 512)) {
            assertEquals(side * 172 / 192f, HwtTheme.plateSide(side).toFloat(), 1f)
            assertEquals(0, (side - HwtTheme.plateSide(side)) % 2)
        }
    }

    @Test
    fun layersShowOnlyUnderALookThatLeavesThemAsTheyAre() {
        // The makers' own masks (Huawei's of three years, Honor's) and the phone's shape as HomeTint writes it.
        for ((covered, side) in listOf(172 to 192, 176 to 192, 178 to 192, 196 to 218, HwtTheme.plateSide(192) to 192))
            assertTrue("$covered of $side", HwtTheme.layersShow(plates = false, covered = covered, side = side, border = false))
        // An icon pack's: the icon made smaller on a plate, or a picture on top.
        assertFalse(HwtTheme.layersShow(plates = true, covered = 172, side = 192, border = false))
        assertFalse(HwtTheme.layersShow(plates = false, covered = 172, side = 192, border = true))
        assertFalse(HwtTheme.layersShow(plates = false, covered = 143, side = 192, border = false))
        // No mask: sharp-cornered squares.
        assertFalse(HwtTheme.layersShow(plates = false, covered = 0, side = 0, border = false))
    }

    @Test
    fun theLookForOtherAppsIsFoundBeforeIconsAreCompared() {
        fun looked(vararg files: Pair<String, ByteArray>): HwtTheme.Look {
            val seen = ArrayList<String>()
            var look: HwtTheme.Look? = null
            ZipFile(theme(listOf("com.a.png" to png()) + files)).use { z ->
                HwtTheme.survey(z, 64L shl 20, { true }, { look = it; seen += "look" }) { name, _ -> seen += name; true }
            }
            assertEquals(listOf("look", "com.a"), seen)
            return look!!
        }
        val plain = looked("icon_mask.png" to png(side = 207), "icon_shortcut.png" to png())
        assertFalse(plain.plates)
        assertArrayEquals(png(side = 207), plain.mask)
        assertNull(plain.border)
        val plated = looked("icon_background_01.png" to png(), "icon_border.png" to png(side = 208))
        assertTrue(plated.plates)
        assertNull(plated.mask)
        assertArrayEquals(png(side = 208), plated.border)
    }

    @Test
    fun thePhonesIconShapeAsAThemesMaskIsNoFallback() {
        val shape = HwtTheme.shapeMask(png(side = 207))
        fun written(files: List<Pair<String, ByteArray>>): File {
            val f = File.createTempFile("written", ".hwt", dir)
            f.outputStream().use { o ->
                HwtTheme.write(o, HwtTheme.Description(title = "T"), { put ->
                    assertTrue(put.all(files))
                    val _ = put("com.a.png", png())
                }, null) { null }
            }
            return f
        }
        fun read(f: File): LibraryZip.Scan = ZipFile(f).use { z ->
            val out = File.createTempFile("lib", ".zip", dir)
            out.outputStream().use { HwtTheme.toLibrary(z, it, 64L shl 20, { null }, pictures) }
            scan(out)
        }
        val f = written(shape)
        ZipFile(f).use { z -> assertArrayEquals(png(side = 207), moduleOf(z)["icon_mask.png"]) }
        assertNull(LibraryZip.fallback(read(f)))
        assertEquals(emptyList<String>(), pictures.asked)
        // Written over with other icons: still none.
        val over = File(dir, "over.hwt")
        ZipFile(f).use { z -> over.outputStream().use { o -> HwtTheme.rewrite(z, o, 64L shl 20, { png(side = 64) }) { } } }
        assertNull(LibraryZip.fallback(read(over)))
        // Another mask put in its place, or a look added to it: the theme's.
        assertEquals(".iconmask.png", LibraryZip.fallback(read(written(listOf("icon_mask.png" to png(side = 206), shape[1]))))?.mask?.path)
        assertEquals(".iconupon.png", LibraryZip.fallback(read(written(shape + ("icon_border.png" to png()))))?.upon?.path)
        // A theme's mask without the mark, as before.
        assertEquals(".iconmask.png", LibraryZip.fallback(read(written(shape.take(1))))?.mask?.path)
    }

    @Test
    fun aCalendarsPictureForEachDayIsItsDayIcons() {
        fun days(range: IntRange) = range.map { "dynamic_icons/com.android.calendar/calendar$it.png" to png(side = 100 + it) }
        val all = theme(listOf("com.android.calendar.png" to png()) + days(1..31) + ("dynamic_icons/com.android.calendar/day1_ch.png" to png()))
        val (_, lib) = libraryOf(all)
        val s = scan(lib)
        val calendar = LibraryZip.calendars(s).single()
        assertEquals("com.android.calendar", calendar.target)
        assertArrayEquals(png(side = 131), ZipFile(lib).use { z -> bytesOf(z, "com.android.calendar/.icon_31.png") })
        // (What the launcher draws on them stays a dynamic picture.)
        assertEquals(setOf("day1_ch"), LibraryZip.dynamicPictures(s).getValue("com.android.calendar").keys)
        // On a phone with another calendar: that one's.
        assertEquals("com.google.android.calendar",
            LibraryZip.calendars(scan(libraryOf(all) { p -> p.takeIf { it == "com.google.android.calendar" } }.second)).single().target)
        // Beside a background, which launchers take first: dynamic pictures, as a theme made of the library has them again.
        val both = scan(libraryOf(theme(listOf("com.android.calendar.png" to png(), "dynamic_icons/com.android.calendar/calendar_background.png" to png()) +
            days(1..31))).second)
        assertTrue(LibraryZip.calendars(both).isEmpty())
        assertEquals(31, LibraryZip.dynamicPictures(both).getValue("com.android.calendar").size)
        assertEquals(setOf("com.android.calendar"), LibraryZip.dateBackgrounds(both).keys)
        // A day missing, or a picture that can't be used: dynamic pictures as they are, no calendar.
        for (short in listOf(days(1..30), days(1..30) + ("dynamic_icons/com.android.calendar/calendar31.png" to png(side = 8)))) {
            val x = scan(libraryOf(theme(listOf("com.android.calendar.png" to png()) + short)).second)
            assertTrue(LibraryZip.calendars(x).isEmpty())
            assertEquals(30, LibraryZip.dynamicPictures(x).getValue("com.android.calendar").size)
        }
    }

    @Test
    fun withoutPicturesOnlyWhatNeedsNoneIsKept() {
        val (c, lib) = libraryOf(theme(listOf(
            "com.a/foreground.png" to png(), "com.a/background.png" to png(),
            "dynamic_icons/com.huawei.deskclock/ic_deskclock_dial.png" to png(),
            "dynamic_icons/com.huawei.deskclock/ic_deskclock_hour.png" to png(),
            "icon_mask.png" to png(),
        )))
        assertEquals(0, c.icons)
        val s = scan(lib)
        // (No picture for the icon: its layers are left without one; no hand drawn square: no clock; no fallback.)
        assertTrue(LibraryZip.layered(s).isEmpty())
        assertTrue(LibraryZip.clocks(s).isEmpty())
        assertNull(LibraryZip.fallback(s))
    }

    @Test
    fun rewritingLeavesOutTheLayersOfReplacedIcons() {
        val f = theme(listOf(
            "com.a.png" to png(), "com.a/foreground.png" to png(), "com.a/background.png" to png(),
            "com.b/" to ByteArray(0), "com.b/foreground.png" to png(), "com.c/foreground.png" to png(),
        ))
        val new = png(side = 64)
        val out = File.createTempFile("rewritten", ".hwt", dir)
        val r = ZipFile(f).use { z ->
            out.outputStream().use { o ->
                HwtTheme.rewrite(z, o, 64L shl 20, { if (it == "com.a") new else null }, setOf("com.a", "com.b")::contains) { put ->
                    val _ = put("com.a/foreground.png", new)
                    val _ = put("com.b.png", new)
                }
            }
        }
        assertEquals(1, r.replaced)
        // (A layer isn't an icon of its own.)
        assertEquals(1, r.added)
        ZipFile(out).use { z ->
            val m = moduleOf(z)
            // A replaced app's layer folder goes whole (its entry left, launchers would draw a blank icon); layers
            // written come with their folder's entry, without which launchers don't take them; the theme's own stay as
            // they were (com.c's without one: launchers draw com.c as before).
            assertEquals(listOf("com.a.png", "com.c/foreground.png", "com.a/", "com.a/foreground.png", "com.b.png"), m.keys.toList())
            assertArrayEquals(new, m["com.a/foreground.png"])
        }
    }

    @Test
    fun rewritingLeavesOutLayersThatWouldHideAnEntryPointsPicture() {
        // (Launchers look "<package>/" up before "<class>.png": Contacts' layers would stand in for Phone's picture.)
        val f = theme(listOf(
            "com.a.png" to png(), "com.a/foreground.png" to png(), "com.a/background.png" to png(),
            "dynamic_icons/com.a/calendar_background.png" to png(),
        ))
        val new = png(side = 64)
        val out = File.createTempFile("rewritten", ".hwt", dir)
        ZipFile(f).use { z ->
            out.outputStream().use { o ->
                HwtTheme.rewrite(z, o, 64L shl 20, { null }, dropsLayers = { it == "com.a" }) { put -> val _ = put("com.a.Phone.png", new) }
            }
        }
        ZipFile(out).use { z ->
            val m = moduleOf(z)
            // (The package's picture and dynamic icons stay: only its layers go.)
            assertEquals(listOf("com.a.png", "dynamic_icons/com.a/calendar_background.png", "com.a.Phone.png"), m.keys.toList())
        }
    }

    @Test
    fun surveyFindsIconsThatStayAndCalendars() {
        val a = png(pad = 1)
        val f = theme(listOf(
            "com.a.png" to a, "com.b/foreground.png" to png(pad = 2), "com.b/background.png" to png(pad = 3), "com.c.png" to png(pad = 4),
            "com.d.png" to png(), "dynamic_icons/com.cal/calendar_background.png" to png(), "dynamic_icons/com.w/sunny.png" to png(),
        ))
        val asked = ArrayList<String>()
        val s = ZipFile(f).use { z ->
            HwtTheme.survey(z, 64L shl 20, setOf("com.a", "com.b", "com.c")::contains) { name, theirs ->
                asked += name
                when (name) {
                    "com.a" -> theirs.picture.contentEquals(a) && theirs.foreground == null
                    "com.b" -> theirs.picture == null && theirs.foreground != null && theirs.background != null
                    else -> false
                }
            }
        }
        assertEquals(setOf("com.a", "com.b", "com.c"), asked.toSet())
        assertEquals(setOf("com.a", "com.b"), s.kept)
        assertEquals(setOf("com.cal"), s.calendars)
    }

    @Test
    fun surveyAsksForAPackageBeforeItsEntryPoints() {
        // (Entry points first in the theme, as Honor's com.android.stk.StkLauncherActivity2 is: written before com.android.stk.)
        val f = theme(listOf(
            "com.x.LongActivityName2.png" to png(pad = 1), "com.x.Main.png" to png(pad = 2), "com.x.png" to png(pad = 3),
            "com.x/foreground.png" to png(pad = 4),
        ))
        val asked = ArrayList<String>()
        ZipFile(f).use { z -> HwtTheme.survey(z, 64L shl 20, { true }) { name, _ -> asked += name; true } }
        assertEquals("com.x", asked.first())
        assertEquals(setOf("com.x", "com.x.Main", "com.x.LongActivityName2"), asked.toSet())
    }

    @Test
    fun rewritingGivesAReplacedAppsDynamicAndAnimatedIconsWay() {
        val f = theme(listOf(
            "com.a.png" to png(), "com.b.png" to png(),
            "dynamic_icons/" to ByteArray(0), "dynamic_icons/com.a/" to ByteArray(0), "dynamic_icons/com.a/ic_deskclock_dial.png" to png(),
            "dynamic_icons/com.b/sunny.png" to png(),
            "sentience/com.a/drawable/x.png" to png(), "sentience/com.b/assets/data.json" to "{}".toByteArray(),
            "icon_shortcut.png" to png(pad = 9),
        ))
        val new = png(side = 64)
        val out = File.createTempFile("rewritten", ".hwt", dir)
        ZipFile(f).use { z ->
            out.outputStream().use { o ->
                HwtTheme.rewrite(z, o, 64L shl 20, { if (it == "com.a") new else null }, setOf("com.a")::contains) { put ->
                    val _ = put("dynamic_icons/com.a/calendar_background.png", new)
                    // (A file the theme keeps is not replaced.)
                    assertFalse(put("dynamic_icons/com.b/sunny.png", new))
                }
            }
        }
        ZipFile(out).use { z ->
            val m = moduleOf(z)
            // (The theme's own entries as it has them; a folder of what is added, an entry of its own.)
            assertEquals(listOf("com.a.png", "com.b.png", "dynamic_icons/", "dynamic_icons/com.b/sunny.png", "sentience/com.b/assets/data.json",
                "icon_shortcut.png", "dynamic_icons/com.a/", "dynamic_icons/com.a/calendar_background.png"), m.keys.toList())
            assertArrayEquals(png(pad = 9), m["icon_shortcut.png"])
            // Everything outside the icons module as it was.
            assertArrayEquals(ByteArray(10), z.getInputStream(z.getEntry("preview/cover.jpg")).readBytes())
        }
    }

    @Test
    fun aLauncherModuleThatCantBeReadIsKeptAsItIs() {
        val odd = "not a zip".toByteArray()
        val f = file(zipBytes(listOf("com.huawei.android.launcher" to odd, "description.xml" to description, "icons" to zipBytes(listOf("com.a.png" to png())))))
        val out = File.createTempFile("rewritten", ".hwt", dir)
        val t = LibraryZip.CalendarText(0xFF112233.toInt(), 0xFF445566.toInt(), null)
        ZipFile(f).use { z -> out.outputStream().use { o -> HwtTheme.rewrite(z, o, 64L shl 20, { null }, calendarText = t) { } } }
        ZipFile(out).use { z -> assertArrayEquals(odd, z.getInputStream(z.getEntry("com.huawei.android.launcher")).readBytes()) }
    }

    @Test
    fun aColourWithoutAnEndIsReadQuickly() {
        val xml = ("<resources>\n<color name=\"calendar_dynamic\">" + " ".repeat(60_000) + "\n</resources>\n").toByteArray()
        val start = System.nanoTime()
        val r = HwtTheme.recoloured(xml, LibraryZip.CalendarText(0xFF112233.toInt(), null, null))
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2_000)
        assertTrue(r != null && String(r).contains("<color name=\"calendar_dynamic\">#FF112233</color>"))
    }

    @Test
    fun aThemeWrittenOverStaysWithinWhatHonorsThemeAppTakes() {
        // A theme of 99.6 MiB, most of it a wallpaper that doesn't compress: icons added fill what is left, no more.
        val rnd = java.util.Random(7)
        val wall = ByteArray(((HwtTheme.THEME_BYTES - (400L shl 10))).toInt()).also(rnd::nextBytes)
        val f = File.createTempFile("big", ".hwt", dir)
        ZipOutputStream(f.outputStream()).use { z ->
            z.setLevel(java.util.zip.Deflater.BEST_COMPRESSION)
            for ((n, b) in listOf("description.xml" to description, "wallpaper/home_wallpaper_0.jpg" to wall, "icons" to zipBytes(listOf("com.a.png" to png())))) {
                z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry()
            }
        }
        assertTrue(f.length() <= HwtTheme.THEME_BYTES)
        val icons = (1..20).map { i -> "com.n$i.png" to (png() + ByteArray(64 shl 10).also(rnd::nextBytes)) }
        val (r, out) = rewritten(f, budget = 1L shl 30, replace = { null }, extra = icons)
        assertTrue(out.length() <= HwtTheme.THEME_BYTES)
        assertTrue(r.added in 1..19)
        assertEquals(20 - r.added, r.refused.size)
    }

    @Test
    fun rewritingSetsOnlyCalendarTextColoursInLauncherModules() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <hwthemes>
            <!-- 桌面图标投影 -->
            <color name="icon_shadow">#00000000</color>
            <color name="calendar_dynamic">#525252</color>
            </hwthemes>
        """.trimIndent()
        val huawei = zipBytes(listOf("res/" to ByteArray(0), "theme.xml" to xml.toByteArray(), "res/x.png" to png(pad = 5)))
        val f = file(zipBytes(listOf("com.huawei.android.launcher" to huawei, "description.xml" to description, "icons" to zipBytes(listOf("com.a.png" to png())),
            "wallpaper/home_wallpaper_0.jpg" to ByteArray(7))))
        val t = LibraryZip.CalendarText(0xFF112233.toInt(), 0xFF445566.toInt(), null)
        val out = File.createTempFile("rewritten", ".hwt", dir)
        ZipFile(f).use { z -> out.outputStream().use { o -> HwtTheme.rewrite(z, o, 64L shl 20, { png(side = 64) }, calendarText = t) { } } }
        ZipFile(out).use { z ->
            // Honor's module added before the description; Huawei's kept where it was; the icons module last.
            assertEquals(listOf("com.huawei.android.launcher", "com.hihonor.android.launcher", "description.xml", "wallpaper/home_wallpaper_0.jpg", "icons"),
                z.entries().toList().map { it.name })
            val inner = LinkedHashMap<String, ByteArray>()
            ZipInputStream(z.getInputStream(z.getEntry("com.huawei.android.launcher"))).use { i ->
                while (true) { val e = i.nextEntry ?: break; inner[e.name] = i.readBytes() }
            }
            assertEquals(listOf("res/", "theme.xml", "res/x.png"), inner.keys.toList())
            assertArrayEquals(png(pad = 5), inner["res/x.png"])
            val text = String(inner.getValue("theme.xml"), Charsets.UTF_8)
            assertTrue(text, text.contains("<!-- 桌面图标投影 -->\n<color name=\"icon_shadow\">#00000000</color>"))
            assertTrue(text, text.contains("<color name=\"calendar_dynamic\">#FF112233</color>"))
            assertTrue(text, text.contains("  <color name=\"calendar_dynamic_date\">#FF445566</color>\n</hwthemes>"))
            assertFalse(text, text.contains("calendar_dynamic_shadow"))
            assertEquals(t, HwtTheme.calendarText(z))
        }
    }

    @Test
    fun calendarTextColoursGoFromThemeToLibraryAndBack() {
        // As HarmonyOS 4.2's preset themes have it: Huawei's launcher module, its own root element, a comment.
        val huawei = zipBytes(listOf("res/" to ByteArray(0), "theme.xml" to """
            <?xml version="1.0" encoding="utf-8"?>
            <hwthemes>
            <!-- 动态日历 -->
            <color name="calendar_dynamic_date">#29363c</color>
            <color name="calendar_dynamic">#ff0000</color>
            <color name="calendar_dynamic_shadow">#00000000</color>
            </hwthemes>
        """.trimIndent().toByteArray()))
        val f = file(zipBytes(listOf("com.huawei.android.launcher" to huawei, "description.xml" to description, "icons" to zipBytes(listOf("com.a.png" to png())))))
        val (_, lib) = libraryOf(f)
        val text = scan(lib).packData.calendarText
        assertEquals(LibraryZip.CalendarText(0xFFFF0000.toInt(), 0xFF29363C.toInt(), 0), text)
        // Honor's, as MagicOS 11's themes have it, without a shadow.
        val honor = zipBytes(listOf("theme.xml" to "<resources>\n<color name=\"calendar_dynamic_date\">#46403B</color>\n<color name=\"calendar_dynamic\">#7F4E43</color>\n</resources>".toByteArray()))
        val g = file(zipBytes(listOf("com.hihonor.android.launcher" to honor, "description.xml" to description, "icons" to zipBytes(listOf("com.a.png" to png())))))
        assertEquals(LibraryZip.CalendarText(0xFF7F4E43.toInt(), 0xFF46403B.toInt(), null), scan(libraryOf(g).second).packData.calendarText)
        // None without a launcher module.
        assertNull(scan(libraryOf(theme(listOf("com.a.png" to png()))).second).packData.calendarText)

        // A theme written with them has both launchers' modules, each with its own root element, read back the same.
        val out = File(dir, "text.hwt")
        out.outputStream().use { HwtTheme.write(HwtTheme.Theme(HwtTheme.Description(title = "T"), listOf("com.a.png" to png()), emptyMap(), text), it) }
        ZipFile(out).use { z ->
            assertEquals(text, HwtTheme.calendarText(z))
            for ((name, root) in HwtTheme.LAUNCHERS) {
                val inner = ZipInputStream(z.getInputStream(z.getEntry(name))).use { m -> m.nextEntry!!.name to String(m.readBytes()) }
                assertEquals(HwtTheme.LAUNCHER_RESOURCES, inner.first)
                assertTrue(inner.second, inner.second.contains("<$root>") && inner.second.contains("<color name=\"calendar_dynamic\">#FFFF0000</color>"))
            }
            assertEquals(listOf("description.xml", "icons"), z.entries().asSequence().map { it.name }.toList().takeLast(2))
        }
        // Without them, no launcher module.
        val plain = File(dir, "plain.hwt")
        plain.outputStream().use { HwtTheme.write(HwtTheme.Theme(HwtTheme.Description(title = "T"), listOf("com.a.png" to png()), emptyMap()), it) }
        ZipFile(plain).use { z -> assertNull(z.getEntry("com.huawei.android.launcher")); assertNull(HwtTheme.calendarText(z)) }
    }

    @Test
    fun weatherIconsAreKeptByTheirNames() {
        // As HarmonyOS 4.2's and MagicOS 11's themes have them: the weather app names the pictures the launcher draws.
        val f = file(zipBytes(listOf("description.xml" to description, "icons" to zipBytes(listOf(
            "com.huawei.android.totemweather.png" to png(),
            "dynamic_icons/com.huawei.android.totemweather/ic_weather_background.png" to png(),
            "dynamic_icons/com.huawei.android.totemweather/sunny.png" to png(),
            "dynamic_icons/com.huawei.android.totemweather/most-cloudy-night.png" to png(),
            "dynamic_icons/com.huawei.android.totemweather/Rain.png" to png(),
            "dynamic_icons/com.huawei.android.totemweather/bad name.png" to png(),
            "dynamic_icons/com.huawei.android.totemweather/tiny.png" to png(side = 8),
            "dynamic_icons/com.huawei.deskclock/ic_deskclock_dial.png" to png(),
            "dynamic_icons/com.android.calendar/calendar_background.png" to png(),
        )))))
        val (_, lib) = libraryOf(f)
        val d = scan(lib).let(LibraryZip::dynamicPictures)
        assertEquals(setOf("com.huawei.android.totemweather"), d.keys)
        // (Names as the launcher asks for them, lower case; a clock's and a calendar's pictures as before, not here.)
        assertEquals(setOf("ic_weather_background", "sunny", "most-cloudy-night", "rain"), d.getValue("com.huawei.android.totemweather").keys)
        assertEquals(setOf("com.android.calendar"), LibraryZip.dateBackgrounds(scan(lib)).keys)
        // On a phone with another weather app of that kind (SystemApps), it gets them.
        val (_, moved) = libraryOf(f) { p -> p.takeIf { it == "com.coloros.weather2" } }
        assertEquals(setOf("com.coloros.weather2"), LibraryZip.dynamicPictures(scan(moved)).keys)
    }

    @Test
    fun coloursAreReadAsAndroidWritesThem() {
        assertEquals(0xFFFF0000.toInt(), LibraryZip.color("#f00"))
        assertEquals(0x88FF0000.toInt(), LibraryZip.color("#8f00"))
        assertEquals(0xFF0A59F7.toInt(), LibraryZip.color(" #0a59f7 "))
        assertEquals(0x00000000, LibraryZip.color("#00000000"))
        for (bad in listOf(null, "", "#", "0a59f7", "#0a59f", "#0a59f7g", "#123456789")) assertNull(bad, LibraryZip.color(bad))
        assertEquals("#FF0A59F7", LibraryZip.colorText(0xFF0A59F7.toInt()))
        // In the pack data file and back; a bad colour on its own left out.
        val d = LibraryZip.packData(LibraryZip.packDataJson(LibraryZip.PackData(calendarText = LibraryZip.CalendarText(1, null, 0xFF000000.toInt()))).toByteArray())
        assertEquals(LibraryZip.CalendarText(1, null, 0xFF000000.toInt()), d?.calendarText)
        assertEquals(LibraryZip.CalendarText(null, 0xFF112233.toInt(), null),
            LibraryZip.packData("{\"calendarText\":{\"weekday\":\"red\",\"date\":\"#112233\"}}".toByteArray())?.calendarText)
        assertNull(LibraryZip.packData("{\"calendarText\":{\"weekday\":\"red\"}}".toByteArray())?.calendarText)
    }

    @Test
    fun aThemeWrittenOfALibraryGivesThatLibraryBack() {
        // (Monet icons, a calendar's days, its info: what a Huawei theme can't say.)
        val lib = zipBytes(listOf(
            LibraryZip.INFO to "{\"format\": 1, \"name\": \"Mine\", \"version\": \"3.1\", \"license\": \"CC0-1.0\"}".toByteArray(),
            "com.a/icon.png" to png(), "com.a/monochrome.png" to png(side = 96), "com.c/.icon_1.png" to png(),
        ))
        val library = File.createTempFile("lib", ".zip", dir).apply { writeBytes(lib) }
        val f = File(dir, "lib.hwt")
        f.outputStream().use { o ->
            HwtTheme.write(o, HwtTheme.Description(title = "Mine"), { put -> val _ = put("com.a.png", png()) }, null, library) { null }
        }
        val (c, back) = libraryOf(f)
        assertArrayEquals(lib, back.readBytes())
        assertEquals(2, c.icons)
        // A module changed since (another icon in it): read as a theme.
        val changed = File(dir, "changed.hwt")
        ZipFile(f).use { z ->
            val module = moduleOf(z).apply { put("com.b.png", png(side = 64)) }
            changed.writeBytes(zipBytes(listOf("description.xml" to bytesOf(z, "description.xml"), "icons" to zipBytes(module.toList()))))
        }
        val read = scan(libraryOf(changed).second)
        assertEquals(setOf("com.a/icon.png", "com.b/icon.png"), read.items.map { it.path }.toSet())
        // Written over a theme: the library, with the theme's icons for apps it has none for.
        val over = File(dir, "over.hwt")
        ZipFile(theme(listOf("com.a.png" to png(side = 64), "com.d.png" to png(side = 64)))).use { z ->
            over.outputStream().use { o -> HwtTheme.rewrite(z, o, 64L shl 20, { if (it == "com.a") png() else null }, library = library) { } }
        }
        val merged = scan(libraryOf(over).second)
        assertEquals(setOf("com.a/icon.png", "com.a/monochrome.png", "com.c/.icon_1.png", "com.d/icon.png"),
            merged.items.map { it.path }.toSet() - setOf("cover.png"))
        assertEquals("Mine", merged.info.name)
        // Written over again: the old library goes, the new one is held.
        val again = File(dir, "again.hwt")
        ZipFile(over).use { z -> again.outputStream().use { o -> HwtTheme.rewrite(z, o, 64L shl 20, { null }) { } } }
        ZipFile(again).use { z -> assertFalse(HwtTheme.LIBRARY in moduleOf(z)) }
    }
}
