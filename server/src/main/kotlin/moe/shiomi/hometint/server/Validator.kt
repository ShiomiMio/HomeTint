// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import moe.shiomi.hometint.format.ImageHeader
import moe.shiomi.hometint.format.LibraryInfo
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe
import java.io.File
import java.io.IOException

/** An upload that is refused; [code] is what the API returns (docs/COMMUNITY.md §4). */
open class Rejected(val code: String, val status: Int = 400) : Exception(code)

/**
 * What an accepted upload holds. [previews]: (file extension, bytes), cover first; [kinds] says what each one is:
 * "cover", "color" (a colour icon) or "mono" (a Monet icon: a white glyph on transparency, to be drawn in colours).
 */
class Checked(val info: LibraryInfo, val mono: Int, val color: Int, val previews: List<Pair<String, ByteArray>>, val kinds: List<String> = emptyList(),
              /** The icons' fingerprint ([Validator.print]). */
              val print: String = "")

/**
 * Checks an uploaded zip with the same code the app imports with (":format"): entries outside the archive, names,
 * sizes and image headers. On top, a community library must have a readable info file with a name and a license, and
 * hold at least one icon. Nothing is decoded or run; the zip is kept byte for byte, and every app checks it again when
 * importing.
 */
object Validator {
    internal const val MAX_PREVIEW_BYTES = 512 shl 10
    private const val MAX_PREVIEWS = 4
    /** Sum of the sizes the entries declare (a zip bomb declares, or turns out, much larger than its file). */
    private const val MAX_UNPACKED = 512L shl 20

    /** Entries a zip may list (a library holds a few thousand; millions of empty ones only fill memory). */
    private const val MAX_ENTRIES = 60_000
    private const val MAX_DIRECTORY = 8 shl 20

    /**
     * The zip's own count of entries and its directory's size, from its end record, before the directory is read into
     * memory: a zip listing too many (or needing ZIP64 for them) is refused unread. The end record is the one the JDK
     * opens the zip by: the last one whose comment ends exactly where the file does. One further on that doesn't, but
     * that the JDK would still take (it accepts bytes after a zip when its directory's signatures are where that record
     * says), is refused, as is a ZIP64 one: otherwise the record read here and the one the JDK reads could differ, and a
     * forged record would carry the counts past these limits.
     */
    internal fun endRecord(file: File): Pair<Int, Long> {
        java.io.RandomAccessFile(file, "r").use { f ->
            val len = f.length()
            val tail = minOf(len, 65_557L).toInt()
            val buf = ByteArray(tail)
            f.seek(len - tail)
            f.readFully(buf)
            fun u16(i: Int) = (buf[i].toInt() and 0xff) or ((buf[i + 1].toInt() and 0xff) shl 8)
            fun u32(i: Int) = u16(i).toLong() or (u16(i + 2).toLong() shl 16)
            fun sigAt(pos: Long, sig: Int): Boolean {
                if (pos < 0 || pos + 4 > len) return false
                val b = ByteArray(4)
                f.seek(pos)
                f.readFully(b)
                return b[0] == 0x50.toByte() && b[1] == 0x4b.toByte() && b[2] == (sig shr 8).toByte() && b[3] == sig.toByte()
            }
            for (i in tail - 22 downTo 0) {
                if (buf[i] != 0x50.toByte() || buf[i + 1] != 0x4b.toByte() || buf[i + 2] != 0x05.toByte() || buf[i + 3] != 0x06.toByte()) continue
                val pos = len - tail + i
                val entries = u16(i + 10)
                val size = u32(i + 12)
                if (pos + 22 + u16(i + 20) != len) {
                    // (Where the JDK would look for this record's directory and first entry: found, it opens the zip by it.)
                    val cen = pos - size
                    if (sigAt(cen, 0x0102) && sigAt(cen - u32(i + 16), 0x0304)) throw Rejected("not_a_zip")
                    continue
                }
                // (A ZIP64 locator just before it: its counts would be the ones that count.)
                if (sigAt(pos - 20, 0x0607)) throw Rejected("too_large", 413)
                return entries to size
            }
            throw Rejected("not_a_zip")
        }
    }

