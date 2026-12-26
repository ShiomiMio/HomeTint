// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** A name and description in one language (a library's "translations"). */
data class LocalText(val name: String? = null, val description: String? = null)

/** Text limits of a library's info, the same wherever it is read (docs/LIBRARY_FORMAT.md §4.1). */
object Limits {
    const val NAME_MAX = 80
    const val AUTHOR_MAX = 80
    const val DESCRIPTION_MAX = 500
    const val VERSION_MAX = 20
    const val LICENSE_MAX = 80
    const val LANGUAGES_MAX = 40
}

/**
 * A library's info file (hometint-library.json, docs/LIBRARY_FORMAT.md §4) as read: every value checked and cleaned,
 * an invalid one left out on its own, unknown fields ignored. [shape] is the id ("keep" / "system").
 */
data class LibraryInfo(
    val format: Int,
    val name: String?,
    /** The library's own id: a newer version carries the same one (§4.4). */
    val id: String? = null,
    val author: String = "",
    /** Who drew the icons, when not the author (an hwt theme's "designer"). */
    val designer: String = "",
    val description: String = "",
    val version: String = "",
    val license: String = "",
    val homepage: String? = null,
    val shape: String = "keep",
    val translations: Map<String, LocalText> = emptyMap(),
    /** App -> the app whose folder it uses ("aliases"). */
    val aliases: Map<String, String> = emptyMap(),
    /** The size of the app's own icon in the fallback ("fallback": {"scale"}, §4.5); 1 when not given. */
    val fallbackScale: Float = 1f,
    /** The zip has an info file that is not valid JSON: its files are read by their locations anyway (§2; the preview says so). */
    val broken: Boolean = false,
) {
    companion object {
        /** A zip without an info file: System redraw's layout, Monet icons only (§7). */
        val PLAIN = LibraryInfo(0, null)

        /** An info file that could not be read. */
        val BROKEN = LibraryInfo(2, null, broken = true)

        /** [bytes] read as an info file; null if it is not a JSON object. */
        fun parse(bytes: ByteArray): LibraryInfo? = Json.obj(bytes)?.let(::from)

        fun from(o: Map<String, Any?>): LibraryInfo {
            fun text(key: String, max: Int, multiline: Boolean = false) = Safe.text(o.str(key), max, multiline)
            val aliases = LinkedHashMap<String, String>()
            o.obj("aliases")?.let { m ->
                for ((key, value) in m) {
                    if (aliases.size >= LibraryZip.MAX_ALIASES) break
                    val alias = Safe.target(key) ?: continue
                    val of = Safe.target(value as? String) ?: continue
                    if (of != alias) aliases.putIfAbsent(alias, of)
                }
            }
            return LibraryInfo(
                format = o.int("format", LibraryZip.FORMAT),
                name = text("name", Limits.NAME_MAX).ifEmpty { null },
                id = Safe.libraryId(o.str("id")),
                author = text("author", Limits.AUTHOR_MAX),
                designer = text("designer", Limits.AUTHOR_MAX),
                description = text("description", Limits.DESCRIPTION_MAX, multiline = true),
                version = text("version", Limits.VERSION_MAX),
                license = text("license", Limits.LICENSE_MAX),
                homepage = Safe.https(o.str("homepage")),
                shape = if (o.str("shape") == "system") "system" else "keep",
                translations = translations(o.obj("translations")),
                aliases = aliases,
                fallbackScale = ((o.obj("fallback")?.get("scale") as? Number)?.toFloat())
                    ?.takeIf { it >= LibraryZip.MIN_FALLBACK_SCALE && it <= LibraryZip.MAX_FALLBACK_SCALE } ?: 1f,
            )
        }

        /** "translations": valid language tags, cleaned non-empty text, at most [Limits.LANGUAGES_MAX] languages. */
        fun translations(o: Map<String, Any?>?, name: String = "name", description: String = "description"): Map<String, LocalText> {
            if (o == null) return emptyMap()
            val out = LinkedHashMap<String, LocalText>()
            for ((key, value) in o) {
                if (out.size >= Limits.LANGUAGES_MAX) break
                val tag = Safe.languageTag(key) ?: continue
                val e = value.asObject() ?: continue
                val n = Safe.text(e.str(name), Limits.NAME_MAX).ifEmpty { null }
                val d = Safe.text(e.str(description), Limits.DESCRIPTION_MAX, multiline = true).ifEmpty { null }
                if (n != null || d != null) out.putIfAbsent(tag, LocalText(n, d))
            }
            return out
        }
    }
}

/**
 * Library versions (docs/LIBRARY_FORMAT.md §4.4): the leading numbers are compared one by one ("1.10" is newer than
 * "1.9", "2" equals "2.0"); with the same numbers, one without a suffix is newer than one with ("1.2" > "1.2-beta"), two
 * suffixes compare as text. A leading "v" is ignored.
 */
object Versions {
    private val LEADING = Regex("^[vV]?(\\d{1,18}(?:\\.\\d{1,18})*)(.*)$")

    /** Negative when [a] is older than [b], 0 when the same, positive when newer; null when either has no numbers. */
    fun compare(a: String, b: String): Int? {
        val x = LEADING.matchEntire(a.trim()) ?: return null
        val y = LEADING.matchEntire(b.trim()) ?: return null
        val nx = x.groupValues[1].split('.').map(String::toLong)
        val ny = y.groupValues[1].split('.').map(String::toLong)
        for (i in 0 until maxOf(nx.size, ny.size)) {
            val c = nx.getOrElse(i) { 0L }.compareTo(ny.getOrElse(i) { 0L })
            if (c != 0) return c
        }
        val sx = x.groupValues[2].trim()
        val sy = y.groupValues[2].trim()
        return when {
            sx == sy -> 0
            sx.isEmpty() -> 1
            sy.isEmpty() -> -1
            else -> sx.compareTo(sy).coerceIn(-1, 1)
        }
    }

    /** The version after [v] for an update the user makes: its last number plus one ("1.2" -> "1.3"); "1.1" for none. */
    fun next(v: String): String {
        val m = LEADING.matchEntire(v.trim()) ?: return if (v.isBlank()) "1.1" else v
        val nums = m.groupValues[1].split('.').toMutableList()
        nums[nums.lastIndex] = (nums.last().toLong() + 1).toString()
        return (if (v.trim().startsWith("v", ignoreCase = true)) v.trim().take(1) else "") + nums.joinToString(".")
    }
}

/**
 * The layout of a library zip (docs/LIBRARY_FORMAT.md §2) and the checks every reader applies before decoding anything:
 * entries outside the archive refuse the whole zip, other bad names are skipped, image counts and sizes are limited.
 */
