// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import moe.shiomi.hometint.app.TestContext
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.format.Safe
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Backups: what an export holds, and that a restore keeps only what it can check. (Images are decoded and drawn again
 * by Android's BitmapFactory, which unit tests don't have: here every image counts as unreadable, so only files already
 * on the phone stay referenced. That part is checked on a device.)
 */
class BackupTest {
    private val ctx = TestContext()

    private val mask = "i" + "a".repeat(40)
    private val missing = "i" + "b".repeat(40)
    private val color = "c" + "c".repeat(40)
    private val source = "s" + "d".repeat(40)

    private val config = Config(
        rules = linkedMapOf(
            "com.a" to AppRule(Rules.Kind.GENERATED, mode = GenMode.LUMA),
            "com.b" to AppRule(Rules.Kind.FILE, arg = mask, origin = Origin(Origin.KIND_IMAGE, src = source, name = "b.png")),
            "com.c" to AppRule(Rules.Kind.FILE, arg = missing),
            "com.d/com.d.Main" to AppRule(Rules.Kind.REDRAW, arg = "com.e", scale = 0.9f),
        ),
        libraries = listOf(LibraryRef("L1", "One", true, 2, 1, author = "Mio"), LibraryRef("L2", "Two", false, 0, 0)),
        colorRules = linkedMapOf("com.a" to ColorRule(color, ColorShape.SYSTEM, "library", "A"), "com.f" to ColorRule(null)),
        systemIcons = true,
    )
    private val l1 = listOf(LibIcon("x", mask, "com.x"), LibIcon("y", missing, "com.y"), LibIcon("z", color, "com.z", color = true))

    private val other = TestContext()

    @Before
    fun setUp() {
        Store.init(ctx)
        Store.replaceAll(Config())
        // (File.renameTo doesn't replace a file on Windows, where these tests run; Android's rename does. So every file
        // the store saves is written once per test: the configuration saved here goes again.)
        File(ctx.filesDir, "config.json").delete()
    }

