// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Huawei and Honor themes (".hwt"; Honor's ".hnt" is the same layout): a zip with "description.xml" (the theme's
 * title, author, version), an "icons" module and other modules, wallpapers and previews. The icons module is itself
 * a zip of PNGs, each named after the package it is for ("com.example.png") or after one activity's full class name
 * ("com.example.ui.MainActivity.png"), next to the theme's own assets ("icon_mask.png", "icon_background_01.png"…).
 *
 * Read as a library of colour icons ([toLibrary]: a library zip, which every import then reads and checks as any
 * other), and written from a library ([write]). Everything in a theme is someone else's: the description is read as
 * plain text (no XML parser: nothing it declares is resolved), the icons module is read as a stream with the same
 * limits as a library zip, and names that are not a package or class name are skipped.
 */
object HwtTheme {
    const val DESCRIPTION = "description.xml"
    const val ICONS = "icons"

    /** Size of the icons in a theme written here (the size Huawei's own themes use). */
    const val ICON_SIDE = 192

    /**
     * Room Huawei's own themes leave on each side of an [ICON_SIDE] icon: icons, calendars' backgrounds, clocks' dials
     * and icon_mask.png fill the middle 172 (Honor's the middle 196 of 218). Launchers draw a theme's icon over the whole
     * icon size, so the room has to be in the picture.
     */
    private const val ICON_ROOM = 10

    /** Side of the middle square an icon's plate fills on a canvas [side] a side ([ICON_ROOM]). */
    fun plateSide(side: Int): Int = side - 2 * Math.round(side * ICON_ROOM / ICON_SIDE.toFloat())

    /** Most bytes read from the description. */
    private const val MAX_DESCRIPTION_BYTES = 64 shl 10

    /** Longest entry name looked at: no theme has longer ones, and matching them against a pattern can use up the stack. */
    private const val MAX_NAME = 1024

    /**
     * Huawei's and Honor's launchers: a theme's module of that name (a zip) sets their resources with its "theme.xml",
     * the colours of calendars' text among them ("calendar_dynamic" the day of the week, "calendar_dynamic_date" the
     * date, "calendar_dynamic_shadow" their shadow). Its root element is Huawei's own ("hwthemes") or Android's
     * ("resources", Honor's).
     */
    val LAUNCHERS: Map<String, String> = linkedMapOf("com.huawei.android.launcher" to "hwthemes", "com.hihonor.android.launcher" to "resources")
    const val LAUNCHER_RESOURCES = "theme.xml"
    private const val MAX_LAUNCHER_MODULE_BYTES = 16L shl 20

    /** Most bytes a launcher module unpacks to, all its files together. */
    private const val MAX_LAUNCHER_MODULE_UNPACKED = 64L shl 20

    /**
     * Most bytes of pictures held at once while a theme is read (layers waiting for each other, calendars, clocks, icons
     * to compare): past it, further ones are not held (an icon then counts as changed, a calendar or clock as missing).
     */
    private const val MAX_HELD_BYTES = 64L shl 20

    /** What a theme says about itself. Every field is cleaned text, "" when missing. */
    data class Description(
        val title: String = "",
        val titleCn: String = "",
        val author: String = "",
        val designer: String = "",
        val version: String = "",
        val brief: String = "",
    )

    /**
     * Whether [zip] is a theme: a description and an icons module (a zip inside it, or a folder of PNGs), and no
     * library info anywhere (a library may hold an "icons" folder of its own, LIBRARY_FORMAT.md §2).
     */
    fun isTheme(zip: ZipFile): Boolean {
        var description = false
        var icons = false
        for (e in zip.entries()) {
            val name = e.name.replace('\\', '/')
            if (name.substringAfterLast('/') == LibraryZip.INFO) return false
            if (name == DESCRIPTION && !e.isDirectory) description = true
            if ((name == ICONS && !e.isDirectory) || name.startsWith("$ICONS/")) icons = true
        }
        return description && icons
    }

    /**
     * The description's fields, read as text: each element's content up to its end tag, the five XML entities and
     * character references replaced, CDATA kept as it is; nothing else in it is followed. (Searched without
     * backtracking: a description of unclosed tags takes as long as any other.)
     */
    fun description(bytes: ByteArray): Description {
        val text = decode(bytes)
        fun field(tag: String, max: Int, multiline: Boolean = false): String =
            element(text, tag)?.let { Safe.text(unescape(it), max, multiline) } ?: ""
        return Description(
            title = field("title", Limits.NAME_MAX),
            titleCn = field("title-cn", Limits.NAME_MAX),
            author = field("author", Limits.AUTHOR_MAX),
            designer = field("designer", Limits.AUTHOR_MAX),
            version = field("version", Limits.VERSION_MAX),
            brief = field("briefinfo", Limits.DESCRIPTION_MAX, multiline = true).ifEmpty { field("briefInfo", Limits.DESCRIPTION_MAX, multiline = true) },
        )
    }

    /** The content of [text]'s first <[tag]> element (attributes allowed) up to its end tag; null when it has none. */
    internal fun element(text: String, tag: String): String? {
        var at = 0
        while (true) {
            val i = text.indexOf("<$tag", at)
            if (i < 0) return null
            val after = i + 1 + tag.length
            val c = text.getOrNull(after) ?: return null
            if (c != '>' && !c.isWhitespace()) {
                // (Another element whose name starts the same: "<title-cn>" for "title".)
                at = after
                continue
            }
            val start = text.indexOf('>', after).takeIf { it >= 0 }?.plus(1) ?: return null
            var from = start
            while (true) {
                val k = text.indexOf("</$tag", from)
                if (k < 0) return null
                var e = k + 2 + tag.length
                while (e < text.length && text[e].isWhitespace()) e++
                if (e < text.length && text[e] == '>') return text.substring(start, k)
                from = k + 2 + tag.length
            }
        }
    }

    /** UTF-16 with a BOM, or what the XML declaration says (GBK, say), or UTF-8 (with or without its BOM), whatever isn't text replaced. */
    internal fun decode(b: ByteArray): String {
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        return strictText(b) ?: String(b, Charsets.UTF_8).removePrefix("\uFEFF")
    }