object LibraryZip {
    const val INFO = "hometint-library.json"
    /** The apps' entry points (§2.5): package -> full activity class names. */
    const val ENTRY_POINTS = "hometint-entry-points.json"
    const val MAX_ENTRY_POINTS_BYTES = 4 shl 20
    const val MAX_ENTRY_POINTS = 60_000
    /** Days a calendar has an icon for (§2.4: launchers add the day of the month to the pack's prefix). */
    const val DAYS = 31
    const val MAX_BACKS = 32
    const val MIN_FALLBACK_SCALE = 0.01f
    const val MAX_FALLBACK_SCALE = 2f
    const val FORMAT = 2
    /** Icons and the cover a reader reads of a zip (§6); past them, not read. */
    const val MAX_ENTRIES = 20_000
    /**
     * Other pictures (Kind.extra: layers, calendar days, clocks, fallback, calendar backgrounds, dynamic pictures) a
     * reader reads beside them: counted apart, so a library with many layered icons keeps them all (two layers each).
     */
    const val MAX_EXTRA_ENTRIES = 2 * MAX_ENTRIES
    const val MAX_ENTRY_BYTES = 2 shl 20
    /** The info file: room for an alias for every image (HomeTint writes one for each app sharing another's icons). */
    const val MAX_INFO_BYTES = 1 shl 20
    const val MAX_ALIASES = MAX_ENTRIES
    /**
     * Images aliases may add in all ([aliasCount]): room for every alias of an exported library (each app's Monet and
     * colour icon), while an alias naming an app with thousands of images can't multiply a small zip into millions.
     */
    const val MAX_ALIASED = 2 * MAX_ENTRIES
    /** Images declaring a larger side are refused unread (a small file can declare an enormous picture). */
    const val MAX_IMAGE_SIDE = 4096
    const val MIN_IMAGE_SIDE = 16
    /** Icons (Monet and colour) a reader keeps of a library, its own first, then what its aliases add (§6). */
    const val MAX_ICONS = MAX_ENTRIES
    /** Bytes of pictures, uncompressed, a reader reads of a library: past them it refuses the import (§6). */
    const val MAX_PICTURE_BYTES = 256L shl 20
    /** Alpha below this is transparency, as readers tell a Monet icon's shape from a picture ([hasTransparency], §3). */
    const val TRANSPARENT_ALPHA = 250

