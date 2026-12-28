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
import org.junit.Assert.assertArrayEquals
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
            "com.a/icon.png" to icon, "com.b/icon.png" to icon, *days, "com.x/icon.png" to opaque(48),
            ".iconback_1.png" to opaque(), ".iconmask.png" to shape(), ".DS_Store" to byteArrayOf(1),
            LibraryZip.ENTRY_POINTS to """{"com.x":["com.x.Main"],"com.y":["com.y.Main"],"bad":["y"]}""".toByteArray(),
        )
        val c = Check(Library.open(dir)).run()
        assertEquals(1, c.calendars)
        assertEquals(2, c.fallbackPictures)
        assertEquals(2, c.entryPoints)
        assertTrue(c.findings.any { it.code == "entry_points" })
        // (com.y has no icon: its entry points are of no use.)
        assertTrue(c.findings.any { it.code == "entry_points_unused" })
        assertEquals(0, c.dedupable)
        val (r, out) = packed(dir)
        assertEquals(1, r.entryPointsDropped)
        val n = names(out)
        assertTrue(n.toString(), n.containsAll(listOf(LibraryZip.ENTRY_POINTS, ".iconback_1.png", ".iconmask.png", "com.a/.icon_31.png")))
        assertFalse(".DS_Store" in n)
        // Day icons are made square, as colour icons are.
        image(out, "com.a/.icon_31.png").let { assertEquals(it.width, it.height) }
        val ep = ZipFile(out).use { z -> LibraryZip.entryPoints(z.getInputStream(z.getEntry(LibraryZip.ENTRY_POINTS)).readBytes()) }
        assertEquals(mapOf("com.x" to listOf("com.x.Main")), ep)
        // (com.b has the same icon but no calendar: as an alias it would take com.a's, so it keeps its own file.)
        assertNull(infoOf(out)["aliases"])
        assertTrue("com.b/icon.png" in n)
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

    /**
     * [png] with an iCCP chunk of the JDK's linear-RGB profile (as a theme's Display P3 pictures carry theirs): its
     * mid grey 0x80 is sRGB's 0xbc.
     */
    private fun profiled(w: Int, h: Int, argb: (Int, Int) -> Int): ByteArray {
        val plain = png(w, h, argb)
        val profile = java.awt.color.ICC_Profile.getInstance(java.awt.color.ColorSpace.CS_LINEAR_RGB).data
        val z = ByteArrayOutputStream().also { o -> java.util.zip.DeflaterOutputStream(o).use { it.write(profile) } }.toByteArray()
        val body = "iCCP".toByteArray(Charsets.US_ASCII) + "linear".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0) + z
        fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        val crc = java.util.zip.CRC32().apply { update(body) }.value.toInt()
        val ihdrEnd = 8 + 12 + 13
        return plain.copyOf(ihdrEnd) + int(body.size - 4) + body + int(crc) + plain.copyOfRange(ihdrEnd, plain.size)
    }

    /** PNG [plain] with chunk [type] of [data] right after its header. */
    private fun withChunk(plain: ByteArray, type: String, data: ByteArray): ByteArray {
        val body = type.toByteArray(Charsets.US_ASCII) + data
        fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        val crc = java.util.zip.CRC32().apply { update(body) }.value.toInt()
        val ihdrEnd = 8 + 12 + 13
        return plain.copyOf(ihdrEnd) + int(data.size) + body + int(crc) + plain.copyOfRange(ihdrEnd, plain.size)
    }

    private fun ints(vararg v: Int) = v.flatMap { listOf((it ushr 24).toByte(), (it ushr 16).toByte(), (it ushr 8).toByte(), it.toByte()) }.toByteArray()

    /** cHRM of white x, y then red, green and blue x, y (in 100,000ths). */
    private fun chrm(vararg xy: Int) = "cHRM" to ints(*xy)

    private val SRGB_CHRM = intArrayOf(31270, 32900, 64000, 33000, 30000, 60000, 15000, 6000)
    private val P3_CHRM = intArrayOf(31270, 32900, 68000, 32000, 26500, 69000, 15000, 6000)

    private fun grey(c: Int) = (c shr 16 and 0xff).also { assertEquals(it, c shr 8 and 0xff); assertEquals(it, c and 0xff) }

    @Test
    fun picturesWithTheirOwnColourProfileAreDrawnInSrgb() {
        val bytes = profiled(4, 4) { x, _ -> if (x == 0) 0 else if (x == 1) 0x40808080 else 0xff808080.toInt() }
        assertNotNull(Pictures.iccProfile(bytes))
        assertNull(Pictures.iccProfile(png(4, 4) { _, _ -> 0xff808080.toInt() }))
        val raw = Pictures.decode(bytes)!!
        // (The JDK reads the values as they are…)
        assertEquals(0x80, grey(raw.argb[2]))
        val p = Pictures.inSrgb(bytes, raw)
        assertTrue("%08x".format(p.argb[2]), grey(p.argb[2]) in 0xb9..0xbf)
        assertEquals(0xff, p.argb[2] ushr 24)
        assertEquals(0x40, p.argb[1] ushr 24)
        assertEquals(raw.argb[0], p.argb[0])
        // Without a profile, as they were.
        val plain = png(4, 4) { _, _ -> 0xff808080.toInt() }
        assertTrue(Pictures.inSrgb(plain, Pictures.decode(plain)!!).argb.all { it == 0xff808080.toInt() })
        // A theme's layers made flat (HwtTheme.toLibrary) in sRGB, as a phone draws them.
        val flat = ImageIO.read(java.io.ByteArrayInputStream(ThemePictures.flat(profiled(96, 96) { _, _ -> 0xff808080.toInt() }, null)!!))
        assertTrue(grey(flat.getRGB(flat.width / 2, flat.height / 2)) in 0xb9..0xbf)
    }

    /** Primaries without an ICC profile (cHRM, with gAMA's curve or sRGB's) are drawn in sRGB as Android draws them. */
    @Test
    fun picturesWithTheirOwnPrimariesAreDrawnInSrgb() {
        fun picture(vararg chunks: Pair<String, ByteArray>) = chunks.fold(png(4, 4) { _, _ -> 0xff808080.toInt() }) { b, (t, d) -> withChunk(b, t, d) }
        fun mid(b: ByteArray) = Pictures.inSrgb(b, Pictures.decode(b)!!).argb[5]
        // sRGB's own primaries and a 1/2.2 curve: within a step or so of what they were.
        assertTrue(grey(mid(picture(chrm(*SRGB_CHRM), "gAMA" to ints(45455)))) in 0x7f..0x82)
        // A linear curve: mid grey is much lighter in sRGB.
        assertTrue(grey(mid(picture(chrm(*SRGB_CHRM), "gAMA" to ints(100000)))) in 0xb9..0xbf)
        // Display P3 with sRGB's curve: greys stay grey; the matrix is P3's to sRGB's.
        assertEquals(0x80, grey(mid(picture(chrm(*P3_CHRM)))))
        val m = Pictures.primaries(picture(chrm(*P3_CHRM)))!!.first
        val known = doubleArrayOf(1.2249, -0.2247, 0.0, -0.0420, 1.0419, 0.0, -0.0197, -0.0786, 1.0979)
        for (i in 0 until 9) assertEquals("m[$i]", known[i], m[i], 0.002)
        // An sRGB chunk or nothing usable: as they were.
        assertNull(Pictures.primaries(picture(chrm(*P3_CHRM), "sRGB" to byteArrayOf(0))))
        assertNull(Pictures.primaries(picture("cHRM" to ints(1, 2))))
        assertNull(Pictures.primaries(picture(chrm(*P3_CHRM), "gAMA" to ints(0))))
        assertNull(Pictures.primaries(picture(chrm(0, 0, 64000, 33000, 30000, 60000, 15000, 6000))))
        assertEquals(0x80, grey(mid(picture("gAMA" to ints(100000)))))
    }

    /** ICC profiles HomeTint can't use are no profile: a broken chunk, another kind of profile, one after the pixels. */
    @Test
    fun unusableColourProfilesAreLeftAlone() {
        val plain = png(4, 4) { _, _ -> 0xff808080.toInt() }
        fun iccp(name: String, method: Int, data: ByteArray) = withChunk(plain, "iCCP", name.toByteArray() + byteArrayOf(0, method.toByte()) + data)
        fun z(b: ByteArray) = ByteArrayOutputStream().also { o -> java.util.zip.DeflaterOutputStream(o).use { it.write(b) } }.toByteArray()
        val linear = java.awt.color.ICC_Profile.getInstance(java.awt.color.ColorSpace.CS_LINEAR_RGB).data
        val gray = java.awt.color.ICC_Profile.getInstance(java.awt.color.ColorSpace.CS_GRAY).data
        assertNotNull(Pictures.iccProfile(iccp("p", 0, z(linear))))
        assertNull(Pictures.iccProfile(iccp("", 0, z(linear))))
        assertNull(Pictures.iccProfile(iccp("x".repeat(80), 0, z(linear))))
        assertNull(Pictures.iccProfile(iccp("p", 1, z(linear))))
        assertNull(Pictures.iccProfile(iccp("p", 0, z(linear).copyOf(40))))
        assertNull(Pictures.iccProfile(iccp("p", 0, byteArrayOf(1, 2, 3, 4))))
        assertNull(Pictures.iccProfile(iccp("p", 0, z(gray))))
        assertNull(Pictures.iccProfile(iccp("p", 0, z(ByteArray(2 shl 20)))))
        // After the pixels: not this picture's.
        val idat = plain.size - 12 - 12
        val late = plain.copyOf(idat).let { withChunk(it + plain.copyOfRange(idat, plain.size), "tEXt", byteArrayOf(65, 0, 66)) }
        assertNull(Pictures.iccProfile(late))
        for (b in listOf(iccp("p", 1, z(linear)), iccp("p", 0, z(gray)))) assertEquals(0x80, grey(Pictures.inSrgb(b, Pictures.decode(b)!!).argb[5]))
    }

    /** A grey PNG's values are taken as they are (sRGB, as on Android), not as the JDK's linear grey. */
    @Test
    fun greyPicturesKeepTheirValues() {
        val img = BufferedImage(4, 4, BufferedImage.TYPE_BYTE_GRAY)
        for (y in 0 until 4) for (x in 0 until 4) img.raster.setSample(x, y, 0, 0x38)
        val grey8 = ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
        assertTrue(Pictures.decode(grey8)!!.argb.all { it == 0xff383838.toInt() })
        // (HomeTint's own encoder writes grey pictures as grey, with alpha too.)
        val greyAlpha = moe.shiomi.hometint.format.PngCompress.encode(4, 4, IntArray(16) { if (it == 0) 0x80151515.toInt() else 0xff151515.toInt() })
        val p = Pictures.decode(greyAlpha)!!
        assertEquals(0x80151515.toInt(), p.argb[0])
        assertEquals(0xff151515.toInt(), p.argb[5])
    }

    /** A tall picture is converted a band of rows at a time: every row of it. */
    @Test
    fun everyRowOfATallPictureIsDrawnInSrgb() {
        val b = profiled(3, 200) { _, _ -> 0xff808080.toInt() }
        val p = Pictures.inSrgb(b, Pictures.decode(b)!!)
        assertTrue(p.argb.all { grey(it) in 0xb9..0xbf })
    }

    @Test
    fun packKeepsAColourProfileOrDrawsThePictureInSrgb() {
        val kept = profiled(64, 64) { _, _ -> 0xff808080.toInt() }
        val other = profiled(64, 64) { _, _ -> 0xff707070.toInt() }
        val dir = folder(
            info("""{"format":2}"""),
            "com.a/icon.png" to kept,
            "com.b/icon.png" to profiled(600, 600) { _, _ -> 0xff808080.toInt() },
            "com.c/icon.png" to withChunk(other, "tEXt", "Author\u0000x".toByteArray()),
            "com.d/icon.png" to withChunk(withChunk(withChunk(png(64, 64) { _, _ -> 0xff606060.toInt() }, "gAMA", ints(100000)), "cHRM", ints(*SRGB_CHRM)),
                "tEXt", "a\u0000b".toByteArray()),
        )
        val (r, out) = packed(dir)
        // Unchanged: as it was, profile and all, without its text.
        ZipFile(out).use { z -> assertTrue(z.getInputStream(z.getEntry("com.a/icon.png")).readBytes().contentEquals(kept)) }
        ZipFile(out).use { z -> assertTrue(z.getInputStream(z.getEntry("com.c/icon.png")).readBytes().contentEquals(other)) }
        // Made smaller: drawn again in sRGB (without the profile its values are read as sRGB's).
        val small = image(out, "com.b/icon.png")
        assertEquals(Pictures.COLOR_MAX, small.width)
        assertTrue(grey(small.getRGB(256, 256)) in 0xb9..0xbf)
        assertEquals(1, r.resized)
        // Primaries kept as they were, the text left out.
        ZipFile(out).use { z ->
            val d = z.getInputStream(z.getEntry("com.d/icon.png")).readBytes()
            assertNotNull(Pictures.primaries(d))
            assertFalse(String(d, Charsets.ISO_8859_1).contains("tEXt"))
        }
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

    /**
     * Apps alike in every icon, calendar, clock and calendar background become aliases without their own copies of
     * those (an alias takes its app's, LIBRARY_FORMAT §4.3); unpack writes them out again, layers and clock entry
     * included, and pack makes the same zip of that.
     */
    @Test
    fun aliasesTakeCalendarsClocksAndLayers() {
        val icon = opaque()
        val days = (1..31).map { opaque(64 + it, 60) }
        fun app(pkg: String) = listOf("$pkg/icon.png" to icon, "$pkg/.icon_foreground.png" to shape(seed = 3), "$pkg/.calendar_background.png" to opaque(40),
            "$pkg/.clock_1.png" to opaque(50), "$pkg/.clock_2.png" to shape(seed = 4)) + days.mapIndexed { i, d -> "$pkg/.icon_${i + 1}.png" to d }
        val clock = """{"layers":["background","hour"],"default":[10,10,30]}"""
        val dir = folder(
            info("""{"format":2,"name":"T"}"""), *app("com.a").toTypedArray(), *app("com.b").toTypedArray(),
            LibraryZip.PACK_DATA to """{"clocks":{"com.a":$clock,"com.b":$clock}}""".toByteArray(),
        )
        assertEquals(1, Check(Library.open(dir)).run().dedupable)
        val (r, out) = packed(dir)
        assertEquals(mapOf("com.b" to "com.a"), infoOf(out)["aliases"])
        assertEquals(1 + 1 + 2 + 31, r.aliasExtras)
        assertFalse(names(out).any { it.startsWith("com.b/") })
        val data = ZipFile(out).use { z -> LibraryZip.packData(z.getInputStream(z.getEntry(LibraryZip.PACK_DATA)).readBytes())!! }
        assertEquals(setOf("com.a"), data.clocks.keys)
        // Read back: com.b has com.a's calendar, clock and calendar background.
        val c = Check(Library.open(out)).run()
        assertTrue(c.findings.none { it.code == "clock_icon" || it.code == "layer_icon" })
        LibraryZip.open(out).use { z ->
            val scan = LibraryZip.scan(z) { true }
            assertEquals(listOf("com.a", "com.b"), LibraryZip.calendars(scan).map { it.target })
            assertEquals(listOf("com.a", "com.b"), LibraryZip.clocks(scan).map { it.target })
            assertEquals(setOf("com.a", "com.b"), LibraryZip.dateBackgrounds(scan).keys)
        }
        // Written out again, every file of com.b's and its clock's entry; packed again, the same zip.
        val back = File(tmp.root, "back-alias-extras")
        val u = Unpack.run(Library.open(out), back, expandAliases = true, force = false)
        assertEquals(1 + 1 + 31 + 2 + 1, u.expanded)
        for (f in listOf("com.b/icon.png", "com.b/.icon_foreground.png", "com.b/.icon_31.png", "com.b/.clock_2.png", "com.b/.calendar_background.png"))
            assertTrue(f, File(back, f).isFile)
        assertEquals(setOf("com.a", "com.b"), LibraryZip.packData(File(back, LibraryZip.PACK_DATA).readBytes())!!.clocks.keys)
        val (_, again) = packed(back)
        assertEquals(names(out).sorted(), names(again).sorted())
        assertEquals(mapOf("com.b" to "com.a"), infoOf(again)["aliases"])
    }

    /**
     * Dark pictures of clocks and calendars (§2.12) stay beside what they are for through pack and unpack, an alias's
     * too; apps whose clocks are alike only in light mode are no aliases; what is missing in dark mode is said.
     */
    @Test
    fun darkClocksAndCalendars() {
        val clock = """{"layers":["background","hour"],"default":[10,10,30]}"""
        fun app(pkg: String, dial: Int) = listOf("$pkg/icon.png" to opaque(), "$pkg/.icon_dark.png" to shape(seed = 5), "$pkg/.clock_1.png" to opaque(50),
            "$pkg/.clock_1_dark.png" to opaque(dial), "$pkg/.clock_2.png" to shape(seed = 4), "$pkg/.calendar_background.png" to opaque(40),
            "$pkg/.calendar_background_dark.png" to opaque(41)) +
            (1..31).flatMap { listOf("$pkg/.icon_$it.png" to opaque(64 + it, 60), "$pkg/.icon_${it}_dark.png" to opaque(64 + it, 61)) }
        val dir = folder(
            info("""{"format":2,"name":"T"}"""), *app("com.a", 51).toTypedArray(), *app("com.b", 51).toTypedArray(), *app("com.c", 52).toTypedArray(),
            LibraryZip.PACK_DATA to """{"clocks":{"com.a":$clock,"com.b":$clock,"com.c":$clock},"calendarText":{"date":"#000","dark":{"date":"#FFF"}}}""".toByteArray(),
        )
        val (r, out) = packed(dir)
        assertEquals(mapOf("com.b" to "com.a"), infoOf(out)["aliases"])
        assertEquals(1 + 2 + 1 + 2 + 62, r.aliasExtras)
        val c = Check(Library.open(out)).run()
        assertEquals(listOf(2, 3, 3, 3), listOf(c.darks, c.darkClocks, c.darkCalendars, c.darkDateBackgrounds))
        assertTrue(c.findings.joinToString { it.code }, c.findings.none { "dark" in it.code || it.code == "calendar_text" })
        assertEquals(0xFFFFFFFF.toInt(), c.packDataRead.calendarText?.dark?.date)
        val back = File(tmp.root, "back-dark-clock")
        Unpack.run(Library.open(out), back, expandAliases = true, force = false)
        for ((f, _) in app("com.b", 51)) assertTrue(f, File(back, f).isFile)
        // The page shows the clock and the calendar, each with its dark version.
        val page = File(tmp.root, "dark-clock.html")
        Library.open(out).use { Preview.write(it, c, page) }
        assertEquals(3 * 4, Regex("<span class=\"c s").findAll(page.readText()).count())
        assertEquals(3 * 2, Regex("<span class=\"c s k\"").findAll(page.readText()).count())

        // One dark day missing, a clock without dark layers beside a dark icon, no dark text, a dark picture of nothing.
        val bad = folder(
            info("""{"format":2,"name":"T"}"""), *app("com.a", 51).filter { it.first != "com.a/.icon_7_dark.png" && it.first != "com.a/.clock_1_dark.png" }.toTypedArray(),
            "com.a/.clock_3_dark.png" to opaque(), LibraryZip.PACK_DATA to """{"clocks":{"com.a":$clock}}""".toByteArray(),
        )
        val f = Check(Library.open(bad)).run().also { assertEquals(listOf(0, 0, 1), listOf(it.darkClocks, it.darkCalendars, it.darkDateBackgrounds)) }.findings
        assertEquals(listOf("com.a/.icon_<day>_dark.png"), f.filter { it.code == "calendar_dark_days" }.map { it.path })
        assertEquals(listOf("com.a/.clock_<n>_dark.png"), f.filter { it.code == "clock_dark" }.map { it.path })
        assertEquals(listOf("com.a/.clock_3_dark.png"), f.filter { it.code == "dark_icon" }.map { it.path })
        assertTrue(f.any { it.code == "calendar_text_dark" })
    }

    /**
     * An alias of an entry point gives its package the app's dynamic pictures when written out (§2.11, §4.3); a package's
     * own alias comes first, whatever the order of the aliases.
     */
    @Test
    fun unpackGivesAnEntryPointsPackageItsAppsDynamicPictures() {
        val zip = zipOf(
            info("""{"format":2,"name":"T","aliases":{"com.e/com.e.Main":"com.a","com.f/com.f.Main":"com.a","com.f":"com.g"}}"""),
            "com.a/icon.png" to opaque(), "com.a/.dynamic_sunny.png" to opaque(30), "com.g/icon.png" to opaque(70), "com.g/.dynamic_fog.png" to opaque(90),
        )
        val back = File(tmp.root, "back-entry-dynamic")
        Unpack.run(Library.open(zip), back, expandAliases = true, force = false)
        assertTrue(File(back, "com.e/.dynamic_sunny.png").isFile)
        assertTrue(File(back, "com.f/.dynamic_fog.png").isFile)
        assertFalse(File(back, "com.f/.dynamic_sunny.png").exists())
        // (Each picture as the app has it.)
        assertTrue(File(back, "com.e/.dynamic_sunny.png").readBytes().contentEquals(File(back, "com.a/.dynamic_sunny.png").readBytes()))
        // Packed again: the same pictures, read back as before.
        val (_, again) = packed(back)
        LibraryZip.open(again).use { z ->
            val d = LibraryZip.dynamicPictures(LibraryZip.scan(z) { true })
            assertEquals(listOf("sunny"), d.getValue("com.e").keys.toList())
            assertEquals(listOf("fog"), d.getValue("com.f").keys.toList())
        }
    }

    /** A clock app that is an alias has its app's icon: no note that launchers show nothing for it. */
    @Test
    fun anAliasedClockHasAnIcon() {
        val clock = """{"layers":["background","hour"]}"""
        val dir = folder(
            info("""{"format":2,"name":"T","aliases":{"com.k":"com.a"}}"""), "com.a/icon.png" to opaque(),
            "com.k/.clock_1.png" to opaque(50), "com.k/.clock_2.png" to shape(),
            LibraryZip.PACK_DATA to """{"clocks":{"com.k":$clock,"com.z":$clock}}""".toByteArray(),
            "com.z/.clock_1.png" to opaque(50), "com.z/.clock_2.png" to shape(),
        )
        val notes = Check(Library.open(dir)).run().findings.filter { it.code == "clock_icon" }.map { it.path }
        assertEquals(listOf("com.z"), notes)
    }

    /** What is read only up to a limit says so. */
    @Test
    fun checkWarnsPastTheLimits() {
        val clocks = (0..LibraryZip.MAX_CLOCKS).joinToString(",") { """"com.c$it":{"layers":["hour"]}""" }
        val dir = folder(info("""{"format":2,"name":"T"}"""), "com.a/icon.png" to opaque(), LibraryZip.PACK_DATA to "{\"clocks\":{$clocks}}".toByteArray())
        assertTrue(Check(Library.open(dir)).run().findings.any { it.code == "clock_count" })
    }

    private fun zipOf(vararg files: Pair<String, ByteArray>): File {
        val f = File(tmp.root, "in${outs++}.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            for ((name, bytes) in files) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        return f
    }

    @Test
    fun aTooLargeInfoFileIsAnErrorAndUnpackKeepsIt() {
        val big = """{"format":2,"name":"T","x-pad":"${"a".repeat(LibraryZip.MAX_INFO_BYTES)}"}"""
        val zip = zipOf(info(big), "com.a/monochrome.png" to shape())
        val c = Check(Library.open(zip)).run()
        assertTrue(c.findings.any { it.code == "info_size" && it.level == Check.Level.ERROR })
        val dest = tmp.newFolder()
        Unpack.run(Library.open(zip), dest, expandAliases = false, force = true)
        assertEquals(big, File(dest, LibraryZip.INFO).readText())
    }

    @Test
    fun monetIconsAreJudgedAsHomeTintJudgesThem() {
        // 98 % opaque everywhere: no alpha under 250, so a picture to HomeTint. Check says so, and pack keeps its colours.
        val nearly = png(64, 64) { x, y -> (250 shl 24) or ((x * 4) shl 16) or (y * 4) }
        val dir = folder(info("""{"format":2,"name":"T"}"""), "com.a/monochrome.png" to nearly)
        assertTrue(Check(Library.open(dir)).run().findings.any { it.code == "mono_opaque" })
        val (r, zip) = packed(dir)
        assertEquals(0, r.reshaped)
        assertTrue((image(zip, "com.a/monochrome.png").getRGB(10, 10) and 0xffffff) != 0xffffff)
    }

    @Test
    fun misspeltDotNamesAreWarnings() {
        val dir = folder(info("""{"format":2,"name":"T"}"""), "com.a/icon.png" to opaque(), ".iconback.png" to opaque(), "com.a/.icon_01.png" to opaque(),
            "com.a/.MainActivity_monochrome.png" to shape(), ".DS_Store" to "x".toByteArray())
        val f = Check(Library.open(dir)).run().findings
        assertTrue(f.any { it.code == "ignored" && it.path == ".iconback.png" && ".iconback_1.png" in it.message })
        assertTrue(f.any { it.code == "ignored" && it.path == "com.a/.icon_01.png" && "leading zero" in it.message })
        assertTrue(f.any { it.code == "ignored" && it.path == "com.a/.MainActivity_monochrome.png" && "full class" in it.message })
        assertTrue(f.any { it.code == "hidden" })
    }

    @Test
    fun ofTwoIconsPackGoesByTheOneReadersTake() {
        val x = shape(seed = 1)
        val y = shape(seed = 2)
        // To readers com.a is X, the first; com.b, Y, is no alias of it. (A move to com.a/monochrome.png is blocked.)
        val zip = zipOf(info("""{"format":2,"name":"T"}"""), "icons/com.a.png" to x, "com.a/monochrome.png" to y, "com.b/monochrome.png" to y)
        assertTrue(Check(Library.open(zip)).run().findings.any { it.code == "mono_twice" })
        val (r, out) = packed(zip)
        assertEquals(0, r.aliasesAdded)
        assertEquals(listOf(LibraryZip.INFO, "icons/com.a.png", "com.a/monochrome.png", "com.b/monochrome.png"), names(out))
    }

    @Test
    fun anIncompleteActivityNameInAPackageFolderIsSaidSo() {
        val dir = folder(info("""{"format":2,"name":"T"}"""), "com.a/Main_icon.png" to opaque())
        val f = Check(Library.open(dir)).run().findings
        assertTrue(f.any { it.code == "activity_name" && it.path == "com.a/Main_icon.png" })
        assertFalse(f.any { it.code == "color_place" })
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

    @Test
    fun systemAppsTakesTheMostCompleteIconAlsoOutsideAFolderOrThroughAnAlias() {
        val dir = folder(info("""{"format":2,"name":"T","aliases":{"com.android.calculator2":"com.example.calc"}}"""),
            // (An entry point's icon only: nothing for another package to take.)
            "com.huawei.deskclock/com.huawei.deskclock.AlarmsMainActivity_icon.png" to opaque(),
            "com.sec.android.app.clockpackage/icon.png" to opaque(), "com.sec.android.app.clockpackage/monochrome.png" to shape(),
            "icons/com.android.calendar.png" to shape(seed = 3),
            "com.example.calc/icon.png" to opaque(32))
        val gaps = SystemAppKinds.gaps(Library.open(dir)).associateBy { it.role.key }
        assertEquals(setOf("clock", "calendar", "calculator"), gaps.keys)
        assertEquals("com.sec.android.app.clockpackage", gaps.getValue("clock").from)
        assertFalse("com.huawei.deskclock" in gaps.getValue("clock").missing)
        assertEquals(0, cli(ByteArrayOutputStream(), "system-apps", "--copy", dir.path))
        assertEquals(setOf("icon.png", "monochrome.png"), File(dir, "com.google.android.deskclock").list()!!.toSet())
        assertArrayEquals(File(dir, "icons/com.android.calendar.png").readBytes(), File(dir, "com.google.android.calendar/monochrome.png").readBytes())
        assertArrayEquals(File(dir, "com.example.calc/icon.png").readBytes(), File(dir, "com.google.android.calculator/icon.png").readBytes())
        assertTrue(SystemAppKinds.gaps(Library.open(dir)).isEmpty())
    }

    /** Chrome's icon isn't Samsung Internet's, nor Google Play's Galaxy Store's: products with their own logo keep to themselves. */
    @Test
    fun productsNeitherGiveNorTakeAnotherAppsIcon() {
        val products = listOf("com.android.chrome", "com.google.android.gm", "com.google.android.keep", "com.android.vending", "com.google.android.apps.photos")
        val dir = folder(info("""{"format":2,"name":"T"}"""), *products.map { "$it/icon.png" to opaque() }.toTypedArray())
        assertTrue(SystemAppKinds.gaps(Library.open(dir)).isEmpty())
        val browser = folder(info("""{"format":2,"name":"T"}"""), "com.huawei.browser/icon.png" to opaque(), "com.huawei.appmarket/icon.png" to opaque(32))
        val gap = SystemAppKinds.gaps(Library.open(browser)).single()
        assertTrue("com.sec.android.app.sbrowser" in gap.missing && "com.android.chrome" !in gap.missing)
    }

    @Test
    fun packWithANewNameLeavesNoTranslationOfTheOldOne() {
        val dir = folder(info("""{"format":2,"name":"Old","translations":{"zh":{"name":"旧名","description":"说明"},"ja":{"name":"旧"}}}"""), "com.a/icon.png" to opaque())
        val out = File(dir.parentFile, "renamed.zip")
        assertEquals(1, said("pack", dir.path, "-o", out.path, "--name", "n".repeat(81)).first)
        assertEquals(1, said("pack", dir.path, "-o", out.path, "--name", "").first)
        assertEquals(0, said("pack", dir.path, "-o", out.path, "--name", "New").first)
        val info = infoOf(out)
        assertEquals("New", info["name"])
        assertEquals(mapOf("zh" to mapOf("description" to "说明")), info["translations"])
    }

    @Test
    fun systemAppsListsAKindsOtherPackagesAndCopiesTheFolder() {
        val dir = folder(info("""{"format":2,"name":"T","id":"io.github.t.icons","version":"1.0"}"""),
            "com.google.android.contacts/icon.png" to opaque(), "com.google.android.contacts/monochrome.png" to shape(),
            "com.google.android.contacts/com.android.contacts.activities.PeopleActivity_monochrome.png" to shape(seed = 2),
            "com.example.app/icon.png" to opaque(32))
        val gaps = SystemAppKinds.gaps(Library.open(dir))
        assertEquals(listOf("contacts"), gaps.map { it.role.key })
        val missing = gaps[0].missing
        assertTrue("com.huawei.contacts" in missing && "com.samsung.android.app.contacts" in missing)
        // (Android's Contacts package is the Phone app too on many phones: not offered.)
        assertFalse("com.android.contacts" in missing)
        val buf = ByteArrayOutputStream()
        assertEquals(0, cli(buf, "system-apps", "--copy", "--json", dir.path))
        val copied = Json.obj(buf.toByteArray())!!["copied"] as List<*>
        assertEquals(missing, copied)
        for (pkg in missing) assertEquals(setOf("icon.png", "monochrome.png"), File(dir, pkg).list()!!.toSet())
        assertTrue(SystemAppKinds.gaps(Library.open(dir)).isEmpty())
        // Packed: the copies are aliases, and nothing is missing any more.
        val (_, zip) = packed(dir)
        val aliases = infoOf(zip)["aliases"] as Map<*, *>
        for (pkg in missing) assertEquals("com.google.android.contacts", aliases[pkg])
        assertTrue(SystemAppKinds.gaps(Library.open(zip)).isEmpty())
        // --copy takes a folder only.
        assertEquals(1, cli(ByteArrayOutputStream(), "system-apps", "--copy", zip.path))
    }

    @Test
    fun fromThemeWritesALibraryHomeTintTakes() {
        val module = ByteArrayOutputStream().also { b ->
            ZipOutputStream(b).use { z ->
                for ((n, bytes) in listOf("com.huawei.contacts.png" to opaque(), "com.example.app.png" to opaque(48),
                        "com.android.contacts.activities.DialtactsActivity.png" to opaque(40))) {
                    z.putNextEntry(ZipEntry(n)); z.write(bytes); z.closeEntry()
                }
            }
        }.toByteArray()
        val theme = File(tmp.root, "t.hwt")
        ZipOutputStream(theme.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("description.xml")); z.write("<HwTheme><title>T</title><author>A</author></HwTheme>".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("icons")); z.write(module); z.closeEntry()
        }
        val out = File(tmp.root, "t.zip")
        assertEquals(0, cli(ByteArrayOutputStream(), "from-theme", theme.path, "-o", out.path))
        val lib = Library.open(out)
        assertEquals(0, Check(lib).run().errors)
        assertTrue(names(out).any { it.endsWith("com.huawei.contacts/icon.png") })
        assertTrue(names(out).any { it.endsWith("com.example.app/icon.png") })
        // Huawei's and Honor's Phone icon, named by its entry point alone: Android's Contacts package's, as on those phones.
        assertTrue(names(out).any { it.endsWith("com.android.contacts/com.android.contacts.activities.DialtactsActivity_icon.png") })
        // Not written over the theme it reads.
        val sameName = File(tmp.root, "same.zip").also { theme.copyTo(it) }
        assertEquals(1, cli(ByteArrayOutputStream(), "from-theme", sameName.path, "--force"))
        assertTrue(ZipFile(sameName).use { it.getEntry("description.xml") != null })
        // Not again over it without --force; a file that is not a theme is refused.
        assertEquals(1, cli(ByteArrayOutputStream(), "from-theme", theme.path, "-o", out.path))
        assertEquals(1, cli(ByteArrayOutputStream(), "from-theme", out.path, "-o", File(tmp.root, "u.zip").path))
    }

    @Test
    fun fromThemeReadsOtherSystemsThemes() {
        // HyperOS: icons a zip of drawables; OriginOS: an icons folder with its description.
        val icons = ByteArrayOutputStream().also { b ->
            ZipOutputStream(b).use { z ->
                z.putNextEntry(ZipEntry("res/drawable-xxhdpi/com.example.app.png")); z.write(opaque()); z.closeEntry()
            }
        }.toByteArray()
        val mtz = File(tmp.root, "m.mtz")
        ZipOutputStream(mtz.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("description.xml")); z.write("<theme><title>M</title><author>A</author><version>1.0</version></theme>".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("icons")); z.write(icons); z.closeEntry()
        }
        val out = File(tmp.root, "m.zip")
        assertEquals(0, cli(ByteArrayOutputStream(), "from-theme", mtz.path, "-o", out.path))
        assertEquals(0, Check(Library.open(out)).run().errors)
        assertTrue(names(out).any { it.endsWith("com.example.app/icon.png") })
        val itz = File(tmp.root, "v.itz")
        ZipOutputStream(itz.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("description.xml")); z.write("<theme><title>V</title></theme>".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("icons/com.example.other.png")); z.write(opaque()); z.closeEntry()
            z.putNextEntry(ZipEntry("launcher/icon_mask.png")); z.write(shape()); z.closeEntry()
        }
        val out2 = File(tmp.root, "v.zip")
        assertEquals(0, cli(ByteArrayOutputStream(), "from-theme", itz.path, "-o", out2.path))
        assertTrue(names(out2).any { it.endsWith("com.example.other/icon.png") })
        // No temporary files left beside it.
        assertTrue(tmp.root.listFiles()!!.none { it.name.startsWith("hometint-theme") })
    }

    @Test
    fun upgradeRaisesTheVersionsLastNumber() {
        assertEquals("1.3", Upgrade.bump("1.2"))
        assertEquals("2.0.10", Upgrade.bump("2.0.9"))
        assertEquals("1.10-beta", Upgrade.bump("1.9-beta"))
        assertEquals("1.1", Upgrade.bump(""))
        assertEquals("v.1", Upgrade.bump("v"))
        // (One HomeTint would take as older, the text after the numbers compared as text: the next version instead.)
        assertEquals("1.1", Upgrade.bump("1.0-beta9"))
    }

    @Test
    fun packKeepsReadmesAndLicencesAndCheckSaysWhatWouldBeRefused() {
        val dir = folder(info("""{"format":2,"name":"T","id":"io.github.t.icons","version":"1.0"}"""), "com.a/monochrome.png" to shape(),
            "LICENSE" to "CC BY 4.0".toByteArray(), "com.a/README.md" to "x".toByteArray(), "notes.psd" to ByteArray(10))
        val (r, zip) = packed(dir)
        assertEquals(2, r.sideFiles)
        assertTrue("LICENSE" in names(zip) && "com.a/README.md" in names(zip))
        assertFalse("notes.psd" in names(zip))
        assertEquals(0, Check(Library.open(zip)).run().errors)
        // No icon: an error; no licence: a note; two covers: a warning.
        val empty = Check(Library.open(folder(info("""{"format":2,"name":"T"}"""), "cover.png" to opaque(), "cover.webp" to opaque()))).run()
        assertTrue(empty.findings.any { it.code == "no_icons" && it.level == Check.Level.ERROR })
        assertTrue(empty.findings.any { it.code == "license" && it.level == Check.Level.NOTE })
        assertTrue(empty.findings.any { it.code == "cover_twice" })
    }

    @Test
    fun unpackWritesMisspeltPicturesOutToBeRenamed() {
        val zip = File(tmp.root, "dots.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            for ((n, bytes) in listOf(LibraryZip.INFO to """{"format":2,"name":"T"}""".toByteArray(), "com.a/monochrome.png" to shape(),
                    ".iconbak.png" to opaque(), ".DS_Store" to ByteArray(4))) {
                z.putNextEntry(ZipEntry(n)); z.write(bytes); z.closeEntry()
            }
        }
        val dest = File(tmp.root, "dots")
        assertEquals(0, cli(ByteArrayOutputStream(), "unpack", zip.path, "-o", dest.path))
        assertTrue(File(dest, ".iconbak.png").isFile)
        assertFalse(File(dest, ".DS_Store").exists())
    }

    @Test
    fun upgradeBringsASystemRedrawZipUpToDateKeepingEveryApp() {
        val zip = File(tmp.root, "old.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            for ((n, bytes) in listOf("com.google.android.contacts.png" to shape(), "com.example.app.png" to shape(seed = 3))) {
                z.putNextEntry(ZipEntry(n)); z.write(bytes); z.closeEntry()
            }
        }
        val out = File(tmp.root, "new.zip")
        assertEquals(0, cli(ByteArrayOutputStream(), "upgrade", zip.path, "-o", out.path))
        val info = infoOf(out)
        assertEquals(LibraryZip.FORMAT, (info["format"] as Number).toInt())
        Library.open(out).use { lib ->
            val apps = Check(lib).run().apps()
            assertTrue("com.google.android.contacts" in apps && "com.example.app" in apps)
            assertTrue("com.samsung.android.app.contacts" in apps && "com.huawei.contacts" in apps)
            assertTrue(SystemAppKinds.gaps(lib).isEmpty())
        }
        // Not over an existing file without --force; --version sets it; --no-system-apps adds none.
        assertEquals(1, cli(ByteArrayOutputStream(), "upgrade", zip.path, "-o", out.path))
        val said = ByteArrayOutputStream()
        val code = PrintStream(said, true, "UTF-8").let { ps -> Cli(ps, ps, interactive = false).run(arrayOf("upgrade", zip.path, "-o", out.path, "--force", "--version", "3.0", "--no-system-apps")) }
        assertEquals(said.toString("UTF-8"), 0, code)
        assertEquals("3.0", infoOf(out)["version"])
        assertEquals(setOf("com.google.android.contacts", "com.example.app"), Library.open(out).use { Check(it).run().apps() })
        assertEquals(2, cli(ByteArrayOutputStream(), "upgrade", zip.path, "-o", out.path, "--force", "--version", "3.0", "--keep-version"))
    }

    /** `preview` writes one self-contained page: each picture once, aliases shown with their icons, findings listed. */
    @Test
    fun previewWritesOnePageWithEveryApp() {
        val a = shape(seed = 1)
        val dir = folder(
            info("""{"format":2,"name":"Pre <view>","aliases":{"com.b":"com.a"}}"""),
            "com.a/monochrome.png" to a, "com.a/icon.png" to opaque(),
            "com.c/monochrome.png" to a,
        )
        val page = File(tmp.root, "p.html")
        val out = ByteArrayOutputStream()
        assertEquals(0, cli(out, "preview", dir.path, "-o", page.path, "--lang", "en"))
        val html = page.readText()
        for (app in listOf("com.a", "com.b", "com.c")) assertTrue(app, "<code>$app</code>" in html)
        assertTrue("Pre &lt;view&gt;" in html)
        assertFalse("http://" in html.replace("http://www.w3.org", "") || "https://" in html)
        // The same Monet picture of com.a and com.c is in the page once; com.a's colour icon is the second.
        assertEquals(2, Regex("data:image/png;base64,").findAll(html).count())
        assertTrue(out.toString("UTF-8").contains("3 apps"))
        // An existing page is replaced only with --force.
        assertEquals(1, cli(ByteArrayOutputStream(), "preview", dir.path, "-o", page.path))
        assertEquals(0, cli(ByteArrayOutputStream(), "preview", dir.path, "-o", page.path, "--force"))
    }

    /** What the tool says on both streams, and its exit code. */
    private fun said(vararg args: String): Pair<Int, String> {
        val buf = ByteArrayOutputStream()
        val code = PrintStream(buf, true, "UTF-8").let { Cli(it, it, interactive = false).run(arrayOf("--lang", "en", *args)) }
        return code to buf.toString("UTF-8")
    }

    /** A clock is named by its app in the pack data file: its copies for other phones' clock apps are clocks too, and so aliases. */
    @Test
    fun copiesOfAClockAppKeepItsClock() {
        val dir = folder(info("""{"format":2,"name":"T","id":"io.github.t.icons","version":"1.0"}"""), "com.android.deskclock/icon.png" to opaque(),
            "com.android.deskclock/.clock_1.png" to opaque(50), "com.android.deskclock/.clock_2.png" to shape(),
            LibraryZip.PACK_DATA to """{"clocks":{"com.android.deskclock":{"layers":["background","hour"]}}}""".toByteArray())
        val missing = SystemAppKinds.gaps(Library.open(dir)).single { it.role.key == "clock" }.missing
        val out = File(tmp.root, "clock.zip")
        val (code, text) = said("upgrade", dir.path, "-o", out.path)
        assertEquals(text, 0, code)
        // (The files stay with the first of them by name, which the others are aliases of.)
        val all = missing + "com.android.deskclock"
        assertEquals((all - all.min()).associateWith { all.min() }, infoOf(out)["aliases"])
        val c = Library.open(out).use { Check(it).run() }
        assertEquals(c.findings.toString(), 0, c.warnings)
        assertEquals(all.size, c.clocks)
    }

    /** [zip] with the data of its entry [name] damaged (its last bytes, so the headers stay as they are). */
    private fun damage(zip: File, name: String) {
        val b = zip.readBytes()
        val at = String(b, Charsets.ISO_8859_1).indexOf(name) + name.length
        for (i in at + 2 until at + 40) b[i] = 0xff.toByte()
        zip.writeBytes(b)
    }

    /** One picture that can't be read costs its app the icon, as in HomeTint: the rest is checked, packed and upgraded. */
    @Test
    fun aDamagedPictureIsNamedAndTheRestGoesOn() {
        val broken = shape(seed = 2).also { it.fill(0x55, it.size - 40, it.size - 14) }
        val dir = folder(info("""{"format":2,"name":"T","version":"1.0"}"""), "com.a/monochrome.png" to shape(), "com.b/monochrome.png" to broken)
        val zip = zipOf(info("""{"format":2,"name":"T","version":"1.0"}"""), "com.a/monochrome.png" to shape(), "com.b/monochrome.png" to shape(seed = 2))
        damage(zip, "com.b/monochrome.png")
        for (src in listOf(dir, zip)) {
            val c = Library.open(src).use { Check(it).run() }
            assertEquals(listOf("com.b/monochrome.png"), c.findings.filter { it.code == "image_broken" }.map { it.path })
            for (command in listOf("pack", "upgrade")) {
                val out = File(tmp.root, "$command${outs++}.zip")
                val (code, text) = said(command, src.path, "-o", out.path)
                assertEquals(text, 0, code)
                assertTrue(text, "com.b/monochrome.png: " in text)
                assertEquals(setOf("com.a"), Library.open(out).use { Check(it).run().apps() })
            }
        }
        // Unpacking it whole can't be done: said with the file's name.
        val (code, text) = said("unpack", zip.path, "-o", File(tmp.root, "damaged").path)
        assertEquals(1, code)
        assertTrue(text, "com.b/monochrome.png" in text && "bug" !in text)
    }

    /** `unpack --force` over an earlier version's folder brings the aliases' files up to date too. */
    @Test
    fun unpackingANewVersionOverAnOldOneReplacesTheAliasesFiles() {
        val dest = File(tmp.root, "work")
        val versions = listOf(1, 2).map { v ->
            zipOf(info("""{"format":2,"name":"T","aliases":{"com.b":"com.a"}}"""), "com.a/monochrome.png" to shape(seed = v))
        }
        assertEquals(0, said("unpack", versions[0].path, "-o", dest.path, "--expand-aliases").first)
        val (code, text) = said("unpack", versions[1].path, "-o", dest.path, "--expand-aliases", "--force")
        assertEquals(0, code)
        assertFalse(text, "kept in" in text)
        assertTrue(shape(seed = 2).contentEquals(File(dest, "com.b/monochrome.png").readBytes()))
    }

    /** A name this system has no file for stops `unpack` before anything is written. */
    @Test
    fun unpackChecksEveryNameFirst() {
        org.junit.Assume.assumeTrue(File.separatorChar == '\\')
        for (name in listOf("icons/a:b.png", "icons/what?.png")) {
            val dest = File(tmp.root, "names${outs++}")
            val (code, text) = said("unpack", zipOf(info("""{"format":2,"name":"T"}"""), "com.a/monochrome.png" to shape(), name to shape()).path, "-o", dest.path)
            assertEquals(1, code)
            assertTrue(text, name in text && "bug" !in text)
            assertTrue(dest.list().isNullOrEmpty())
        }
    }

    @Test
    fun anOutputIsNeverAFolderAndItsFolderIsMade() {
        val dir = folder(info("""{"format":2,"name":"T"}"""), "com.a/monochrome.png" to shape())
        val taken = tmp.newFolder()
        for (command in listOf("pack", "upgrade", "preview")) {
            assertEquals(command, 1, said(command, dir.path, "-o", taken.path, "--force").first)
            assertTrue(taken.isDirectory)
            val (code, text) = said(command, dir.path, "-o", File(tmp.root, "new/$command/out").path)
            assertEquals(text, 0, code)
        }
        val file = File(tmp.root, "file").apply { writeText("x") }
        assertEquals(1, said("init", file.path).first)
        // A library folder in the way of a file: what the system says, not a bug of the tool.
        val (code, text) = said("preview", dir.path, "-o", File(file, "p.html").path)
        assertEquals(1, code)
        assertFalse(text, "bug" in text)
    }

    @Test
    fun forgottenAndUnwantedValuesAreSaid() {
        val dir = folder(info("""{"format":2,"name":"T"}"""), "com.a/monochrome.png" to shape())
        assertEquals(2, said("pack", dir.path, "-o", "--force").first)
        assertEquals(2, said("pack", dir.path, "--name", "--force").first)
        assertEquals(2, said("check", dir.path, "--strict=false").first)
        assertEquals(0, said("pack", dir.path, "--name=--force", "--out=" + File(tmp.root, "named.zip").path).first)
        assertEquals("--force", infoOf(File(tmp.root, "named.zip"))["name"])
    }

    /** A library's names reach neither the terminal's controls nor, in the report, the console's encoding. */
    @Test
    fun aLibrarysNamesAreShownPlain() {
        val dir = folder(info("""{"format":2,"name":"海盐","\u001b[2J\nResult":1}"""), "com.a/monochrome.png" to shape())
        val text = said("check", dir.path).second
        assertTrue(text, "\\u001B[2J\\u000AResult" in text)
        val (_, report) = said("check", "--json", dir.path)
        assertTrue(report, report.trim().all { it in ' '..'~' })
        assertEquals("海盐", (Json.obj(report.toByteArray())!!["library"] as Map<*, *>)["name"])
    }

    /** A picture over 2 MB goes in when it is small enough as packed, and is left out when it isn't. */
    @Test
    fun aLargePictureIsPackedAsItFits() {
        val noise = java.util.Random(1)
        val big = png(1200, 1200) { _, _ -> noise.nextInt() or (0xff shl 24) }
        assertTrue(big.size > LibraryZip.MAX_ENTRY_BYTES)
        val dir = folder(info("""{"format":2,"name":"T"}"""), "com.a/icon.png" to big)
        val (r, zip) = packed(dir)
        assertEquals(1, r.resized)
        assertEquals(setOf("com.a"), Library.open(zip).use { Check(it).run().apps() })
        assertEquals(1, packed(dir) { Pack.Options(it, lossless = true) }.first.skipped.size)
    }

    /** Past what readers read, `pack` stops: nothing is left out without a word. */
    @Test
    fun moreIconsThanReadersReadAreNotLeftOut() {
        val icon = shape(16)
        val zip = zipOf(*Array(LibraryZip.MAX_ENTRIES + 1) { "com.a$it/monochrome.png" to icon })
        assertEquals(1, Library.open(zip).use { it.overLimit })
        val out = File(tmp.root, "over.zip")
        val (code, text) = said("pack", zip.path, "-o", out.path)
        assertEquals(1, code)
        assertTrue(text, "split the library" in text)
        assertFalse(out.exists())
    }

    @Test
    fun aZipOfTooManyEntriesIsRefusedWithTheirNumber() {
        val zip = zipOf(*Array(LibraryZip.MAX_ZIP_ENTRIES + 1) { "f$it" to ByteArray(0) })
        val (code, text) = said("check", zip.path)
        assertEquals(1, code)
        assertTrue(text, "${LibraryZip.MAX_ZIP_ENTRIES + 1} entries" in text)
    }

    @Test
    fun aVersionTooLongForReadersIsNotWritten() {
        val dir = folder(info("""{"format":2,"name":"T","version":"1.0.0.0.0.0.0.0.0.99"}"""), "com.a/monochrome.png" to shape())
        val out = File(tmp.root, "v.zip")
        assertEquals(1, said("upgrade", dir.path, "-o", out.path).first)
        assertFalse(out.exists())
        assertEquals(0, said("upgrade", dir.path, "-o", out.path, "--version", "1.1").first)
    }

    /** The page shows the icons for no app too, by their path. */
    @Test
    fun previewShowsTheIconsToPickByHand() {
        val dir = folder(info("""{"format":2,"name":"T"}"""), "com.a/monochrome.png" to shape(), "icons/star.png" to shape(seed = 1), ".moon_icon.png" to opaque())
        val page = File(tmp.root, "hand.html")
        assertEquals(0, said("preview", dir.path, "-o", page.path).first)
        val html = page.readText()
        assertTrue("<code>icons/star.png</code>" in html && "<code>.moon_icon.png</code>" in html)
        assertEquals(3, Regex("data:image/png;base64,").findAll(html).count())
    }
}
