// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.libtools

import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Limits
import java.io.File

/**
 * A library made with any earlier HomeTint or tool (or a System redraw zip) brought up to date in one go, as `pack`
 * would write it now, every app it gave an icon still getting one:
 * - laid out as today (System redraw's names in package folders, an info file when there is none, `format` the current one);
 * - layers no icon uses left out (earlier `pack` kept aliases' own layers beside the alias);
 * - each kind of system app's icon also under the other phones' packages of that kind (SystemAppKinds), as aliases;
 * - a new version, so HomeTint offers it as an update of the library installed.
 */
object Upgrade {
    class Options(
        val out: File,
        /** The new version; null: [bump]ed from the library's. */
        val version: String? = null,
        val keepVersion: Boolean = false,
        val systemApps: Boolean = true,
        val lossless: Boolean = false,
        val force: Boolean = false,
    )

    class Result(
        val oldVersion: String,
        val newVersion: String,
        val oldFormat: Int?,
        val unusedLayers: Int,
        val copied: List<String>,
        val appsBefore: Int,
        val appsAfter: Int,
        /** Bytes of the library given (a zip's, or its files' in all). */
        val inputBytes: Long,
        /** Pictures no reader can use, and why. */
        val skipped: List<Pair<String, String>>,
        val pack: Pack.Result,
    )

    /** Errors of the input `pack` (and so `upgrade`) can fix: the zip's size, its pictures' size, too many pictures. */
    val PACK_FIXES = setOf("zip_size", "too_many", "picture_bytes")

    /**
     * [version] one later: its last number raised ("1.2" → "1.3", "2.0.9" → "2.0.10", "1.9-beta" → "1.10-beta"); "1.1"
     * when empty. One HomeTint would not take as newer ("1.0-beta9" → "1.0-beta10": the text after the numbers is
     * compared as text) is Versions.next's ("1.1").
     */
    fun bump(version: String): String {
        val v = version.trim()
        val m = Regex("^(.*?)(\\d+)(\\D*)$").find(v) ?: return if (v.isEmpty()) "1.1" else "$v.1"
        val (head, digits, tail) = m.destructured
        val b = head + (digits.toBigInteger() + java.math.BigInteger.ONE).toString() + tail
        return if (moe.shiomi.hometint.format.Versions.compare(b, v)?.let { it <= 0 } == true) moe.shiomi.hometint.format.Versions.next(v) else b
    }

    fun run(src: File, o: Options, work: File): Result = Library.open(src, limits = false).use { lib0 -> run(lib0, o, work) }

    private fun run(lib0: Library, o: Options, work: File): Result {
        val pre = Check(lib0, decodeImages = false).run()
        val blocking = pre.findings.filter { it.level == Check.Level.ERROR && it.code !in PACK_FIXES }
        if (blocking.isNotEmpty()) throw UserError(Msg.t(
            "The library has errors to fix first (`${Cli.TOOL} check` lists them): " + blocking.first().message,
            "图标库有需要先修正的错误（`${Cli.TOOL} check` 会列出）：" + blocking.first().message,
        ))
        val oldFormat = if (lib0.infoBytes == null) null else lib0.info.format
        val oldVersion = if (lib0.infoBytes == null) "" else lib0.info.version

        // Today's layout first (pack moves System redraw's names and adds an info file), then a folder with every
        // alias written out, so what follows sees each app's own files.
        val normal = File(work, "normal.zip")
        // (Aliases already here only for a library that keeps to the readers' limits with them.)
        val first = Pack(lib0, Pack.Options(normal, lossless = o.lossless, aliases = lib0.images.count { it.kind.extra } > LibraryZip.MAX_EXTRA_ENTRIES, force = true)).run()
        val dir = File(work, "library")
        // (The apps to keep: those of the pictures that can be read. A damaged one gave its app no icon before either.)
        val before = Library.open(normal).use {
            Unpack.run(it, dir, expandAliases = true, force = true)
            Check(it, decodeImages = false).run().apps()
        }

        var unused = 0
        for (f in Check(Library.open(dir, limits = false), decodeImages = false).run().findings) {
            if (f.code != "layer_icon" || f.path == null) continue
            if (File(dir, f.path).delete()) unused++
        }

        val infoFile = File(dir, LibraryZip.INFO)
        val info = LinkedHashMap<String, Any?>(Json.obj(infoFile.readBytes()) ?: emptyMap())
        val format = (info["format"] as? Number)?.toInt() ?: 0
        if (format < LibraryZip.FORMAT) info["format"] = LibraryZip.FORMAT
        val newVersion = when {
            o.version != null -> o.version
            o.keepVersion -> (info["version"] as? String).orEmpty()
            else -> bump((info["version"] as? String).orEmpty())
        }
        // (Readers cut a longer one, which could make it an older version.)
        if (newVersion.length > Limits.VERSION_MAX && !o.keepVersion)
            throw UserError(Msg.t("The next version, $newVersion, is longer than ${Limits.VERSION_MAX} characters: give one with --version", "下一个版本号 $newVersion 超过 ${Limits.VERSION_MAX} 个字符：请用 --version 指定"))
        if (newVersion.isNotEmpty()) info["version"] = newVersion
        infoFile.writeText(Unpack.pretty(info) + "\n")

        val copied = if (o.systemApps) SystemAppKinds.copy(dir, "", SystemAppKinds.gaps(Library.open(dir, limits = false))) else emptyList()

        val packed = Pack(Library.open(dir, limits = false), Pack.Options(o.out, lossless = o.lossless, aliases = true, force = o.force)).run()
        val after = Library.open(o.out).use { Check(it, decodeImages = false).run().apps() }
        val lost = before - after
        if (lost.isNotEmpty()) {
            o.out.delete()
            throw IllegalStateException("upgrade would leave out ${lost.size} apps: " + lost.take(5).joinToString())
        }
        return Result(oldVersion, newVersion, oldFormat, unused, copied, before.size, after.size,
            if (lib0.isZip) lib0.source.length() else lib0.entries.sumOf { it.size }, first.skipped, packed)
    }
}