    @After
    fun tearDown() {
        UiPrefs.setCommunity(ctx, true)
        ctx.delete()
        other.delete()
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    private fun names(zip: ByteArray): Set<String> = ZipInputStream(ByteArrayInputStream(zip)).use { z ->
        generateSequence { z.nextEntry }.map { it.name }.toSet()
    }

    private fun here(dir: File, id: String) = File(dir, "$id.png").writeBytes(byteArrayOf(1, 2, 3))

    @Test
    fun restoreKeepsWhatItCanCheck() {
        here(Store.iconsDir, mask)
        here(Store.colorsDir, color)
        val ui = JSONObject().put("night_mode", "DARK")
        val backup = zip(
            "config.json" to config.toJson().toString().toByteArray(),
            "ui.json" to ui.toString().toByteArray(),
            "libraries/L1.json" to Config.libIconsToJson(l1).toString().toByteArray(),
            "libraries/x.json" to "{}".toByteArray(),
        )
        var got: JSONObject? = null
        val count = Backup.import(ByteArrayInputStream(backup)) { got = it }
        val c = Store.config
        // com.c's mask is neither in the backup nor on the phone; L2 has no icon list in it. (Sets: the org.json used
        // in unit tests keeps no key order, Android's does.)
        assertEquals(setOf("com.a", "com.b", "com.d/com.d.Main"), c.rules.keys)
        assertEquals(listOf("L1"), c.libraries.map { it.id })
        assertEquals(4, count)
        assertEquals(config.rules["com.a"], c.rules["com.a"])
        assertEquals(config.rules["com.d/com.d.Main"], c.rules["com.d/com.d.Main"])
        // The source image is gone: the rule stays, without a way to make the mask again.
        assertNull(c.rules.getValue("com.b").origin?.src)
        assertEquals("b.png", c.rules.getValue("com.b").origin?.name)
        assertEquals(listOf("x", "z"), Store.libraryIcons("L1").map { it.name })
        assertEquals(config.colorRules, c.colorRules)
        // System icon files need root: a restore never switches them on.
        assertFalse(c.systemIcons)
        assertEquals(ui.toString(), got.toString())
        // Saved for the next start.
        assertEquals(c, Config.fromJson(JSONObject(File(ctx.filesDir, "config.json").readText())))
    }

    @Test
    fun exportHoldsEverythingTheConfigurationUses() {
        here(Store.iconsDir, mask)
        here(Store.colorsDir, color)
        here(Store.sourcesDir, source)
        Store.writeLibrary("L1", l1)
        Store.writeLibrary("L2", emptyList())
        Store.replaceAll(config)
        UiPrefs.setCommunity(ctx, false)
        val out = ByteArrayOutputStream()
        Backup.export(out)
        val backup = out.toByteArray()
        assertEquals(
            setOf("config.json", "ui.json", "libraries/L1.json", "libraries/L2.json", "icons/$mask.png", "colors/$color.png", "sources/$source.png"),
            names(backup),
        )

        // And back, on a phone that has the images already (see the class comment): everything but com.c's missing mask.
        Store.init(other)
        for ((dir, id) in listOf(Store.iconsDir to mask, Store.colorsDir to color, Store.sourcesDir to source)) here(dir, id)
        UiPrefs.setCommunity(ctx, true)
        var got: JSONObject? = null
        Backup.import(ByteArrayInputStream(backup)) { got = it }
        assertEquals(config.copy(rules = config.rules - "com.c", systemIcons = false), Store.config)
        assertEquals(listOf("x", "z"), Store.libraryIcons("L1").map { it.name })
        assertEquals(false, got?.getBoolean("community"))
    }

    @Test
    fun uiChoicesAreOptionalAndChecked() {
        val cfg = "config.json" to Config().toJson().toString().toByteArray()
        val calls = ArrayList<JSONObject>()
        Backup.import(ByteArrayInputStream(zip(cfg))) { calls += it }
        Backup.import(ByteArrayInputStream(zip(cfg, "ui.json" to "not json".toByteArray()))) { calls += it }
        val big = JSONObject().put("night_mode", "DARK").put("pad", "x".repeat(5000))
        Backup.import(ByteArrayInputStream(zip(cfg, "ui.json" to big.toString().toByteArray()))) { calls += it }
        assertTrue(calls.toString(), calls.isEmpty())
    }

    /** A restore's images: those already here are kept (named by content, they are the same), the rest decoded. */
    @Test
    fun imagesAlreadyHereAreKept() {
        here(Store.iconsDir, mask)
        val cfg = Config(rules = linkedMapOf("com.a" to AppRule(Rules.Kind.FILE, arg = mask), "com.b" to AppRule(Rules.Kind.FILE, arg = missing)))
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(40) { it.toByte() }
        Backup.import(ByteArrayInputStream(zip(
            "config.json" to cfg.toJson().toString().toByteArray(), "icons/$mask.png" to png, "icons/$missing.png" to png,
        )))
        // (com.b's picture would be decoded: unreadable in unit tests, see the class comment.)
        assertEquals(setOf("com.a"), Store.config.rules.keys)
        assertTrue(File(Store.iconsDir, "$mask.png").readBytes().contentEquals(byteArrayOf(1, 2, 3)))
    }

    /**
     * Settings moving over from the other edition (trusted): HomeTint's own files go in as they are, without decoding;
     * a file whose bytes don't hash to its name, or that isn't a PNG, is decoded like any (here: dropped, see the class
     * comment). From anywhere else every image is decoded.
     */
    @Test
    fun aMoveKeepsHomeTintsOwnFilesAsTheyAre() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(40) { it.toByte() }
        val own = Store.idOf('i', png)
        val forged = Store.idOf('i', png + byteArrayOf(7)) // named after other bytes than it holds
        val text = "not a picture".toByteArray()
        val notPng = Store.idOf('i', text)
        val ownColor = Store.idOf('c', png)
        val cfg = Config(
            rules = linkedMapOf(
                "com.a" to AppRule(Rules.Kind.FILE, arg = own),
                "com.b" to AppRule(Rules.Kind.FILE, arg = forged),
                "com.c" to AppRule(Rules.Kind.FILE, arg = notPng),
            ),
            colorRules = linkedMapOf("com.a" to ColorRule(ownColor)),
        )
        val backup = zip(
            "config.json" to cfg.toJson().toString().toByteArray(),
            "icons/$own.png" to png, "icons/$forged.png" to png, "icons/$notPng.png" to text, "colors/$ownColor.png" to png,
        )
        Backup.import(ByteArrayInputStream(backup))
        assertTrue(Store.config.rules.isEmpty())
        assertFalse(File(Store.iconsDir, "$own.png").exists())

        Store.init(other)
        Backup.import(ByteArrayInputStream(backup), trusted = true)
        assertEquals(setOf("com.a"), Store.config.rules.keys)
        assertTrue(File(Store.iconsDir, "$own.png").readBytes().contentEquals(png))
        assertEquals(ownColor, Store.config.colorRules["com.a"]?.file)
        assertFalse(File(Store.iconsDir, "$forged.png").exists())
        assertFalse(File(Store.iconsDir, "$notPng.png").exists())
    }

