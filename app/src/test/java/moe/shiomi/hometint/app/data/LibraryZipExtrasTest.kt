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
    fun darkPicturesGoBesideTheirIcons() {
        // An app's icon, an entry point's and one to pick: each with its picture for dark mode (§2.12).
        val x = PackExtras(darks = mapOf(color(1) to color(2), color(3) to color(4), color(5) to color(6)))
        val icons = mapOf(color(1) to "com.a/icon.png", color(3) to "com.a/com.a.Main_icon.png", color(5) to "special/.web_icon.png")
        val files = Libraries.extrasFiles(x, icons.mapValues { listOf(it.value) }) { id -> File("/colors/$id.png") }
        assertEquals(listOf("com.a/.icon_dark.png", "com.a/.com.a.Main_icon_dark.png", "special/.web_icon_dark.png"), files.map { it.first })
        val idOf = (files.associate { (p, f) -> p to f.name.removeSuffix(".png") } + icons.entries.associate { it.value to it.key })
        val scan = LibraryZip.Scan("", LibraryInfo(2, "T"), (icons.values + files.map { it.first }).map(::item))
        assertEquals(3, LibraryZip.darks(scan).size)
        val read = Libraries.packExtras(Libraries.ZipExtras(emptyList(), null, 1f, emptyMap(), darks = LibraryZip.darks(scan))) { raw, _ -> idOf[raw] }
        assertEquals(x.darks, read?.darks)
        // Kinds: a dark picture is an extra colour picture, of no app; one beside no icon is used by nothing.
        assertEquals(LibraryZip.Kind.DARK, LibraryZip.kind("com.a/.icon_dark.png", true))
        assertTrue(LibraryZip.darks(LibraryZip.Scan("", LibraryInfo(2, "T"), listOf(item("com.b/.icon_dark.png")))).isEmpty())
    }

    /** A clock's, a calendar's and a calendar background's pictures for dark mode (§2.12), written beside theirs and read back. */
    @Test
    fun darkClocksAndCalendarsGoBesideTheirs() {
        val clock = PackExtras.Clock(listOf(PackExtras.ClockLayer(LibraryZip.ClockRole.BACKGROUND, color(1)), PackExtras.ClockLayer(LibraryZip.ClockRole.HOUR, color(2))),
            emptyList(), 10, 10, 30)
        val dayDarks = days.associateWith { color(it.takeLast(3).toInt(16) + 500) }
        val x = PackExtras(calendars = mapOf("com.cal" to days), clocks = mapOf("com.k/com.k.Main" to clock), dateBackgrounds = mapOf("com.d" to color(3)),
            darks = dayDarks + mapOf(color(1) to color(11), color(3) to color(13)))
        val files = Libraries.extrasFiles(x) { id -> File("/colors/$id.png") }
        val byPath = files.associate { (p, f) -> p to f.name.removeSuffix(".png") }
        assertEquals(files.size, byPath.size)
        assertEquals(2 * LibraryZip.DAYS + 3 + 2, files.size)
        assertEquals(dayDarks.getValue(days[30]), byPath["com.cal/.icon_31_dark.png"])
        assertEquals(color(11), byPath["com.k/.com.k.Main_clock_1_dark.png"])
        assertEquals(color(13), byPath["com.d/.calendar_background_dark.png"])
        val scan = LibraryZip.Scan("", LibraryInfo(2, "T"), byPath.keys.map(::item), packData = Libraries.packData(x, emptyMap(), byPath.keys))
        val read = Libraries.packExtras(Libraries.ZipExtras(LibraryZip.calendars(scan), null, 1f, emptyMap(), clocks = LibraryZip.clocks(scan),
            dateBackgrounds = LibraryZip.dateBackgrounds(scan), darks = LibraryZip.darks(scan))) { raw, _ -> byPath[raw] }
        assertEquals(x, read)
        // A calendar with one dark day missing is written without any.
        val some = Libraries.extrasFiles(x.copy(darks = x.darks - days[6])) { id -> File("/colors/$id.png") }.map { it.first }
        assertTrue(some.none { it.startsWith("com.cal/") && it.endsWith("_dark.png") })
        assertTrue("com.k/.com.k.Main_clock_1_dark.png" in some)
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

    @Test
    fun everyAppOfAnIconGetsItsDarkPicture() {
        val x = PackExtras(darks = mapOf("cicon" to "cdark"))
        val files = Libraries.extrasFiles(x, mapOf("cicon" to listOf("a.b/icon.png", "c.d/icon.png"))) { id -> File("/colors/$id.png") }
        assertEquals(listOf("a.b/.icon_dark.png", "c.d/.icon_dark.png"), files.map { it.first })
    }
}