    /** [b] as text in the charset its byte order mark or XML declaration says (UTF-8 if none); null if it isn't. */
    private fun strictText(b: ByteArray): String? {
        if (b.size >= 2 && (b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() || b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte())) return decode(b)
        val head = String(b, 0, minOf(b.size, 256), Charsets.ISO_8859_1)
        val declared = Regex("^(?:\uFEFF|\u00EF\u00BB\u00BF)?\\s*<\\?xml[^>]*encoding\\s*=\\s*[\"']([A-Za-z0-9._:-]+)[\"']").find(head)?.groupValues?.get(1)
        val charset = declared?.let { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() ?: return null }
            // (A declaration that could be read a byte a letter isn't in UTF-16 or UTF-32, whatever it says.)
            ?.takeIf { !it.name().startsWith("UTF-16") && !it.name().startsWith("UTF-32") } ?: Charsets.UTF_8
        return runCatching {
            charset.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(b)).toString().removePrefix("\uFEFF")
        }.getOrNull()
    }

    internal fun unescape(s: String): String {
        val out = StringBuilder()
        var at = 0
        while (true) {
            val i = s.indexOf("<![CDATA[", at)
            if (i < 0) break
            val end = s.indexOf("]]>", i + 9)
            if (end < 0) break
            out.append(entities(s.substring(at, i))).append(s, i + 9, end)
            at = end + 3
        }
        out.append(entities(s.substring(at)))
        return out.toString()
    }

    private fun entities(s: String): String = Regex("&(#x[0-9A-Fa-f]{1,6}|#[0-9]{1,7}|lt|gt|amp|quot|apos);").replace(s) { m ->
        val v = m.groupValues[1]
        when {
            v.startsWith("#x") -> v.substring(2).toInt(16).takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) } ?: ""
            v.startsWith("#") -> v.substring(1).toInt().takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) } ?: ""
            v == "lt" -> "<"
            v == "gt" -> ">"
            v == "amp" -> "&"
            v == "quot" -> "\""
            else -> "'"
        }
    }

    /**
     * The colours of calendars' text [zip]'s launcher module gives (Huawei's first, then Honor's): null when it has
     * none, or no colour can be read.
     */
    fun calendarText(zip: ZipFile): LibraryZip.CalendarText? {
        for (launcher in LAUNCHERS.keys) {
            val e = zip.entries().asSequence().firstOrNull { it.name.replace('\\', '/') == launcher && !it.isDirectory } ?: continue
            val xml = try {
                ZipInputStream(Capped(zip.getInputStream(e), MAX_LAUNCHER_MODULE_BYTES)).use { z ->
                    // (Entries passed over are read here, counted: nextEntry would unpack them uncounted.)
                    val skipped = Capped(z, MAX_LAUNCHER_MODULE_UNPACKED)
                    val buf = ByteArray(8192)
                    var files = 0
                    var found: ByteArray? = null
                    var entry = z.nextEntry
                    while (entry != null && ++files <= MAX_TOP_ENTRIES) {
                        if (entry.name.replace('\\', '/') == LAUNCHER_RESOURCES && !entry.isDirectory) {
                            found = LibraryZip.readLimited(z, MAX_DESCRIPTION_BYTES)
                            break
                        }
                        while (true) if (skipped.read(buf) < 0) break
                        entry = z.nextEntry
                    }
                    found
                }
            } catch (x: Exception) { null } ?: continue
            val text = decode(xml)
            fun color(name: String) = Regex("<color\\s+name\\s*=\\s*[\"']" + name + "[\"']\\s*>\\s*([^<\\s]{1,10})\\s*</color\\s*>").find(text)
                ?.groupValues?.get(1)?.let(LibraryZip::color)
            val t = LibraryZip.CalendarText(color("calendar_dynamic"), color("calendar_dynamic_date"), color("calendar_dynamic_shadow"))
            if (!t.isEmpty) return t
        }
        return null
    }

    /** [t] as a launcher's resources file whose root element is [root] (LAUNCHERS). */
    private fun launcherResources(t: LibraryZip.CalendarText, root: String): ByteArray = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<").append(root).append(">\n")
        t.weekday?.let { append("  <color name=\"calendar_dynamic\">").append(LibraryZip.colorText(it)).append("</color>\n") }
        t.date?.let { append("  <color name=\"calendar_dynamic_date\">").append(LibraryZip.colorText(it)).append("</color>\n") }
        t.shadow?.let { append("  <color name=\"calendar_dynamic_shadow\">").append(LibraryZip.colorText(it)).append("</color>\n") }
        append("</").append(root).append(">\n")
    }.toByteArray()

    /** Thrown when a theme's icons are past a limit ([LibraryZip.MAX_ENTRIES] files, the budget's bytes). */
    class TooLargeException : IllegalArgumentException("theme too large")

    /**
     * The icons of [zip]'s icons module, in its order, by the names they have there without ".png" (package or class
     * names): top-level PNG and WebP files, each at most [LibraryZip.MAX_ENTRY_BYTES] and with a usable image header
     * (others skipped), a name given twice only once. Read one at a time, none kept; limits as [walk] has them.
     */
    fun icons(zip: ZipFile, budget: Long): List<String> {
        val out = LinkedHashSet<String>()
        walk(zip, budget, { n -> stemOf(n)?.let { it !in out } == true }) { n, bytes -> stemOf(n)?.let { if (ImageHeader.usable(bytes.inputStream())) out += it } }
        return out.toList()
    }

    /**
     * Goes through [zip]'s icons module (a zip inside the theme, read as a stream and nothing unpacked, or a folder) and
     * hands each file whose name in it [want]s, with its bytes, to [got]: at most [LibraryZip.MAX_ENTRY_BYTES] each (a
     * larger one left out). More than [LibraryZip.MAX_ENTRIES] entries, or more than [budget] bytes, refuse the theme
     * ([TooLargeException]). In the stream everything counts: each entry's contents, also of one that is skipped or a
     * folder (getting past it inflates it all), and apart from that every byte taken from the module itself (what a
     * name, an extra field or an empty block costs without giving anything).
     */
    private fun walk(zip: ZipFile, budget: Long, want: (String) -> Boolean, got: (String, ByteArray) -> Unit) {
        var files = 0
        var read = 0L
        val chunk = ByteArray(16 * 1024)
        fun take(name: String?, input: InputStream, streamed: Boolean) {
            if (++files > LibraryZip.MAX_ENTRIES) throw TooLargeException()
            val stem = name?.takeIf { it.length <= MAX_NAME && want(it) }
            if (stem == null && !streamed) return
            val buf = if (stem == null) null else ByteArrayOutputStream()
            val keep = if (stem == null) 0 else LibraryZip.MAX_ENTRY_BYTES
            var size = 0L
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                size += n
                if (read + size > budget) throw TooLargeException()
                if (size <= keep) buf?.write(chunk, 0, n)
                // (A file in a folder past its limit: left out, not read on.)
                else if (!streamed) break
            }
            read += size
            if (buf != null && stem != null && size <= keep) got(stem, buf.toByteArray())
        }
        val module = zip.entries().asSequence().firstOrNull { it.name.replace('\\', '/') == ICONS && !it.isDirectory }
        if (module != null) {
            ZipInputStream(Capped(zip.getInputStream(module), budget)).use { z ->
                while (true) {
                    // (A name that leaves its folder: Android refuses it since 14, refused here the same way before.)
                    val e = (try { z.nextEntry } catch (x: ZipException) { throw Safe.zipError(x) }) ?: break
                    if (Safe.escapes(e.name)) throw Safe.UnsafeZipException()
                    take(if (e.isDirectory) null else e.name, z, streamed = true)
                }
            }
        } else {
            for (e in zip.entries()) {
                val name = e.name.replace('\\', '/')
                if (e.isDirectory || !name.startsWith("$ICONS/")) continue
                zip.getInputStream(e).use { take(name.removePrefix("$ICONS/"), it, streamed = false) }
            }
        }
    }

    /** [input], refused once more than [max] bytes are taken from it ([TooLargeException]). */
    private class Capped(input: InputStream, private val max: Long) : FilterInputStream(input) {
        var taken = 0L
            private set

        private fun count(n: Long) {
            if (n <= 0) return
            taken += n
            if (taken > max) throw TooLargeException()
        }

        override fun read(): Int = super.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { count(it.toLong()) }
        override fun skip(n: Long): Long = super.skip(n).also(::count)
    }

    /** "com.example.png" -> "com.example"; null for files in a folder, other kinds of files and other names. */
    internal fun stemOf(name: String): String? {
        if ('/' in name || '\\' in name) return null
        val lower = name.lowercase()
        val ext = when {
            lower.endsWith(".png") -> 4
            lower.endsWith(".webp") -> 5
            else -> return null
        }
        val stem = name.dropLast(ext)
        // (A package or a full class name: "x.y/<name>" is a target only then.)
        return stem.takeIf { Safe.target("x.y/$it") != null }
    }

    /**
     * The app the icon named [stem] is for: [installed] says it first (an installed package, or the target of an
     * installed activity of that class name). Otherwise a package of an app that is not here, unless the name is one of
     * an activity, its last part a class's (a capital first): one that adds parts to another icon's name in the theme
     * ([stems]) is that package's entry point, as "com.android.stk.StkLauncherActivity2" of "com.android.stk" (the
     * longest such name); another ending in "Activity" is null (no package can be told). A last part in lower case is a
     * package's, as "com.zhiliaoapp.musically.go" beside "com.zhiliaoapp.musically".
     */
    fun target(stem: String, stems: Set<String>, installed: (String) -> String?): String? {
        installed(stem)?.let { return Safe.target(it) }
        val last = stem.substringAfterLast('.')
        if (!last.first().isUpperCase()) return Safe.target(stem)?.takeIf { '/' !in it }
        var dot = stem.lastIndexOf('.')
        while (dot > 0) {
            val pkg = stem.substring(0, dot)
            if (pkg in stems) return Safe.target("$pkg/$stem")
            dot = stem.lastIndexOf('.', dot - 1)
        }
        if (last.endsWith("Activity")) return null
        return Safe.target(stem)?.takeIf { '/' !in it }
    }

    /** What [toLibrary] made: its icons and those left out (no app could be told from their names). */
    class Converted(val icons: Int, val skipped: Int)

    /**
     * Picture work converting a theme needs that this module leaves to its caller (HomeTint draws them: HwtPictures).
     * Each takes pictures as a theme has them and gives a PNG, or null when they can't be read.
     */
    interface Pictures {
        /** A layered icon as the theme shows it, of its [foreground] and [background] layers (one may be missing). */
        fun flat(foreground: ByteArray?, background: ByteArray?): ByteArray?

        /** A clock's hand ([hand]: as tall as the clock, pointing at 12) on a square canvas, centred. */
        fun square(hand: ByteArray): ByteArray?

        /**
         * The theme's look for apps it has no icon for ([backs]: its back plates in order, used only with a [border];
         * [mask]: icon_mask.png, which keeps what it covers of the app's icon, the icon fitted to it; [border] drawn on top)
         * as a library's (§2.4, §4.5: a mask that cuts out, the icon's scale); null when nothing is left.
         */
        fun fallback(backs: List<ByteArray>, mask: ByteArray?, border: ByteArray?): Fallback?

        /**
         * A dynamic icon's plate as MagicOS's launcher draws it ([CALENDAR_PLATE], [CLOCK_PLATE]: a square it keeps of
         * what the theme's [mask] covers), with [upon] (a clock's dial) drawn over it, all at the plate's size; without a
         * mask, the plate as it is under [upon].
         */
        fun plate(plate: ByteArray, mask: ByteArray?, upon: ByteArray?): ByteArray?

        /**
         * [layers] drawn in order on a clear [width] × [height] canvas, each as it is with its top left corner where it
         * says, turned as it says about the canvas's centre (a HyperOS live icon's pictures where its manifests put them).
         */
        fun drawn(width: Int, height: Int, layers: List<Layer>): ByteArray?
    }

    /** A picture [Pictures.drawn] draws: its top left corner at ([left], [top]), turned [degrees] clockwise about the canvas's centre. */
    class Layer(val picture: ByteArray, val left: Double, val top: Double, val degrees: Double = 0.0)

    /**
     * An icon's picture for dark mode beside it ("<name>/dark.png"), as [ForeignTheme.toHwt] writes another system's
     * (HyperOS's "nightmode/"): Huawei's own themes have none.
     */
    internal const val DARK = "dark"

    /**
     * HomeTint's own files in a theme's icons module, as [ForeignTheme.toHwt] writes another system's theme: what a
     * library keeps that Huawei's theme can't say ("hometint/<package>/<file>": a calendar's days "icon_<d>.png", a
     * clock's layers as they are "clock_<n>.png"; "hometint/hometint-icon-pack.json": those clocks, as a library's
     * §2.10 has them). Huawei's and Honor's launchers read none of them.
     */
    internal const val OWN = "hometint/"

    private val OWN_FILE = Regex("icon_([1-9]|[12][0-9]|3[01])\\.png|clock_([1-9]|1[0-6])\\.png")

    /**
     * The library a theme HomeTint wrote of one is made of, as it is (a library zip, stored), in its icons module: what
     * a Huawei theme can't say (Monet icons, a second calendar's days, a clock's layers above its hands, categories, its info…)
     * comes back with it. [LIBRARY_SUM] says what the rest of the module was: a module changed since is read as a theme.
     */
    internal const val LIBRARY = OWN + "library.zip"

    /** `{"format": 1, "sum": SHA-256 of the module's other files' names and CRC-32s, "whole": the library is the theme}`. */
    internal const val LIBRARY_SUM = OWN + "library.json"

    /** Most bytes of [LIBRARY_SUM]. */
    private const val MAX_LIBRARY_SUM = 1024

    /**
     * Beside an icon_mask.png that is only the phone's icon shape ([shapeMask]): `{"format": 1, "sum": SHA-256 of that
     * icon_mask.png}`. A mask changed since is the theme's own.
     */
    internal const val SHAPE_MASK = OWN + "icon_mask.json"

    private val SUM = Regex("\"sum\"\\s*:\\s*\"([0-9a-f]{64})\"")

    /**
     * The files of [mask] (a PNG: the phone's icon shape) as icon_mask.png in a theme of a library that has no look for
     * apps without an icon, marked as that ([SHAPE_MASK]): read back, it is no fallback of the library's.
     */
    fun shapeMask(mask: ByteArray): List<Pair<String, ByteArray>> =
        listOf("icon_mask.png" to mask, SHAPE_MASK to "{\"format\": 1, \"sum\": \"${digest(mask)}\"}".toByteArray())

    /**
     * Whether launchers show an icon's layers as they are in a theme with this look for apps without an icon, which they
     * put layers through too: no back plates ([plates]) behind them, nothing on top ([border]: icon_border.png shows
     * something), and a mask about as wide as the makers' own (172 or 178 of 192, 196 of 218), which layers are fitted to
     * ([covered] px of its [side]). With no mask (0) they are sharp-cornered squares.
     */
    fun layersShow(plates: Boolean, covered: Int, side: Int, border: Boolean): Boolean = !plates && !border && covered > 0 && covered * 100L >= side * 88L

    /** The SHA-256 (hex) of [crcs] (an icons module's files by name), [LIBRARY] and [LIBRARY_SUM] left out. */
    internal fun moduleSum(crcs: Map<String, Long>): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        for ((n, c) in crcs.entries.filter { it.key != LIBRARY && it.key != LIBRARY_SUM }.sortedBy { it.key }) {
            md.update(n.toByteArray(Charsets.UTF_8))
            md.update("\u0000$c\n".toByteArray(Charsets.UTF_8))
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * [library] (a library zip) into module [m] as [LIBRARY], with the sum of what [m] holds so far ([m]'s crcs):
     * [whole] when the theme is that library alone. Nothing when it doesn't fit.
     */
    private fun putLibrary(m: ThemeZipWriter, library: File, whole: Boolean) {
        val crcs = m.crcs ?: return
        val sum = "{\"format\": 1, \"sum\": \"${moduleSum(crcs)}\", \"whole\": $whole}".toByteArray()
        if (!m.fits(listOf(LIBRARY_SUM to sum))) return
        if (library.inputStream().use { m.put(LIBRARY, it, ThemeZipWriter.STORE) }) {
            val _ = m.put(LIBRARY_SUM, sum, ThemeZipWriter.STORE)
        }
    }

    /**
     * The library theme [zip]'s icons module holds ([LIBRARY]) when the rest of the module is as HomeTint wrote it, in
     * a temporary file (the caller deletes it), and whether the theme is that library alone; null when there is none.
     */
    private fun library(zip: ZipFile, budget: Long): Pair<File, Boolean>? {
        val e = zip.entries().asSequence().firstOrNull { it.name.replace('\\', '/') == ICONS && !it.isDirectory } ?: return null
        val crcs = HashMap<String, Long>()
        var sum: ByteArray? = null
        var file: File? = null
        try {
            ZipInputStream(Capped(zip.getInputStream(e), budget)).use { zin ->
                var count = 0
                val chunk = ByteArray(64 shl 10)
                while (true) {
                    val ie = zin.nextEntry ?: break
                    if (++count > LibraryZip.MAX_ENTRIES) return null.also { file?.delete() }
                    if (ie.isDirectory) continue
                    when (ie.name) {
                        LIBRARY_SUM -> sum = LibraryZip.readLimited(zin, MAX_LIBRARY_SUM)
                        LIBRARY -> if (file == null) {
                            val f = File.createTempFile("hwt-library", ".zip").also { file = it }
                            f.outputStream().use { zin.copyTo(it, 64 shl 10) }
                        }
                        else -> {
                            while (zin.read(chunk) >= 0) { /* read to the end: its CRC-32 checked */ }
                            if (crcs.put(ie.name, ie.crc) != null) return null.also { file?.delete() }
                        }
                    }
                }
            }
            val f = file ?: return null
            val text = sum?.let { String(it, Charsets.UTF_8) }
            val given = text?.let { SUM.find(it)?.groupValues?.get(1) }
            val format = text?.let { Regex("\"format\"\\s*:\\s*(\\d{1,3})").find(it)?.groupValues?.get(1) }
            if (given == null || format != "1" || given != moduleSum(crcs)) return null.also { f.delete() }
            // (A library zip HomeTint can read: one that isn't is read as a theme.)
            val ok = runCatching { LibraryZip.open(f).use { z -> LibraryZip.scan(z) { true }.let { it.base.isEmpty() && it.items.isNotEmpty() } } }.getOrDefault(false)
            if (!ok) return null.also { f.delete() }
            val whole = Regex("\"whole\"\\s*:\\s*true").containsMatchIn(text)
            return f to whole
        } catch (x: Exception) {
            file?.delete()
            if (x is TooLargeException) throw x
            return null
        }
    }

    /**
     * Library [own] with what theme library [theirs] has for apps (and other files) [own] has nothing for, written to
     * [out]: a library written over a theme, with the theme's icons for apps the library has none for. [own]'s info;
     * its icon pack data with [theirs]'s clocks of the apps taken from it, and [theirs]'s calendars' text colours
     * when [own] has none. Returns the apps.
     */
    private fun merged(own: ZipFile, theirs: ZipFile, out: OutputStream): Int {
        fun top(name: String) = name.replace('\\', '/').substringBefore('/')
        val ownEntries = own.entries().toList().filter { !it.isDirectory && !Safe.escapes(it.name) }
        val mine = ownEntries.mapTo(HashSet()) { top(it.name) }
        val taken = HashSet<String>()
        fun data(z: ZipFile) = z.getEntry(LibraryZip.PACK_DATA)?.let { e -> z.getInputStream(e).use { LibraryZip.readLimited(it, 4 shl 20) } }
            ?.let(LibraryZip::packData) ?: LibraryZip.PackData()
        ZipOutputStream(out).use { z ->
            val names = HashSet<String>()
            fun copy(from: ZipFile, e: ZipEntry) {
                val n = e.name.replace('\\', '/')
                if (!names.add(n)) return
                z.putNextEntry(ZipEntry(n))
                from.getInputStream(e).use { it.copyTo(z, 64 shl 10) }
                z.closeEntry()
            }
            for (e in ownEntries) if (e.name.replace('\\', '/') != LibraryZip.PACK_DATA) copy(own, e)
            for (e in theirs.entries()) {
                if (e.isDirectory || Safe.escapes(e.name)) continue
                val t = top(e.name)
                if (t in mine || e.name.replace('\\', '/') == LibraryZip.PACK_DATA || e.name.replace('\\', '/') == LibraryZip.INFO) continue
                if (names.size >= LibraryZip.MAX_ENTRIES) break
                copy(theirs, e)
                if ('/' in e.name.replace('\\', '/')) taken += t
            }
            val mineData = data(own)
            val theirData = data(theirs)
            val data = mineData.copy(
                clocks = mineData.clocks + theirData.clocks.filterKeys { it in taken && it !in mineData.clocks },
                calendarText = mineData.calendarText ?: theirData.calendarText,
            )
            if (!data.isEmpty) {
                z.putNextEntry(ZipEntry(LibraryZip.PACK_DATA))
                z.write(LibraryZip.packDataJson(data).toByteArray())
                z.closeEntry()
            }
        }
        return (mine + taken).count { it != LibraryZip.INFO && it != LibraryZip.PACK_DATA && it.isNotEmpty() }
    }

    /** One of HomeTint's own files ([OWN]): the app it is for and the file's name in the library's folder of it. */
    internal fun ownOf(name: String): Pair<String, String>? {
        if (!name.startsWith(OWN)) return null
        val parts = name.substring(OWN.length).split('/')
        if (parts.size != 2 || !Safe.isPackage(parts[0]) || !OWN_FILE.matches(parts[1])) return null
        return parts[0] to parts[1]
    }

    /** An icon's picture for dark mode ("<name>/dark.png"): its icon's name. */
    internal fun darkOf(name: String): String? {
        val dir = name.substringBefore('/', "")
        val file = name.substringAfter('/', "").lowercase()
        if (dir.isEmpty() || (file != "$DARK.png" && file != "$DARK.webp")) return null
        return stemOf("$dir.png")
    }

    /** A library's fallback (§2.4, §4.5): back plates, mask, picture on top (PNGs) and the app icon's [scale]. */
    class Fallback(val backs: List<ByteArray>, val mask: ByteArray?, val upon: ByteArray?, val scale: Float)

    /** A layered icon's layer ("<name>/foreground.png", "…/background.png", EMUI 11): its name and whether it is the foreground. */
    internal fun layerOf(name: String): Pair<String, Boolean>? {
        val dir = name.substringBefore('/', "")
        val file = name.substringAfter('/', "").lowercase()
        if (dir.isEmpty() || '/' in file || !(file.endsWith(".png") || file.endsWith(".webp"))) return null
        val foreground = when (file.substringBeforeLast('.')) {
            "foreground" -> true
            "background" -> false
            else -> return null
        }
        return stemOf("$dir.png")?.let { it to foreground }
    }

    /** A dynamic icon's picture ("dynamic_icons/<package>/<file>.png"): the package and the file's name, lower case, without extension. */
    internal fun dynamicOf(name: String): Pair<String, String>? {
        val parts = name.split('/')
        if (parts.size != 3 || parts[0] != DYNAMIC || !Safe.isPackage(parts[1])) return null
        val file = parts[2].lowercase()
        if (!file.endsWith(".png") && !file.endsWith(".webp")) return null
        return parts[1] to file.substringBeforeLast('.')
    }

    private const val DYNAMIC = "dynamic_icons"

    /** Most dynamic clocks read from a theme. */
    private const val MAX_CLOCKS = 64

    /** The parts of a clock's dynamic icon (Huawei's clock), drawn in this order: its dial, then its hands. */
    private val CLOCK_PARTS = linkedMapOf(
        "ic_deskclock_dial" to LibraryZip.ClockRole.BACKGROUND, "ic_deskclock_hour" to LibraryZip.ClockRole.HOUR,
        "ic_deskclock_minute" to LibraryZip.ClockRole.MINUTE, "ic_deskclock_second" to LibraryZip.ClockRole.SECOND,
    )

    /** The name of a clock's picture with [role] ("ic_deskclock_hour"). */
    internal fun clockPart(role: LibraryZip.ClockRole): String = CLOCK_PARTS.entries.first { it.value == role }.key

    /** A calendar's background, the launcher drawing the date on it. */
    private const val CALENDAR_BACKGROUND = "calendar_background"

    /**
     * MagicOS's square plates under a calendar's date and under a clock's dial, cut to the theme's icon_mask.png by
     * the launcher; it takes a calendar's plate before its [CALENDAR_BACKGROUND].
     */
    private const val CALENDAR_PLATE = "ic_calendar_background"
    private const val CLOCK_PLATE = "ic_deskclock_background"

    private val CALENDAR_DAY = Regex("^calendar([1-9]|[12][0-9]|3[01])$")

    /** A calendar's picture for a day of the month ("calendar1" to "calendar31"): the day. */
    private fun dayOf(file: String): Int? = CALENDAR_DAY.find(file)?.groupValues?.get(1)?.toInt()

    /**
     * A dynamic icon's picture other than a calendar's or a clock's, kept as it is (§2.11): a weather icon's
     * ("sunny", "ic_weather_background"…), which Huawei's and Honor's launchers draw where the weather app says.
     */
    private fun isOtherDynamic(file: String): Boolean =
        file !in CLOCK_PARTS && file != CALENDAR_BACKGROUND && file != CALENDAR_PLATE && file != CLOCK_PLATE && LibraryZip.DYNAMIC_NAME.matches(file)

    /** A launcher keyword's icon (Honor: ":CAMERA.png"): the keyword. */
    private fun keywordOf(name: String): String? {
        val lower = name.lowercase()
        if (!lower.endsWith(".png") && !lower.endsWith(".webp")) return null
        return name.substringBeforeLast('.').takeIf(LibraryZip.SPECIAL::matches)
    }

    /** The theme's look for apps without an icon: which file of it [name] is ("back", "mask", "border"); null for others. */
    private fun fallbackOf(name: String): String? {
        val lower = name.lowercase()
        if ('/' in lower || !(lower.endsWith(".png") || lower.endsWith(".webp"))) return null
        val stem = lower.substringBeforeLast('.')
        return when {
            stem == "icon_mask" -> "mask"
            stem == "icon_border" -> "border"
            stem.startsWith("icon_background") -> "back"
            else -> null
        }
    }

    /**
     * Theme [zip] as a library zip on [out] (docs/LIBRARY_FORMAT.md): its info from the description (the title, the
     * Chinese title as a translation, author or else designer, the designer, version, brief), each icon as a colour icon
     * of the app [target] gives it ("<package>/icon.png", "<package>/<Activity>_icon.png"), the first for a target
     * counting, a layered icon's layers beside it (§2.7; a layered icon alone made into one by [pictures]), its dynamic
     * icons (a clock's dial and hands as a clock that shows 12:00, §2.8 and §2.10; a calendar's background, §2.9; with
     * [pictures], MagicOS's plates under them cut to the theme's mask; a picture for each day of the month as a calendar's
     * day icons, §2.4; any other picture, as a weather icon's, as it is, §2.11), its
     * icons for launchers' keywords (§2.6, §2.10), and with [pictures] its look for apps it has no icon for (§2.4).
     * [installed] as [target] takes it; [budget] as [icons] takes it. The module is read twice (the names first, then
     * the pictures kept), so few pictures are held at a time.
     */
    fun toLibrary(zip: ZipFile, out: OutputStream, budget: Long, installed: (String) -> String?, pictures: Pictures? = null): Converted {
        // A theme HomeTint wrote of a library: that library (with the theme's icons for apps it has none for, when it
        // was written over a theme).
        val (own, whole) = library(zip, budget) ?: return converted(zip, out, budget, installed, pictures)
        try {
            if (whole) {
                own.inputStream().use { it.copyTo(out, 64 shl 10) }
                return Converted(LibraryZip.open(own).use { z -> LibraryZip.scan(z) { true }.items.mapTo(HashSet()) { it.path.substringBefore('/') }.size }, 0)
            }
            val theirs = File.createTempFile("hwt-theme", ".zip")
            try {
                val c = theirs.outputStream().use { converted(zip, it, budget, installed, pictures) }
                val apps = LibraryZip.open(own).use { o -> LibraryZip.open(theirs).use { t -> merged(o, t, out) } }
                return Converted(apps, c.skipped)
            } finally {
                theirs.delete()
            }
        } finally {
            own.delete()
        }
    }

    /** [toLibrary] of the theme itself. */
    private fun converted(zip: ZipFile, out: OutputStream, budget: Long, installed: (String) -> String?, pictures: Pictures?): Converted {
        val d = zip.entries().asSequence().firstOrNull { it.name.replace('\\', '/') == DESCRIPTION && !it.isDirectory }
            ?.let { e -> zip.getInputStream(e).use { LibraryZip.readLimited(it, MAX_DESCRIPTION_BYTES) } }
            ?.let(::description) ?: Description()
        // The names first: icons (pictures that can be read, and what each picture is) and layered icons, in the
        // module's order; the apps with dynamic icons.
        val flats = LinkedHashSet<String>()
        val layered = LinkedHashSet<String>()
        val dynamic = LinkedHashSet<String>()
        val digests = HashMap<String, String>()
        // (A layered icon's layers too: one without a flat picture is the same as another when both its layers are.)
        val layerDigests = HashMap<String, Array<String?>>()
        // (The days calendars have a picture for: they are day icons only with all of them, and not of a calendar with a
        // background, which launchers take first.)
        val days = HashMap<String, HashSet<Int>>()
        val dated = HashSet<String>()
        walk(zip, budget, { n ->
            val layer = layerOf(n)?.also { layered += it.first }
            val picture = dynamicOf(n)?.also { (named, file) ->
                dynamic += named
                if (file == CALENDAR_BACKGROUND || file == CALENDAR_PLATE) dated += named
            }
            ownOf(n)?.let { dynamic += it.first }
            stemOf(n)?.let { it !in flats } == true || layer != null || picture?.second?.let(::dayOf) != null
        }) { n, bytes ->
            if (!ImageHeader.usable(bytes.inputStream())) return@walk
            dynamicOf(n)?.let { (named, file) ->
                dayOf(file)?.let { days.getOrPut(named) { HashSet() } += it }
                return@walk
            }
            val layer = layerOf(n)
            if (layer != null) {
                layerDigests.getOrPut(layer.first) { arrayOfNulls(2) }[if (layer.second) 0 else 1] = digest(bytes)
                return@walk
            }
            val stem = stemOf(n) ?: return@walk
            flats += stem
            digests[stem] = digest(bytes)
        }
        for ((stem, l) in layerDigests) if (stem !in digests) digests[stem] = "layers:${l[0]}|${l[1]}"
        val stems = flats + layered.filter { it !in flats }
        val all = stems.toHashSet()
        val found = LinkedHashMap<String, String>()
        for (stem in stems) target(stem, all, installed)?.let { found[stem] = it }
        val copies = copies(stems, found, digests, installed)
        val targets = HashMap<String, String>()
        val used = HashSet<String>()
        for (stem in stems) {
            if (stem in copies) continue
            val t = found[stem] ?: continue
            if (used.add(t)) targets[stem] = t
        }
        // A kind of system app this phone has under another package (SystemApps): the theme's icon for one not on this
        // phone (Huawei's and Honor's names first) goes to it, when the theme has none of its own for it.
        val own = HashSet(used)
        val moved = HashSet<String>()
        for (pass in 0..1) for (stem in stems) {
            if (stem in copies || installed(stem) != null) continue
            val named = SystemApps.roleOfThemeName(stem)
            if ((named != null) != (pass == 0)) continue
            val role = named ?: found[stem]?.takeIf { '/' !in it }?.let(SystemApps::roleOf) ?: continue
            if (role.key in moved) continue
            val here = here(role, installed, own) ?: continue
            moved += role.key
            targets[stem]?.let(used::remove)
            used += here
            targets[stem] = here
        }
        val dynamicTargets = dynamicTargets(dynamic, installed, own)
        fun iconPath(t: String): String {
            val pkg = t.substringBefore('/')
            val act = t.substringAfter('/', "")
            return if (act.isEmpty()) "$pkg/icon.png" else "$pkg/${act}_icon.png"
        }
        val written = HashSet<String>()
        val paths = HashSet<String>()
        // A layered icon without a picture of its own: its layers until both are read.
        val pending = LinkedHashMap<String, Array<ByteArray?>>()
        val clocks = LinkedHashMap<String, MutableMap<LibraryZip.ClockRole, ByteArray>>()
        val clockPlates = LinkedHashMap<String, ByteArray>()
        // A calendar's background and its plate (MagicOS), by the app they are for.
        val calendars = LinkedHashMap<String, Array<ByteArray?>>()
        // Other dynamic pictures kept, by the app they are for.
        val others = LinkedHashMap<String, HashSet<String>>()
        val special = LinkedHashMap<String, List<String>>()
        // HomeTint's own clocks (OWN), by the app they are for: in place of the theme's.
        val ownClocks = LinkedHashMap<String, LibraryZip.Clock>()
        val backs = ArrayList<ByteArray>()
        var mask: ByteArray? = null
        var border: ByteArray? = null
        var shape: String? = null
        var held = 0L
        fun hold(bytes: ByteArray): Boolean {
            if (held + bytes.size > MAX_HELD_BYTES) return false
            held += bytes.size
            return true
        }
        ZipOutputStream(out).use { z ->
            fun putOnce(path: String, bytes: ByteArray) {
                if (paths.add(path)) put(z, path, bytes)
            }
            fun flat(stem: String, layers: Array<ByteArray?>) {
                if (stem in written) return
                val bytes = pictures?.flat(layers[0], layers[1]) ?: return
                written += stem
                putOnce(iconPath(targets.getValue(stem)), bytes)
            }
            walk(zip, budget, { n ->
                if (fallbackOf(n) != null) return@walk true
                stemOf(n)?.let { return@walk it in targets && it !in written }
                // (A layered icon without a picture of its own needs [pictures] to make one: its layers are of no use without.)
                layerOf(n)?.let { return@walk it.first in targets && (it.first in flats || pictures != null) }
                darkOf(n)?.let { return@walk it in targets }
                dynamicOf(n)?.let { (_, file) ->
                    return@walk file in CLOCK_PARTS || file == CALENDAR_BACKGROUND || (pictures != null && (file == CALENDAR_PLATE || file == CLOCK_PLATE)) ||
                        isOtherDynamic(file)
                }
                if (n == OWN + LibraryZip.PACK_DATA || n == SHAPE_MASK) return@walk true
                ownOf(n)?.let { return@walk it.first in dynamicTargets }
                keywordOf(n) != null
            }) { n, bytes ->
                if (n == OWN + LibraryZip.PACK_DATA) {
                    LibraryZip.packData(bytes)?.clocks?.forEach { (named, c) -> dynamicTargets[named]?.let { ownClocks.putIfAbsent(it, c) } }
                    return@walk
                }
                if (n == SHAPE_MASK) {
                    shape = SUM.find(String(bytes, Charsets.UTF_8))?.groupValues?.get(1)
                    return@walk
                }
                // (A clock's hand is a strip as tall as the clock, narrower than any picture a library takes: it is
                // usable as the square it is put on, Pictures.square.)
                val hand = dynamicOf(n)?.let { (_, file) -> CLOCK_PARTS[file] }.let { it != null && it != LibraryZip.ClockRole.BACKGROUND }
                val size = ImageHeader.read(bytes.inputStream()) ?: return@walk
                val range = LibraryZip.MIN_IMAGE_SIDE..LibraryZip.MAX_IMAGE_SIDE
                if (!(if (hand) maxOf(size.first, size.second) in range else size.first in range && size.second in range)) return@walk
                val part = fallbackOf(n)
                if (part != null) {
                    when (part) {
                        "back" -> if (backs.size < LibraryZip.MAX_BACKS) backs += bytes
                        "mask" -> if (mask == null) mask = bytes
                        else -> if (border == null) border = bytes
                    }
                    return@walk
                }
                stemOf(n)?.let { stem ->
                    // (The same picture the names' pass chose for each name: the first usable one.)
                    written += stem
                    putOnce(iconPath(targets.getValue(stem)), bytes)
                    return@walk
                }
                darkOf(n)?.let { stem ->
                    val path = LibraryZip.darkPath(iconPath(targets.getValue(stem)))
                    if (path.length <= Safe.MAX_ZIP_PATH) putOnce(path, bytes)
                    return@walk
                }
                layerOf(n)?.let { (stem, foreground) ->
                    val (fg, bg) = LibraryZip.layerPaths(iconPath(targets.getValue(stem))) ?: return@walk
                    putOnce(if (foreground) fg else bg, bytes)
                    if (stem !in flats && hold(bytes)) {
                        val layers = pending.getOrPut(stem) { arrayOfNulls(2) }
                        layers[if (foreground) 0 else 1] = bytes
                        if (layers[0] != null && layers[1] != null) {
                            flat(stem, layers)
                            pending.remove(stem)
                            held -= layers.sumOf { it?.size ?: 0 }
                        }
                    }
                    return@walk
                }
                dynamicOf(n)?.let { (named, file) ->
                    val pkg = dynamicTargets[named] ?: return@walk
                    val role = CLOCK_PARTS[file]
                    val day = dayOf(file)?.takeIf { days[named]?.size == LibraryZip.DAYS && named !in dated }
                    when {
                        day != null -> LibraryZip.appExtraPath(pkg, "icon_$day.png")?.let { putOnce(it, bytes) }
                        file == CALENDAR_BACKGROUND -> calendars.getOrPut(pkg) { arrayOfNulls(2) }.let { if (it[0] == null && hold(bytes)) it[0] = bytes }
                        file == CALENDAR_PLATE -> calendars.getOrPut(pkg) { arrayOfNulls(2) }.let { if (it[1] == null && hold(bytes)) it[1] = bytes }
                        // (The plate is drawn with the dial once the mask is known: after the module.)
                        file == CLOCK_PLATE ->
                            if ((pkg in clocks || clocks.size < MAX_CLOCKS) && pkg !in clockPlates && hold(bytes)) clockPlates[pkg] = bytes
                        // (Any other, as a weather icon's: kept as it is, under its name, for themes made of the library.)
                        isOtherDynamic(file) -> {
                            val names = others[pkg] ?: if (others.size < LibraryZip.MAX_DYNAMIC_APPS) HashSet<String>().also { others[pkg] = it } else null
                            if (names != null && names.size < LibraryZip.MAX_DYNAMIC_PICTURES && file !in names) {
                                LibraryZip.appExtraPath(pkg, "dynamic_$file.png")?.let { putOnce(it, bytes); names += file }
                            }
                        }
                    }
                    if (role != null && (pkg in clocks || clocks.size < MAX_CLOCKS)) {
                        val picture = if (role == LibraryZip.ClockRole.BACKGROUND) bytes else pictures?.square(bytes)
                        picture?.let { p -> clocks.getOrPut(pkg) { LinkedHashMap() }.let { parts -> if (role !in parts && hold(p)) parts[role] = p } }
                    }
                    return@walk
                }
                ownOf(n)?.let { (named, file) ->
                    val pkg = dynamicTargets[named] ?: return@walk
                    LibraryZip.appExtraPath(pkg, file)?.let { putOnce(it, bytes) }
                    return@walk
                }
                keywordOf(n)?.let { k ->
                    if (k in special || special.size >= LibraryZip.MAX_SPECIAL) return@walk
                    val path = "special/.${k.drop(1).lowercase()}_icon.png"
                    putOnce(path, bytes)
                    special[k] = listOf(path)
                }
            }
            // A layered icon with one layer only: made of that one.
            for ((stem, layers) in pending) flat(stem, layers)
            // Calendars: the plate cut to the mask, as MagicOS's launcher takes it first; else the background.
            for ((pkg, c) in calendars) {
                val picture = c[1]?.let { pictures?.plate(it, mask, null) } ?: c[0] ?: continue
                LibraryZip.appExtraPath(pkg, "$CALENDAR_BACKGROUND.png")?.let { putOnce(it, picture) }
            }
            // Clocks: the dial (on its plate, MagicOS), then the hands as they stand at 12:00.
            val clockData = LinkedHashMap<String, LibraryZip.Clock>()
            for ((pkg, plate) in clockPlates) {
                val parts = clocks[pkg] ?: continue
                pictures?.plate(plate, mask, parts[LibraryZip.ClockRole.BACKGROUND])?.let { parts[LibraryZip.ClockRole.BACKGROUND] = it }
            }
            // (HomeTint's own first: the clock as it is.)
            for ((pkg, c) in ownClocks) {
                val files = c.layers.indices.mapNotNull { LibraryZip.appExtraPath(pkg, "clock_${it + 1}.png") }
                if (files.size == c.layers.size && files.all { it in paths }) clockData[pkg] = c
            }
            for ((pkg, parts) in clocks) {
                if (pkg in clockData) continue
                val roles = CLOCK_PARTS.values.filter { it in parts }
                if (roles.none { it != LibraryZip.ClockRole.BACKGROUND }) continue
                val files = roles.indices.mapNotNull { LibraryZip.appExtraPath(pkg, "clock_${it + 1}.png") }
                if (files.size != roles.size) continue
                roles.forEachIndexed { i, r -> putOnce(files[i], parts.getValue(r)) }
                clockData[pkg] = LibraryZip.Clock(roles, emptyList(), 0, 0, 0)
            }
            // What it draws for apps it has no icon for (its back plates only with a border, as Huawei's launcher does);
            // not the phone's icon shape alone, which HomeTint gives a library that has no such look.
            val f = if (backs.isEmpty() && border == null && mask?.let { digest(it) == shape } != false) null
            else pictures?.fallback(if (border != null) backs else emptyList(), mask, border)
            f?.backs?.take(LibraryZip.MAX_BACKS)?.forEachIndexed { i, b -> putOnce(".iconback_${i + 1}.png", b) }
            f?.mask?.let { putOnce(".iconmask.png", it) }
            f?.upon?.let { putOnce(".iconupon.png", it) }
            val text = calendarText(zip)
            if (special.isNotEmpty() || clockData.isNotEmpty() || text != null) {
                putOnce(LibraryZip.PACK_DATA, LibraryZip.packDataJson(LibraryZip.PackData(special = special, clocks = clockData, calendarText = text)).toByteArray())
            }
            val info = LinkedHashMap<String, Any?>()
            info["format"] = LibraryZip.FORMAT
            val name = d.title.ifEmpty { d.titleCn }
            if (name.isNotEmpty()) info["name"] = name
            // (Without what a theme written here says for a library that names no one: HomeTint as its author, the
            // author as its designer. A designer is who drew the icons when not the author; one is the author only
            // when a theme names no author, not when it names HomeTint for a library that names a designer alone.)
            val author = when (d.author) {
                WRITER -> ""
                "" -> d.designer.takeIf { it != WRITER }.orEmpty()
                else -> d.author
            }
            if (author.isNotEmpty()) info["author"] = author
            if (d.designer.isNotEmpty() && d.designer != author && d.designer != WRITER) info["designer"] = d.designer
            if (d.brief.isNotEmpty()) info["description"] = d.brief
            // (Not the theme engine's version a theme written here gives.)
            if (d.version.isNotEmpty() && d.version != THEME_VERSION) info["version"] = d.version
            if (d.titleCn.isNotEmpty() && d.titleCn != name) info["translations"] = mapOf("zh" to mapOf("name" to d.titleCn))
            if (f != null && f.scale != 1f) info["fallback"] = mapOf("scale" to f.scale.toString().toDouble())
            putOnce(LibraryZip.INFO, Json.write(info).toByteArray())
        }
        return Converted(written.size, stems.size - written.size - copies.size)
    }

    /** A picture's SHA-256, to tell the same picture under two names. */
    private fun digest(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * The icons of [stems] that are copies a theme writer (HomeTint's, or a designer giving each name its icon) made of
     * another icon for the same kind of system app (SystemApps): the same picture under a Huawei or Honor name of an app
     * not on this phone ([found] says what each other name is for). One of them is kept when all are such names.
     */
    internal fun copies(stems: Collection<String>, found: Map<String, String>, digests: Map<String, String>, installed: (String) -> String?): Set<String> {
        val out = HashSet<String>()
        val groups = LinkedHashMap<String, MutableList<String>>()
        // (Only names an app is found for: a copy is left out for one kept, which must then give an icon.)
        for (stem in stems) {
            if (stem !in found) continue
            val d = digests[stem] ?: continue
            val role = SystemApps.roleOfThemeName(stem) ?: found[stem]?.let(SystemApps::roleOf) ?: continue
            groups.getOrPut(role.key + "#" + d) { ArrayList(2) } += stem
        }
        fun copy(stem: String) = SystemApps.roleOfThemeName(stem) != null && installed(stem) == null
        for (g in groups.values) {
            if (g.size < 2) continue
            val keep = g.filterNot(::copy).ifEmpty { listOf(g.first()) }
            for (stem in g) if (stem !in keep) out += stem
        }
        return out
    }

    /**
     * This phone's app of kind [role] that gets a theme's icon for one of that kind not on this phone: the first of
     * [role]'s apps installed ([installed] as [toLibrary] takes it; the phone's own before Google's), unless the theme
     * has an icon of its own for one of them ([own], the apps the theme's icons are for). Null when none.
     */
    private fun here(role: SystemApps.Role, installed: (String) -> String?, own: Set<String>): String? {
        val apps = role.apps.mapNotNull { a -> installed(a)?.let(Safe::target) }
        if (apps.isEmpty() || apps.any { a -> val pkg = a.substringBefore('/'); own.any { it == pkg || it.startsWith("$pkg/") } }) return null
        return apps.first()
    }

    /**
     * The app each package with dynamic icons ([named]) gives them to (null: left out), as for icons: of those for one
     * kind of system app (SystemApps), the ones of apps on this phone; else one (not one of Huawei's or Honor's names,
     * if any), for this phone's app of that kind when the theme has no icon of its own for that ([own], as [here] takes
     * it).
     */
    internal fun dynamicTargets(named: Collection<String>, installed: (String) -> String?, own: Set<String> = emptySet()): Map<String, String?> {
        val out = LinkedHashMap<String, String?>()
        fun copy(pkg: String) = SystemApps.roleOfThemeName(pkg) != null && installed(pkg) == null
        val groups = LinkedHashMap<SystemApps.Role, MutableList<String>>()
        for (pkg in named) {
            val role = SystemApps.roleOfThemeName(pkg) ?: SystemApps.roleOf(pkg)
            if (role == null) out[pkg] = pkg else groups.getOrPut(role) { ArrayList(2) } += pkg
        }
        for ((role, g) in groups) {
            val here = g.filter { installed(it) != null }
            if (here.isNotEmpty()) {
                for (pkg in g) out[pkg] = pkg.takeIf { it in here }
                continue
            }
            val keep = g.firstOrNull { !copy(it) } ?: g.first()
            val to = here(role, installed, own)?.substringBefore('/') ?: keep
            for (pkg in g) out[pkg] = if (pkg == keep) to else null
        }
        return out
    }

    // ---- writing a theme -------------------------------------------------------------------------------------------

    /**
     * A theme to write: its description, its icons (file name in the icons module -> PNG), and its pictures (path ->
     * JPEG): the wallpapers and previews [PICTURES] lists, each at its size.
     */
    class Theme(val description: Description, val icons: List<Pair<String, ByteArray>>, val pictures: Map<String, ByteArray>,
                val calendarText: LibraryZip.CalendarText? = null)

    /** The pictures a theme needs, with their sizes (width, height): the theme managers list a theme by them. */
    val PICTURES: Map<String, Pair<Int, Int>> = linkedMapOf(
        "wallpaper/home_wallpaper_0.jpg" to (2160 to 2160),
        "wallpaper/unlock_wallpaper_0.jpg" to (1080 to 2160),
        "preview/cover.jpg" to (1080 to 1920),
        "preview/icon_small.jpg" to (510 to 340),
        "preview/icon_small_1.jpg" to (640 to 640),
        "preview/preview_icons_0.jpg" to (1080 to 2160),
        "preview/preview_unlock_0.jpg" to (1080 to 2160),
        "preview/preview_widget_0.jpg" to (1080 to 2160),
        "preview/preview_widget_1.jpg" to (1080 to 2160),
        // (Huawei's theme app on a tablet in landscape shows only these, as its own tablet themes have them.)
        "preview/preview_land_icons_0.jpg" to (2560 to 1600),
        "preview/preview_land_unlock_0.jpg" to (2560 to 1600),
        "preview/preview_land_widget_0.jpg" to (2560 to 1600),
    )

    /**
     * Most entries of an icons module (folders counted): Huawei's and Honor's theme apps unzip no more (Honor's then
     * fails to apply the theme). Icons past it are left out.
     */
    const val MODULE_ENTRIES = 20_000

    /**
     * Most bytes of a theme file HomeTint writes: Huawei's system installs no larger one unless the build raises the
     * limit (hw_mc.theme.theme_file_size_limit; HarmonyOS 4.2's sets 200 MiB). Within Honor's too ([HONOR_THEME_BYTES]).
     */
    const val THEME_BYTES = 100_000_000L

    /**
     * Most bytes Honor's theme app lists and applies where it has no size capability (MagicOS 11 has, for 300 MiB), and
     * the most of an entry: a theme written over that was within it stays within it.
     */
    const val HONOR_THEME_BYTES = 100L shl 20

    /** Most bytes of a theme file Huawei's theme app takes (HarmonyOS 4.2): what a larger theme written over stays within. */
    const val HUAWEI_THEME_BYTES = 200L shl 20

    /** Most bytes of the icons module of a theme made of a library alone: [THEME_BYTES] less its pictures. Icons past it are left out. */
    const val MODULE_BYTES = THEME_BYTES - (4L shl 20)

    /** Folders named as entries of their own: Huawei's and Honor's theme apps list no local theme without "preview/". */
    private val FOLDERS = listOf("preview/", "unlock/", "wallpaper/")

    /**
     * The version a theme written here gives. HarmonyOS 4.2's and MagicOS 11's theme apps compare it only with that of
     * a theme they take as the same one (same title and author or designer): the higher replaces the other (Honor's
     * deletes the other's file). Their own themes say 12.x to 14.x (Huawei) and 11.0.x (Honor); Magic Themer's
     * exports, which MagicOS 10 users apply, say 12.
     */
    const val THEME_VERSION = "12"

    /** Writes [theme] as a theme file (as [write] below does). */
    fun write(theme: Theme, out: OutputStream) =
        write(out, theme.description, { put -> for ((name, png) in theme.icons) { val _ = put(name, png) } }, theme.calendarText, null) { theme.pictures[it] }

    /** Huawei's and Honor's launcher modules (LAUNCHERS) giving calendars' text the colours [t] has. */
    internal fun launcherModules(t: LibraryZip.CalendarText): Map<String, ByteArray> = LAUNCHERS.mapValues { (_, root) ->
        val b = ByteArrayOutputStream()
        ThemeZipWriter(b).use { it.put(LAUNCHER_RESOURCES, launcherResources(t, root), java.util.zip.Deflater.DEFAULT_COMPRESSION) }
        b.toByteArray()
    }

    /**
     * How [write] and [rewrite] are given the icons module's entries: one at a time (false: not written), or [all] of a
     * group that is of use only whole (a clock's dial and hands, an icon's two layers), or none of it.
     */
    abstract class Put : (String, ByteArray) -> Boolean {
        protected abstract fun fits(files: List<Pair<String, ByteArray>>): Boolean

        fun all(files: List<Pair<String, ByteArray>>): Boolean = fits(files) && files.all { (n, b) -> invoke(n, b) }
    }

    private fun put(fits: (List<Pair<String, ByteArray>>) -> Boolean, put: (String, ByteArray) -> Boolean) = object : Put() {
        override fun fits(files: List<Pair<String, ByteArray>>) = fits(files)
        override fun invoke(name: String, png: ByteArray) = put(name, png)
    }

    /**
     * Writes a theme file to [out] in the order Honor's theme app is known to list (as Magic Themer found on MagicOS
     * 10): each folder as an entry followed by its pictures (those [picture] gives for [PICTURES], asked after the
     * icons), the lock screen as every official theme of both has it (magazine, its wallpaper), Huawei's and Honor's launcher modules when [calendarText] gives
     * calendars' text colours, [description], then the icons module (a zip of the icons [icons] puts, each a name in
     * the module and a PNG; putting says whether it went in, a name given twice only the first time).
     * Every entry with its sizes in its header (ThemeZipWriter). The module is made in a temporary file: no icon is
     * held once it is put.
     */
    fun write(out: OutputStream, description: Description, icons: (Put) -> Unit, calendarText: LibraryZip.CalendarText?,
              library: File? = null, picture: (String) -> ByteArray?) {
        val module = File.createTempFile("hwt-icons", ".zip")
        try {
            ThemeZipWriter(FileOutputStream(module)).use { m ->
                m.limit = MODULE_ENTRIES
                m.byteLimit = MODULE_BYTES
                m.crcs = HashMap()
                icons(put(m::fits) { name, png -> name != LIBRARY && name != LIBRARY_SUM && m.put(name, png, java.util.zip.Deflater.DEFAULT_COMPRESSION) })
                library?.let { putLibrary(m, it, whole = true) }
            }
            ThemeZipWriter(out).use { z ->
                for (f in FOLDERS) {
                    z.folder(f)
                    for (path in PICTURES.keys) if (path.startsWith(f)) picture(path)?.let { z.put(path, it, java.util.zip.Deflater.DEFAULT_COMPRESSION) }
                    if (f == "unlock/") z.put("unlock/theme.xml", UNLOCK.toByteArray())
                }
                calendarText?.takeIf { !it.isEmpty }?.let { t -> for ((name, m) in launcherModules(t)) z.put(name, m, java.util.zip.Deflater.NO_COMPRESSION) }
                z.put(DESCRIPTION, descriptionXml(description).toByteArray())
                module.inputStream().use { z.put(ICONS, it, java.util.zip.Deflater.BEST_SPEED) }
            }
        } finally {
            module.delete()
        }
    }

    /**
     * What [rewrite] did to the icons: replaced (a picture the theme had for that app) and added (layers not counted);
     * [refused]: entries an added icon was put as that did not fit in the module (MODULE_ENTRIES, THEME_BYTES).
     */
    class Rewritten(val replaced: Int, val added: Int, val refused: Set<String> = emptySet())

    /** What a theme has for an icon: its picture and its layers (EMUI 11's "<name>/foreground.png"), each null when it has none. */
    class ThemeIcon(val picture: ByteArray?, val foreground: ByteArray?, val background: ByteArray?)

    /** A theme's look for apps without an icon: whether it has back plates, its icon_mask and its icon_border (null: none). */
    class Look(val plates: Boolean, val mask: ByteArray?, val border: ByteArray?)

    /**
     * What [survey] found in a theme: the icons [kept] as they are (the same as a library's), those of them under a name
     * Huawei's or Honor's themes give a kind of system app as the theme has them ([keptSystem], SystemApps), and the
     * packages with a calendar background of their own ([calendars]).
     */
    class Survey(val kept: Set<String>, val calendars: Set<String>, val keptSystem: Map<String, ThemeIcon> = emptyMap())

    /** Most bytes of one icon or layer [survey] compares; a larger one is taken as changed. */
    private const val MAX_SURVEYED_BYTES = 16 shl 20

    /** Second level of the icons module whose folders belong to one app each: dynamic icons, Honor's animated icons. */
    private val APP_FOLDERS = setOf(DYNAMIC, "sentience")

    /** The icon whose layer folder ("<name>/", "<name>/foreground.png") an entry of the icons module is in; null for others. */
    internal fun iconFolderOf(name: String): String? {
        val dir = name.replace('\\', '/').substringBefore('/', "")
        return if (dir.isEmpty()) null else stemOf("$dir.png")
    }

    /** The app an entry of the icons module belongs to by its folder ("dynamic_icons/<package>/…", "sentience/<package>/…"). */
    internal fun appFolderOf(name: String): String? {
        val parts = name.replace('\\', '/').split('/')
        return parts.getOrNull(1)?.takeIf { parts[0] in APP_FOLDERS && it.isNotEmpty() }
    }

    /**
     * Each file of [source]'s icons module (a zip inside it or an "icons" folder), by its name there, to [take] with
     * its content; what [take] leaves of it is read through. More than [budget] bytes read refuse it.
     */
    private fun moduleFiles(source: ZipFile, budget: Long, take: (String, InputStream) -> Unit) {
        val entries = source.entries().toList()
        if (entries.size > MAX_TOP_ENTRIES) throw TooLargeException()
        if (entries.any { Safe.escapes(it.name) }) throw Safe.UnsafeZipException()
        val module = entries.firstOrNull { it.name.replace('\\', '/') == ICONS && !it.isDirectory }
        val chunk = ByteArray(64 shl 10)
        fun through(input: InputStream) { while (input.read(chunk) >= 0) { /* read to the end */ } }
        if (module != null) {
            var files = 0
            ZipInputStream(Capped(source.getInputStream(module), budget)).use { zin ->
                val counted = Capped(zin, budget)
                while (true) {
                    val e = (try { zin.nextEntry } catch (x: ZipException) { throw Safe.zipError(x) }) ?: break
                    if (Safe.escapes(e.name)) throw Safe.UnsafeZipException()
                    if (++files > LibraryZip.MAX_ENTRIES) throw TooLargeException()
                    if (e.isDirectory) continue
                    take(e.name.replace('\\', '/'), counted)
                    through(counted)
                }
            }
        } else {
            var read = 0L
            for (e in entries) {
                val path = e.name.replace('\\', '/')
                if (e.isDirectory || !path.startsWith("$ICONS/")) continue
                source.getInputStream(e).use { input ->
                    val c = Capped(input, budget - read)
                    take(path.removePrefix("$ICONS/"), c)
                    through(c)
                    read += c.taken
                }
            }
        }
    }

    /**
     * [source]'s icons that would stay as they are: of those [candidates] says a library has, each whose picture and
     * layers [unchanged] finds the same as the library's (what it would write in their place), and the packages with
     * a calendar background of their own. [rewrite] then writes the theme's own files for those, not the library's.
     * [look] is given the theme's look for apps without an icon, which [rewrite] keeps, before [unchanged] is asked.
     * [unchanged] is asked for a package's icon before its entry points' (names that start with the package's).
     * More than [budget] bytes read refuse it ([TooLargeException]).
     */
    fun survey(source: ZipFile, budget: Long, candidates: (String) -> Boolean, look: (Look) -> Unit = {}, unchanged: (String, ThemeIcon) -> Boolean): Survey {
        val found = HashMap<String, Array<ByteArray?>>()
        val tooLarge = HashSet<String>()
        val calendars = HashSet<String>()
        var held = 0L
        fun drop(key: String) {
            tooLarge += key
            found.remove(key)?.let { f -> held -= f.sumOf { it?.size ?: 0 } }
        }
        var plates = false
        var mask: ByteArray? = null
        var border: ByteArray? = null
        moduleFiles(source, budget) { name, input ->
            dynamicOf(name)?.let { (pkg, file) -> if (file == CALENDAR_BACKGROUND || file == CALENDAR_PLATE) calendars += pkg }
            when (fallbackOf(name)) {
                "back" -> plates = true
                "mask" -> if (mask == null) mask = LibraryZip.readLimited(input, LibraryZip.MAX_ENTRY_BYTES)
                "border" -> if (border == null) border = LibraryZip.readLimited(input, LibraryZip.MAX_ENTRY_BYTES)
            }
            val stem = stemOf(name)
            val layer = if (stem == null) layerOf(name) else null
            val key = stem ?: layer?.first ?: return@moduleFiles
            if (key in tooLarge || !candidates(key)) return@moduleFiles
            val bytes = LibraryZip.readLimited(input, MAX_SURVEYED_BYTES)
            if (bytes == null) return@moduleFiles drop(key)
            val f = found.getOrPut(key) { arrayOfNulls(3) }
            val slot = if (stem != null) 0 else if (layer?.second == true) 1 else 2
            val change = bytes.size - (f[slot]?.size ?: 0)
            if (held + change > MAX_HELD_BYTES) return@moduleFiles drop(key)
            held += change
            f[slot] = bytes
        }
        look(Look(plates, mask, border))
        val keptSystem = HashMap<String, ThemeIcon>()
        val kept = HashSet<String>()
        // (Shorter names first: a package's icon is decided before those of its entry points, whose names start with it.)
        for ((key, f) in found.entries.sortedBy { it.key.length }) {
            val icon = ThemeIcon(f[0], f[1], f[2])
            if (!unchanged(key, icon)) continue
            kept += key
            if (SystemApps.roleOfThemeName(key) != null) keptSystem[key] = icon
        }
        return Survey(kept, calendars, keptSystem)
    }

    /** Most entries a theme's top level may have (a real one has a few dozen). */
    private const val MAX_TOP_ENTRIES = 10_000

    /**
     * Theme [source] written to [out] with other icons, everything else as it was: every entry in its order (the
     * description, wallpapers, lock screen, fonts, previews, other modules), and in the icons module its own files
     * (masks, backgrounds, icons [replace] has nothing for), except that each icon [replace] gives a picture for (by its
     * name there without the extension) is that picture under the same name, and the layers of the icons [replaces]
     * says are written, here or added (EMUI 11's "<name>/foreground.png", which the launcher would show instead), are
     * left out, and so are the dynamic icons and Honor's animated icons of those apps ("dynamic_icons/<name>/…",
     * "sentience/<name>/…"), which launchers would show instead. Then the icons [extra] puts are added (putting says
     * whether it went in: not for a name the module has; layers of a replaced icon among them, and the dynamic icons of
     * the apps [replaces] says). A module that is a folder ("icons/…") stays a folder; a theme without a module gets
     * one when there are icons to add. [titles] (title, Chinese title), when given, are the description's: Honor's
     * theme app passes over a theme with the title of one it lists already, as the theme written over would be. [calendarText], when given, are the
     * colours of calendars' text in Huawei's and Honor's launcher modules: those three colours set in the modules the
     * theme has (everything else in them as it was), the modules it lacks added. Every entry is written with its sizes
     * in its header (ThemeZipWriter). More than [budget] bytes read from [source] refuse it ([TooLargeException]);
     * names leaving the archive refuse it too ([Safe.UnsafeZipException]).
     */
    fun rewrite(
        source: ZipFile,
        out: OutputStream,
        budget: Long,
        replace: (String) -> ByteArray?,
        replaces: (String) -> Boolean = { false },
        titles: Pair<String, String>? = null,
        calendarText: LibraryZip.CalendarText? = null,
        dropsLayers: (String) -> Boolean = { false },
        library: File? = null,
        extra: (Put) -> Unit,
    ): Rewritten {
        // (The layers of the icons [replaces] says, and of those [dropsLayers] says while their pictures stay.)
        fun layersGo(name: String) = replaces(name) || dropsLayers(name)
        var read = 0L
        var replaced = 0
        var added = 0
        val refused = HashSet<String>()
        /** [input] as it is read, counted against [budget]. */
        fun counted(input: InputStream): InputStream = object : FilterInputStream(input) {
            private fun count(n: Long) {
                if (n <= 0) return
                read += n
                if (read > budget) throw TooLargeException()
            }
            override fun read(): Int = super.read().also { if (it >= 0) count(1) }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { count(it.toLong()) }
            override fun skip(n: Long): Long = super.skip(n).also(::count)
        }
        /** The rest of [input] read for nothing (still counted: getting past it inflates it). */
        fun drain(input: InputStream) {
            val c = counted(input)
            val chunk = ByteArray(64 shl 10)
            while (c.read(chunk) >= 0) { /* read to the end */ }
        }
        val entries = source.entries().toList()
        if (entries.size > MAX_TOP_ENTRIES) throw TooLargeException()
        if (entries.any { Safe.escapes(it.name) }) throw Safe.UnsafeZipException()
        val module = entries.firstOrNull { it.name.replace('\\', '/') == ICONS && !it.isDirectory }
        val folder = module == null && entries.any { it.name.replace('\\', '/').startsWith("$ICONS/") }
        // Icon stems the module has (replaced or kept): an added icon of the same name is not put in.
        val present = HashSet<String>()
        // Entries of the icons folder written (folders counted).
        var inFolderCount = 0
        // (A theme stays within the lowest limit it was within: every system's, Honor's, or Huawei's higher one.)
        val size = File(source.name).length()
        val cap = longArrayOf(THEME_BYTES, HONOR_THEME_BYTES).firstOrNull { size <= it } ?: HUAWEI_THEME_BYTES
        /**
         * The icons module in a temporary file: the entries of module [from] (when there is one), then the icons added;
         * null when it has none. Written last into [outer], it takes what is left of [cap] there.
         */
        fun moduleFile(from: ZipEntry?, outer: ThemeZipWriter): File? {
            var any = from != null
            val f = File.createTempFile("hwt-icons", ".zip")
            try {
                ThemeZipWriter(FileOutputStream(f)).use { inner ->
                    inner.crcs = HashMap()
                    if (from != null) {
                        var files = 0
                        ZipInputStream(Capped(source.getInputStream(from), budget)).use { zin ->
                            while (true) {
                                val ie = (try { zin.nextEntry } catch (x: ZipException) { throw Safe.zipError(x) }) ?: break
                                if (Safe.escapes(ie.name)) throw Safe.UnsafeZipException()
                                if (++files > LibraryZip.MAX_ENTRIES) throw TooLargeException()
                                // (A replaced app's layer folder goes whole: with its entry left, the launcher would
                                // draw the icon of layers that are gone, a blank one.)
                                val gone = appFolderOf(ie.name)?.let(replaces) == true || iconFolderOf(ie.name)?.let(::layersGo) == true
                                if (ie.isDirectory) {
                                    if (!gone) inner.folder(ie.name)
                                    continue
                                }
                                // (A library a theme HomeTint wrote held: not this one's.)
                                if (gone || inner.has(ie.name) || ie.name == LIBRARY || ie.name == LIBRARY_SUM ||
                                    layerOf(ie.name)?.first?.let(::layersGo) == true) {
                                    drain(zin)
                                    continue
                                }
                                val stem = stemOf(ie.name)
                                val picture = stem?.let(replace)
                                if (stem != null) present += stem
                                if (picture != null) {
                                    inner.put(ie.name, picture, Deflater.DEFAULT_COMPRESSION, folders = false)
                                    replaced++
                                    drain(zin)
                                } else inner.put(ie.name, counted(zin), Deflater.DEFAULT_COMPRESSION, folders = false)
                            }
                        }
                    }
                    // (Past MODULE_ENTRIES the theme apps don't unzip the module; past the cap they don't take the
                    // theme: added icons stop there. The module's entry in the theme: its headers, and deflate's stored
                    // blocks at the worst, 5 bytes each 16 KB.)
                    inner.limit = MODULE_ENTRIES
                    val room = cap - outer.size - 76 - 2 * ICONS.length
                    inner.byteLimit = maxOf(inner.size, room - room / 3000 - 64)
                    extra(put({ files -> files.none { it.first.substringBeforeLast('.') in present } && inner.fits(files) }) { n, png ->
                        val stem = n.substringBeforeLast('.')
                        if (stem in present || inner.has(n) || n == LIBRARY || n == LIBRARY_SUM) false
                        else if (!inner.put(n, png, Deflater.DEFAULT_COMPRESSION)) false.also { refused += n }
                        else {
                            present += stem
                            any = true
                            if (stemOf(n) != null) added++
                            true
                        }
                    })
                    if (library != null && any) putLibrary(inner, library, whole = false)
                }
            } catch (t: Throwable) {
                f.delete()
                throw t
            }
            if (!any) f.delete()
            return f.takeIf { any }
        }
        // (A theme without a module gets one only when there are icons for it: an empty module isn't nothing to a
        // launcher.)
        fun putModule(z: ThemeZipWriter, from: ZipEntry?) {
            val f = moduleFile(from, z) ?: return
            try {
                f.inputStream().use { z.put(ICONS, it, Deflater.BEST_SPEED) }
            } finally {
                f.delete()
            }
        }
        val text = calendarText?.takeIf { !it.isEmpty }
        // (The launcher modules the theme has: given those colours where they are.)
        val launchers = entries.filter { !it.isDirectory }.map { it.name.replace('\\', '/') }.filterTo(HashSet()) { it in LAUNCHERS }
        /** The launcher modules the theme lacks, giving calendars' text [text]'s colours. */
        fun putLaunchers(z: ThemeZipWriter) {
            if (text == null) return
            for ((n, m) in launcherModules(text)) if (n !in launchers && !z.has(n)) z.put(n, m, Deflater.NO_COMPRESSION).also { launchers += n }
        }
        ThemeZipWriter(out).use { z ->
            for (e in entries) {
                val name = e.name
                if (z.has(name)) continue
                val path = name.replace('\\', '/')
                val inFolder = folder && path.startsWith("$ICONS/")
                // (A replaced app's dynamic and animated icons: the launcher would show them instead.)
                if (inFolder && appFolderOf(path.removePrefix("$ICONS/"))?.let(replaces) == true) continue
                if (inFolder && iconFolderOf(path.removePrefix("$ICONS/"))?.let(::layersGo) == true) continue
                if (e.isDirectory) {
                    if (z.folder(name) && inFolder) inFolderCount++
                    continue
                }
                // (The module goes last, sized by what the rest of the theme takes.)
                if (e === module) continue
                if (path == DESCRIPTION) putLaunchers(z)
                if (text != null && path in LAUNCHERS) {
                    val bytes = source.getInputStream(e).use { LibraryZip.readLimited(counted(it), MAX_LAUNCHER_MODULE_BYTES.toInt()) }
                    // (One that can't be read is copied as it is: its other resources are the theme's.)
                    val given = bytes?.let { withCalendarText(it, text, LAUNCHERS.getValue(path)) } ?: bytes
                    if (given != null) z.put(name, given, Deflater.DEFAULT_COMPRESSION, folders = false)
                    else source.getInputStream(e).use { z.put(name, counted(it), Deflater.DEFAULT_COMPRESSION, folders = false) }
                    continue
                }
                // (Its name left free for the library's layer of that icon.)
                if (inFolder && layerOf(path.removePrefix("$ICONS/"))?.first?.let(::layersGo) == true) continue
                val stem = if (inFolder) stemOf(path.removePrefix("$ICONS/")) else null
                val picture = stem?.let(replace)
                if (stem != null) present += stem
                if (inFolder) inFolderCount++
                val level = if (media(name)) Deflater.BEST_SPEED else Deflater.DEFAULT_COMPRESSION
                if (picture != null) {
                    z.put(name, picture, level, folders = false)
                    replaced++
                    continue
                }
                if (titles != null && path == DESCRIPTION) {
                    // (One too long to be a description is copied as it is.)
                    val bytes = source.getInputStream(e).use { LibraryZip.readLimited(counted(it), MAX_DESCRIPTION_BYTES) }
                    if (bytes != null) {
                        z.put(name, retitled(bytes, titles.first, titles.second), Deflater.BEST_COMPRESSION, folders = false)
                        continue
                    }
                }
                // (Its folders as the theme has them: an entry for one it lacks would change what launchers take.)
                source.getInputStream(e).use { z.put(name, counted(it), level, folders = false) }
            }
            // (Theme apps list a theme only with "preview/" as an entry of its own.)
            if (entries.any { it.name.replace('\\', '/').startsWith("preview/") }) z.folder("preview/")
            putLaunchers(z)
            if (folder) {
                // A folder gets the added icons in it, within what a module may hold.
                z.limit = z.count + maxOf(0, MODULE_ENTRIES - inFolderCount)
                z.byteLimit = maxOf(z.size, cap)
                extra(put({ files -> files.none { it.first.substringBeforeLast('.') in present } && z.fits(files.map { "$ICONS/${it.first}" to it.second }) }) { n, png ->
                    val stem = n.substringBeforeLast('.')
                    if (stem in present || z.has("$ICONS/$n")) false
                    else if (!z.put("$ICONS/$n", png, Deflater.BEST_SPEED)) false.also { refused += n }
                    else {
                        present += stem
                        if (stemOf(n) != null) added++
                        true
                    }
                })
            } else putModule(z, module)
        }
        return Rewritten(replaced, added, refused)
    }

    /**
     * Description [bytes] with [title] and [titleCn] as its title and Chinese title (each added when it has none),
     * written as UTF-8; everything else in it as it was. A description that isn't one is kept as it is.
     */
    internal fun retitled(bytes: ByteArray, title: String, titleCn: String): ByteArray {
        if (bytes.size > MAX_DESCRIPTION_BYTES) return bytes
        // (Text that can't be read in the charset it declares is left as it is, not rewritten with what was lost.)
        var text = strictText(bytes) ?: return bytes
        if (Regex("</\\s*H[wn]Theme\\s*>", RegexOption.IGNORE_CASE).find(text) == null) return bytes
        fun x(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        var additions = ""
        for ((tag, value) in listOf("title" to title, "title-cn" to titleCn.ifEmpty { title })) {
            val r = Regex("(<$tag(?:\\s[^>]*)?>)(.*?)(</$tag\\s*>)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val m = r.find(text)
            if (m == null) additions += "  <$tag>${x(value)}</$tag>\n"
            else text = text.substring(0, m.range.first) + m.groupValues[1] + x(value) + m.groupValues[3] + text.substring(m.range.last + 1)
        }
        if (additions.isNotEmpty()) {
            val at = Regex("</\\s*H[wn]Theme\\s*>", RegexOption.IGNORE_CASE).findAll(text).last().range.first
            text = text.substring(0, at) + additions + text.substring(at)
        }
        // (Written as UTF-8, which the declaration then says.)
        text = text.replaceFirst(Regex("(<\\?xml[^>]*encoding\\s*=\\s*[\"'])[^\"']*([\"'])", RegexOption.IGNORE_CASE), "$1UTF-8$2")
        return text.toByteArray(Charsets.UTF_8)
    }

    /**
     * Launcher module [module] (a zip with [LAUNCHER_RESOURCES]) giving calendars' text [t]'s colours: those of its
     * three colours [t] has set where it has them, added before its root's end where it hasn't, everything else in it
     * as it was (resources it can't read as text too); one without the resources file gets one whose root is [root].
     * A module that gives those colours already is [module] itself. Null when [module] can't be read as a zip (then
     * kept as it is).
     */
    internal fun withCalendarText(module: ByteArray, t: LibraryZip.CalendarText, root: String): ByteArray? = try {
        val b = ByteArrayOutputStream()
        var found = false
        var changed = false
        var files = 0
        ThemeZipWriter(b).use { w ->
            ZipInputStream(Capped(module.inputStream(), MAX_LAUNCHER_MODULE_BYTES)).use { zin ->
                var unpacked = 0L
                while (true) {
                    val e = zin.nextEntry ?: break
                    if (Safe.escapes(e.name) || ++files > 10_000) return null
                    if (e.isDirectory) {
                        if (!w.has(e.name)) w.folder(e.name)
                        continue
                    }
                    if (w.has(e.name)) continue
                    val bytes = LibraryZip.readLimited(zin, MAX_LAUNCHER_MODULE_BYTES.toInt()) ?: return null
                    unpacked += bytes.size
                    if (unpacked > MAX_LAUNCHER_MODULE_UNPACKED) return null
                    if (e.name.replace('\\', '/') == LAUNCHER_RESOURCES && !found) {
                        found = true
                        val r = recoloured(bytes, t) ?: bytes
                        if (r !== bytes) changed = true
                        w.put(e.name, r, Deflater.DEFAULT_COMPRESSION, folders = false)
                    } else w.put(e.name, bytes, Deflater.DEFAULT_COMPRESSION, folders = false)
                }
            }
            // (Bytes with no entry found that aren't an empty zip, its end record alone: not a zip read.)
            val empty = module.size >= 4 && module[0] == 0x50.toByte() && module[1] == 0x4B.toByte() && module[2] == 5.toByte() && module[3] == 6.toByte()
            if (files == 0 && !empty) return null
            if (!found) w.put(LAUNCHER_RESOURCES, launcherResources(t, root), Deflater.DEFAULT_COMPRESSION).also { changed = true }
        }
        // (A module that gives those colours already stays as it is.)
        if (changed) b.toByteArray() else module
    } catch (x: TooLargeException) {
        null
    } catch (x: java.io.IOException) {
        null
    }

    /**
     * Resources [bytes] with calendars' text in [t]'s colours (see [withCalendarText]): [bytes] itself when they give
     * those already (however written); null when they can't be read as text.
     */
    internal fun recoloured(bytes: ByteArray, t: LibraryZip.CalendarText): ByteArray? {
        if (bytes.size > MAX_DESCRIPTION_BYTES) return null
        var text = strictText(bytes) ?: return null
        val rootEnd = Regex("</\\s*[A-Za-z][\\w.:-]*\\s*>\\s*$")
        if (rootEnd.find(text) == null) return null
        var additions = ""
        var changed = false
        for ((name, color) in listOf("calendar_dynamic" to t.weekday, "calendar_dynamic_date" to t.date, "calendar_dynamic_shadow" to t.shadow)) {
            color ?: continue
            val value = LibraryZip.colorText(color)
            // (Spaces kept in the value, which is read trimmed: a pattern for them on either side could take very long
            // on many spaces without an end tag.)
            val r = Regex("(<color\\s+name\\s*=\\s*[\"']$name[\"']\\s*>)([^<]*)(</color\\s*>)")
            val m = r.find(text)
            // (A colour the theme says already, however written, stays as it is written.)
            if (m != null && LibraryZip.color(m.groupValues[2]) == color) continue
            changed = true
            if (m == null) additions += "  <color name=\"$name\">$value</color>\n"
            else text = text.substring(0, m.range.first) + m.groupValues[1] + value + m.groupValues[3] + text.substring(m.range.last + 1)
        }
        if (!changed) return bytes
        if (additions.isNotEmpty()) {
            val at = rootEnd.find(text)?.range?.first ?: return null
            text = text.substring(0, at) + additions + text.substring(at)
        }
        text = text.replaceFirst(Regex("(<\\?xml[^>]*encoding\\s*=\\s*[\"'])[^\"']*([\"'])", RegexOption.IGNORE_CASE), "$1UTF-8$2")
        return text.toByteArray(Charsets.UTF_8)
    }

    /** A file already compressed (pictures, sound, video): deflated quickly, not hard. */
    private fun media(name: String): Boolean {
        val n = name.lowercase()
        return listOf(".jpg", ".jpeg", ".png", ".webp", ".gif", ".mp4", ".mp3", ".ogg", ".m4a", ".ttf", ".otf", ".zip").any(n::endsWith)
    }

    /** The author a theme written here gives when its library names none (themes apps list a theme by its author). */
    const val WRITER = "HomeTint"

    private const val UNLOCK = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<HWTheme>\n  <item style=\"magazine\"/>\n" +
        "  <item wallpaper=\"unlock_wallpaper_0.jpg\"/>\n</HWTheme>\n"

    /**
     * The description as Huawei's and Honor's theme apps read it: [THEME_VERSION] whatever [d] says, the default font,
     * no screen (they read it only for lock-screen styles HomeTint doesn't write; Magic Themer's exports have none,
     * which MagicOS 10 applies on both screens of a foldable).
     */
    private fun descriptionXml(d: Description): String {
        fun x(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<HwTheme>\n")
            append("  <title>").append(x(d.title)).append("</title>\n")
            append("  <title-cn>").append(x(d.titleCn.ifEmpty { d.title })).append("</title-cn>\n")
            append("  <author>").append(x(d.author)).append("</author>\n")
            append("  <designer>").append(x(d.designer.ifEmpty { d.author })).append("</designer>\n")
            append("  <version>").append(THEME_VERSION).append("</version>\n")
            append("  <font>Default</font>\n")
            append("  <font-cn>默认</font-cn>\n")
            // (Huawei's theme app reads "briefinfo", Honor's "briefInfo".)
            if (d.brief.isNotEmpty()) {
                append("  <briefinfo>").append(x(d.brief)).append("</briefinfo>\n")
                append("  <briefInfo>").append(x(d.brief)).append("</briefInfo>\n")
            }
            append("</HwTheme>\n")
        }
    }

    /** The icon file name of [target] in a theme: "<package>.png", or "<full activity class name>.png". */
    fun iconName(target: String): String? {
        val t = Safe.target(target) ?: return null
        val act = t.substringAfter('/', "")
        return (act.ifEmpty { t }) + ".png"
    }

    /** A theme's version from a library's: "1.2.3" style kept, anything else "1.0.0". */
    fun version(v: String): String = v.trim().removePrefix("v").removePrefix("V").takeIf { Regex("^\\d{1,4}(\\.\\d{1,4}){1,3}$").matches(it) } ?: "1.0.0"

    /**
     * A theme's file name: Huawei's and Honor's theme managers want one in plain ASCII, Huawei's of letters, digits, "_"
     * and spaces before its first dot (ThemeInfo.checkThemeFileName; another name is taken as "<time>.hwt", a new theme
     * each time). Letters and digits of [name] joined by "_"; [fallback] (the same) when nothing is left; ending in
     * [extension] (".hwt", or Honor's ".hnt").
     */
    fun fileName(name: String, fallback: String, extension: String = ".hwt"): String {
        fun plain(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKD)
            .replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').take(60)
        return "HomeTint_" + plain(name).ifEmpty { plain(fallback) } + extension
    }

    private fun put(z: ZipOutputStream, name: String, bytes: ByteArray) {
        z.putNextEntry(ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = bytes.size.toLong()
            crc = CRC32().apply { update(bytes) }.value
        })
        z.write(bytes)
        z.closeEntry()
    }
}