    fun check(file: File): Checked {
        val (declared, size) = endRecord(file)
        if (declared == 0xffff || declared > MAX_ENTRIES || size > MAX_DIRECTORY) throw Rejected("too_large", 413)
        val zip = try {
            LibraryZip.open(file)
        } catch (e: Safe.UnsafeZipException) {
            throw Rejected("unsafe_paths")
        } catch (e: IOException) {
            throw Rejected("not_a_zip")
        }
        zip.use { z ->
            // (The JDK counts the directory's entries itself when the end record understates them: the two must agree.)
            if (z.size() != declared) throw Rejected("not_a_zip")
            if (z.entries().asSequence().sumOf { it.size.coerceAtLeast(0) } > MAX_UNPACKED) throw Rejected("too_large", 413)
            val scan = try {
                LibraryZip.scan(z, usable(z))
            } catch (e: Safe.UnsafeZipException) {
                throw Rejected("unsafe_paths")
            }
            val info = scan.info
            if (info === LibraryInfo.PLAIN || info.broken) throw Rejected("no_info")
            if (info.name == null) throw Rejected("no_name")
            if (info.license.isEmpty()) throw Rejected("no_license")
            // (Aliases adding more images than any library needs: every app would make them all, counted first. The count
            // is at least what any phone's would be.)
            if (LibraryZip.aliasCount(scan) > LibraryZip.MAX_ALIASED) throw Rejected("too_large", 413)
            // (Apps sharing another's icons through aliases count as icons too, as the app counts them.)
            val aliased = LibraryZip.aliased(scan)
            val mono = scan.items.count { it.kind == LibraryZip.Kind.MONO } + aliased.count { it.second.kind == LibraryZip.Kind.MONO }
            val color = scan.items.count { it.kind == LibraryZip.Kind.COLOR } + aliased.count { it.second.kind == LibraryZip.Kind.COLOR }
            if (mono + color == 0) throw Rejected("no_icons")
            // Previews for the catalog: the cover, else the first colour icons, then Monet icons (the app's own order).
            val order = scan.items.filter { it.kind == LibraryZip.Kind.COVER } +
                scan.items.filter { it.kind == LibraryZip.Kind.COLOR } + scan.items.filter { it.kind == LibraryZip.Kind.MONO }
            val previews = ArrayList<Pair<String, ByteArray>>()
            val kinds = ArrayList<String>()
            for (item in order) {
                if (previews.size >= (if (item.kind == LibraryZip.Kind.COVER) 1 else MAX_PREVIEWS)) break
                val bytes = z.getInputStream(z.getEntry(item.raw)).use { LibraryZip.readLimited(it, MAX_PREVIEW_BYTES) } ?: continue
                previews += item.path.substringAfterLast('.').lowercase() to bytes
                kinds += when (item.kind) {
                    LibraryZip.Kind.COVER -> "cover"
                    LibraryZip.Kind.MONO -> "mono"
                    else -> "color"
                }
                if (item.kind == LibraryZip.Kind.COVER) break
            }
            return Checked(info, mono, color, previews, kinds, print(z, scan))
        }
    }

    /**
     * The zip's icons as a fingerprint: the SHA-256 of each Monet and colour icon's path in the library, CRC-32 and size
     * (from the zip's directory), sorted. The same icons under the same names give the same one whatever else changed:
     * the info file (name, version, aliases), other files, a top folder, "\" for "/", the entries' order, the zip's
     * comment, times or compression. Content taken down or withdrawn is recognised by it as by its hash. "" for a zip
     * without icons.
     */
    internal fun print(z: java.util.zip.ZipFile, scan: LibraryZip.Scan): String {
        val icons = scan.items.filter { it.kind == LibraryZip.Kind.MONO || it.kind == LibraryZip.Kind.COLOR }
            .mapNotNull { item -> z.getEntry(item.raw)?.let { "%s\t%08x\t%d".format(item.path, it.crc, it.size) } }.sorted()
        if (icons.isEmpty()) return ""
        return java.security.MessageDigest.getInstance("SHA-256").digest(icons.joinToString("\n").toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    /** Whether an image entry of [z] may be used: its header says a PNG or WebP of a size readers take. */
    internal fun usable(z: java.util.zip.ZipFile): (java.util.zip.ZipEntry) -> Boolean =
        { e -> runCatching { z.getInputStream(e).use(ImageHeader::usable) }.getOrDefault(false) }

    /** [print] of the library zip [file] already kept (one from before fingerprints were kept); "" when it can't be read. */
    fun printOf(file: File): String = runCatching {
        LibraryZip.open(file).use { z -> print(z, LibraryZip.scan(z, usable(z))) }
    }.getOrDefault("")
}