    /** Settings that can't be saved stop the restore after its libraries were written: those go back to theirs. */
    @Test
    fun aRestoreThatFailsAtTheSettingsPutsTheLibrariesBack() {
        val here = listOf(LibIcon("here", mask, "com.x"))
        here(Store.iconsDir, mask)
        val cfg = Config(libraries = listOf(LibraryRef("L1", "One", true, 1, 0)))
        Store.writeLibrary("L1", here)
        Store.replaceAll(cfg)
        val icons = Config.libIconsToJson(listOf(LibIcon("backup", mask, "com.y"))).toString().toByteArray()
        val backup = zip("config.json" to cfg.copy(scale = 0.9f).toJson().toString().toByteArray(), "libraries/L1.json" to icons)
        // (A folder with something in it can't be replaced by the previous copy.)
        Durable.previous(File(ctx.filesDir, "config.json")).apply { delete() }.resolve("full").mkdirs()
        assertThrows(java.io.IOException::class.java) { Backup.import(ByteArrayInputStream(backup), trusted = true) }
        assertEquals(cfg, Store.config)
        assertEquals(here, Store.libraryIcons("L1"))
        assertEquals(here, Config.libIconsFromJson(JSONObject(File(Store.librariesDir, "L1.json").readText())))
    }

    /** With settings that couldn't be read, HomeTint's icons in the system's places stay on where they are there. */
    @Test
    fun aRestoreOverUnreadableSettingsKeepsTheSystemIcons() {
        val backup = zip("config.json" to Config().toJson().toString().toByteArray())
        for (written in listOf(true, false)) {
            File(ctx.filesDir, "config.json").writeText("{")
            Durable.previous(File(ctx.filesDir, "config.json")).delete()
            ctx.getSharedPreferences("system_icons", 0).edit().putBoolean("written", written).commit()
            Store.init(ctx)
            assertTrue(Store.configUnreadable)
            Backup.import(ByteArrayInputStream(backup), trusted = true)
            assertEquals(written, Store.config.systemIcons)
        }
    }

