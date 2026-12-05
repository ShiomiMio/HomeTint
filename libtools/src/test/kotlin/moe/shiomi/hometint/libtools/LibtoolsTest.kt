// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.libtools

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibtoolsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Before
    fun english() {
        Msg.zh = false
        Msg.hant = false
        Msg.ja = false
    }

    private fun png(w: Int, h: Int, argb: (Int, Int) -> Int): ByteArray {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) for (x in 0 until w) img.setRGB(x, y, argb(x, y))
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    /** A Monet icon: a coloured shape on transparency ([seed] makes another one). */
    private fun shape(side: Int = 64, seed: Int = 0) = png(side, side) { x, y -> if ((x + y + seed) % 7 < 3) 0xff3366cc.toInt() else 0 }

    private fun opaque(w: Int = 64, h: Int = w) = png(w, h) { x, y -> 0xff000000.toInt() or ((x * 4 and 0xff) shl 8) or (y and 0xff) }

    private fun info(json: String) = LibraryZip.INFO to json.toByteArray()

    private fun folder(vararg files: Pair<String, ByteArray>): File {
        val d = tmp.newFolder()
        for ((name, bytes) in files) File(d, name).apply { parentFile.mkdirs(); writeBytes(bytes) }
        return d
    }

    private var outs = 0

    private fun packed(dir: File, options: (File) -> Pack.Options = { Pack.Options(it) }): Pair<Pack.Result, File> {
        val out = File(tmp.root, "out${outs++}.zip")
        return Pack(Library.open(dir), options(out)).run() to out
    }

    private fun names(zip: File) = ZipFile(zip).use { z -> z.entries().toList().map { it.name } }

    private fun infoOf(zip: File) = ZipFile(zip).use { z -> Json.obj(z.getInputStream(z.getEntry(LibraryZip.INFO)).readBytes())!! }

    private fun image(zip: File, path: String) = ZipFile(zip).use { z -> ImageIO.read(z.getInputStream(z.getEntry(path))) }

    private fun cli(out: ByteArrayOutputStream = ByteArrayOutputStream(), vararg args: String) =
        Cli(PrintStream(out, true, "UTF-8"), PrintStream(ByteArrayOutputStream(), true, "UTF-8"), interactive = false).run(arrayOf(*args))

    @Test
    fun packWritesAppsWithTheSameIconsAsAliases() {
        val a = shape(seed = 1)
        val color = opaque()
        val dir = folder(
            info("""{"format":2,"name":"T"}"""),
            "com.a/monochrome.png" to a, "com.a/icon.png" to color,
            "com.b/monochrome.png" to a, "com.b/icon.png" to color,
            // The same Monet icon but no colour icon: not alike in every icon, so it keeps its file.
            "com.c/monochrome.png" to a,
            "com.d/monochrome.png" to shape(seed = 2),
        )
        val (r, out) = packed(dir)
        assertEquals(mapOf("com.b" to "com.a"), infoOf(out)["aliases"])
        assertEquals(1, r.aliasesAdded)
        assertFalse(names(out).any { it.startsWith("com.b/") })
        assertTrue("com.c/monochrome.png" in names(out))
        // The info file first, then the pictures in order.
        assertEquals(LibraryZip.INFO, names(out).first())
    }

    /** An icon pack's calendars, fallback and entry points (LIBRARY_FORMAT §2.4, §2.5) go through check, pack and unpack. */
    @Test
    fun iconPackExtrasArePackedAndUnpacked() {
        val icon = opaque()
        val days = (1..31).map { "com.a/.icon_$it.png" to opaque(64 + it, 60) }.toTypedArray()
        val dir = folder(
            info("""{"format":2,"name":"T","fallback":{"scale":0.75}}"""),
            "com.a/icon.png" to icon, "com.b/icon.png" to icon, *days,
            ".iconback_1.png" to opaque(), ".iconmask.png" to shape(), ".DS_Store" to byteArrayOf(1),
            LibraryZip.ENTRY_POINTS to """{"com.x":["com.x.Main"],"bad":["y"]}""".toByteArray(),
        )
        val c = Check(Library.open(dir)).run()
        assertEquals(1, c.calendars)
        assertEquals(2, c.fallbackPictures)
        assertEquals(1, c.entryPoints)
        assertTrue(c.findings.any { it.code == "entry_points" })
        val (_, out) = packed(dir)
        val n = names(out)
        assertTrue(n.toString(), n.containsAll(listOf(LibraryZip.ENTRY_POINTS, ".iconback_1.png", ".iconmask.png", "com.a/.icon_31.png")))
        assertFalse(".DS_Store" in n)
        // Day icons are made square, as colour icons are.
        image(out, "com.a/.icon_31.png").let { assertEquals(it.width, it.height) }
        val ep = ZipFile(out).use { z -> LibraryZip.entryPoints(z.getInputStream(z.getEntry(LibraryZip.ENTRY_POINTS)).readBytes()) }
        assertEquals(mapOf("com.x" to listOf("com.x.Main")), ep)
        // (com.b becomes an alias of com.a; the calendar stays com.a's own files.)
        assertEquals(mapOf("com.b" to "com.a"), infoOf(out)["aliases"])
        assertEquals(mapOf("scale" to 0.75), infoOf(out)["fallback"])
        val back = File(tmp.root, "back-extras")
        Unpack.run(Library.open(out), back, expandAliases = false, force = false)
        assertTrue(File(back, "com.a/.icon_1.png").isFile)
        assertTrue(File(back, ".iconmask.png").isFile)
        assertTrue(File(back, LibraryZip.ENTRY_POINTS).isFile)
    }

    @Test
    fun aCalendarMissingADayIsAWarning() {
        val dir = folder(
            info("""{"format":2,"name":"T","fallback":{"scale":5}}"""), "com.a/icon.png" to opaque(),
            *(1..30).map { "com.a/.icon_$it.png" to opaque() }.toTypedArray(), *(1..31).map { "com.z/.icon_$it.png" to opaque() }.toTypedArray(),
        )
        val c = Check(Library.open(dir)).run()
        val codes = c.findings.map { it.code }
        for (code in listOf("calendar_days", "fallback", "calendar_icon", "fallback_files")) assertTrue("$code in $codes", code in codes)
        assertEquals(1, c.calendars)
    }

    @Test
    fun packLeavesExistingAliasesAndTheirAppsAlone() {
        val a = shape(seed = 1)
        val dir = folder(info("""{"format":2,"aliases":{"com.x":"com.b"}}"""), "com.a/monochrome.png" to a, "com.b/monochrome.png" to a)
        val (r, out) = packed(dir)
        // com.b is what an alias names: it keeps its files (aliases don't chain).
        assertEquals(mapOf("com.x" to "com.b"), infoOf(out)["aliases"])
        assertTrue("com.b/monochrome.png" in names(out))
        assertEquals(0, r.aliasesAdded)
    }

    @Test
    fun packReducesMonetIconsToTheirShapeAndScalesToWhatHomeTintKeeps() {
        val dir = folder(
            info("""{"format":2}"""),
            "com.a/monochrome.png" to png(600, 600) { x, y -> if (x in 100..499 && y in 100..499) 0x80ff0000.toInt() else 0 },
            "com.a/icon.png" to opaque(600, 300),
        )
        val (r, out) = packed(dir)
        val mono = image(out, "com.a/monochrome.png")
        assertEquals(Pictures.MONO_MAX, mono.width)
        val c = mono.getRGB(216, 216)
        assertTrue("white: %08x".format(c), (c shr 16 and 0xff) >= 0xf0 && (c shr 8 and 0xff) >= 0xf0 && (c and 0xff) >= 0xf0)
        assertTrue("alpha kept: %08x".format(c), (c ushr 24) in 0x70..0x90)
        val color = image(out, "com.a/icon.png")
        assertEquals(Pictures.COLOR_MAX, color.width)
        assertEquals(Pictures.COLOR_MAX, color.height)
        assertEquals(0, color.getRGB(0, 0) ushr 24) // centred on transparency
        assertEquals(1, r.reshaped)
        assertEquals(2, r.resized)
    }

    @Test
    fun losslessKeepsEveryPixel() {
        val dir = folder(info("""{"format":2}"""), "com.a/monochrome.png" to png(600, 600) { x, _ -> if (x < 300) 0x80ff0000.toInt() else 0 })
        val (r, out) = packed(dir) { Pack.Options(it, lossless = true) }
        val img = image(out, "com.a/monochrome.png")
        assertEquals(600, img.width)
        assertEquals(0x80ff0000.toInt(), img.getRGB(10, 10))
        assertEquals(0, r.reshaped)
        assertEquals(0, r.resized)
    }

    @Test
    fun packMovesSystemRedrawNamesIntoPackageFoldersReadingTheSame() {
        val dir = folder("com.a.png" to shape(seed = 1), "com.b/icon.png" to shape(seed = 2), "cover.png" to shape(seed = 3))
        val (r, out) = packed(dir)
        val n = names(out)
        assertTrue(n.toString(), "com.a/monochrome.png" in n)
        // Monet icons matching nothing without an info file: with one, these names would mean a colour icon and a cover.
        assertTrue(n.toString(), "icons/com.b-icon.png" in n)
        assertTrue(n.toString(), "icons/cover.png" in n)
        assertEquals(2, r.legacyIcons)
        val info = infoOf(out)
        assertEquals(2L, (info["format"] as Number).toLong())
        assertEquals(dir.name, info["name"])
    }

    @Test
    fun packKeepsTheAuthorsOwnFields() {
        val dir = folder(info("""{"name":"T","format":2,"x-mine":{"a":1},"license":"CC-BY-4.0"}"""), "com.a/monochrome.png" to shape())
        val (_, out) = packed(dir) { Pack.Options(it, name = "New") }
        val info = infoOf(out)
        assertEquals(listOf("format", "name", "x-mine", "license"), info.keys.toList())
        assertEquals("New", info["name"])
        assertEquals(mapOf("a" to 1L), (info["x-mine"] as Map<*, *>).mapValues { (it.value as Number).toLong() })
    }

    @Test
    fun checkFindsWhatHomeTintIgnoresOrReadsDifferently() {
        val dir = folder(
            info("""{"format":2,"name":"T","homepage":"http://x.example","aliases":{"com.c":"com.d","com.d":"com.a"},"foo":1}"""),
            "com.a/monochrome.png" to opaque(),
            "com.b/monochrome.png" to png(64, 32) { _, _ -> 0x80ffffff.toInt() },
            "com.bad-name/monochrome.png" to shape(),
            "com.e/widget_2x2.png" to shape(),
        )
        val c = Check(Library.open(dir)).run()
        val codes = c.findings.map { it.code }.toSet()
        for (code in listOf("homepage", "alias_chain", "mono_opaque", "mono_square", "package_name", "unknown_field", "ignored"))
            assertTrue("$code in $codes", code in codes)
        assertEquals(0, c.errors)
    }

    @Test
    fun aRepositoryCanBeCheckedAsItIs() {
        val dir = folder(
            info("""{"format":2,"name":"T","id":"io.github.t.icons","version":"1.0"}"""),
            "com.a/monochrome.png" to shape(),
            ".git/objects/ab/cdef" to byteArrayOf(1, 2, 3),
            ".github/workflows/check.yml" to "on: push".toByteArray(),
            "README.md" to "hi".toByteArray(),
            "work/source.kra" to byteArrayOf(0),
            "notes.txt" to "x".toByteArray(),
        )
        val c = Check(Library.open(dir)).run()
        // Hidden folders aren't read at all; text files are notes; a picture HomeTint can't read is a warning.
        assertEquals(listOf("work/source.kra"), c.findings.filter { it.level == Check.Level.WARNING }.map { it.path })
        assertTrue(c.findings.none { it.path?.startsWith(".git") == true })
        assertEquals(2, c.findings.count { it.code == "side_file" })
    }

    @Test
    fun checkCountsWhatPackWouldSave() {
        val a = shape(seed = 1)
        val dir = folder(info("""{"format":2}"""), "com.a/monochrome.png" to a, "com.b/monochrome.png" to a, "com.c/monochrome.png" to shape(500))
        val c = Check(Library.open(dir)).run()
        assertEquals(1, c.dedupable)
        assertEquals(1, c.oversized)
        assertEquals(setOf("com.a", "com.b", "com.c"), c.apps())
    }

    @Test
    fun aZipWithEntriesOutsideItIsAnErrorAndPackStops() {
        val f = File(tmp.root, "evil.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            for (name in listOf("../x.png", "com.a/monochrome.png")) {
                z.putNextEntry(ZipEntry(name))
                z.write(shape())
                z.closeEntry()
            }
        }
        val c = Check(Library.open(f)).run()
        assertTrue(c.findings.any { it.code == "escape" && it.level == Check.Level.ERROR })
        assertEquals(1, cli(ByteArrayOutputStream(), "check", f.path))
        assertEquals(1, cli(ByteArrayOutputStream(), "pack", f.path))
        assertFalse(File(tmp.root, "evil-packed.zip").exists())
    }

    @Test
    fun unpackWritesAliasesOutAndPackWritesThemAgain() {
        val a = shape(seed = 1)
        val dir = folder(info("""{"format":2,"name":"T","x-mine":"kept"}"""), "com.a/monochrome.png" to a, "com.b/monochrome.png" to a)
        val (_, zip) = packed(dir)
        val back = File(tmp.root, "back")
        val u = Unpack.run(Library.open(zip), back, expandAliases = true, force = false)
        assertEquals(1, u.expanded)
        assertTrue(File(back, "com.b/monochrome.png").isFile)
        val info = Json.obj(File(back, LibraryZip.INFO).readBytes())!!
        assertNull(info["aliases"])
        assertEquals("kept", info["x-mine"])
        // Readable: one field a line.
        assertTrue(File(back, LibraryZip.INFO).readText().contains("\n  \"name\": \"T\""))
        val (_, again) = packed(back)
        assertEquals(mapOf("com.b" to "com.a"), infoOf(again)["aliases"])
    }

    @Test
    fun unpackWontWriteIntoAFolderThatIsNotEmpty() {
        val (_, zip) = packed(folder(info("""{"format":2}"""), "com.a/monochrome.png" to shape()))
        val dest = tmp.newFolder()
        File(dest, "mine.txt").writeText("x")
        assertEquals(1, cli(ByteArrayOutputStream(), "unpack", zip.path, "-o", dest.path))
        assertEquals(0, cli(ByteArrayOutputStream(), "unpack", zip.path, "-o", dest.path, "--force"))
        assertTrue(File(dest, "com.a/monochrome.png").isFile)
    }

    @Test
    fun initStartsALibraryWithAnInfoFile() {
        val d = File(tmp.root, "My Icons")
        Init.run(d, null, "Me", null, false)
        val info = Json.obj(File(d, LibraryZip.INFO).readBytes())!!
        assertEquals("My Icons", info["name"])
        assertEquals("Me", info["author"])
        assertNotNull(Safe.libraryId(info["id"] as String))
        assertTrue(File(d, "icons").isDirectory)
        assertEquals(2, Library.open(d).info.format)
        assertEquals(1, cli(ByteArrayOutputStream(), "init", d.path))
        assertEquals(1, cli(ByteArrayOutputStream(), "init", File(tmp.root, "x").path, "--id", "a b"))
    }

    @Test
    fun cliExitCodesAndJson() {
        val dir = folder(info("""{"format":2,"name":"T","id":"io.github.t.icons","version":"1.0"}"""), "com.a/monochrome.png" to shape())
        assertEquals(0, cli(ByteArrayOutputStream(), "check", dir.path, "--lang", "en"))
        assertEquals(2, cli(ByteArrayOutputStream(), "check", dir.path, "--nope"))
        assertEquals(2, cli(ByteArrayOutputStream(), "frobnicate"))
        assertEquals(2, cli(ByteArrayOutputStream(), "check"))
        assertEquals(0, cli(ByteArrayOutputStream(), "help", "pack"))
        val buf = ByteArrayOutputStream()
        assertEquals(0, cli(buf, "check", "--json", "--list", dir.path))
        val report = Json.obj(buf.toByteArray())!!
        assertEquals(true, report["ok"])
        assertEquals(listOf("com.a"), report["apps"])
        // Packed to the default place beside the folder.
        assertEquals(0, cli(ByteArrayOutputStream(), "pack", dir.path))
        assertTrue(File(dir.parentFile, dir.name + ".zip").isFile)
        assertEquals(1, cli(ByteArrayOutputStream(), "pack", dir.path))
        assertEquals(0, cli(ByteArrayOutputStream(), "check", "--strict", File(dir.parentFile, dir.name + ".zip").path))
    }

    @Test
    fun theGuideLinkFollowsTheLanguage() {
        fun guide(vararg args: String) = ByteArrayOutputStream().also { cli(it, "help", *args) }.toString("UTF-8")
        assertTrue(guide().contains("docs/LIBRARY_TOOLS.md"))
        assertTrue(guide("--lang", "zh-Hant").contains("docs/LIBRARY_TOOLS.zh-Hant.md"))
        assertTrue(guide("--lang", "zh").contains("docs/LIBRARY_TOOLS.zh-Hans.md"))
        Msg.zh = false; Msg.ja = true  // (a Japanese system: what Msg starts with there)
        assertTrue(guide().contains("docs/LIBRARY_TOOLS.ja.md"))
        assertTrue(guide("--lang", "en").contains("docs/LIBRARY_TOOLS.md"))
    }
}
