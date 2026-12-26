// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.libtools

import moe.shiomi.hometint.format.HwtTheme
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.SystemApps
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * Huawei/Honor themes on this computer, each read into a library and written over again, as HomeTint does on a phone
 * (HwtTheme.toLibrary, HwtTheme.rewrite). Runs only with HOMETINT_THEMES set to a folder of .hwt/.hnt files (themes
 * are their makers': none ship with the project); prints a report per theme to the folder given by
 * HOMETINT_THEMES_REPORT, if set.
 */
class ThemeCorpusTest {
    /** Launcher apps of a phone: package → entry points. */
    private val phones = mapOf(
        "pixel" to mapOf(
            "com.google.android.GoogleCamera" to listOf("com.android.camera.CameraLauncher"),
            "com.google.android.apps.photos" to listOf(".home.HomeActivity"),
            "com.google.android.contacts" to listOf("com.android.contacts.activities.PeopleActivity"),
            "com.google.android.dialer" to listOf(".extensions.GoogleDialtactsActivity"),
            "com.google.android.apps.messaging" to listOf(".ui.ConversationListActivity"),
            "com.google.android.calendar" to listOf("com.android.calendar.AllInOneActivity"),
            "com.google.android.deskclock" to listOf("com.android.deskclock.DeskClock"),
            "com.google.android.calculator" to listOf("com.android.calculator2.Calculator"),
            "com.google.android.apps.weather" to listOf(".WeatherActivity"),
            "com.android.chrome" to listOf("com.google.android.apps.chrome.Main"),
            "com.android.settings" to listOf(".Settings"),
            "com.android.vending" to listOf(".AssetBrowserActivity"),
        ),
        "oneplus" to mapOf(
            "com.oplus.camera" to listOf("com.oplus.camera.Camera"),
            "com.oneplus.gallery" to listOf("com.coloros.gallery3d.app.MainActivity"),
            "com.android.contacts" to listOf("com.android.contacts.DialtactsActivityAlias", "com.android.contacts.PeopleActivityAlias"),
            "com.android.mms" to listOf("com.android.mms.ui.ConversationList"),
            "com.coloros.calendar" to listOf("com.android.calendar.AllInOneActivity"),
            "com.oneplus.deskclock" to listOf("com.oplus.alarmclock.AlarmClock"),
            "com.oneplus.calculator" to listOf("com.android.calculator2.Calculator"),
            "net.oneplus.weather" to listOf("com.oplus.weather.main.view.WeatherMainActivity"),
            "com.oneplus.note" to listOf("com.nearme.note.main.MainActivity"),
            "com.android.settings" to listOf("com.android.settings.Settings"),
        ),
    )

    private fun installed(activities: Map<String, List<String>>): (String) -> String? {
        val byClass = HashMap<String, String?>()
        for ((pkg, list) in activities) for (cls in list.toSet()) {
            val full = if (cls.startsWith(".")) pkg + cls else cls
            byClass[full] = if (full in byClass) null else "$pkg/$full"
        }
        val dialer = SystemApps.ROLES.first { it.key == "contacts" }.apps.firstNotNullOfOrNull { pkg ->
            activities[pkg]?.firstOrNull { SystemApps.roleOf("$pkg/$it")?.key == "dialer" }?.let { "$pkg/$it" }
        }
        return { stem -> if (stem in activities) stem else byClass[stem] ?: dialer?.takeIf { stem == SystemApps.DIALER_CLASS } }
    }

    /** Every file of [zip] by name, nested zips (the icons module, launcher modules) opened to their files too. */
    private fun files(zip: File): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipFile(zip).use { z ->
            for (e in z.entries()) {
                if (e.isDirectory) continue
                val b = z.getInputStream(e).readBytes()
                out[e.name] = b
                if (b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && !e.name.endsWith(".hwt")) {
                    ZipInputStream(ByteArrayInputStream(b)).use { n ->
                        while (true) {
                            val x = n.nextEntry ?: break
                            if (!x.isDirectory) out["${e.name}!/${x.name}"] = n.readBytes()
                        }
                    }
                    // A module is compared by its files: writing it again changes its own bytes.
                    if (out.keys.any { it.startsWith("${e.name}!/") }) out.remove(e.name)
                }
            }
        }
        return out
    }

    /** The folder entries of [zip] and of its icons module ("icons!/<name>/"). */
    private fun folders(zip: File): Set<String> {
        val out = LinkedHashSet<String>()
        ZipFile(zip).use { z ->
            for (e in z.entries()) {
                if (e.isDirectory) out += e.name
                if (e.name == "icons" && !e.isDirectory) ZipInputStream(z.getInputStream(e)).use { n ->
                    while (true) {
                        val x = n.nextEntry ?: break
                        if (x.isDirectory) out += "icons!/${x.name}"
                    }
                }
            }
        }
        return out
    }

    private fun stemOf(n: String) = n.takeIf { '/' !in it && (it.endsWith(".png") || it.endsWith(".webp")) }?.substringBeforeLast('.')
    private fun appFolderOf(n: String) = n.split('/').takeIf { it.size > 2 && (it[0] == "dynamic_icons" || it[0] == "sentience") }?.get(1)
    private fun layerOf(n: String) = n.split('/').takeIf { it.size == 2 && it[1].substringBeforeLast('.').lowercase() in setOf("foreground", "background") }?.get(0)

    @Test
    fun everyThemeReadsAndIsWrittenOverWithNothingElseChanged() {
        val dir = System.getenv("HOMETINT_THEMES")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val reportDir = System.getenv("HOMETINT_THEMES_REPORT")?.let(::File)?.apply { mkdirs() }
        val work = File(System.getProperty("java.io.tmpdir"), "hometint-corpus").apply { deleteRecursively(); mkdirs() }
        val themes = dir!!.walk().filter { it.isFile && (it.name.endsWith(".hwt") || it.name.endsWith(".hnt")) }.sortedBy { it.path }.toList()
        assertTrue(themes.isNotEmpty())
        val problems = ArrayList<String>()
        val report = StringBuilder()
        for (theme in themes) {
            val name = theme.relativeTo(dir).path.replace('\\', '/')
            val orig = files(theme)
            val module = orig.keys.filter { it.startsWith("icons!/") }.map { it.removePrefix("icons!/") } +
                orig.keys.filter { it.startsWith("icons/") }.map { it.removePrefix("icons/") }
            val dynamicApps = module.mapNotNull { appFolderOf(it)?.takeIf { _ -> it.startsWith("dynamic_icons/") } }.toSortedSet()
            val sentience = module.mapNotNull { appFolderOf(it)?.takeIf { _ -> it.startsWith("sentience/") } }.toSortedSet()
            val hasText = ZipFile(theme).use { HwtTheme.calendarText(it) }
            report.append("== $name: ${module.size} module files, dynamic ${dynamicApps.size} $dynamicApps, sentience ${sentience.size}, calendar text ${hasText != null}\n")
            for ((phone, activities) in phones) {
                val lib = File(work, "${theme.nameWithoutExtension}-$phone.zip")
                val converted = try {
                    ZipFile(theme).use { z -> lib.outputStream().use { o -> HwtTheme.toLibrary(z, o, 1L shl 31, installed(activities), ThemePictures) } }
                } catch (e: Exception) {
                    problems += "$name/$phone: toLibrary threw $e"; continue
                }
                val c = Check(Library.open(lib)).run()
                // (A theme with no icons module: no library, as `from-theme` and the app say.)
                if (module.isEmpty() && converted.icons == 0) {
                    if (c.findings.none { it.code == "no_icons" }) problems += "$name/$phone: no icons, but no no_icons error"
                    report.append("  $phone: no icons\n")
                    continue
                }
                val codes = c.findings.filter { it.level != Check.Level.NOTE }.groupingBy { "${it.level}:${it.code}" }.eachCount()
                report.append("  $phone: icons ${converted.icons} skipped ${converted.skipped}; colour apps ${c.colorByApp.size}, layered ${c.layered}, " +
                    "clocks ${c.clocks}, calendars ${c.dateBackgrounds}, dynamic apps ${c.dynamicApps}, fallback ${c.fallbackPictures}; " +
                    "errors ${c.errors}, warnings ${c.warnings} $codes\n")
                if (c.errors > 0) problems += "$name/$phone: check errors ${c.findings.filter { it.level == Check.Level.ERROR }.take(5)}"
                val data = ZipFile(lib).use { z -> z.getEntry(LibraryZip.PACK_DATA)?.let { e -> LibraryZip.packData(z.getInputStream(e).readBytes()) } }
                if (hasText != null && !hasText.isEmpty && data?.calendarText == null) problems += "$name/$phone: calendar text lost"
                // Every app with dynamic icons in the theme comes back as a clock, a calendar or dynamic pictures,
                // unless no app of this phone or name could be told for it.
                val got = c.clocks + c.calendars + c.dateBackgrounds + c.dynamicApps
                if (dynamicApps.isNotEmpty() && got == 0) problems += "$name/$phone: none of ${dynamicApps.size} apps' dynamic icons kept"
            }
            // Written over with nothing of the library: every file as it was.
            val same = File(work, "${theme.nameWithoutExtension}-same.hwt")
            try {
                ZipFile(theme).use { z -> same.outputStream().use { o -> HwtTheme.rewrite(z, o, 1L shl 31, { null }) { } } }
                val after = files(same)
                val changed = (orig.keys + after.keys).filter { k -> !(orig[k] contentEquals after[k]) }
                if (changed.isNotEmpty()) problems += "$name: written over with nothing, changed ${changed.take(8)}"
                val lost = folders(theme) - folders(same)
                if (lost.isNotEmpty()) problems += "$name: written over with nothing, folders gone ${lost.take(8)}"
                // (Nor any gained: a layer folder's entry the theme lacks would make launchers take layers they didn't.)
                val gained = folders(same) - folders(theme)
                if (gained.isNotEmpty()) problems += "$name: written over with nothing, folders added ${gained.take(8)}"
            } catch (e: Exception) {
                problems += "$name: rewrite threw $e"
            }
            // Written over with a new Contacts and Calendar icon: those, their dynamic and animated icons, nothing else.
            val icon = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB), "png", it) }.toByteArray()
            // (Apps with layers and no picture of their own too, as every icon of Honor's own themes is.)
            val stems = module.mapNotNull { stemOf(it) ?: layerOf(it) }.toSet()
            val targets = stems.filter { s -> SystemApps.roleOfThemeName(s)?.key in setOf("contacts", "calendar") }.toSet()
            if (targets.isEmpty()) continue
            val over = File(work, "${theme.nameWithoutExtension}-over.hwt")
            try {
                ZipFile(theme).use { z -> over.outputStream().use { o -> HwtTheme.rewrite(z, o, 1L shl 31, { if (it in targets) icon else null }, { it in targets }) { } } }
                val after = files(over)
                for (k in orig.keys + after.keys) {
                    if (orig[k] contentEquals after[k]) continue
                    val inner = k.substringAfter("icons!/", k.removePrefix("icons/"))
                    val stem = stemOf(inner)
                    // (A replaced app's layer folder goes whole, whatever else is in it.)
                    val app = appFolderOf(inner) ?: inner.substringBefore('/', "").ifEmpty { null }
                    val expected = (stem in targets && after[k] contentEquals icon) || (app in targets && k !in after) || k.substringAfterLast('/') == "description.xml"
                    if (!expected) problems += "$name: writing Contacts/Calendar over changed $k"
                }
                for (t in targets) for (k in after.keys) {
                    val inner = k.substringAfter("icons!/", k.removePrefix("icons/"))
                    if (appFolderOf(inner) == t) problems += "$name: $k left in for a replaced app"
                }
                // A replaced app's layer folder is gone with its layers (left, launchers would draw a blank icon); every
                // other folder entry as the theme had it (one it lacks would make launchers take layers they didn't).
                val dirs = folders(over)
                val before = folders(theme)
                for (t in targets) if ("icons!/$t/" in dirs || "icons/$t/" in dirs) problems += "$name: layer folder of replaced $t left in"
                val gained = dirs - before
                if (gained.isNotEmpty()) problems += "$name: writing Contacts/Calendar over added folders ${gained.take(8)}"
                val lost = (before - dirs).filter { d -> d.split('/').none { it in targets } }
                if (lost.isNotEmpty()) problems += "$name: writing Contacts/Calendar over lost folders ${lost.take(8)}"
            } catch (e: Exception) {
                problems += "$name: rewrite over Contacts/Calendar threw $e"
            }
        }
        report.append("\nproblems ${problems.size}\n").append(problems.joinToString("\n"))
        reportDir?.let { File(it, "report.txt").writeText(report.toString()) }
        println(report)
        assertEquals(emptyList<String>(), problems)
    }
}