    /**
     * Whether a [width] × [height] Monet icon has transparency as readers judge it, its [alpha] (x, y -> 0–255) read on a
     * grid of about 32 × 32 points: one below [TRANSPARENT_ALPHA] and it is a shape, used as it is; else a picture, from
     * which readers generate a shape (§3). The one rule for it: the app's import and the library tool both use it.
     */
    fun hasTransparency(width: Int, height: Int, alpha: java.util.function.IntBinaryOperator): Boolean {
        val step = maxOf(1, minOf(width, height) / 32)
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                if (alpha.applyAsInt(x, y) < TRANSPARENT_ALPHA) return true
                x += step
            }
            y += step
        }
        return false
    }

    /** Widget-size variants of the redraw layout, e.g. icon_1x2.png: a name with one is not read. */
    val SIZE_VARIANT = Regex("_(\\d+)x(\\d+)")

    /**
     * What an image is: a Monet icon, a colour icon, the cover, a colour icon of a calendar for one day ([DAY], §2.4), a
     * Monet icon of a calendar for one day ([MONO_DAY], §2.4) or a picture of the fallback ([FALLBACK], §2.4). Only the
     * first three are icons; a colour icon at "<folder>/.<name>_icon.png" is one not tied to any app (§2.6).
     */
    enum class Kind {
        MONO, COLOR, COVER, DAY, MONO_DAY, FALLBACK,
        /** A layer of an adaptive colour icon (§2.7): its foreground or background, beside the icon. */
        LAYER,
        /** The picture for dark mode of a colour icon, a calendar's day, a clock's colour layer or a calendar's background (§2.12), beside it. */
        DARK,
        /** A layer of a clock's colour or Monet icon (§2.8). */
        CLOCK, MONO_CLOCK,
        /** A calendar's background, the launcher drawing the date on it (§2.9). */
        DATE_BACKGROUND,
        /** A picture of a Huawei/Honor dynamic icon, by the name the app that draws it gives it (§2.11). */
        DYNAMIC;

        /** An image of what a library keeps of an icon pack (§2.4, §2.7–§2.9, §2.11), not an icon itself. */
        val extra: Boolean get() = this != MONO && this != COLOR && this != COVER

        /** A colour picture (else a Monet one, or the cover). */
        val color: Boolean get() = this == COLOR || this == DAY || this == FALLBACK || this == LAYER || this == CLOCK || this == DATE_BACKGROUND ||
            this == DYNAMIC || this == DARK
    }

    /** One image of a library: its name in the zip ([raw], to read it), its path from the library's top, its kind. */
    data class Item(val raw: String, val path: String, val kind: Kind)

    class Scan(
        val base: String,
        val info: LibraryInfo,
        val items: List<Item>,
        val entryPoints: Map<String, List<String>> = emptyMap(),
        /** What the library keeps of an icon pack besides pictures (§2.10). */
        val packData: PackData = PackData(),
    )

    /** Thrown for an archive naming one entry twice (also as "a\b" and "a/b"): two readers could each take another one. */
    class DuplicateEntryException : Safe.UnsafeZipException("zip entry named twice")

    /**
     * Most entries a library zip may have, folders and files that aren't read counted (as the community server counts
     * them): each is held while it is read, so one of millions of tiny entries would take all the memory there is.
     */
    const val MAX_ZIP_ENTRIES = 60_000

    /** A zip with more than [MAX_ZIP_ENTRIES] entries. */
    class TooManyEntriesException : IllegalArgumentException("more than $MAX_ZIP_ENTRIES zip entries")

    private fun counted(zip: ZipFile) {
        if (zip.size() > MAX_ZIP_ENTRIES) throw TooManyEntriesException()
    }

    /**
     * Reads [zip]'s layout (nothing is decoded): an entry outside the archive refuses it ([Safe.UnsafeZipException]),
     * as does an entry named twice ([DuplicateEntryException], also when only "\\" and "/" tell them apart: the entry
     * checked and the one read by name could otherwise differ); the top folder is found, the info file read, the
     * images classified. [usable] decides whether an image entry may be used (its size and header).
     */
    fun scan(zip: ZipFile, usable: (ZipEntry) -> Boolean): Scan {
        val entries = entries(zip)
        val base = baseFolder(entries)
        val infoEntry = entries[base + INFO]
        // (An info file that is there but unreadable means a library with a typo: not a System redraw zip.)
        val info = if (infoEntry == null) LibraryInfo.PLAIN
        else zip.getInputStream(infoEntry).use { readLimited(it, MAX_INFO_BYTES) }?.let(LibraryInfo::parse) ?: LibraryInfo.BROKEN
        val described = infoEntry != null
        val entryPoints = entries[base + ENTRY_POINTS]?.takeIf { described && !it.isDirectory }
            ?.let { e -> zip.getInputStream(e).use { readLimited(it, MAX_ENTRY_POINTS_BYTES) } }?.let(::entryPoints).orEmpty()
        val packData = entries[base + PACK_DATA]?.takeIf { described && !it.isDirectory }
            ?.let { e -> zip.getInputStream(e).use { readLimited(it, MAX_PACK_DATA_BYTES) } }?.let(::packData) ?: PackData()
        val items = ArrayList<Item>()
        var images = 0
        var extras = 0
        for ((name, e) in entries) {
            if (e.isDirectory) continue
            // Classified by its path with "/" (zips made on Windows may use "\\"); read later by its own name.
            val path = Safe.zipPath(name.removePrefix(base)) ?: continue
            val kind = kind(path, described) ?: continue
            if (if (kind.extra) ++extras > MAX_EXTRA_ENTRIES else ++images > MAX_ENTRIES) continue
            if (e.size > MAX_ENTRY_BYTES || !usable(e)) continue
            items += Item(e.name, path, kind)
        }
        return Scan(base, info, items, entryPoints, packData)
    }

    /**
     * An entry points file (§2.5) as read: valid package names with the full activity class names listed for them,
     * duplicates and invalid ones left out, at most [MAX_ENTRY_POINTS] in all; empty when it isn't a JSON object.
     */
    fun entryPoints(bytes: ByteArray): Map<String, List<String>> {
        val o = Json.obj(bytes) ?: return emptyMap()
        val out = LinkedHashMap<String, List<String>>()
        var n = 0
        for ((pkg, v) in o) {
            if (n >= MAX_ENTRY_POINTS) break
            if (!Safe.isPackage(pkg) || pkg in out) continue
            val acts = LinkedHashSet<String>()
            for (a in (v as? List<*>).orEmpty()) {
                if (n >= MAX_ENTRY_POINTS) break
                val act = a as? String ?: continue
                if (Safe.target("$pkg/$act") == "$pkg/$act" && acts.add(act)) n++
            }
            if (acts.isNotEmpty()) out[pkg] = acts.toList()
        }
        return out
    }

    /** [entryPoints] as an entry points file writes them. */
    fun entryPointsJson(entryPoints: Map<String, List<String>>): String = Json.write(entryPoints)

    /** A calendar's day icons (§2.4): the app's target and its 31 images, day 1 first. */
    class Calendar(val target: String, val days: List<Item>)

    /**
     * [scan]'s calendars: an app's day icons, those with all [DAYS] days; [mono]: its Monet ones, else its colour ones.
     * Then an alias's (§4.3): its app's calendar, where the alias has none of its own of that kind.
     */
    fun calendars(scan: Scan, mono: Boolean = false): List<Calendar> {
        val byTarget = LinkedHashMap<String, Array<Item?>>()
        val kind = if (mono) Kind.MONO_DAY else Kind.DAY
        for (item in scan.items) {
            if (item.kind != kind) continue
            val (t, day) = dayOf(item.path, mono) ?: continue
            byTarget.getOrPut(t) { arrayOfNulls(DAYS) }[day - 1] = item
        }
        val own = LinkedHashMap<String, List<Item>>()
        for ((t, days) in byTarget) days.filterNotNull().takeIf { it.size == days.size }?.let { own[t] = it }
        return withAliases(scan, own).map { (t, days) -> Calendar(t, days) }
    }

    /**
     * [own] (app -> what it has of one kind: a calendar, a clock, a calendar background) with what aliases take of it
     * (§4.3): an alias without one of its own gets its app's. As with icons, aliases don't chain: an alias takes only
     * what its app has of its own.
     */
    private fun <T> withAliases(scan: Scan, own: Map<String, T>): Map<String, T> {
        if (scan.info.aliases.isEmpty() || own.isEmpty()) return own
        val out = LinkedHashMap(own)
        for ((alias, of) in scan.info.aliases) if (alias !in own) own[of]?.let { out[alias] = it }
        return out
    }

    /**
     * The app an image of what a library keeps of an icon pack belongs to (§2.4, §2.7–§2.9): a calendar's day icon's, a
     * clock layer's, a calendar background's, an adaptive icon's layer's (its colour icon's app), a dark picture's (that of
     * the picture it is for); null for the fallback's pictures, layers of icons not tied to an app and anything that isn't
     * such an image.
     */
    fun extraAppOf(item: Item): String? = when (item.kind) {
        Kind.DAY -> dayOf(item.path)?.first
        Kind.MONO_DAY -> dayOf(item.path, mono = true)?.first
        Kind.CLOCK, Kind.MONO_CLOCK -> clockOf(item.path)?.target
        Kind.DATE_BACKGROUND -> dateBackgroundOf(item.path)
        Kind.DYNAMIC -> dynamicOf(item.path)?.target
        Kind.LAYER -> layerOf(item.path)?.icons?.firstNotNullOfOrNull { colorTarget(it) }
        Kind.DARK -> darkOf(item.path)?.firstNotNullOfOrNull { colorTarget(it) ?: dayOf(it)?.first ?: clockOf(it)?.target ?: dateBackgroundOf(it) }
        Kind.MONO, Kind.COLOR, Kind.COVER, Kind.FALLBACK -> null
    }

    /** The fallback's pictures (§2.4): back plates in their numbers' order, the mask and the picture on top. */
    class Fallback(val backs: List<Item>, val mask: Item?, val upon: Item?) {
        val isEmpty: Boolean get() = backs.isEmpty() && mask == null && upon == null
    }

    /** [scan]'s fallback pictures; null when it has none. */
    fun fallback(scan: Scan): Fallback? {
        val backs = java.util.TreeMap<Int, Item>()
        var mask: Item? = null
        var upon: Item? = null
        for (item in scan.items) {
            if (item.kind != Kind.FALLBACK) continue
            when (val part = fallbackPart(item.path) ?: continue) {
                "mask" -> if (mask == null) mask = item
                "upon" -> if (upon == null) upon = item
                else -> backs.putIfAbsent(part.removePrefix("back_").toInt(), item)
            }
        }
        return Fallback(backs.values.toList(), mask, upon).takeIf { !it.isEmpty }
    }

    private val FALLBACK_STEM = Regex("^\\.icon(back_([1-9]|[12][0-9]|3[0-2])|mask|upon)$")
    private val DAY_STEM = Regex("^\\.(?:(.+)_)?(icon|monochrome)_([1-9]|[12][0-9]|3[01])$")
    /** A colour icon not tied to any app (§2.6): ".<name>_icon"; "._…" is a macOS resource file, not an image. */
    private val PICK_COLOR_STEM = Regex("^\\.([^._][^/]{0,199})_icon$")

    /** Which fallback picture [path] is ("back_<n>", "mask", "upon": "<top>/.iconback_<n>.png" and so on); null for any other path. */
    fun fallbackPart(path: String): String? {
        if ('/' in path) return null
        return FALLBACK_STEM.find(path.substringBeforeLast('.'))?.groupValues?.get(1)
    }

    /**
     * The app and day of a calendar's day icon: colour ("<package>/.icon_<day>.png", "<package>/.<Activity>_icon_<day>.png")
     * or, with [mono], Monet ("<package>/.monochrome_<day>.png", "<package>/.<Activity>_monochrome_<day>.png").
     */
    fun dayOf(path: String, mono: Boolean = false): Pair<String, Int>? {
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.size != 2 || !Safe.PACKAGE.matches(parts[0])) return null
        val m = DAY_STEM.find(parts[1].substringBeforeLast('.')) ?: return null
        if ((m.groupValues[2] == "monochrome") != mono) return null
        val act = m.groupValues[1]
        val t = if (act.isEmpty()) parts[0] else Safe.target("${parts[0]}/$act")?.takeIf { it == "${parts[0]}/$act" } ?: return null
        return t to m.groupValues[3].toInt()
    }

    /** The name of a colour icon not tied to any app (§2.6: "<folder>/.<name>_icon.png"); null for any other path. */
    fun pickColorName(path: String): String? {
        val stem = path.substringAfterLast('/').substringBeforeLast('.')
        if (DAY_STEM.matches(stem) || FALLBACK_STEM.matches(stem)) return null
        return PICK_COLOR_STEM.find(stem)?.groupValues?.get(1)
    }

    /**
     * A layer of an adaptive colour icon (§2.7): "<folder>/.<stem>_foreground.png" or "…_background.png", where the icon
     * is "<folder>/<stem>.png" (an app's: "icon", "<Activity>_icon") or "<folder>/.<stem>.png" (one not tied to an app:
     * "<name>_icon"). [icons] are those two paths of the icon (with the layer's extension and with the other one).
     */
    class Layer(val icons: List<String>, val foreground: Boolean)

    private val LAYER_STEM = Regex("^\\.([^._][^/]{0,199}_icon|icon)_(foreground|background)$")

    fun layerOf(path: String): Layer? {
        val file = path.substringAfterLast('/')
        val m = LAYER_STEM.find(file.substringBeforeLast('.')) ?: return null
        val dir = path.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val stem = m.groupValues[1]
        val icons = listOf("png", "webp").flatMap { ext -> listOf("$dir$stem.$ext", "$dir.$stem.$ext") }
        return Layer(icons, m.groupValues[2] == "foreground")
    }

    private val DARK_STEM = Regex("^\\.([^._][^/]{0,199}_icon|icon)_dark$")

    /**
     * A picture for dark mode (§2.12): "<folder>/.<stem>_dark.png", where the colour icon is "<folder>/<stem>.png" (an
     * app's: "icon", "<Activity>_icon") or "<folder>/.<stem>.png" (one not tied to an app), or the calendar's day, the
     * clock's colour layer or the calendar's background is "<package>/.<stem>.png" ("icon_<day>", "clock_<n>",
     * "calendar_background"). The possible paths of the picture it is for, with each extension; null for any other path.
     */
    fun darkOf(path: String): List<String>? {
        val name = path.substringAfterLast('/').substringBeforeLast('.')
        val dir = path.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val stem = DARK_STEM.find(name)?.groupValues?.get(1)
        if (stem != null) return listOf("png", "webp").flatMap { ext -> listOf("$dir$stem.$ext", "$dir.$stem.$ext") }
        val of = dir + name.removeSuffix("_dark")
        if (!name.endsWith("_dark") || (dayOf("$of.png") == null && clockOf("$of.png")?.mono != false && dateBackgroundOf("$of.png") == null)) return null
        return listOf("$of.png", "$of.webp")
    }

    /** The path of the dark picture (§2.12) of [icon] (a colour icon, a calendar's day, a clock's layer, a calendar's background), with [ext]. */
    fun darkPath(icon: String, ext: String = "png"): String {
        val dir = icon.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val stem = icon.substringAfterLast('/').substringBeforeLast('.').removePrefix(".")
        return "$dir.${stem}_dark.$ext"
    }

    /** What may have a dark picture (§2.12). */
    private val DARKABLE = setOf(Kind.COLOR, Kind.DAY, Kind.CLOCK, Kind.DATE_BACKGROUND)

    /**
     * [scan]'s pictures with a dark one beside them (§2.12: colour icons, calendars' days, clocks' colour layers, calendars'
     * backgrounds): picture -> its dark picture, in the zip's order. An alias's are its app's, as the pictures are.
     */
    fun darks(scan: Scan): Map<Item, Item> {
        val byPath = scan.items.filter { it.kind in DARKABLE }.associateBy { it.path.substringBeforeLast('.') + "." + it.path.substringAfterLast('.').lowercase() }
        val out = LinkedHashMap<Item, Item>()
        for (item in scan.items) {
            if (item.kind != Kind.DARK) continue
            val icon = darkOf(item.path)?.firstNotNullOfOrNull { byPath[it] } ?: continue
            out.putIfAbsent(icon, item)
        }
        return out
    }

    /**
     * [calendar]'s days in dark mode, of [darks] ([LibraryZip.darks]): all [DAYS] of them, or none (null) when one is
     * missing (as its days in light mode: a calendar dark on some days only would change its look with the date).
     */
    fun darkDays(calendar: Calendar, darks: Map<Item, Item>): List<Item>? =
        calendar.days.mapNotNull { darks[it] }.takeIf { it.size == calendar.days.size }

    /**
     * Clock [clock]'s colour layers in dark mode, of [darks] ([LibraryZip.darks]): each layer's dark picture, or the layer
     * itself where it has none (a hand that is the same in both); null when no layer has one.
     */
    fun darkLayers(clock: ClockIcon, darks: Map<Item, Item>): List<Pair<ClockRole, Item>>? =
        if (clock.layers.none { it.second in darks }) null else clock.layers.map { (role, item) -> role to (darks[item] ?: item) }

    /** Most layers a clock's icon may have (§2.8). */
    const val MAX_CLOCK_LAYERS = 16

    private val CLOCK_STEM = Regex("^\\.(?:(.+)_)?clock_(mono_)?([1-9]|1[0-6])$")
    private val DATE_BACKGROUND_STEM = Regex("^\\.(?:(.+)_)?calendar_background$")

    /** A clock's layer (§2.8): its app, Monet or colour, and its number (1 drawn first). */
    data class ClockLayer(val target: String, val mono: Boolean, val number: Int)

    /** "<package>/.clock_<n>.png", "<package>/.clock_mono_<n>.png", "<package>/.<Activity>_clock_<n>.png"…; null for any other path. */
    fun clockOf(path: String): ClockLayer? {
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.size != 2 || !Safe.PACKAGE.matches(parts[0])) return null
        val m = CLOCK_STEM.find(parts[1].substringBeforeLast('.')) ?: return null
        val t = appTarget(parts[0], m.groupValues[1]) ?: return null
        return ClockLayer(t, m.groupValues[2].isNotEmpty(), m.groupValues[3].toInt())
    }

    /** The app of a calendar's background (§2.9: "<package>/.calendar_background.png", "<package>/.<Activity>_calendar_background.png"). */
    fun dateBackgroundOf(path: String): String? {
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.size != 2 || !Safe.PACKAGE.matches(parts[0])) return null
        val m = DATE_BACKGROUND_STEM.find(parts[1].substringBeforeLast('.')) ?: return null
        return appTarget(parts[0], m.groupValues[1])
    }

    /** Most apps with dynamic pictures (§2.11) a reader keeps, aliases' included, and most pictures of one app. */
    const val MAX_DYNAMIC_APPS = 64
    const val MAX_DYNAMIC_PICTURES = 64

    /**
     * A dynamic picture's name (§2.11), as Huawei's and Honor's apps name them ("sunny", "most-cloudy-night"); not one
     * ending as a colour icon for no app or its layers do (§2.6, §2.7: "<folder>/.<name>_icon.png" stays one).
     */
    val DYNAMIC_NAME = Regex("^(?!.*_icon(?:_foreground|_background)?$)[a-z0-9][a-z0-9_-]{0,63}$")
    private val DYNAMIC_STEM = Regex("^\\.dynamic_(.+)$")

    /** A dynamic picture (§2.11): its app (a package) and its name. */
    data class DynamicPicture(val target: String, val name: String)

    /** "<package>/.dynamic_<name>.png" (§2.11); null for any other path. */
    fun dynamicOf(path: String): DynamicPicture? {
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.size != 2 || !Safe.PACKAGE.matches(parts[0])) return null
        val name = DYNAMIC_STEM.find(parts[1].substringBeforeLast('.'))?.groupValues?.get(1)?.takeIf { DYNAMIC_NAME.matches(it) } ?: return null
        return DynamicPicture(parts[0], name)
    }

    /** "<package>" or "<package>/<activity>" when [act] is a full class name; null when it isn't. */
    private fun appTarget(pkg: String, act: String): String? =
        if (act.isEmpty()) pkg else Safe.target("$pkg/$act")?.takeIf { it == "$pkg/$act" }

    // ---- hometint-icon-pack.json (§2.10) ---------------------------------------------------------------------------

    const val PACK_DATA = "hometint-icon-pack.json"
    const val MAX_PACK_DATA_BYTES = 4 shl 20
    const val MAX_CATEGORIES = 500
    const val MAX_CATEGORY_ICONS = 60_000
    const val MAX_SPECIAL = 200
    /** Clocks a pack data file names that are read (§2.10); the rest are left out. */
    const val MAX_CLOCKS = 64
    /** Calendars HomeTint keeps of each kind (colour, Monet), and calendars' backgrounds, aliases' included (§2.4, §2.9). */
    const val MAX_CALENDARS = 256

    /** What a clock's layers are (§2.10): drawn as they are, the adaptive icon's background, or a hand turning with the time. */
    enum class ClockRole(val id: String) {
        STATIC("static"), BACKGROUND("background"), HOUR("hour"), MINUTE("minute"), SECOND("second");

        companion object {
            fun of(s: Any?): ClockRole? = entries.firstOrNull { it.id == s }
        }
    }

    /**
     * A clock (§2.10): its colour layers' roles in order ([layers]: layer n is ".clock_<n>"), its Monet layers' roles
     * ([monoLayers]: ".clock_mono_<n>"), and the time its pictures show as they are ([hour], [minute], [second]).
     */
    data class Clock(val layers: List<ClockRole>, val monoLayers: List<ClockRole>, val hour: Int, val minute: Int, val second: Int)

    /**
     * The colours (ARGB) a Huawei/Honor theme gives the text its launcher draws on calendars (§2.10): the day of the
     * week, the date and their shadow; each may be missing. [dark]: those in dark mode, on calendars' dark backgrounds
     * (§2.12; one it hasn't is the same as in light mode), itself without any.
     */
    data class CalendarText(val weekday: Int?, val date: Int?, val shadow: Int?, val dark: CalendarText? = null) {
        val isEmpty: Boolean get() = weekday == null && date == null && shadow == null && dark == null

        /** The colours in dark mode. */
        val inDark: CalendarText get() = CalendarText(dark?.weekday ?: weekday, dark?.date ?: date, dark?.shadow ?: shadow)
    }

    /**
     * What a library keeps of an icon pack besides pictures (§2.10): the icons to pick by hand in their categories (title,
     * paths of images in the zip), the icons for launchers' keywords (":BROWSER" -> paths), its clocks by app, and the
     * colours of calendars' text.
     */
    data class PackData(
        val categories: List<Pair<String, List<String>>> = emptyList(),
        val special: Map<String, List<String>> = emptyMap(),
        val clocks: Map<String, Clock> = emptyMap(),
        val calendarText: CalendarText? = null,
    ) {
        val isEmpty: Boolean get() = categories.isEmpty() && special.isEmpty() && clocks.isEmpty() && calendarText == null
    }

    /** "#RGB", "#ARGB", "#RRGGBB" or "#AARRGGBB" (as Android's colour resources) as ARGB; null for anything else. */
    fun color(s: String?): Int? {
        val h = s?.trim()?.takeIf { it.startsWith("#") }?.substring(1) ?: return null
        if (h.isEmpty() || h.any { Character.digit(it, 16) < 0 }) return null
        val full = when (h.length) {
            3 -> "ff" + h.map { "$it$it" }.joinToString("")
            4 -> h.map { "$it$it" }.joinToString("")
            6 -> "ff$h"
            8 -> h
            else -> return null
        }
        return full.toLong(16).toInt()
    }

    /** [argb] as "#AARRGGBB". */
    fun colorText(argb: Int): String = "#%08X".format(argb)

    /** A launcher keyword an icon pack names instead of an app (":BROWSER", ":LAUNCHER_ACTION_APP_DRAWER"). */
    val SPECIAL = Regex("^:[A-Z][A-Z0-9_]{0,63}$")

    /** [bytes] read as a pack data file (§2.10): invalid parts left out on their own; null when it isn't a JSON object. */
    fun packData(bytes: ByteArray): PackData? {
        val o = Json.obj(bytes) ?: return null
        fun paths(v: Any?, room: Int): List<String> = (v as? List<*>).orEmpty().asSequence()
            .mapNotNull { (it as? String)?.let(Safe::zipPath) }.distinct().take(room).toList()
        val categories = ArrayList<Pair<String, List<String>>>()
        var listed = 0
        for (c in (o["categories"] as? List<*>).orEmpty()) {
            if (categories.size >= MAX_CATEGORIES || listed >= MAX_CATEGORY_ICONS) break
            val m = c.asObject() ?: continue
            val icons = paths(m["icons"], MAX_CATEGORY_ICONS - listed)
            if (icons.isEmpty()) continue
            listed += icons.size
            categories += Safe.text(m.str("title"), 80) to icons
        }
        val special = LinkedHashMap<String, List<String>>()
        for ((k, v) in o.obj("special").orEmpty()) {
            if (special.size >= MAX_SPECIAL) break
            if (!SPECIAL.matches(k)) continue
            paths(v, 2).takeIf { it.isNotEmpty() }?.let { special[k] = it }
        }
        val clocks = LinkedHashMap<String, Clock>()
        for ((k, v) in o.obj("clocks").orEmpty()) {
            if (clocks.size >= MAX_CLOCKS) break
            val t = Safe.target(k)?.takeIf { it == k } ?: continue
            val m = v.asObject() ?: continue
            fun roles(key: String) = (m[key] as? List<*>).orEmpty().take(MAX_CLOCK_LAYERS).map { ClockRole.of(it) ?: ClockRole.STATIC }
            val layers = roles("layers")
            val mono = roles("monoLayers")
            if (layers.none { it.turns } && mono.none { it.turns }) continue
            val time = (m["default"] as? List<*>).orEmpty().map { (it as? Number)?.toInt() ?: 0 }
            clocks[t] = Clock(layers, mono, Math.floorMod(time.getOrElse(0) { 0 }, 12), Math.floorMod(time.getOrElse(1) { 0 }, 60), Math.floorMod(time.getOrElse(2) { 0 }, 60))
        }
        return PackData(categories, special, clocks, o.obj("calendarText")?.let(::calendarText))
    }

    /** A "calendarText" object (§2.10) as read, what isn't a colour left out; null when nothing is left. */
    private fun calendarText(m: Map<String, Any?>): CalendarText? {
        fun colors(o: Map<String, Any?>, dark: CalendarText?) = CalendarText(color(o["weekday"] as? String), color(o["date"] as? String), color(o["shadow"] as? String), dark)
        return colors(m, m.obj("dark")?.let { colors(it, null) }?.takeIf { !it.isEmpty }).takeIf { !it.isEmpty }
    }

    private val ClockRole.turns: Boolean get() = this == ClockRole.HOUR || this == ClockRole.MINUTE || this == ClockRole.SECOND

    /** An adaptive colour icon (§2.7): the icon and its layers' images. */
    class Layered(val icon: Item, val foreground: Item?, val background: Item?)

    /** [scan]'s adaptive colour icons: each colour icon with a layer beside it, in the zip's order. */
    fun layered(scan: Scan): List<Layered> {
        // (By path with the extension in small letters, as layerOf names the icon: "icon.PNG" has layers too.)
        val byPath = scan.items.filter { it.kind == Kind.COLOR }.associateBy { it.path.substringBeforeLast('.') + "." + it.path.substringAfterLast('.').lowercase() }
        val fg = LinkedHashMap<Item, Item>()
        val bg = LinkedHashMap<Item, Item>()
        for (item in scan.items) {
            if (item.kind != Kind.LAYER) continue
            val l = layerOf(item.path) ?: continue
            val icon = l.icons.firstNotNullOfOrNull { byPath[it] } ?: continue
            (if (l.foreground) fg else bg).putIfAbsent(icon, item)
        }
        return (fg.keys + bg.keys).distinct().map { Layered(it, fg[it], bg[it]) }
    }

    /** A clock (§2.8, §2.10): its app, its colour and Monet layers with their roles, drawn first to last, and its time. */
    class ClockIcon(val target: String, val layers: List<Pair<ClockRole, Item>>, val monoLayers: List<Pair<ClockRole, Item>>, val clock: Clock)

    /**
     * [scan]'s clocks: an app's clock layers with the roles the pack data gives them; a set of layers is used when there
     * is an image for every role (else it is left out), a clock whose hands are all left out goes as a whole. Then an
     * alias's (§4.3): its app's clock, where the alias has none of its own.
     */
    fun clocks(scan: Scan): List<ClockIcon> {
        val own = ownClocks(scan).associateBy { it.target }
        return withAliases(scan, own).map { (t, c) -> if (c.target == t) c else ClockIcon(t, c.layers, c.monoLayers, c.clock) }
    }

    private fun ownClocks(scan: Scan): List<ClockIcon> {
        val colour = HashMap<String, HashMap<Int, Item>>()
        val mono = HashMap<String, HashMap<Int, Item>>()
        for (item in scan.items) {
            if (item.kind != Kind.CLOCK && item.kind != Kind.MONO_CLOCK) continue
            val c = clockOf(item.path) ?: continue
            (if (c.mono) mono else colour).getOrPut(c.target) { HashMap() }.putIfAbsent(c.number, item)
        }
        fun set(roles: List<ClockRole>, images: Map<Int, Item>?): List<Pair<ClockRole, Item>> {
            if (roles.isEmpty() || images == null) return emptyList()
            val out = roles.mapIndexed { i, r -> r to (images[i + 1] ?: return emptyList()) }
            return if (out.any { it.first.turns }) out else emptyList()
        }
        return scan.packData.clocks.mapNotNull { (t, c) ->
            val a = set(c.layers, colour[t])
            val m = set(c.monoLayers, mono[t])
            if (a.isEmpty() && m.isEmpty()) null else ClockIcon(t, a, m, c)
        }
    }

    /** [scan]'s calendars' backgrounds (§2.9): app -> image; then an alias's (§4.3), where it has none of its own. */
    fun dateBackgrounds(scan: Scan): Map<String, Item> {
        val out = LinkedHashMap<String, Item>()
        for (item in scan.items) if (item.kind == Kind.DATE_BACKGROUND) dateBackgroundOf(item.path)?.let { out.putIfAbsent(it, item) }
        return withAliases(scan, out)
    }

    /**
     * [scan]'s dynamic pictures (§2.11): app -> name -> image, at most [MAX_DYNAMIC_PICTURES] of an app and
     * [MAX_DYNAMIC_APPS] apps; then an alias's (§4.3), where it has none of its own.
     */
    fun dynamicPictures(scan: Scan): Map<String, Map<String, Item>> {
        val out = LinkedHashMap<String, LinkedHashMap<String, Item>>()
        for (item in scan.items) {
            if (item.kind != Kind.DYNAMIC) continue
            val d = dynamicOf(item.path) ?: continue
            val pictures = out[d.target] ?: if (out.size < MAX_DYNAMIC_APPS) LinkedHashMap<String, Item>().also { out[d.target] = it } else continue
            if (pictures.size < MAX_DYNAMIC_PICTURES) pictures.putIfAbsent(d.name, item)
        }
        // (Dynamic pictures are an app's, not an entry point's: an alias of an entry point gives its package what its app
        // has, when the package has none of its own, nor an alias of its own, which comes first.)
        val all = LinkedHashMap<String, Map<String, Item>>(out)
        val aliases = scan.info.aliases
        for ((alias, pictures) in withAliases(scan, out)) {
            val pkg = alias.substringBefore('/')
            if (alias != pkg && pkg in aliases) continue
            all.putIfAbsent(pkg, pictures)
        }
        return all.entries.take(MAX_DYNAMIC_APPS).associate { it.key to it.value }
    }

    /** The icons (Monet or colour images) of [scan] at [paths], in order; paths naming anything else are left out. */
    fun iconsAt(scan: Scan, paths: List<String>): List<Item> {
        val byPath = scan.items.filter { it.kind == Kind.MONO || it.kind == Kind.COLOR }.associateBy { it.path }
        return paths.mapNotNull { byPath[it] }
    }

    /** [scan]'s categories of icons to pick (§2.10): title and icons, empty ones left out. */
    fun categories(scan: Scan): List<Pair<String, List<Item>>> =
        scan.packData.categories.map { (title, paths) -> title to iconsAt(scan, paths) }.filter { it.second.isNotEmpty() }

    /** [scan]'s icons for launchers' keywords (§2.10). */
    fun special(scan: Scan): Map<String, List<Item>> =
        scan.packData.special.mapValues { (_, paths) -> iconsAt(scan, paths) }.filterValues { it.isNotEmpty() }

    /**
     * Paths of the layers of an adaptive colour icon at [icon] (§2.7: "<folder>/.<stem>_foreground.png" and
     * "…_background.png"); null when the icon's path can't have them (not a colour icon's, or too long).
     */
    fun layerPaths(icon: String): Pair<String, String>? {
        val dir = icon.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val stem = icon.substringAfterLast('/').substringBeforeLast('.').removePrefix(".")
        val fg = "$dir.${stem}_foreground.png"
        val bg = "$dir.${stem}_background.png"
        if (bg.length > Safe.MAX_ZIP_PATH || layerOf(fg)?.icons?.none { it == icon } != false) return null
        return fg to bg
    }

    /** "<package>/.<file>" or "<package>/.<Activity>_<file>" for an image of [target]'s (§2.8, §2.9, §2.11); null when too long. */
    fun appExtraPath(target: String, file: String): String? {
        val pkg = target.substringBefore('/')
        val act = target.substringAfter('/', "").let { if (it.startsWith(".")) pkg + it else it }
        val p = if (act.isEmpty()) "$pkg/.$file" else "$pkg/.${act}_$file"
        return p.takeIf { it.length <= Safe.MAX_ZIP_PATH }
    }

    /** [d] as a pack data file writes it. */
    fun packDataJson(d: PackData): String {
        val o = LinkedHashMap<String, Any?>()
        if (d.categories.isNotEmpty()) o["categories"] = d.categories.map { (title, icons) -> mapOf("title" to title, "icons" to icons) }
        if (d.special.isNotEmpty()) o["special"] = d.special
        if (d.clocks.isNotEmpty()) o["clocks"] = d.clocks.mapValues { (_, c) ->
            LinkedHashMap<String, Any?>().apply {
                if (c.layers.isNotEmpty()) put("layers", c.layers.map { it.id })
                if (c.monoLayers.isNotEmpty()) put("monoLayers", c.monoLayers.map { it.id })
                put("default", listOf(c.hour, c.minute, c.second))
            }
        }
        d.calendarText?.let { o["calendarText"] = calendarTextJson(it) }
        return Json.write(o)
    }

    /** [t] as a pack data file writes it (§2.10): the colours it has, and those of dark mode in "dark". */
    fun calendarTextJson(t: CalendarText): Map<String, Any?> = LinkedHashMap<String, Any?>().apply {
        t.weekday?.let { put("weekday", colorText(it)) }
        t.date?.let { put("date", colorText(it)) }
        t.shadow?.let { put("shadow", colorText(it)) }
        t.dark?.let { put("dark", calendarTextJson(it)) }
    }

    /**
     * [zip]'s entries by their names with "/" (in the zip's order): [Safe.UnsafeZipException] for one outside the
     * archive, [DuplicateEntryException] for a name given twice.
     */
    private fun entries(zip: ZipFile): Map<String, ZipEntry> {
        counted(zip)
        val out = LinkedHashMap<String, ZipEntry>()
        for (e in zip.entries()) {
            if (Safe.escapes(e.name)) throw Safe.UnsafeZipException()
            if (out.put(e.name.replace('\\', '/'), e) != null) throw DuplicateEntryException()
        }
        return out
    }

    /**
     * The app an image is for, as readers match images to apps: a colour icon by its package folder ([colorTarget]), a
     * Monet icon by its path ([monoTarget]: also System redraw's "com.example.png", in any folder); null for a cover
     * and for names that say nothing. The one rule for it: [target], [aliased], [aliasCount] and the app's own import
     * (which passes its [dialer]) all go by it.
     */
    fun appOf(item: Item, dialer: (String) -> String? = { null }): String? = when (item.kind) {
        Kind.COLOR -> colorTarget(item.path)
        Kind.MONO -> monoTarget(item.path, dialer)
        Kind.COVER, Kind.DAY, Kind.MONO_DAY, Kind.FALLBACK, Kind.LAYER, Kind.DARK, Kind.CLOCK, Kind.MONO_CLOCK, Kind.DATE_BACKGROUND, Kind.DYNAMIC -> null
    }

    /**
     * [appOf] for an image in the package-folder layout (§2.1: "<package>/…", as HomeTint writes every icon of an app);
     * null for any other. Where it is not null it is what [appOf] says.
     */
    fun target(item: Item): String? =
        appOf(item)?.takeIf { item.kind != Kind.MONO || item.path.split('/').filter(String::isNotEmpty).let { it.size == 2 && Safe.PACKAGE.matches(it[0]) } }

    /** The Contacts package, whose "dialer" Monet icon names an activity only the phone knows ([monoTarget]). */
    private const val CONTACTS = "com.android.contacts"
    private val NO_DIALER: (String) -> String? = { null }

    private fun isDialer(item: Item): Boolean {
        if (item.kind != Kind.MONO) return false
        val parts = item.path.split('/').filter { it.isNotEmpty() }
        return parts.getOrNull(parts.size - 2) == CONTACTS && parts.last().substringBeforeLast('.') == "dialer_monochrome"
    }

    /**
     * How many images [scan]'s aliases add ([aliased] without its cap), counted without making them: a reader refuses a
     * zip with more than [MAX_ALIASED] (an alias adds every image of its app, and one app can own thousands of files).
     * [dialer] as [appOf] takes it; null (a server: no phone's activities known) counts each "dialer" image for every
     * alias of a Contacts activity, so the count is at least what any phone's would be.
     */
    fun aliasCount(scan: Scan, dialer: ((String) -> String?)? = null): Long {
        if (scan.info.aliases.isEmpty()) return 0
        val perApp = HashMap<String, Long>()
        var dialers = 0L
        for (item in scan.items) {
            if (dialer == null && isDialer(item)) dialers++
            else appOf(item, dialer ?: NO_DIALER)?.let { perApp.merge(it, 1L, Long::plus) }
        }
        var n = 0L
        for ((_, of) in scan.info.aliases) {
            n += perApp[of] ?: 0L
            if (dialers > 0 && of.startsWith("$CONTACTS/")) n += dialers
        }
        return n
    }

    /**
     * What [scan]'s aliases add (§4.3): for each alias whose app has images ([appOf], with [dialer] as it takes it), those
     * images again under the alias (the same [Item] and the alias as its app); at most [max] of them, in the aliases'
     * order (a zip whose [aliasCount] is over [MAX_ALIASED] is refused by readers before this). An alias names an app by
     * its exact spelling; one naming an app without images adds nothing.
     */
    fun aliased(scan: Scan, dialer: ((String) -> String?)? = null, max: Int = MAX_ALIASED): List<Pair<String, Item>> {
        if (scan.info.aliases.isEmpty()) return emptyList()
        val byApp = HashMap<String, MutableList<Item>>()
        for (item in scan.items) appOf(item, dialer ?: NO_DIALER)?.let { byApp.getOrPut(it) { ArrayList() } += item }
        val out = ArrayList<Pair<String, Item>>()
        for ((alias, of) in scan.info.aliases) {
            for (item in byApp[of] ?: continue) {
                if (out.size >= max) return out
                out += alias to item
            }
        }
        return out
    }

    /** Opens [file] as a zip, turning Android's own refusal of entries outside the archive into ours. */
    fun open(file: java.io.File): ZipFile = try {
        ZipFile(file)
    } catch (e: ZipException) {
        throw Safe.zipError(e)
    }

    /**
     * "<folder>/" when every entry of [z] is in that one folder and the info file is in it; "" otherwise. Names are
     * compared with "/" (a folder zipped on Windows may say "Folder\hometint-library.json").
     */
    fun baseFolder(z: ZipFile): String {
        counted(z)
        val names = LinkedHashMap<String, ZipEntry>()
        for (e in z.entries()) names.putIfAbsent(e.name.replace('\\', '/'), e)
        return baseFolder(names)
    }

    /** [baseFolder] of entries by their names with "/". */
    private fun baseFolder(entries: Map<String, ZipEntry>): String {
        if (INFO in entries) return ""
        var folder: String? = null
        for ((name, e) in entries) {
            // (Folders are no files: an empty one beside the top folder doesn't make it another top, §2.2.)
            if (e.isDirectory) continue
            val first = name.substringBefore('/', "")
            if (first.isEmpty() || first == "__MACOSX") {
                if (first.isEmpty()) return ""
                continue
            }
            if (folder == null) folder = first else if (folder != first) return ""
        }
        val f = folder ?: return ""
        return if ("$f/$INFO" in entries) "$f/" else ""
    }

    /**
     * What the file at [path] is in a library, or null if it is not one of its images. Without an info file ([described]
     * false) every image is a Monet icon (System redraw's layout, §7).
     */
    fun kind(path: String, described: Boolean): Kind? {
        val file = path.substringAfterLast('/')
        if (path.contains("__MACOSX")) return null
        val lower = file.lowercase()
        if (!lower.endsWith(".png") && !lower.endsWith(".webp")) return null
        // Files starting with "." are ignored, but for the icon pack extras (§2.4, §2.7–§2.9, §2.11) and the colour icons not
        // tied to any app (§2.6), which older versions ignore.
        if (file.startsWith(".")) return when {
            !described -> null
            dynamicOf(path) != null -> Kind.DYNAMIC
            fallbackPart(path) != null -> Kind.FALLBACK
            dayOf(path) != null -> Kind.DAY
            dayOf(path, mono = true) != null -> Kind.MONO_DAY
            layerOf(path) != null -> Kind.LAYER
            darkOf(path) != null -> Kind.DARK
            clockOf(path)?.mono == false -> Kind.CLOCK
            clockOf(path)?.mono == true -> Kind.MONO_CLOCK
            dateBackgroundOf(path) != null -> Kind.DATE_BACKGROUND
            pickColorName(path) != null -> Kind.COLOR
            else -> null
        }
        if (SIZE_VARIANT.containsMatchIn(file.substringBeforeLast('.'))) return null
        if (described && (path == "cover.png" || path == "cover.webp")) return Kind.COVER
        return if (described && colorTarget(path) != null) Kind.COLOR else Kind.MONO
    }

    /** The app a colour icon belongs to ("<package>/icon.png", "<package>/<Activity>_icon.png"); null for any other path. */
    fun colorTarget(path: String): String? {
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.size != 2) return null
        val dir = parts[0]
        val base = parts[1].substringBeforeLast('.')
        // (".<name>_icon" is a colour icon not tied to any app, §2.6, also in a package's folder.)
        if (!Safe.PACKAGE.matches(dir) || base.startsWith(".")) return null
        if (base == "icon") return dir
        if (base.endsWith("_icon")) return Safe.target("$dir/${base.removeSuffix("_icon")}")
        return null
    }

    /**
     * The app a Monet icon belongs to, from its path; null if the name says nothing. [dialer]: the Contacts package's
     * dialer activity on this device (the redraw layout names it "dialer"), if known.
     */
    fun monoTarget(path: String, dialer: (String) -> String? = { null }): String? {
        val parts = path.split('/').filter { it.isNotEmpty() }
        val base = parts.last().substringBeforeLast('.')
        val dir = parts.getOrNull(parts.size - 2)
        if (dir != null && Safe.PACKAGE.matches(dir)) {
            if (base == "monochrome") return dir
            if (base.endsWith("_monochrome")) {
                val prefix = base.removeSuffix("_monochrome")
                if (prefix == "dialer" && dir == "com.android.contacts") return dialer(dir)?.let { "$dir/$it" }
                return Safe.target("$dir/$prefix")
            }
            return null
        }
        return Safe.target(base.removeSuffix("_monochrome"))?.takeIf { '/' !in it }
    }

    /** A short name for an icon at [path]: "<package>/<file>" in a package folder, else the file name. */
    fun displayName(path: String): String {
        pickColorName(path)?.let { return Safe.text(it, 120) }
        val parts = path.split('/').filter { it.isNotEmpty() }
        val file = parts.last().substringBeforeLast('.')
        val dir = parts.getOrNull(parts.size - 2)
        return Safe.text(if (dir != null && Safe.PACKAGE.matches(dir)) "$dir/$file" else file, 120)
    }

    /** At most [max] bytes of [input]; null if there are more. */
    fun readLimited(input: InputStream, max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            total += n
            if (total > max) return null
            out.write(buf, 0, n)
        }
    }
}

