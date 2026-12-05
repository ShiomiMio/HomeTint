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
    const val MAX_ENTRIES = 20_000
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

    /** Widget-size variants of the redraw layout, e.g. icon_1x2.png. */
    private val SIZE_VARIANT = Regex("_\\d+x\\d+")

    /**
     * What an image is: a Monet icon, a colour icon, the cover, a colour icon of a calendar for one day ([DAY], §2.4) or
     * a picture of the fallback ([FALLBACK], §2.4). Only the first three are icons.
     */
    enum class Kind { MONO, COLOR, COVER, DAY, FALLBACK }

    /** One image of a library: its name in the zip ([raw], to read it), its path from the library's top, its kind. */
    data class Item(val raw: String, val path: String, val kind: Kind)

    class Scan(val base: String, val info: LibraryInfo, val items: List<Item>, val entryPoints: Map<String, List<String>> = emptyMap())

    /** Thrown for an archive naming one entry twice (also as "a\b" and "a/b"): two readers could each take another one. */
    class DuplicateEntryException : Safe.UnsafeZipException("zip entry named twice")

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
        val items = ArrayList<Item>()
        var images = 0
        for ((name, e) in entries) {
            if (e.isDirectory) continue
            // Classified by its path with "/" (zips made on Windows may use "\\"); read later by its own name.
            val path = Safe.zipPath(name.removePrefix(base)) ?: continue
            val kind = kind(path, described) ?: continue
            if (++images > MAX_ENTRIES) break
            if (e.size > MAX_ENTRY_BYTES || !usable(e)) continue
            items += Item(e.name, path, kind)
        }
        return Scan(base, info, items, entryPoints)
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

    /** [scan]'s calendars: an app's day icons, those with all [DAYS] days. */
    fun calendars(scan: Scan): List<Calendar> {
        val byTarget = LinkedHashMap<String, Array<Item?>>()
        for (item in scan.items) {
            if (item.kind != Kind.DAY) continue
            val (t, day) = dayOf(item.path) ?: continue
            byTarget.getOrPut(t) { arrayOfNulls(DAYS) }[day - 1] = item
        }
        return byTarget.mapNotNull { (t, days) -> if (days.all { it != null }) Calendar(t, days.map { it!! }) else null }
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
    private val DAY_STEM = Regex("^\\.(?:(.+)_)?icon_([1-9]|[12][0-9]|3[01])$")

    /** Which fallback picture [path] is ("back_<n>", "mask", "upon": "<top>/.iconback_<n>.png" and so on); null for any other path. */
    fun fallbackPart(path: String): String? {
        if ('/' in path) return null
        return FALLBACK_STEM.find(path.substringBeforeLast('.'))?.groupValues?.get(1)
    }

    /** The app and day of a calendar's day icon ("<package>/.icon_<day>.png", "<package>/.<Activity>_icon_<day>.png"). */
    fun dayOf(path: String): Pair<String, Int>? {
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.size != 2 || !Safe.PACKAGE.matches(parts[0])) return null
        val m = DAY_STEM.find(parts[1].substringBeforeLast('.')) ?: return null
        val act = m.groupValues[1]
        val t = if (act.isEmpty()) parts[0] else Safe.target("${parts[0]}/$act")?.takeIf { it == "${parts[0]}/$act" } ?: return null
        return t to m.groupValues[2].toInt()
    }

    /**
     * [zip]'s entries by their names with "/" (in the zip's order): [Safe.UnsafeZipException] for one outside the
     * archive, [DuplicateEntryException] for a name given twice.
     */
    private fun entries(zip: ZipFile): Map<String, ZipEntry> {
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
        Kind.COVER, Kind.DAY, Kind.FALLBACK -> null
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
        val names = LinkedHashMap<String, ZipEntry>()
        for (e in z.entries()) names.putIfAbsent(e.name.replace('\\', '/'), e)
        return baseFolder(names)
    }

    /** [baseFolder] of entries by their names with "/". */
    private fun baseFolder(entries: Map<String, ZipEntry>): String {
        if (INFO in entries) return ""
        var folder: String? = null
        for ((name, e) in entries) {
            val first = name.substringBefore('/', "")
            if (first.isEmpty() || first == "__MACOSX") {
                if (first.isEmpty() && !e.isDirectory) return ""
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
        // Files starting with "." are ignored, but for the icon pack extras (§2.4), which older versions ignore.
        if (file.startsWith(".")) return when {
            !described -> null
            fallbackPart(path) != null -> Kind.FALLBACK
            dayOf(path) != null -> Kind.DAY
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
        if (!Safe.PACKAGE.matches(dir)) return null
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