    /** A picture that can't be saved (here: the icons folder is a file) stops the restore: nothing is replaced. */
    @Test
    fun aRestoreThatCannotSaveChangesNothing() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(40) { (it * 3).toByte() }
        val own = Store.idOf('i', png)
        val cfg = Config(rules = linkedMapOf("com.a" to AppRule(Rules.Kind.FILE, arg = own)))
        val backup = zip("config.json" to cfg.toJson().toString().toByteArray(), "icons/$own.png" to png)
        File(other.filesDir, "icons").apply { parentFile?.mkdirs() }.writeText("not a folder")
        Store.init(other)
        assertThrows(java.io.IOException::class.java) { Backup.import(ByteArrayInputStream(backup), trusted = true) }
        assertEquals(Config(), Store.config)
    }

    @Test
    fun notABackup() {
        assertThrows(Backup.NotABackupException::class.java) {
            Backup.import(ByteArrayInputStream(zip("hello.txt" to "hi".toByteArray(), "ui.json" to "{}".toByteArray())))
        }
        assertThrows(Backup.NotABackupException::class.java) { Backup.import(ByteArrayInputStream("not a zip".toByteArray())) }
        assertEquals(Config(), Store.config)
    }

    /**
     * A backup past a limit is refused whole: restoring it in part (a library or a picture left out) would replace the
     * configuration with less, and the automatic backup would then replace the good copy with that.
     */
    @Test
    fun aBackupPastALimitIsRefusedWhole() {
        Store.replaceAll(config.copy(libraries = emptyList()))
        val before = Store.config
        val cfg = "config.json" to config.toJson().toString().toByteArray()
        // A library listing more icons than a library holds (it would be cut when read).
        val tooMany = Config.libIconsToJson(List(Config.MAX_LIBRARY_ICONS + 1) { LibIcon("x$it", mask, null) }).toString().toByteArray()
        assertThrows(Backup.TooLargeException::class.java) { Backup.import(ByteArrayInputStream(zip(cfg, "libraries/L1.json" to tooMany))) }
        // A picture past the size of any HomeTint writes.
        val huge = ByteArray((4 shl 20) + 1)
        assertThrows(Backup.TooLargeException::class.java) { Backup.import(ByteArrayInputStream(zip(cfg, "icons/$mask.png" to huge))) }
        assertEquals(before, Store.config)
    }

    /** A large library's icon list (more than the 4 MB an image may have) comes back whole. */
    @Test
    fun aLargeLibraryComesBackWhole() {
        here(Store.iconsDir, mask)
        // (Long names as a library from elsewhere may have: some 5 MB in all.)
        val icons = List(Config.MAX_LIBRARY_ICONS) { LibIcon("icon $it " + "名".repeat(80), mask, "com.app$it") }
        val json = Config.libIconsToJson(icons).toString().toByteArray()
        assertTrue(json.size > 4 shl 20)
        val cfg = Config(libraries = listOf(LibraryRef("L1", "One", true, icons.size, 0)))
        Backup.import(ByteArrayInputStream(zip("config.json" to cfg.toJson().toString().toByteArray(), "libraries/L1.json" to json)))
        assertEquals(listOf("L1"), Store.config.libraries.map { it.id })
        assertEquals(Config.MAX_LIBRARY_ICONS, Store.libraryIcons("L1").size)
    }

    /** How far a backup and a restore are only grows, up to the end. */
    @Test
    fun progressGoesUpToTheEnd() {
        val ids = List(600) { "c" + "%040x".format(it) }
        ids.forEach { here(Store.colorsDir, it) }
        val icons = ids.mapIndexed { i, id -> LibIcon("icon$i", id, "com.app$i", color = true) }
        Store.writeLibrary("L1", icons)
        Store.replaceAll(Config(libraries = listOf(LibraryRef("L1", "One", true, icons.size, icons.size))))
        val saved = ArrayList<Float>()
        val out = ByteArrayOutputStream()
        Backup.export(out) { saved += it }
        assertEquals(saved.sorted(), saved)
        assertEquals(1f, saved.last())
        assertTrue(Backup.size() in 1..out.size().toLong())
        val read = ArrayList<Float>()
        Backup.import(ByteArrayInputStream(out.toByteArray()), progress = { read += it }) {}
        assertEquals(read.sorted(), read)
        assertTrue(read.last() <= 1f)
        assertEquals(600, Store.libraryIcons("L1").size)
    }

    @Test
    fun entriesOutsideTheArchiveAreRefused() {
        for (name in listOf("../config.json", "/config.json", "icons/../../x.png", "a\\..\\config.json")) {
            assertThrows(name, Safe.UnsafeZipException::class.java) {
                Backup.import(ByteArrayInputStream(zip(name to Config().toJson().toString().toByteArray())))
            }
        }
    }
}
