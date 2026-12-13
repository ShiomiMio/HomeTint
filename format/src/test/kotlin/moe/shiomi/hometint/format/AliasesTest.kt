// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Aliases (§4.3): an app using another app's icons. A library HomeTint exports has one for every app sharing another's
 * icons, thousands in a large one: all of them are read, and what they add is counted as the app counts it.
 */
class AliasesTest {
    private val dir: File = Files.createTempDirectory("aliases").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52,
        0, 0, 0, 64, 0, 0, 0, 64, 8, 6, 0, 0, 0, 0, 0, 0)

    private fun zip(info: String, vararg images: String): File = File(dir, "l${info.hashCode()}.zip").also { f ->
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry(LibraryZip.INFO)); z.write(info.toByteArray()); z.closeEntry()
            for (p in images) { z.putNextEntry(ZipEntry(p)); z.write(png); z.closeEntry() }
        }
    }

    /** Icons and the other pictures are counted apart (§6): layers past the 20000th picture are read. */
    @Test
    fun layersOfALargeLibraryAreReadBesideItsIcons() {
        val icons = (0 until LibraryZip.MAX_ENTRIES + 3).map { "com.p$it/icon.png" }
        val layers = (0 until 5).flatMap { listOf("com.p$it/.icon_foreground.png", "com.p$it/.icon_background.png") }
        val f = zip("""{"format":2,"name":"Large"}""", *(icons + layers).toTypedArray())
        ZipFile(f).use { z ->
            val scan = LibraryZip.scan(z) { true }
            assertEquals(LibraryZip.MAX_ENTRIES, scan.items.count { it.kind == LibraryZip.Kind.COLOR })
            assertEquals(10, scan.items.count { it.kind == LibraryZip.Kind.LAYER })
        }
    }

    @Test
    fun manyAliasesAreAllRead() {
        val aliases = (1..5000).joinToString(",") { "\"com.example.a$it\":\"com.example.base\"" }
        val info = LibraryInfo.parse("""{"format":2,"name":"Big","aliases":{$aliases}}""".toByteArray())!!
        assertEquals(5000, info.aliases.size)
        // (An info file of hundreds of KB: within what a reader takes.)
        val f = zip("""{"format":2,"name":"Big","aliases":{$aliases}}""", "com.example.base/monochrome.png")
        ZipFile(f).use { z ->
            val scan = LibraryZip.scan(z) { true }
            assertEquals("Big", scan.info.name)
            assertEquals(5000, LibraryZip.aliased(scan).size)
        }
    }

    @Test
    fun aliasesAddWhatTheirAppHas() {
        val f = zip(
            """{"format":2,"name":"L","aliases":{"com.b":"com.a","com.c/com.c.Main":"com.a","com.d":"com.x.Main","com.e":"com.none"}}""",
            "com.a/monochrome.png", "com.a/icon.png", "com.x/com.x.Main_monochrome.png", "icons/star.png", "cover.png",
        )
        ZipFile(f).use { z ->
            val scan = LibraryZip.scan(z) { true }
            val added = LibraryZip.aliased(scan).map { (alias, item) -> alias to item.path }.toSet()
            assertEquals(setOf(
                "com.b" to "com.a/monochrome.png", "com.b" to "com.a/icon.png",
                "com.c/com.c.Main" to "com.a/monochrome.png", "com.c/com.c.Main" to "com.a/icon.png",
            ), added)
            // (An alias names its app by exact spelling: "com.x.Main" is no app of this zip, "com.none" has no images.)
            assertTrue(LibraryZip.aliased(scan).none { it.first == "com.d" || it.first == "com.e" })
            assertEquals("com.x/com.x.Main", LibraryZip.target(scan.items.single { it.path.startsWith("com.x/") }))
            assertEquals(null, LibraryZip.target(scan.items.single { it.path == "icons/star.png" }))
        }
    }

    @Test
    fun aliasesAddWhatAReaderGivesTheirAppEvenOutsideItsFolder() {
        // (A reader gives "com.a.png" in any folder to com.a, as System redraw names it: so do aliases.)
        val f = zip("""{"format":2,"name":"L","aliases":{"com.b":"com.a"}}""", "com.a/monochrome.png", "d1/com.a.png", "d2/com.a_monochrome.png", "icons/star.png")
        ZipFile(f).use { z ->
            val scan = LibraryZip.scan(z) { true }
            assertEquals(3L, LibraryZip.aliasCount(scan))
            assertEquals(setOf("com.a/monochrome.png", "d1/com.a.png", "d2/com.a_monochrome.png"), LibraryZip.aliased(scan).map { it.second.path }.toSet())
            // One rule for which app an image is for: where target names one (the package-folder layout), appOf names the same.
            for (item in scan.items) {
                LibraryZip.target(item)?.let { assertEquals(it, LibraryZip.appOf(item)) }
                if (item.kind == LibraryZip.Kind.MONO) assertEquals(LibraryZip.monoTarget(item.path), LibraryZip.appOf(item))
            }
            assertEquals(null, LibraryZip.target(scan.items.single { it.path == "d1/com.a.png" }))
            assertEquals("com.a", LibraryZip.appOf(scan.items.single { it.path == "d1/com.a.png" }))
        }
    }

    @Test
    fun aliasesCantMultiplyASmallZip() {
        // 20 000 aliases of one app with 3 000 images: 60 million pairs from a zip of a few hundred KB.
        val aliases = (1..LibraryZip.MAX_ALIASES).joinToString(",") { "\"com.example.a$it\":\"com.a\"" }
        val f = zip("""{"format":2,"name":"Bomb","aliases":{$aliases}}""", *Array(3000) { "d$it/com.a.png" })
        ZipFile(f).use { z ->
            val scan = LibraryZip.scan(z) { true }
            assertEquals(LibraryZip.MAX_ALIASES, scan.info.aliases.size)
            assertEquals(LibraryZip.MAX_ALIASES * 3000L, LibraryZip.aliasCount(scan))
            assertTrue(LibraryZip.aliasCount(scan) > LibraryZip.MAX_ALIASED)
            // (Made, the pairs stop at the cap: a reader that goes on anyway still can't run out of memory.)
            assertEquals(LibraryZip.MAX_ALIASED, LibraryZip.aliased(scan).size)
            assertEquals(10, LibraryZip.aliased(scan, max = 10).size)
        }
    }

    @Test
    fun theDialerIconCountsForEveryContactsAliasWhenThePhoneIsUnknown() {
        val dialtacts = "com.android.contacts/com.android.contacts.activities.DialtactsActivity"
        val f = zip("""{"format":2,"name":"L","aliases":{"com.b":"$dialtacts","com.c":"com.android.contacts/com.x.Other"}}""",
            "x/com.android.contacts/dialer_monochrome.png", "y/com.android.contacts/dialer_monochrome.png", "com.android.contacts/monochrome.png")
        ZipFile(f).use { z ->
            val scan = LibraryZip.scan(z) { true }
            // A server can't know the phone's dialer activity: it counts the dialer icons for every Contacts alias.
            assertEquals(4L, LibraryZip.aliasCount(scan))
            assertTrue(LibraryZip.aliased(scan).isEmpty())
            // A phone knows it: exactly what it adds, never more than the server counted.
            val dialer = { _: String -> "com.android.contacts.activities.DialtactsActivity" }
            assertEquals(2L, LibraryZip.aliasCount(scan, dialer))
            assertEquals(listOf("com.b", "com.b"), LibraryZip.aliased(scan, dialer).map { it.first })
        }
    }
}
