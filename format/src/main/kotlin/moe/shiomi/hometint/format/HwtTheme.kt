// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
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
     * character references replaced, CDATA kept as it is; nothing else in it is followed.
     */
    fun description(bytes: ByteArray): Description {
        val text = decode(bytes)
        fun field(tag: String, max: Int, multiline: Boolean = false): String {
            val m = Regex("<$tag(?:\\s[^>]*)?>(.*?)</$tag\\s*>", RegexOption.DOT_MATCHES_ALL).find(text) ?: return ""
            return Safe.text(unescape(m.groupValues[1]), max, multiline)
        }
        return Description(
            title = field("title", Limits.NAME_MAX),
            titleCn = field("title-cn", Limits.NAME_MAX),
            author = field("author", Limits.AUTHOR_MAX),
            designer = field("designer", Limits.AUTHOR_MAX),
            version = field("version", Limits.VERSION_MAX),
            brief = field("briefinfo", Limits.DESCRIPTION_MAX, multiline = true),
        )
    }

    /** UTF-8 (with or without its BOM) or UTF-16 with a BOM. */
    private fun decode(b: ByteArray): String {
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        return String(b, Charsets.UTF_8).removePrefix("﻿")
    }

    private fun unescape(s: String): String {
        val cdata = Regex("<!\\[CDATA\\[(.*?)]]>", RegexOption.DOT_MATCHES_ALL)
        val out = StringBuilder()
        var at = 0
        for (m in cdata.findAll(s)) {
            out.append(entities(s.substring(at, m.range.first)))
            out.append(m.groupValues[1])
            at = m.range.last + 1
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

    /** One icon of a theme: the name it has there without ".png" (a package or class name) and its picture. */
    class Icon(val stem: String, val bytes: ByteArray)

    /** Thrown when a theme's icons are past a limit ([LibraryZip.MAX_ENTRIES] files, [budget] bytes). */
    class TooLargeException : IllegalArgumentException("theme too large")

    /**
     * The icons of [zip]'s icons module, in its order: top-level PNG and WebP files whose name is a package or class
     * name, each at most [LibraryZip.MAX_ENTRY_BYTES] and with a usable image header (others skipped), a name given
     * twice only once. More than [LibraryZip.MAX_ENTRIES] files, or more than [budget] bytes read in all, refuse it
     * ([TooLargeException]). The module may be a zip inside the theme (read as a stream, nothing unpacked) or a folder.
     * In the stream every entry counts against [budget], also one that is skipped: getting past it inflates it all.
     */
    fun icons(zip: ZipFile, budget: Long): List<Icon> {
        val out = ArrayList<Icon>()
        val seen = HashSet<String>()
        var files = 0
        var read = 0L
        val chunk = ByteArray(16 * 1024)
        fun take(name: String, input: InputStream, streamed: Boolean) {
            if (++files > LibraryZip.MAX_ENTRIES) throw TooLargeException()
            val stem = stemOf(name)?.takeIf { it !in seen }
            if (stem == null && !streamed) return
            val keep = if (stem == null) 0 else LibraryZip.MAX_ENTRY_BYTES
            val buf = ByteArrayOutputStream()
            var size = 0L
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                size += n
                if (read + size > budget) throw TooLargeException()
                if (size <= keep) buf.write(chunk, 0, n)
                // (A file in a folder past its limit: left out, not read on.)
                else if (!streamed) break
            }
            read += size
            if (stem == null || size > keep) return
            val bytes = buf.toByteArray()
            if (!ImageHeader.usable(bytes.inputStream())) return
            seen += stem
            out += Icon(stem, bytes)
        }
        val module = zip.entries().asSequence().firstOrNull { it.name.replace('\\', '/') == ICONS && !it.isDirectory }
        if (module != null) {
            ZipInputStream(zip.getInputStream(module)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (!e.isDirectory) take(e.name, z, streamed = true)
                }
            }
        } else {
            for (e in zip.entries()) {
                val name = e.name.replace('\\', '/')
                if (e.isDirectory || !name.startsWith("$ICONS/")) continue
                zip.getInputStream(e).use { take(name.removePrefix("$ICONS/"), it, streamed = false) }
            }
        }
        return out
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
     * [installed] as [target] takes it; [budget] as [icons] takes it.
     */
    fun toLibrary(zip: ZipFile, out: OutputStream, budget: Long, installed: (String) -> String?): Converted {
        val d = zip.entries().asSequence().firstOrNull { it.name.replace('\\', '/') == DESCRIPTION && !it.isDirectory }
            ?.let { e -> zip.getInputStream(e).use { LibraryZip.readLimited(it, MAX_DESCRIPTION_BYTES) } }
            ?.let(::description) ?: Description()
        val icons = icons(zip, budget)
        val stems = icons.mapTo(HashSet()) { it.stem }
        val used = HashSet<String>()
        var skipped = 0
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
            for (icon in icons) {
                val t = target(icon.stem, stems, installed)
                if (t == null || t in used) {
                    skipped++
                    continue
                }
                used += t
                val pkg = t.substringBefore('/')
                val act = t.substringAfter('/', "")
                put(z, if (act.isEmpty()) "$pkg/icon.png" else "$pkg/${act}_icon.png", icon.bytes)
            }
        }
        return Converted(used.size, skipped)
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
     * module (a zip of the icons [icons] puts, each a name in the module and a PNG, a name given twice only once), then
     * the pictures [picture] gives for [PICTURES] (asked after the icons). Every entry deflated, as in Huawei's own
     * themes. The icons go straight into the file: none is held once it is put.
     */
    fun write(out: OutputStream, description: Description, icons: ((String, ByteArray) -> Unit) -> Unit, picture: (String) -> ByteArray?) {
        ZipOutputStream(out).use { z ->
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
            icons { name, png -> if (names.add(name)) deflated(module, name, png) }
            module.finish()
            z.closeEntry()
            for (path in PICTURES.keys) picture(path)?.let { deflated(z, path, it) }
        }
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
