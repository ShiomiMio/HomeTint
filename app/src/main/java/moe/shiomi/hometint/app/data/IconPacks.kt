// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.TypedValue
import androidx.annotation.WorkerThread
import androidx.core.graphics.createBitmap
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.MonoGenerator
import moe.shiomi.hometint.core.OwnIcon
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.core.WholeIcon
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe

/** Icon packs (ADW / Nova format), installed or in an APK file: appfilter.xml maps components to drawables. */
object IconPacks {
    data class Pack(val pkg: String, val label: String)
    /** One drawable and the components it is for; [name]: the app name some packs (Lawnicons) give with it. */
    data class Item(val drawable: String, val components: List<String>, val name: String? = null)

    private val ACTIONS = listOf(
        Intent("org.adw.launcher.THEMES"),
        Intent("org.adw.ActivityStarter.THEMES"),
        Intent("com.novalauncher.THEME"),
        Intent("com.gau.go.launcherex.theme"),
        Intent("com.dlto.atom.launcher.THEME"),
        Intent(Intent.ACTION_MAIN).addCategory("com.anddoes.launcher.THEME"),
        Intent(Intent.ACTION_MAIN).addCategory("com.teslacoilsw.launcher.THEME"),
        // Themed-icon sources (Lawnchair's filter; Lawnicons answers it, as some packs that only map glyphs do).
        Intent("app.lawnchair.icons.THEMED_ICON"),
        // Older launchers' and dashboards' filters some packs declare alone.
        Intent("org.adw.launcher.icons.ACTION_PICK_ICON"),
        Intent("com.fede.launcher.THEME_ICONPACK"),
        Intent("net.oneplus.launcher.icons.ACTION_PICK_ICON"),
        Intent("ginlemon.smartlauncher.THEMES"),
        Intent("ch.deletescape.lawnchair.ICONPACK"),
    )

    /** The installed icon packs; with [own], also the ones HomeTint exported (to draw on a launcher, not to import). */
    @WorkerThread
    fun list(ctx: Context, own: Boolean = false): List<Pack> {
        val pm = ctx.packageManager
        val seen = LinkedHashMap<String, Pack>()
        for (intent in ACTIONS) {
            for (ri in pm.queryIntentActivities(intent, 0)) {
                val pkg = ri.activityInfo.packageName
                // (HomeTint's own exported packs hold its icons already, whatever their names.)
                if (!own && (ri.activityInfo.name == IconPackExport.ACTIVITY || ri.activityInfo.name == IconPackExport.DIALOG_ACTIVITY)) continue
                if (pkg !in seen) seen[pkg] = Pack(pkg, ri.activityInfo.applicationInfo.loadLabel(pm).toString())
            }
        }
        return seen.values.sortedBy { it.label.lowercase() }
    }

    /**
     * What a pack says about itself, read without running anything of it: its name and version from the system, its
     * author, description and homepage from the strings icon-pack dashboards (CandyBar and the packs built on it, e.g.
     * Arcticons) keep them in, and for the open-source libraries HomeTint knows, their licence (which no pack declares).
     * [mono]: its icons are monochrome glyphs, used as Monet icons as they are.
     */
    data class Meta(
        val name: String,
        val version: String,
        val versionCode: Long,
        val author: String,
        val description: String,
        val homepage: String?,
        val license: String,
        val mono: Boolean,
        /** Made by HomeTint: its Monet icons are exactly those it has glyphs for (themed-icon map, monochrome layers). */
        val hometint: Boolean = false,
        /** Its name and description in other languages (IconPackExport.LANGUAGES), where they differ from its own. */
        val translations: Map<String, moe.shiomi.hometint.format.LocalText> = emptyMap(),
    )

    private class Known(val author: String?, val license: String, val homepage: String)

    /** Open-source icon libraries (their sources say so; checked 2026-11): author when the pack doesn't name one. */
    private val KNOWN: Map<String, Known> = buildMap {
        val lawnicons = Known("Lawnchair Team", "Apache-2.0", "https://github.com/LawnchairLauncher/lawnicons")
        put("app.lawnchair.lawnicons", lawnicons)
        put("app.lawnchair.lawnicons.play", lawnicons)
        val arcticons = Known(null, "CC BY-SA 4.0", "https://www.arcticons.com/")
        listOf("", ".light", ".you", ".you.play", ".daynight").forEach { put("com.donnnno.arcticons$it", arcticons) }
        put("org.baitmooth.snow", Known(null, "GPL-3.0", "https://github.com/baitmooth/snow"))
        put("org.xphnx.ameixamonochrome", Known(null, "GPL-3.0", "https://gitlab.com/xphnx/ameixa"))
    }

    @WorkerThread
    fun meta(ctx: Context, pkg: String): Meta? = opened[pkg]?.meta ?: runCatching {
        val pm = ctx.packageManager
        val pi = pm.getPackageInfo(pkg, 0)
        metaOf(pm, pi, pi.applicationInfo, pm.getResourcesForApplication(pkg))
    }.getOrNull()

    /** What package [pi] (app [ai], resources [res]) says about itself, installed or in a file. */
    @SuppressLint("DiscouragedApi")
    private fun metaOf(pm: PackageManager, pi: PackageInfo, ai: ApplicationInfo?, res: Resources): Meta {
        val pkg = pi.packageName
        fun string(vararg names: String): String? = string(res, pkg, *names)
        val known = KNOWN[pkg]
        // (HomeTint's packs say what they are: a colour pack's themed-icon map is beside colour drawables.)
        val hometint = string("hometint_made_with") != null
        val monet = if (!hometint) null else runCatching {
            res.getIdentifier("hometint_monet", "bool", pkg).takeIf { it != 0 }?.let(res::getBoolean)
        }.getOrNull()
        val name = Safe.text(runCatching { ai?.loadLabel(pm)?.toString() }.getOrNull(), LibraryRef.NAME_MAX)
        val description = Safe.text(string("theme_description"), LibraryRef.DESCRIPTION_MAX, multiline = true)
        return Meta(
            name = name,
            version = Safe.text(pi.versionName, LibraryRef.VERSION_MAX),
            versionCode = pi.longVersionCode,
            author = Safe.text(string("theme_author", "authorName", "developer_name") ?: known?.author, LibraryRef.AUTHOR_MAX),
            // (Dashboards' "about" text is HTML; the short description is plain.)
            description = description,
            homepage = Safe.https(string("authorLink", "developer_link")) ?: known?.homepage,
            license = known?.license.orEmpty(),
            mono = monet ?: (known != null || res.getIdentifier(THEMED_MAP, "xml", pkg) != 0),
            hometint = hometint,
            translations = if (ai != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU)
                translations(pm, ai, name, description) else emptyMap(),
        )
    }

