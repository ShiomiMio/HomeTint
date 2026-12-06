// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import moe.shiomi.hometint.format.LibraryInfo
import moe.shiomi.hometint.format.LibraryZip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a library keeps of an icon pack (PackExtras) goes out with its zip and comes back when it is imported
 * (docs/LIBRARY_FORMAT.md §2.4, §2.5): calendars, the fallback, entry points; none of it counts as an icon.
 */
class LibraryZipExtrasTest {
    private fun color(n: Int) = "c" + n.toString(16).padStart(40, '0')
    private fun item(path: String) = LibraryZip.Item(path, path, LibraryZip.kind(path, true)!!)

    private val days = (1..LibraryZip.DAYS).map { color(100 + it) }
    private val extras = PackExtras(
        PackExtras.Fallback(listOf(color(1), color(2)), color(3), null, 0.75f),
        mapOf("com.cal" to days, "com.b/com.b.Cal" to days.reversed()),
        mapOf("com.x" to listOf("com.x.Main")),
    )

    @Test
    fun extrasAreNotIcons() {
        val scan = LibraryZip.Scan("", LibraryInfo(2, "T"), listOf(item("com.a/icon.png"), item("com.a/.icon_1.png"), item(".iconmask.png")))
        val e = Libraries.entries(scan, { null })
        assertEquals(listOf("com.a/icon.png"), e.color.map { it.path })
        assertTrue(e.mono.isEmpty())
    }

    @Test
    fun writtenAndReadBackTheSame() {
        // Written as a zip holds them...
        val files = Libraries.extrasFiles(extras) { id -> File("/colors/$id.png") }
        val paths = files.map { it.first }
        assertTrue(paths.toString(), paths.containsAll(listOf(".iconback_1.png", ".iconback_2.png", ".iconmask.png", "com.cal/.icon_1.png", "com.b/.com.b.Cal_icon_31.png")))
        assertEquals(2 + 1 + 2 * LibraryZip.DAYS, files.size)
        // ...read as an import reads them (each file back to its id), the same.
        val idOf = files.associate { (p, f) -> p to f.name.removeSuffix(".png") }
        val scan = LibraryZip.Scan("", LibraryInfo(2, "T", fallbackScale = 0.75f), paths.map(::item), mapOf("com.x" to listOf("com.x.Main")))
        val x = Libraries.ZipExtras(LibraryZip.calendars(scan), LibraryZip.fallback(scan), scan.info.fallbackScale, scan.entryPoints)
        assertEquals(extras, Libraries.packExtras(x) { raw, _ -> idOf[raw] })
    }

    @Test
    fun whatCantBeReadIsLeftOut() {
        // A day icon that can't be used drops its calendar; a back plate that can't drops alone.
        val files = Libraries.extrasFiles(extras) { id -> File("/colors/$id.png") }
        val idOf = files.associate { (p, f) -> p to f.name.removeSuffix(".png") }
        val scan = LibraryZip.Scan("", LibraryInfo(2, "T"), files.map { item(it.first) })
        val x = Libraries.ZipExtras(LibraryZip.calendars(scan), LibraryZip.fallback(scan), 1f, emptyMap())
        val px = Libraries.packExtras(x) { raw, _ -> if (raw == "com.cal/.icon_9.png" || raw == ".iconback_1.png") null else idOf[raw] }!!
        assertEquals(setOf("com.b/com.b.Cal"), px.calendars.keys)
        assertEquals(listOf(color(2)), px.fallback?.backs)
        assertNull(Libraries.packExtras(Libraries.ZipExtras(emptyList(), null, 1f, emptyMap())) { raw, _ -> raw })
        // A file gone here: its calendar isn't written.
        assertTrue(Libraries.extrasFiles(extras) { id -> if (id == days[3]) null else File(id) }.none { it.first.startsWith("com.cal/") })
    }
}