/** Image sizes from file headers, without decoding: PNG and WebP (the formats a library may hold). */
object ImageHeader {
    /** (width, height) from [b], the first bytes of a PNG or WebP file (32 are enough); null for anything else. */
    fun size(b: ByteArray): Pair<Int, Int>? {
        fun u8(i: Int) = b[i].toInt() and 0xff
        fun be32(i: Int) = (u8(i) shl 24) or (u8(i + 1) shl 16) or (u8(i + 2) shl 8) or u8(i + 3)
        fun le16(i: Int) = u8(i) or (u8(i + 1) shl 8)
        fun le24(i: Int) = u8(i) or (u8(i + 1) shl 8) or (u8(i + 2) shl 16)
        fun ascii(i: Int, s: String) = b.size >= i + s.length && s.indices.all { u8(i + it) == s[it].code }
        if (b.size >= 24 && u8(0) == 0x89 && ascii(1, "PNG\r\n\u001a\n") && ascii(12, "IHDR")) {
            val w = be32(16)
            val h = be32(20)
            return if (w > 0 && h > 0) w to h else null
        }
        if (b.size >= 30 && ascii(0, "RIFF") && ascii(8, "WEBP")) {
            return when {
                ascii(12, "VP8X") -> (1 + le24(24)) to (1 + le24(27))
                ascii(12, "VP8L") && u8(20) == 0x2f -> {
                    val bits = u8(21) or (u8(22) shl 8) or (u8(23) shl 16) or (u8(24) shl 24)
                    (1 + (bits and 0x3fff)) to (1 + ((bits shr 14) and 0x3fff))
                }
                ascii(12, "VP8 ") && u8(23) == 0x9d && u8(24) == 0x01 && u8(25) == 0x2a -> (le16(26) and 0x3fff) to (le16(28) and 0x3fff)
                else -> null
            }
        }
        return null
    }

    /** The size from the start of [input] (reads at most 32 bytes). */
    fun read(input: InputStream): Pair<Int, Int>? {
        val b = ByteArray(32)
        var n = 0
        while (n < b.size) {
            val r = input.read(b, n, b.size - n)
            if (r < 0) break
            n += r
        }
        return size(if (n == b.size) b else b.copyOf(n))
    }

    /** True when the image at the start of [input] is a PNG or WebP of [LibraryZip.MIN_IMAGE_SIDE]..[LibraryZip.MAX_IMAGE_SIDE] px. */
    fun usable(input: InputStream): Boolean {
        val (w, h) = read(input) ?: return false
        val range = LibraryZip.MIN_IMAGE_SIDE..LibraryZip.MAX_IMAGE_SIDE
        return w in range && h in range
    }
}