    /**
     * Pack [ai]'s name and description in each of IconPackExport.LANGUAGES where they differ from its own ([name],
     * [description]), as the pack's resources give them for that locale.
     */
    // (Lint's AppBundleLocaleChanges: the locale is the pack's resources', read here; HomeTint's own never changes.)
    @SuppressLint("AppBundleLocaleChanges")
    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.TIRAMISU)
    private fun translations(pm: PackageManager, ai: ApplicationInfo, name: String, description: String): Map<String, moe.shiomi.hometint.format.LocalText> {
        val out = LinkedHashMap<String, moe.shiomi.hometint.format.LocalText>()
        for (tag in IconPackExport.LANGUAGES) {
            val conf = android.content.res.Configuration().apply { setLocale(java.util.Locale.forLanguageTag(tag)) }
            val res = runCatching { pm.getResourcesForApplication(ai, conf) }.getOrNull() ?: continue
            val n = ai.labelRes.takeIf { it != 0 }?.let { runCatching { res.getString(it) }.getOrNull() }
                ?.let { Safe.text(it, LibraryRef.NAME_MAX) }?.takeIf { it.isNotEmpty() && it != name }
            val d = string(res, ai.packageName, "theme_description")?.let { Safe.text(it, LibraryRef.DESCRIPTION_MAX, multiline = true) }
                ?.takeIf { it.isNotEmpty() && it != description }
            if (n != null || d != null) out[tag] = moe.shiomi.hometint.format.LocalText(n, d)
        }
        return out
    }

    /** The first of string resources [names] pack [pkg] has with some text in it. */
    @SuppressLint("DiscouragedApi")
    private fun string(res: Resources, pkg: String, vararg names: String): String? = names.firstNotNullOfOrNull { n ->
        val id = res.getIdentifier(n, "string", pkg)
        if (id == 0) null else runCatching { res.getString(id) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * An icon pack in APK file [file], read as it is without installing it: nothing of it runs, only its resources are
     * read ([res]); [meta] as for an installed pack, its name the package when it has no label.
     */
    class Archive(val pkg: String, val meta: Meta, val res: Resources, val file: File, internal val app: ApplicationInfo) {
        val icon get() = app.icon
        val name get() = meta.name.ifEmpty { pkg }
        val version get() = meta.version
        val author get() = meta.author
        val description get() = meta.description
    }

    /** Most entries an APK file read here may have. */
    private const val MAX_ENTRIES = 200_000

    /** Most bytes its resource table, and each XML file in it (manifest, icon map), may unpack to. */
    private const val MAX_TABLE_BYTES = 128L shl 20
    private const val MAX_XML_BYTES = 16L shl 20

    /**
     * Whether APK [apk] can be handed to the system to read: what its zip directory says the system would unpack (the
     * manifest, the resource table, XML) is within bounds, so a crafted file can't make the app run out of memory.
     */
    private fun withinBounds(apk: File): Boolean = runCatching {
        java.util.zip.ZipFile(apk).use { z ->
            if (z.size() > MAX_ENTRIES) return@use false
            for (e in z.entries()) {
                val limit = when {
                    e.name == "resources.arsc" -> MAX_TABLE_BYTES
                    e.name.endsWith(".xml", ignoreCase = true) -> MAX_XML_BYTES
                    else -> continue
                }
                if (e.size !in 0..limit) return@use false
            }
            true
        }
    }.getOrDefault(false)

    /** The app in APK [apk], read without installing it; null when it isn't one the system can read. */
    @WorkerThread
    fun archive(ctx: Context, apk: File): Archive? = runCatching {
        if (!withinBounds(apk)) return@runCatching null
        val pm = ctx.packageManager
        val pi = pm.getPackageArchiveInfo(apk.path, 0) ?: return@runCatching null
        val ai = pi.applicationInfo ?: return@runCatching null
        // (Where its resources are: the system looks there only for installed apps otherwise.)
        ai.sourceDir = apk.path
        ai.publicSourceDir = apk.path
        val res = pm.getResourcesForApplication(ai)
        if (!Safe.isPackage(pi.packageName)) return@runCatching null
        Archive(pi.packageName, metaOf(pm, pi, ai, res), res, apk, ai)
    }.getOrNull()

    // ---- packs opened from APK files -------------------------------------------------------------------------------

    /** The file is not an icon pack the system can read (no icons mapped to apps). */
    private class NotPackException : IOException("not an icon pack")

    /**
     * Icon packs opened from APK files ([open]), by package: read as if installed (meta, items, drawables) for as long
     * as the app runs, since a library is made from one in the background; a newer file of a package replaces it.
     */
    private val opened = ConcurrentHashMap<String, Archive>()

    /** The pack opened from a file for package [pkg], if one is. */
    fun opened(pkg: String?): Archive? = pkg?.let { opened[it] }

    private fun openedDir(ctx: Context) = File(ctx.cacheDir, "packs").apply { mkdirs() }

    /**
     * Opens the icon pack in [uri] (copied into the cache, nothing installed): read as if installed from now on.
     * [NotPackException] when it isn't one; [Libraries.TooLargeException] past [Convert.MAX_BYTES].
     */
    @WorkerThread
    fun open(ctx: Context, uri: Uri): Archive {
        val dir = openedDir(ctx)
        val file = File(dir, "pack-" + System.nanoTime() + ".apk")
        try {
            Convert.copy(ctx, uri, file)
            return open(ctx, file) ?: throw NotPackException()
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
    }

    /**
     * Opens the icon pack in file [file] of the cache (again, after the app was restarted) unless it is open; null when
     * it isn't an icon pack or is gone.
     */
    @WorkerThread
    @Synchronized
    fun open(ctx: Context, file: File): Archive? {
        opened.values.firstOrNull { it.file == file }?.let { return it }
        if (!file.isFile || file.parentFile != openedDir(ctx)) return null
        val a = archive(ctx, file)?.takeIf { a -> runCatching { items(a.res, a.pkg) }.getOrDefault(emptyList()).isNotEmpty() } ?: return null
        opened[a.pkg] = a
        // (The copies nothing reads any more: a replaced file of the same pack, and those of an earlier run.)
        val kept = opened.values.mapTo(HashSet()) { it.file }
        openedDir(ctx).listFiles()?.forEach { if (it !in kept) it.delete() }
        return a
    }

    /**
     * Stops reading pack [a] from the file it was opened from (the installed app's again, if it is installed), unless
     * its package was opened from another file since.
     */
    fun close(a: Archive) {
        if (opened.remove(a.pkg, a)) a.file.delete()
    }

    /**
     * [block] run with pack [a] read from its file as if installed, as [open] does but for this while only (Convert):
     * what was read for its package before is read again afterwards.
     */
    fun <T> reading(a: Archive, block: () -> T): T {
        val before = opened.put(a.pkg, a)
        try {
            return block()
        } finally {
            if (before != null) opened.replace(a.pkg, a, before) else opened.remove(a.pkg, a)
        }
    }

    /** Pack [pkg]'s resources: the file it was opened from, else the installed app's. */
    internal fun resources(ctx: Context, pkg: String): Resources = opened[pkg]?.res ?: ctx.packageManager.getResourcesForApplication(pkg)

    /** The themed-icon map (Android 12's Pixel format, which Lawnicons ships): package -> monochrome drawable. */
    private const val THEMED_MAP = "grayscale_icon_map"

    /**
     * One entry of a pack's themed-icon map: [drawable] is a resource id in the pack; [component], when given, the full
     * class name of the one entry point it is for (as HomeTint writes for a package with several), else the package's.
     */
    data class Themed(
        val pkg: String, val drawable: Int, val name: String?, val component: String? = null,
        /** A calendar's glyphs, day 1 to 31 (the map names an array of 31 drawables instead of one). */
        val days: List<Int> = emptyList(),
        /** A clock's glyph whose layers turn (the map names an array saying which). */
        val clock: ClockTag? = null,
    ) {
        /** What it is for: "<package>" or "<package>/<class>". */
        val target: String get() = component?.let { "$pkg/$it" } ?: pkg
    }

    /**
     * Themed-icon map entries [list] by target, as they count: the first entry for one, a glyph before a calendar's
     * glyphs for each day (Launcher3's array, which count for the days; HomeTint writes the array first).
     */
    fun themedByTarget(list: List<Themed>): Map<String, Themed> =
        (list.filter { it.days.isEmpty() } + list.filter { it.days.isNotEmpty() }).reversed().associateBy { it.target }

    /**
     * A clock icon's layers that turn with the time (`<dynamic-clock>` in the icon map, or a themed-icon map's clock
     * array): the drawable, the indices of its hour, minute and second layers (-1: none) in its layer list (an adaptive
     * icon's foreground), and the time it shows as drawn.
     */
    data class ClockTag(val drawable: String, val hourIndex: Int, val minuteIndex: Int, val secondIndex: Int, val hour: Int, val minute: Int, val second: Int)

    @SuppressLint("DiscouragedApi")
    @WorkerThread
    fun themed(ctx: Context, pkg: String): List<Themed> = runCatching {
        val res = resources(ctx, pkg)
        val id = res.getIdentifier(THEMED_MAP, "xml", pkg)
        if (id == 0) return emptyList()
        val out = ArrayList<Themed>()
        res.getXml(id).use { p ->
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && p.name == "icon") {
                    val app = p.getAttributeValue(null, "package")
                    val d = p.getAttributeResourceValue(null, "drawable", 0)
                    if (d != 0 && Safe.isPackage(app)) {
                        // (".Main" made full; one that isn't a class name: the package's.)
                        val c = p.getAttributeValue(null, "component")?.trim()?.takeIf { it.isNotEmpty() }
                            ?.let { if (it.startsWith(".")) app + it else it }?.takeIf { Safe.target("$app/$it") == "$app/$it" }
                        val name = p.getAttributeValue(null, "name")?.let { Safe.text(it, 120) }
                        if (runCatching { res.getResourceTypeName(d) }.getOrNull() == "array") themedArray(res, d)?.let { (first, days, clock) ->
                            out += Themed(app, first, name, c, days, clock)
                        } else out += Themed(app, d, name, c)
                    }
                }
                ev = p.next()
            }
        }
        out
    }.getOrElse { emptyList() }

    /**
     * A themed-icon map's array ([id]): 31 drawables, a calendar's glyphs for each day; or a clock's (Launcher3's
     * LEVEL_PER_TICK_ICON_ROUND, its drawable and HOUR_LAYER_INDEX, MINUTE_LAYER_INDEX, SECOND_LAYER_INDEX,
     * DEFAULT_HOUR… as name-value pairs, each name after a package, "com.android.launcher3." in Launcher3). The first
     * drawable, the days and the clock; null for anything else.
     */
    private fun themedArray(res: Resources, id: Int): Triple<Int, List<Int>, ClockTag?>? = runCatching {
        val a = res.obtainTypedArray(id)
        try {
            val n = minOf(a.length(), 64)
            val drawables = (0 until n).map { a.getResourceId(it, 0) }.filter { it != 0 && runCatching { res.getResourceTypeName(it) }.getOrNull() == "drawable" }
            if (drawables.size == LibraryZip.DAYS && n == LibraryZip.DAYS) return@runCatching Triple(drawables[0], drawables, null)
            val d = drawables.firstOrNull() ?: return@runCatching null
            // (Names as Launcher3 reads them, its package before them: "com.android.launcher3.HOUR_LAYER_INDEX".)
            val values = HashMap<String, Int>()
            for (i in 0 until n - 1) a.getString(i)?.let { k -> a.getString(i + 1)?.trim()?.toIntOrNull()?.let { values[k.trim().substringAfterLast('.')] = it } }
            val name = runCatching { res.getResourceEntryName(d) }.getOrNull() ?: return@runCatching null
            val clock = ClockTag(name, values["HOUR_LAYER_INDEX"] ?: -1, values["MINUTE_LAYER_INDEX"] ?: -1, values["SECOND_LAYER_INDEX"] ?: -1,
                values["DEFAULT_HOUR"] ?: 0, values["DEFAULT_MINUTE"] ?: 0, values["DEFAULT_SECOND"] ?: 0)
            Triple(d, emptyList(), clock.takeIf { it.hourIndex >= 0 || it.minuteIndex >= 0 || it.secondIndex >= 0 })
        } finally {
            a.recycle()
        }
    }.getOrNull()

    /** Colour [name] of pack [pkg], null when it has none. */
    @SuppressLint("DiscouragedApi")
    internal fun color(ctx: Context, pkg: String, name: String): Int? = runCatching {
        resources(ctx, pkg).let { res -> res.getIdentifier(name, "color", pkg).takeIf { it != 0 }?.let { res.getColor(it, null) } }
    }.getOrNull()

    /** Drawable [id] of pack [pkg]. */
    @SuppressLint("UseCompatLoadingForDrawables")
    fun drawable(ctx: Context, pkg: String, id: Int): Drawable? = runCatching {
        resources(ctx, pkg).let { res -> if (fits(res, id)) res.getDrawable(id, null) else null }
    }.getOrNull()

    @WorkerThread
    fun items(ctx: Context, pkg: String): List<Item> = items(resources(ctx, pkg), pkg)

    /** Pack [pkg]'s icons and what it draws for apps it has no icon for, read in one go. */
    @WorkerThread
    fun contents(ctx: Context, pkg: String): Contents = contents(resources(ctx, pkg), pkg)

    /**
     * A pack's icon map: its [items], its [fallback] for apps it has no icon for (null when it has none), and its
     * [calendars] (each an item whose "drawable" is the prefix of its 31 day drawables, launchers adding the day).
     * [scale] is the one it gives those apps, with or without a [fallback].
     */
    class Contents(
        val items: List<Item>, val fallback: Fallback?, val calendars: List<Item> = emptyList(), val clocks: List<ClockTag> = emptyList(),
        val scale: Float = 1f,
    )

    /**
     * The icons pack [pkg] offers to pick by hand (its drawable.xml, in res/xml or assets, as icon-pack dashboards write
     * it), in the order given, each with the category it is listed under (`<category title="…"/>` names the items after
     * it; a drawable may be listed in several, once in each) and the name the list gives it. Empty when the pack has no
     * such list.
     */
    @WorkerThread
    fun pickable(ctx: Context, pkg: String): List<Pickable> = pickable(resources(ctx, pkg), pkg)

    /** One icon of a pack's drawable.xml: its drawable, the category it is listed under ("" before any) and its name, if given. */
    data class Pickable(val drawable: String, val category: String, val name: String? = null)

    /** Most icons read from a pack's drawable.xml. */
    private const val MAX_PICKABLE = 60_000

    @SuppressLint("DiscouragedApi")
    @WorkerThread
    fun pickable(res: Resources, pkg: String): List<Pickable> = runCatching {
        val out = LinkedHashMap<Pair<String, String>, Pickable>()
        fun read(p: XmlPullParser) {
            var category = ""
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT && out.size < MAX_PICKABLE) {
                if (ev == XmlPullParser.START_TAG) when (p.name) {
                    // (A title may be a string resource, as Nova reads it.)
                    "category" -> category = Safe.text(p.getAttributeValue(null, "title")?.let { t -> stringRef(res, t) ?: t }, 80)
                    "item" -> p.getAttributeValue(null, "drawable")?.trim()?.removePrefix("@drawable/")?.takeIf(Fallback::isDrawableName)?.let { d ->
                        val name = p.getAttributeValue(null, "name")?.let { Safe.text(it, 120) }?.ifEmpty { null }
                        out.putIfAbsent(category to d, Pickable(d, category, name))
                    }
                }
                ev = p.next()
            }
        }
        val id = res.getIdentifier("drawable", "xml", pkg)
        if (id != 0) res.getXml(id).use(::read)
        else res.assets.open("drawable.xml").use { input -> read(XmlPullParserFactory.newInstance().newPullParser().apply { setInput(input, null) }) }
        out.values.toList()
    }.getOrElse { emptyList() }

    /**
     * "@string/x" or "@<id>" (a compiled reference) as the string it names; null for plain text. Another app's
     * resources can only be looked up by name, hence getIdentifier.
     */
    @SuppressLint("DiscouragedApi")
    private fun stringRef(res: Resources, s: String): String? = runCatching {
        when {
            s.startsWith("@string/") -> res.getIdentifier(s.removePrefix("@string/"), "string", null).takeIf { it != 0 }?.let(res::getString)
            s.startsWith("@") && s.drop(1).all(Char::isDigit) -> res.getString(s.drop(1).toInt())
            else -> null
        }
    }.getOrNull()

    /** A `<dynamic-clock drawable hourLayerIndex …/>` entry ([attrs] in order); null if invalid. */
    internal fun clockOf(attrs: List<Pair<String, String>>): ClockTag? {
        fun int(name: String, default: Int) = attrs.firstOrNull { it.first == name }?.second?.trim()?.let { it.toIntOrNull() ?: it.toDoubleOrNull()?.toInt() } ?: default
        val d = attrs.firstOrNull { it.first == "drawable" }?.second?.trim()?.removePrefix("@drawable/")?.takeIf(Fallback::isDrawableName) ?: return null
        val c = ClockTag(d, int("hourLayerIndex", -1), int("minuteLayerIndex", -1), int("secondLayerIndex", -1),
            Math.floorMod(int("defaultHour", 0), 12), Math.floorMod(int("defaultMinute", 0), 60), Math.floorMod(int("defaultSecond", 0), 60))
        return c.takeIf { it.hourIndex >= 0 || it.minuteIndex >= 0 || it.secondIndex >= 0 }
    }

    /** A `<calendar component="…" prefix="…"/>` entry ([attrs] in order) as an item named by its prefix; null if invalid. */
    internal fun calendarOf(attrs: List<Pair<String, String>>): Item? {
        val component = attrs.firstOrNull { it.first == "component" }?.second ?: return null
        val prefix = attrs.firstOrNull { it.first == "prefix" }?.second?.trim() ?: return null
        return if (Fallback.isDrawableName(prefix)) Item(prefix, listOf(component)) else null
    }

    /**
     * Every entry point [items] name, by package (".Act" made full, invalid ones left out; an entry naming a package
     * alone names none), at most [max] in all.
     */
    fun entryPoints(items: List<Item>, max: Int = PackExtras.MAX_COMPONENTS): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<String>>()
        var n = 0
        for (item in items) for (c in item.components) {
            val t = Safe.target(c.trim().removePrefix("ComponentInfo{").removeSuffix("}")) ?: continue
            if ('/' !in t) continue
            val list = out.getOrPut(t.substringBefore('/')) { ArrayList(1) }
            val act = t.substringAfter('/')
            if (act !in list) {
                list += act
                if (++n >= max) return out
            }
        }
        return out
    }

    private const val MAX_CALENDARS = 256

    /** Most components read from a pack's icon map (the largest packs map a few tens of thousands). */
    private const val MAX_COMPONENTS = 200_000

    /** The icons of pack [pkg] whose resources are [res] (installed or an [Archive]). */
    @WorkerThread
    fun items(res: Resources, pkg: String): List<Item> = contents(res, pkg).items

    /** [contents] of pack [pkg] whose resources are [res]. */
    @WorkerThread
    fun contents(res: Resources, pkg: String): Contents = contents(mapCopies(res, pkg)).let { c ->
        // (A pack made here tells launchers a scale past its shape's edge (OwnIcon.factor), and here the one its library has.)
        val scale = string(res, pkg, SCALE)?.toFloatOrNull()?.takeIf { it in Fallback.MIN_SCALE..Fallback.MAX_SCALE } ?: return c
        Contents(c.items, c.fallback?.copy(scale = scale), c.calendars, c.clocks, scale)
    }

    /** The string of a pack made here with the scale of its library's fallback, where its icon map has another. */
    internal const val SCALE = "hometint_scale"

    /**
     * A pack's icon map from the first of its [copies] that can be read to its end, as in the launcher (PackSource): one
     * that breaks off, by a stray "&" or a cut file, counts as far as it goes, where none is whole. Throws when none of
     * them can be read.
     */
    internal fun contents(copies: List<MapCopy>): Contents {
        var cut: Contents? = null
        var problem: Exception? = null
        for (copy in copies) {
            val map = MapReader()
            try {
                copy.read(map::read)
                return map.contents()
            } catch (e: Exception) {
                if (cut == null) cut = map.contents().takeIf { it.items.isNotEmpty() }
                if (problem == null) problem = e
            }
        }
        return cut ?: throw problem ?: IOException("no icon map")
    }

    /**
     * What a pack draws for an app it has no icon for, as launchers do (ADW's iconback, iconmask, iconupon and scale):
     * one of its back plates ([backs]), the app's own icon at [scale] with [mask]'s opaque parts cut out of it, and
     * [upon] on top. Drawable names.
     */
    data class Fallback(val backs: List<String>, val mask: String?, val upon: String?, val scale: Float) {
        /** Collects the fallback tags of an icon map ([tag]: a tag's name and its attributes, in order). */
        class Reader {
            private val backs = ArrayList<String>()
            private var mask: String? = null
            private var upon: String? = null
            var scale = 1f
                private set

            fun tag(name: String, attrs: List<Pair<String, String>>) {
                // (Several back plates: img1, img2…; one mask and one picture on top: the first named counts.)
                fun images() = attrs.filter { it.first.startsWith("img") }.map { it.second }.filter { DRAWABLE_NAME.matches(it) }
                when (name) {
                    "iconback" -> images().forEach { if (it !in backs && backs.size < MAX_BACKS) backs += it }
                    "iconmask" -> if (mask == null) mask = images().firstOrNull()
                    "iconupon" -> if (upon == null) upon = images().firstOrNull()
                    "scale" -> attrs.firstOrNull { it.first == "factor" }?.second?.trim()?.toFloatOrNull()
                        ?.takeIf { it >= MIN_SCALE && it <= MAX_SCALE }?.let { scale = it }
                }
            }

            /** The fallback read, or null when the map has no back plate, mask or picture on top (a scale alone draws nothing). */
            fun result(): Fallback? = if (backs.isEmpty() && mask == null && upon == null) null else Fallback(backs.toList(), mask, upon, scale)
        }

        companion object {
            private val DRAWABLE_NAME = Regex("[A-Za-z0-9_]{1,200}")

            /** Whether [s] can be a drawable's name in a pack (letters, digits and underscores). */
            fun isDrawableName(s: String): Boolean = DRAWABLE_NAME.matches(s)
            private const val MAX_BACKS = moe.shiomi.hometint.format.LibraryZip.MAX_BACKS
            /** A scale under 1 % draws a dot (packs use about 0.5 to 1). */
            internal const val MIN_SCALE = moe.shiomi.hometint.format.LibraryZip.MIN_FALLBACK_SCALE
            internal const val MAX_SCALE = moe.shiomi.hometint.format.LibraryZip.MAX_FALLBACK_SCALE

            /** Which of [count] back plates app [seed] gets: the same one every time. */
            fun backIndex(seed: String, count: Int): Int = Math.floorMod(seed.hashCode(), count)
        }
    }

    /**
     * A pack's icons by the package they are for. An app takes the icon named for its own entry point; else one named
     * for its package alone; else one named for another of its package's entry points, as launchers fall back (system
     * apps' entry points differ between ROMs and versions, while packs keep one name for each).
     */
    class Index(items: List<Item>) {
        private val byPkg = HashMap<String, MutableList<Pair<String, Item>>>()

        init {
            for (item in items) for (c in item.components) {
                val inner = c.trim().removePrefix("ComponentInfo{").removeSuffix("}")
                val pkg = inner.substringBefore('/')
                if (pkg.isEmpty()) continue
                byPkg.getOrPut(pkg) { ArrayList(1) } += inner.substringAfter('/', "") to item
            }
        }

        /** The icon for app [pkg] whose entry point is [act] (null: any of the package's), or null if the pack has none. */
        fun item(pkg: String, act: String?): Item? {
            val list = byPkg[pkg] ?: return null
            if (act != null) list.firstOrNull { (a, _) -> a == act || (a.startsWith(".") && pkg + a == act) }?.let { return it.second }
            return (list.firstOrNull { it.first.isEmpty() } ?: list.first()).second
        }
    }

    /**
     * App icon [icon] as pack [pkg] draws an app it has no icon for ([f]), [size] a side; [seed] (the app) picks one of
     * several back plates, the same one every time; it fills the pack's shape where the pack means it to (OwnIcon).
     * [live]: the face of a clock whose hands come over it. Null when it can't be drawn.
     */
    @WorkerThread
    fun masked(ctx: Context, pkg: String, f: Fallback, icon: Drawable, size: Int, seed: String, live: Boolean = false): Bitmap? = runCatching {
        val res = resources(ctx, pkg)
        fun picture(name: String): Bitmap? = drawable(res, pkg, name)?.let { d -> createBitmap(size, size).also { d.setBounds(0, 0, size, size); d.draw(Canvas(it)) } }
        val back = f.backs.takeIf { it.isNotEmpty() }?.let { picture(it[Fallback.backIndex(seed, it.size)]) }
        val mask = f.mask?.let(::picture)
        val upon = f.upon?.let(::picture)
        OwnIcon.Frame.of(back, mask, upon, f.scale)?.let { return@runCatching OwnIcon.draw(icon, it, live) }
        val out = createBitmap(size, size)
        val canvas = Canvas(out)
        back?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        // The app's icon on a layer of its own, so the mask cuts it alone, not the back plate.
        val layer = createBitmap(size, size)
        val lc = Canvas(layer)
        val side = (size * f.scale).toInt().coerceAtLeast(1)
        val at = (size - side) / 2
        icon.setBounds(at, at, at + side, at + side)
        icon.draw(lc)
        mask?.let { lc.drawBitmap(it, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }) }
        canvas.drawBitmap(layer, 0f, 0f, null)
        upon?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        out
    }.getOrNull()

    /** The scale pack [pkg] shows the hands of a clock at whose face [masked] draws with [f]. */
    @WorkerThread
    fun shownScale(ctx: Context, pkg: String, f: Fallback): Float {
        fun picture(name: String?): Bitmap? = name?.let { runCatching { drawable(resources(ctx, pkg), pkg, it) }.getOrNull() }
            ?.let { d -> createBitmap(MASK_SIDE, MASK_SIDE).also { d.setBounds(0, 0, MASK_SIDE, MASK_SIDE); d.draw(Canvas(it)) } }
        return OwnIcon.shown(OwnIcon.hole(picture(f.backs.firstOrNull()), picture(f.mask)), f.scale)
    }

    /** The side a pack's mask is looked at (px). */
    private const val MASK_SIDE = 432

    /**
     * Whether drawable [id] of a pack can be decoded: a picture at most [Libraries.MAX_IMAGE_SIDE] on a side (read from
     * its header), or a drawable in XML.
     */
    internal fun fits(res: Resources, id: Int): Boolean {
        val v = TypedValue()
        res.getValue(id, v, true)
        val path = v.string?.toString() ?: return true
        if (path.endsWith(".xml", ignoreCase = true)) return true
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        res.openRawResource(id).use { BitmapFactory.decodeStream(it, null, o) }
        return o.outWidth in 1..Libraries.MAX_IMAGE_SIDE && o.outHeight in 1..Libraries.MAX_IMAGE_SIDE
    }

    /** One place a pack has its icon map in: opened, handed to [read]'s reader and closed (its parser holds native resources). */
    internal fun interface MapCopy {
        fun read(reader: (XmlPullParser) -> Unit)
    }

    /**
     * Where pack [pkg] has its icon map: compiled in res/xml, as text in res/raw (Smart Launcher reads only that one) or
     * in assets; many packs have it in more than one.
     */
    @SuppressLint("DiscouragedApi")
    private fun mapCopies(res: Resources, pkg: String): List<MapCopy> {
        val xmlId = res.getIdentifier("appfilter", "xml", pkg)
        val rawId = res.getIdentifier("appfilter", "raw", pkg)
        fun text(open: () -> java.io.InputStream) = MapCopy { reader ->
            open().use { input -> reader(XmlPullParserFactory.newInstance().newPullParser().apply { setInput(input, null) }) }
        }
        return buildList {
            if (xmlId != 0) add(MapCopy { reader -> res.getXml(xmlId).use(reader) })
            if (rawId != 0) add(text { res.openRawResource(rawId) })
            add(text { res.assets.open("appfilter.xml") })
        }
    }

    /** Tags read from an icon map besides its items: the [Fallback]'s, calendars ([calendarOf]) and clocks ([clockOf]). */
    private val FALLBACK_TAGS = setOf("iconback", "iconmask", "iconupon", "scale", "calendar", "dynamic-clock")

    /** Collects one copy of an icon map. */
    private class MapReader {
        private val byDrawable = LinkedHashMap<String, MutableList<String>>()
        private val names = HashMap<String, String>()
        private val fallback = Fallback.Reader()
        private val calendars = ArrayList<Item>()
        private val clocks = ArrayList<ClockTag>()
        private var count = 0

        fun read(parser: XmlPullParser) {
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT && count < MAX_COMPONENTS) {
                if (ev == XmlPullParser.START_TAG && parser.name == "item") {
                    val component = parser.getAttributeValue(null, "component")
                    val drawable = parser.getAttributeValue(null, "drawable")
                    val name = parser.getAttributeValue(null, "name")?.let { Safe.text(it, 120) }?.ifEmpty { null }
                    // (Not apps' own icons drawn into a pack made here: fallback icons, which the pack has none of its own for.)
                    if (component != null && !drawable.isNullOrEmpty() && !drawable.startsWith(OwnIcon.DRAWABLE)) {
                        byDrawable.getOrPut(drawable) { mutableListOf() } += component
                        if (name != null) names.putIfAbsent(drawable, name)
                        count++
                    }
                } else if (ev == XmlPullParser.START_TAG && parser.name in FALLBACK_TAGS) {
                    other(parser.name, (0 until minOf(parser.attributeCount, 64)).map { parser.getAttributeName(it) to parser.getAttributeValue(it) })
                }
                ev = parser.next()
            }
        }

        private fun other(tag: String, attrs: List<Pair<String, String>>) {
            when (tag) {
                "calendar" -> calendarOf(attrs)?.let { if (calendars.size < MAX_CALENDARS) calendars += it }
                "dynamic-clock" -> clockOf(attrs)?.let { if (clocks.size < MAX_CALENDARS && clocks.none { c -> c.drawable == it.drawable }) clocks += it }
                else -> fallback.tag(tag, attrs)
            }
        }

        /** What was read, also when the copy broke off. */
        fun contents() = Contents(byDrawable.map { Item(it.key, it.value, names[it.key]) }, fallback.result(), calendars, clocks, fallback.scale)
    }

    /** "ComponentInfo{pkg/act}" entries naming this app. */
    fun matches(item: Item, pkg: String, act: String?): Boolean = item.components.any {
        val inner = it.removePrefix("ComponentInfo{").removeSuffix("}")
        val p = inner.substringBefore('/')
        val a = inner.substringAfter('/', "")
        p == pkg && (act == null || a.isEmpty() || a == act || (a.startsWith(".") && pkg + a == act))
    }

    /**
     * The installed packs whose icons are monochrome glyphs (Lawnicons, Arcticons and other themed-icon sources), with
     * what they say about themselves, that no library here was converted from yet: what can be moved over to HomeTint.
     * (Not packs made with HomeTint, by either edition or an older version: their icons are HomeTint's already.)
     */
    @WorkerThread
    fun migratable(ctx: Context, converted: Set<String>): List<Pair<Pack, Meta>> =
        list(ctx).filter { it.pkg !in converted && !PackNames.isHomeTintPack(ctx, it.pkg) }
            .mapNotNull { p -> meta(ctx, p.pkg)?.takeIf { it.mono }?.let { p to it } }

    fun drawable(ctx: Context, pkg: String, name: String): Drawable? = runCatching {
        drawable(resources(ctx, pkg), pkg, name)
    }.getOrNull()

    /** Drawable [name] of pack [pkg] whose resources are [res] (installed or an [Archive]). */
    @SuppressLint("DiscouragedApi", "UseCompatLoadingForDrawables")
    fun drawable(res: Resources, pkg: String, name: String): Drawable? = runCatching {
        val id = idOf(res, pkg, name)
        if (id == 0 || !fits(res, id)) null else res.getDrawable(id, null)
    }.getOrNull()

    /** Drawable [name]'s resource id in pack [pkg] (a drawable, else a mipmap, as launchers look it up); 0 when missing. */
    @SuppressLint("DiscouragedApi")
    internal fun idOf(res: Resources, pkg: String, name: String): Int =
        res.getIdentifier(name, "drawable", pkg).takeIf { it != 0 } ?: res.getIdentifier(name, "mipmap", pkg)

    /** A library's colour pictures are at most this a side (Libraries.normalizeColor); pack drawables are taken up to it. */
    const val PICTURE_MAX = 512

    /**
     * Pack [pkg]'s resources as a phone of the highest density sees them, in light mode or with [night] in dark mode: each
     * drawable from the densest file the pack has for it (whatever mode this phone is in). Asked of the system for that
     * configuration: a Resources made on another's assets changes the configuration of both, so that the light pictures
     * became the dark ones once a dark one was asked for.
     */
    internal fun dense(ctx: Context, pkg: String, night: Boolean = false): Resources {
        val config = android.content.res.Configuration().apply {
            densityDpi = android.util.DisplayMetrics.DENSITY_XXXHIGH
            uiMode = if (night) android.content.res.Configuration.UI_MODE_NIGHT_YES else android.content.res.Configuration.UI_MODE_NIGHT_NO
        }
        val pm = ctx.packageManager
        return pm.getResourcesForApplication(opened[pkg]?.app ?: pm.getApplicationInfo(pkg, 0), config)
    }

    /**
     * Pack [pkg]'s drawables for work on many of them: its resources are asked of the system once for each mode, and each
     * name's id is looked up once (a pack of a few thousand icons takes seconds to search for them all). For one thread.
     */
    @SuppressLint("UseCompatLoadingForDrawables")
    internal class Drawables(private val ctx: Context, private val pkg: String) {
        private val plain by lazy(LazyThreadSafetyMode.NONE) { resources(ctx, pkg) }
        private val day by lazy(LazyThreadSafetyMode.NONE) { dense(ctx, pkg) }
        private val dark by lazy(LazyThreadSafetyMode.NONE) { dense(ctx, pkg, night = true) }
        private val ids = HashMap<String, Int>()

        /** [idOf] (the same for every mode). */
        private fun id(name: String): Int = ids.getOrPut(name) { idOf(day, pkg, name) }

        private fun load(res: Resources, name: String): Drawable? {
            val id = id(name)
            return if (id == 0 || !fits(res, id)) null else res.getDrawable(id, null)
        }

        /** [IconPacks.drawable]. */
        fun drawable(name: String): Drawable? = runCatching { load(plain, name) }.getOrNull()

        /** [IconPacks.denseDrawable]. */
        fun denseDrawable(name: String, night: Boolean = false): Drawable? = runCatching { load(if (night) dark else day, name) }.getOrNull()

        /** [IconPacks.picture]. */
        fun picture(name: String, night: Boolean = false): Bitmap? = runCatching {
            val r = if (night) dark else day
            val id = id(name).takeIf { it != 0 } ?: return@runCatching null
            if (!fits(r, id)) return@runCatching null
            val path = path(r, id)
            if (path != null && !path.endsWith(".xml", ignoreCase = true)) {
                val b = r.openRawResource(id).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inScaled = false }) }
                    ?: return@runCatching null
                val side = maxOf(b.width, b.height)
                if (side <= PICTURE_MAX) return@runCatching b
                val k = PICTURE_MAX / side.toFloat()
                return@runCatching android.graphics.Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
            }
            val d = r.getDrawable(id, null)
            drawn(d, drawSide(d, PICTURE_MAX, PICTURE_MAX))
        }.getOrNull()

        /** The file behind drawable [id]; null for a value (a colour). */
        private fun path(r: Resources, id: Int): String? = TypedValue().also { r.getValue(id, it, true) }.string?.toString()

        /**
         * Whether drawable [name] may look different in dark mode: another file then, or one in XML (what it is made of may
         * have others). False when it can't be read.
         */
        fun nightChanges(name: String): Boolean = runCatching {
            val id = id(name).takeIf { it != 0 } ?: return@runCatching false
            val dayPath = path(day, id)
            dayPath != path(dark, id) || dayPath != null && dayPath.endsWith(".xml", ignoreCase = true)
        }.getOrDefault(false)

        /** [IconPacks.nightPicture]. */
        fun nightPicture(name: String): Bitmap? = if (nightChanges(name)) picture(name, night = true) else null
    }

    /**
     * Drawable [name] of pack [pkg] as a picture with nothing lost: a bitmap as the densest file the pack has for it holds
     * it (its own pixels, not scaled to any density; larger than [PICTURE_MAX] scaled down), anything else drawn at its
     * own size where it draws pictures (an adaptive icon of picture layers: their pixels as they are, [drawSide]), else
     * (a vector) at [PICTURE_MAX]. Null when it can't be read or is past the size limits.
     */
    fun picture(ctx: Context, pkg: String, name: String, night: Boolean = false): Bitmap? = Drawables(ctx, pkg).picture(name, night)

    /**
     * [d] on a square of [side]. (Layers with nothing behind them in places: the whole picture, without the black Android
     * draws there.)
     */
    fun drawn(d: Drawable, side: Int): Bitmap = WholeIcon.of(d, side) ?: createBitmap(side, side).also { out ->
        d.setBounds(0, 0, side, side)
        d.draw(Canvas(out))
    }

    /** Whether [d] draws a picture (a bitmap), through wrappers (inset, rotate…), layer lists and adaptive layers. */
    private fun hasPicture(d: Drawable?): Boolean = when (d) {
        null -> false
        is android.graphics.drawable.BitmapDrawable -> d.bitmap != null
        is android.graphics.drawable.AdaptiveIconDrawable -> hasPicture(d.background) || hasPicture(d.foreground) ||
            (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && hasPicture(d.monochrome))
        is android.graphics.drawable.LayerDrawable -> (0 until d.numberOfLayers).any { hasPicture(d.getDrawable(it)) }
        is android.graphics.drawable.DrawableWrapper -> hasPicture(d.drawable)
        else -> false
    }

    /**
     * The side to draw [d] at so the pictures in it keep their pixels: its own size where it draws one (insets and an
     * adaptive icon's visible part counted, as Android sizes it), at most [max]; else (a vector, a colour) [fallback].
     */
    internal fun drawSide(d: Drawable, fallback: Int, max: Int): Int {
        if (!hasPicture(d)) return fallback
        val side = maxOf(d.intrinsicWidth, d.intrinsicHeight).takeIf { it >= 16 }?.coerceAtMost(max) ?: return fallback
        // (A side counted through insets and an adaptive icon's visible part is rounded down: a picture's own side
        // within a pixel or two of it is the one meant.)
        val pictures = ArrayList<Int>().also { pictureSides(d, it) }
        return pictures.filter { kotlin.math.abs(it - side) <= 2 && it <= max }.maxOrNull() ?: side
    }

    /** The sides of the pictures [d] draws (as Android sizes them), into [out]. */
    private fun pictureSides(d: Drawable?, out: MutableList<Int>) {
        when (d) {
            is android.graphics.drawable.BitmapDrawable -> if (d.bitmap != null) out += maxOf(d.intrinsicWidth, d.intrinsicHeight)
            is android.graphics.drawable.AdaptiveIconDrawable -> {
                pictureSides(d.background, out)
                pictureSides(d.foreground, out)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) pictureSides(d.monochrome, out)
            }
            is android.graphics.drawable.LayerDrawable -> for (i in 0 until d.numberOfLayers) pictureSides(d.getDrawable(i), out)
            is android.graphics.drawable.DrawableWrapper -> pictureSides(d.drawable, out)
            else -> {}
        }
    }

    /**
     * Drawable [name] of pack [pkg] as a picture in dark mode ([picture]'s way), where the pack may draw it otherwise
     * there: another file for it (a "-night" resource), or a drawable in XML (colours of its own for dark mode), which
     * may come out the same as in light mode (the caller compares the two pictures). Null for a picture file that is
     * the same in both modes, or one that can't be read.
     */
    fun nightPicture(ctx: Context, pkg: String, name: String): Bitmap? = Drawables(ctx, pkg).nightPicture(name)

    /**
     * The file of drawable [name] of pack [pkg] as it is in the pack (a PNG or WebP picture, the densest one), at most
     * [LibraryZip.MAX_ENTRY_BYTES]; null for a drawable in XML or one that can't be read.
     */
    @SuppressLint("DiscouragedApi")
    fun file(ctx: Context, pkg: String, name: String): ByteArray? = runCatching {
        val r = dense(ctx, pkg)
        val id = idOf(r, pkg, name).takeIf { it != 0 } ?: return@runCatching null
        val v = TypedValue()
        r.getValue(id, v, true)
        val path = v.string?.toString() ?: return@runCatching null
        if (path.endsWith(".xml", ignoreCase = true)) return@runCatching null
        r.openRawResource(id).use { LibraryZip.readLimited(it, LibraryZip.MAX_ENTRY_BYTES) }
    }.getOrNull()

    /** The pack's own icon (its app icon), installed or in a file. */
    @SuppressLint("UseCompatLoadingForDrawables")
    fun appIcon(ctx: Context, pkg: String): Drawable? = runCatching {
        opened[pkg]?.let { a -> if (a.icon != 0) dense(ctx, pkg).getDrawable(a.icon, null) else null } ?: ctx.packageManager.getApplicationIcon(pkg)
    }.getOrNull()

    /** What HomeTint writes into a pack it makes of one library (IconPackBuild): the library as it is, for an exact copy back. */
    const val HOMETINT_ASSET = "hometint-icons.json"
    private const val MAX_ASSET_BYTES = 16 shl 20

    /** Pack [pkg]'s [HOMETINT_ASSET], or null when it has none (or it isn't a JSON object). */
    @WorkerThread
    fun hometintAsset(ctx: Context, pkg: String): org.json.JSONObject? = runCatching {
        resources(ctx, pkg).assets.open(HOMETINT_ASSET).use { Libraries.readLimited(it, MAX_ASSET_BYTES) }?.let { org.json.JSONObject(String(it, Charsets.UTF_8)) }
    }.getOrNull()

    /** Drawable [name] of pack [pkg] as the densest file the pack has gives it (for layers to be read from it), in light mode or with [night] dark. */
    fun denseDrawable(ctx: Context, pkg: String, name: String, night: Boolean = false): Drawable? = Drawables(ctx, pkg).denseDrawable(name, night)

    /** Size a pack drawable is drawn at to generate a Monet icon from (kept as the rule's source picture). */
    private const val SOURCE_SIZE = 256

    /** A Monet icon generated from drawable [name] of pack [pkg] ([mode]), as an app's rule; null if it can't be drawn. */
    @WorkerThread
    fun monetRule(ctx: Context, pkg: String, name: String, mode: GenMode, scale: Float): AppRule? = runCatching {
        val d = drawable(ctx, pkg, name) ?: return@runCatching null
        val b = drawn(d, SOURCE_SIZE)
        MonoGenerator.fromBitmap(b, mode)?.let {
            AppRule(Rules.Kind.FILE, Store.saveMask(it), mode, scale, Origin(Origin.KIND_PACK, src = Store.saveSource(b), pack = pkg, name = name))
        }
    }.getOrNull()

    /** Drawable [name] of pack [pkg] as an app's colour icon, as a library made of the pack takes it ([picture]); null if it can't be drawn. */
    @WorkerThread
    fun colorRule(ctx: Context, pkg: String, name: String, shape: ColorShape): ColorRule? = runCatching {
        val png = picture(ctx, pkg, name)?.let { Libraries.normalizeColor(it) } ?: return@runCatching null
        val label = opened[pkg]?.name ?: runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).loadLabel(ctx.packageManager).toString() }.getOrDefault(pkg)
        ColorRule(Store.saveColor(png), shape, "pack", label)
    }.getOrNull()
}
