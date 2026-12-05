// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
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

    /** Most bytes read from the description. */
    private const val MAX_DESCRIPTION_BYTES = 64 shl 10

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
            brief = field("briefinfo", Limits.DESCRIPTION_MAX, multiline = true),
        )
    }

    /** The content of [text]'s first <[tag]> element (attributes allowed) up to its end tag; null when it has none. */
    private fun element(text: String, tag: String): String? {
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

    /** UTF-8 (with or without its BOM) or UTF-16 with a BOM. */
    private fun decode(b: ByteArray): String {
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        return String(b, Charsets.UTF_8).removePrefix("\uFEFF")
    }

    private fun unescape(s: String): String {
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

    /** Thrown when a theme's icons are past a limit ([LibraryZip.MAX_ENTRIES] files, the budget's bytes). */
    class TooLargeException : IllegalArgumentException("theme too large")

    /**
     * The icons of [zip]'s icons module, in its order, by the names they have there without ".png" (package or class
     * names): top-level PNG and WebP files, each at most [LibraryZip.MAX_ENTRY_BYTES] and with a usable image header
     * (others skipped), a name given twice only once. Read one at a time, none kept; limits as [walk] has them.
     */
    fun icons(zip: ZipFile, budget: Long): List<String> {
        val out = LinkedHashSet<String>()
        walk(zip, budget, { it !in out }) { stem, bytes -> if (ImageHeader.usable(bytes.inputStream())) out += stem }
        return out.toList()
    }

    /**
     * Goes through [zip]'s icons module (a zip inside the theme, read as a stream and nothing unpacked, or a folder) and
     * hands each file whose name [want]s, with its bytes, to [got]: files in it with a package or class name, at most
     * [LibraryZip.MAX_ENTRY_BYTES] each (a larger one left out). More than [LibraryZip.MAX_ENTRIES] entries, or more than
     * [budget] bytes, refuse the theme ([TooLargeException]). In the stream everything counts: each entry's contents,
     * also of one that is skipped or a folder (getting past it inflates it all), and apart from that every byte taken
     * from the module itself (what a name, an extra field or an empty block costs without giving anything).
     */
    private fun walk(zip: ZipFile, budget: Long, want: (String) -> Boolean, got: (String, ByteArray) -> Unit) {
        var files = 0
        var read = 0L
        val chunk = ByteArray(16 * 1024)
        fun take(name: String?, input: InputStream, streamed: Boolean) {
            if (++files > LibraryZip.MAX_ENTRIES) throw TooLargeException()
            val stem = name?.let(::stemOf)?.takeIf(want)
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
        private var taken = 0L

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
     * an activity: one ending in "Activity", or one that adds parts to another icon's name in the theme ([stems]), as
     * "com.android.stk.StkLauncherActivity" does to "com.android.stk". Null for those.
     */
    fun target(stem: String, stems: Set<String>, installed: (String) -> String?): String? {
        installed(stem)?.let { return Safe.target(it) }
        if (stem.substringAfterLast('.').endsWith("Activity")) return null
        var dot = stem.lastIndexOf('.')
        while (dot > 0) {
            if (stem.substring(0, dot) in stems) return null
            dot = stem.lastIndexOf('.', dot - 1)
        }
        return Safe.target(stem)?.takeIf { '/' !in it }
    }

    /** What [toLibrary] made: its icons and those left out (no app could be told from their names). */
    class Converted(val icons: Int, val skipped: Int)

    /**
     * Theme [zip] as a library zip on [out] (docs/LIBRARY_FORMAT.md): its info from the description (the title, the
     * Chinese title as a translation, author or else designer, version, brief), each icon as a colour icon of the app
     * [target] gives it ("<package>/icon.png", "<package>/<Activity>_icon.png"), the first for a target counting.
     * [installed] as [target] takes it; [budget] as [icons] takes it. The module is read twice (the names first, then
     * the icons kept), so no more than one icon is held at a time.
     */
    fun toLibrary(zip: ZipFile, out: OutputStream, budget: Long, installed: (String) -> String?): Converted {
        val d = zip.entries().asSequence().firstOrNull { it.name.replace('\\', '/') == DESCRIPTION && !it.isDirectory }
            ?.let { e -> zip.getInputStream(e).use { LibraryZip.readLimited(it, MAX_DESCRIPTION_BYTES) } }
            ?.let(::description) ?: Description()
        val stems = icons(zip, budget)
        val all = stems.toHashSet()
        val targets = HashMap<String, String>()
        val used = HashSet<String>()
        for (stem in stems) {
            val t = target(stem, all, installed) ?: continue
            if (used.add(t)) targets[stem] = t
        }
        val written = HashSet<String>()
        ZipOutputStream(out).use { z ->
            val info = LinkedHashMap<String, Any?>()
            info["format"] = LibraryZip.FORMAT
            val name = d.title.ifEmpty { d.titleCn }
            if (name.isNotEmpty()) info["name"] = name
            val author = d.author.ifEmpty { d.designer }
            if (author.isNotEmpty()) info["author"] = author
            if (d.brief.isNotEmpty()) info["description"] = d.brief
            if (d.version.isNotEmpty()) info["version"] = d.version
            if (d.titleCn.isNotEmpty() && d.titleCn != name) info["translations"] = mapOf("zh" to mapOf("name" to d.titleCn))
            put(z, LibraryZip.INFO, Json.write(info).toByteArray())
            // (The same picture [icons] chose for each name: the first usable one.)
            walk(zip, budget, { it in targets && it !in written }) { stem, bytes ->
                if (!ImageHeader.usable(bytes.inputStream())) return@walk
                written += stem
                val t = targets.getValue(stem)
                val pkg = t.substringBefore('/')
                val act = t.substringAfter('/', "")
                put(z, if (act.isEmpty()) "$pkg/icon.png" else "$pkg/${act}_icon.png", bytes)
            }
        }
        return Converted(written.size, stems.size - written.size)
    }

    // ---- writing a theme -------------------------------------------------------------------------------------------

    /**
     * A theme to write: its description, its icons (file name in the icons module -> PNG), and its pictures (path ->
     * JPEG): the wallpapers and previews [PICTURES] lists, each at its size.
     */
    class Theme(val description: Description, val icons: List<Pair<String, ByteArray>>, val pictures: Map<String, ByteArray>)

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
    )

    /** Folders named as entries of their own: Honor's theme manager doesn't find a local theme without "preview/". */
    private val FOLDERS = listOf("unlock/", "wallpaper/", "preview/")

    /** Writes [theme] as a theme file (as [write] below does). */
    fun write(theme: Theme, out: OutputStream) =
        write(out, theme.description, { put -> for ((name, png) in theme.icons) put(name, png) }) { theme.pictures[it] }

    /**
     * Writes a theme file to [out]: the folders as entries, [description], the lock screen's "slide" style, the icons
     * module (a zip of the icons [icons] puts, each a name in the module and a PNG; putting says whether it went in, a
     * name given twice only the first time), then the pictures [picture] gives for [PICTURES] (asked after the icons).
     * Every entry deflated, as in Huawei's own themes. The icons go straight into the file: none is held once it is put.
     */
    fun write(out: OutputStream, description: Description, icons: ((String, ByteArray) -> Boolean) -> Unit, picture: (String) -> ByteArray?) {
        ZipOutputStream(out.buffered(64 shl 10)).use { z ->
            z.setLevel(java.util.zip.Deflater.BEST_COMPRESSION)
            for (f in FOLDERS) {
                z.putNextEntry(ZipEntry(f))
                z.closeEntry()
            }
            deflated(z, DESCRIPTION, descriptionXml(description).toByteArray())
            deflated(z, "unlock/theme.xml", UNLOCK.toByteArray())
            z.putNextEntry(ZipEntry(ICONS))
            // (The module is written into the entry as it is made; finishing it leaves the file open.)
            val module = ZipOutputStream(object : java.io.FilterOutputStream(z) {
                override fun write(b: ByteArray, off: Int, len: Int) = z.write(b, off, len)
                override fun close() = Unit
            })
            val names = HashSet<String>()
            icons { name, png -> names.add(name).also { if (it) deflated(module, name, png) } }
            // (Closing it finishes it and frees its deflater; the file stays open.)
            module.close()
            z.closeEntry()
            for (path in PICTURES.keys) picture(path)?.let { deflated(z, path, it) }
        }
    }

    /** What [rewrite] did to the icons: replaced (a picture the theme had for that app) and added. */
    class Rewritten(val replaced: Int, val added: Int)

    /** Most entries a theme's top level may have (a real one has a few dozen). */
    private const val MAX_TOP_ENTRIES = 10_000

    /**
     * Theme [source] written to [out] with other icons, everything else as it was: every entry in its order (the
     * description, wallpapers, lock screen, fonts, previews, other modules), and in the icons module its own files
     * (masks, backgrounds, icons [replace] has nothing for), except that each icon [replace] gives a picture for (by its
     * name there without the extension) is that picture under the same name. Then the icons [extra] puts are added
     * (putting says whether it went in: not for a name the module has). A module that is a folder ("icons/…") stays a
     * folder; a theme without a module gets one. More than [budget] bytes read from [source] refuse it
     * ([TooLargeException]); names leaving the archive refuse it too ([Safe.UnsafeZipException]).
     */
    fun rewrite(
        source: ZipFile,
        out: OutputStream,
        budget: Long,
        replace: (String) -> ByteArray?,
        extra: ((String, ByteArray) -> Boolean) -> Unit,
    ): Rewritten {
        var read = 0L
        var replaced = 0
        var added = 0
        val chunk = ByteArray(64 * 1024)
        /** [input] to [to] (null: read and counted only). */
        fun copy(input: InputStream, to: OutputStream?) {
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                read += n
                if (read > budget) throw TooLargeException()
                to?.write(chunk, 0, n)
            }
        }
        val entries = source.entries().toList()
        if (entries.size > MAX_TOP_ENTRIES) throw TooLargeException()
        if (entries.any { Safe.escapes(it.name) }) throw Safe.UnsafeZipException()
        val module = entries.firstOrNull { it.name.replace('\\', '/') == ICONS && !it.isDirectory }
        val folder = module == null && entries.any { it.name.replace('\\', '/').startsWith("$ICONS/") }
        ZipOutputStream(out.buffered(64 shl 10)).use { z ->
            val names = HashSet<String>()
            // Icon stems the module has (replaced or kept): an added icon of the same name is not put in.
            val present = HashSet<String>()
            fun entry(name: String, compress: Boolean = true) {
                z.setLevel(if (compress && !media(name)) java.util.zip.Deflater.DEFAULT_COMPRESSION else java.util.zip.Deflater.BEST_SPEED)
                z.putNextEntry(ZipEntry(name))
            }
            for (e in entries) {
                val name = e.name
                if (!names.add(name)) continue
                if (e.isDirectory) {
                    z.putNextEntry(ZipEntry(name))
                    z.closeEntry()
                    continue
                }
                if (e === module) {
                    entry(ICONS)
                    val inner = ZipOutputStream(object : java.io.FilterOutputStream(z) {
                        override fun write(b: ByteArray, off: Int, len: Int) = z.write(b, off, len)
                        override fun close() = Unit
                    })
                    inner.setLevel(java.util.zip.Deflater.BEST_COMPRESSION)
                    val innerNames = HashSet<String>()
                    var files = 0
                    ZipInputStream(Capped(source.getInputStream(e), budget)).use { zin ->
                        while (true) {
                            val ie = (try { zin.nextEntry } catch (x: ZipException) { throw Safe.zipError(x) }) ?: break
                            if (Safe.escapes(ie.name)) throw Safe.UnsafeZipException()
                            if (++files > LibraryZip.MAX_ENTRIES) throw TooLargeException()
                            if (!innerNames.add(ie.name)) continue
                            inner.putNextEntry(ZipEntry(ie.name))
                            if (!ie.isDirectory) {
                                val stem = stemOf(ie.name)
                                val picture = stem?.let(replace)
                                if (stem != null) present += stem
                                if (picture != null) {
                                    inner.write(picture)
                                    replaced++
                                    // (Its own bytes skipped, still counted: getting past them inflates them.)
                                    copy(zin, null)
                                } else copy(zin, inner)
                            }
                            inner.closeEntry()
                        }
                    }
                    extra { n, png ->
                        val stem = n.substringBeforeLast('.')
                        if (stem in present || !innerNames.add(n)) false
                        else {
                            present += stem
                            inner.putNextEntry(ZipEntry(n))
                            inner.write(png)
                            inner.closeEntry()
                            added++
                            true
                        }
                    }
                    // (Closing it finishes it and frees its deflater; the file stays open.)
                    inner.close()
                    z.closeEntry()
                    continue
                }
                val inFolder = folder && name.replace('\\', '/').startsWith("$ICONS/")
                val stem = if (inFolder) stemOf(name.replace('\\', '/').removePrefix("$ICONS/")) else null
                val picture = stem?.let(replace)
                if (stem != null) present += stem
                entry(name)
                if (picture != null) {
                    z.write(picture)
                    replaced++
                } else source.getInputStream(e).use { copy(it, z) }
                z.closeEntry()
            }
            if (module == null) {
                // A folder gets the added icons in it; a theme without a module, a module of them.
                if (folder) {
                    extra { n, png ->
                        val stem = n.substringBeforeLast('.')
                        if (stem in present || !names.add("$ICONS/$n")) false
                        else {
                            present += stem
                            entry("$ICONS/$n", compress = false)
                            z.write(png)
                            z.closeEntry()
                            added++
                            true
                        }
                    }
                } else {
                    entry(ICONS)
                    val inner = ZipOutputStream(object : java.io.FilterOutputStream(z) {
                        override fun write(b: ByteArray, off: Int, len: Int) = z.write(b, off, len)
                        override fun close() = Unit
                    })
                    val innerNames = HashSet<String>()
                    extra { n, png ->
                        innerNames.add(n).also {
                            if (it) {
                                deflated(inner, n, png)
                                added++
                            }
                        }
                    }
                    inner.close()
                    z.closeEntry()
                }
            }
        }
        return Rewritten(replaced, added)
    }

    /** A file already compressed (pictures, sound, video): deflated quickly, not hard. */
    private fun media(name: String): Boolean {
        val n = name.lowercase()
        return listOf(".jpg", ".jpeg", ".png", ".webp", ".gif", ".mp4", ".mp3", ".ogg", ".m4a", ".ttf", ".otf", ".zip").any(n::endsWith)
    }

    private const val UNLOCK = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<HWTheme>\n  <item style=\"slide\"/>\n</HWTheme>\n"

    /** The description as Huawei's themes write it (screen FHD, the default font). */
    internal fun descriptionXml(d: Description): String {
        fun x(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<HwTheme>\n")
            append("  <title>").append(x(d.title)).append("</title>\n")
            append("  <title-cn>").append(x(d.titleCn.ifEmpty { d.title })).append("</title-cn>\n")
            append("  <author>").append(x(d.author)).append("</author>\n")
            append("  <designer>").append(x(d.designer.ifEmpty { d.author })).append("</designer>\n")
            append("  <screen>FHD</screen>\n")
            append("  <version>").append(x(d.version)).append("</version>\n")
            append("  <font>Default</font>\n")
            append("  <font-cn>默认</font-cn>\n")
            if (d.brief.isNotEmpty()) append("  <briefinfo>").append(x(d.brief)).append("</briefinfo>\n")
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
     * A theme's file name: Huawei's and Honor's theme managers want one in plain ASCII. Letters, digits and "-" of
     * [name]; [fallback] when nothing is left.
     */
    fun fileName(name: String, fallback: String): String {
        val ascii = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKD)
            .replace(Regex("[^A-Za-z0-9]+"), "-").trim('-').take(60)
        return "HomeTint-" + ascii.ifEmpty { fallback } + ".hwt"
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

    private fun deflated(z: ZipOutputStream, name: String, bytes: ByteArray) {
        z.putNextEntry(ZipEntry(name))
        z.write(bytes)
        z.closeEntry()
    }
}
