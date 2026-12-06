// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.libtools

import java.io.BufferedOutputStream
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import moe.shiomi.hometint.format.Dedupe
import moe.shiomi.hometint.format.ImageHeader
import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.PngCompress
import moe.shiomi.hometint.format.Safe

/**
 * One step from a folder (or zip) of icons to the smallest library zip HomeTint reads the same way:
 * - every PNG written again losslessly in its smallest form ([PngCompress], the app's own encoder);
 * - unless [Options.lossless]: Monet icons reduced to their shape (white on transparency: only their alpha is ever
 *   drawn) and scaled to the 432 px HomeTint keeps; colour icons made square and at most 512 px, as HomeTint stores them;
 * - apps whose icons are all the same as another app's written as aliases of it ([Dedupe], the app's export rule);
 * - System redraw's names ("com.example.png") moved into package folders, an info file added when there is none;
 * then the result is read back and compared app by app with what went in.
 */
class Pack(private val lib: Library, private val o: Options, private val progress: ((done: Int, total: Int) -> Unit)? = null) {
    class Options(
        val out: File,
        val lossless: Boolean = false,
        val aliases: Boolean = true,
        val thorough: Boolean = false,
        val name: String? = null,
        val force: Boolean = false,
    )

    class Result(
        val inputBytes: Long,
        val outputBytes: Long,
        val pictures: Int,
        val aliasesAdded: Int,
        val reshaped: Int,
        val resized: Int,
        val webp: Int,
        val moved: Int,
        /** Older-layout "<package>/icon.png" files moved to "icons/" (Monet icons there; colour only with an info file). */
        val legacyIcons: Int,
        val skipped: List<Pair<String, String>>,
    )

    private class Out(val path: String, val kind: LibraryZip.Kind, val bytes: ByteArray) {
        val key = Pictures.sha256(bytes)
    }

    fun run(): Result {
        val skipped = ArrayList<Pair<String, String>>()
        var reshaped = 0
        var resized = 0
        var webp = 0
        // Pictures, on several threads (the PNG encoder is the slow part).
        val pool = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(1, 8))
        val done = try {
            val count = java.util.concurrent.atomic.AtomicInteger()
            val total = lib.images.size
            lib.images.map { img ->
                img to pool.submit(Callable { picture(img).also { progress?.invoke(count.incrementAndGet(), total) } })
            }.map { (img, f) -> img to f.get() }
        } finally {
            pool.shutdownNow()
        }
        val outs = ArrayList<Out>()
        for ((img, r) in done) {
            when (r) {
                is Picture.Skip -> skipped += img.path to r.why
                is Picture.Done -> {
                    if (r.reshaped) reshaped++
                    if (r.resized) resized++
                    if (r.webp) webp++
                    outs += Out(img.path, img.kind, r.bytes)
                }
            }
        }

        // Paths: System redraw's names moved into package folders (only where that says exactly the same).
        val redraw = !lib.described
        val used = outs.mapTo(HashSet()) { it.path }
        var moved = 0
        var legacyIcons = 0
        val placed = outs.map { out ->
            val path = tidy(out, redraw, used)
            if (path != out.path) {
                used -= out.path
                used += path
                moved++
                if (path.startsWith("icons/")) legacyIcons++
                Out(path, out.kind, out.bytes)
            } else out
        }

        // Aliases: the app's rule; apps an alias already names keep their files (aliases don't chain).
        val existing = lib.info.aliases
        val pictures = placed.filter { it.kind == LibraryZip.Kind.MONO || it.kind == LibraryZip.Kind.COLOR }.map { Dedupe.Picture(it.path, it.kind == LibraryZip.Kind.COLOR, it.key) }
        // (An app that is already an alias and has files of its own too keeps them, and nothing is made an alias of it.)
        val candidates = pictures.filter { p -> Dedupe.appOf(p).let { it == null || it !in existing } }
        val added = if (o.aliases) Dedupe.aliases(candidates, fixed = existing.values.toSet()) else emptyMap()
        val keptPaths = Dedupe.kept(pictures, added).mapTo(HashSet()) { it.path }
        // (What it keeps of an icon pack, §2.4, §2.7–§2.9: always their own files.)
        val written = placed.filter { it.kind == LibraryZip.Kind.COVER || it.kind.extra || it.path in keptPaths }
            .sortedWith(compareBy({ it.kind != LibraryZip.Kind.COVER }, { it.path }))
        // The entry points file (§2.5) as it is read: its valid entries, compact.
        val entryPoints = lib.entryPoints?.takeIf { lib.described && it.size <= LibraryZip.MAX_ENTRY_POINTS_BYTES }
            ?.let { LibraryZip.entryPoints(it.read()) }?.takeIf { it.isNotEmpty() }
        // The pack data file (§2.10) as it is read, its icons' paths following the icons (a path moved above, or an
        // app's picture now an alias's: the path of the same picture that stays).
        val packData = lib.packData?.takeIf { lib.described && it.size <= LibraryZip.MAX_PACK_DATA_BYTES }
            ?.let { LibraryZip.packData(it.read()) }?.let { d ->
                val moves = outs.indices.associate { outs[it].path to placed[it].path }
                val keptBy = HashMap<String, String>()
                for (p in placed) if (p.path in keptPaths) keptBy.putIfAbsent("${p.kind}|${p.key}", p.path)
                val byPath = placed.associateBy { it.path }
                fun path(p: String): String? {
                    val now = moves[p] ?: return null
                    if (now in keptPaths) return now
                    val out = byPath[now] ?: return null
                    return keptBy["${out.kind}|${out.key}"]
                }
                LibraryZip.PackData(
                    d.categories.map { (t, ps) -> t to ps.mapNotNull(::path).distinct() }.filter { it.second.isNotEmpty() },
                    d.special.mapValues { (_, ps) -> ps.mapNotNull(::path).distinct() }.filterValues { it.isNotEmpty() },
                    d.clocks,
                )
            }?.takeIf { !it.isEmpty }

        val info = infoJson(existing + added)
        if (o.out.exists() && !o.force) throw UserError(Msg.t("${o.out} exists (use --force to replace it)", "${o.out} 已存在（加 --force 覆盖）"))
        o.out.absoluteFile.parentFile?.mkdirs()
        val tmp = File(o.out.absolutePath + ".part")
        try {
            write(tmp, info, written, entryPoints, packData)
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
        if (!tmp.renameTo(o.out)) {
            o.out.delete()
            if (!tmp.renameTo(o.out)) {
                tmp.delete()
                throw UserError(Msg.t("Can't write ${o.out}", "无法写入 ${o.out}"))
            }
        }
        try {
            verify(placed, existing + added)
        } catch (e: Exception) {
            o.out.delete()
            throw e
        }
        val inputBytes = if (lib.isZip) lib.source.length() else lib.entries.sumOf { it.size }
        return Result(inputBytes, o.out.length(), written.size, added.size, reshaped, resized, webp, moved, legacyIcons, skipped)
    }

    private fun write(tmp: File, info: ByteArray, written: List<Out>, entryPoints: Map<String, List<String>>?, packData: LibraryZip.PackData?) {
        ZipOutputStream(BufferedOutputStream(tmp.outputStream())).use { z ->
            z.setLevel(Deflater.BEST_COMPRESSION)
            z.putNextEntry(ZipEntry(LibraryZip.INFO))
            z.write(info)
            z.closeEntry()
            if (entryPoints != null) {
                z.putNextEntry(ZipEntry(LibraryZip.ENTRY_POINTS))
                z.write(LibraryZip.entryPointsJson(entryPoints).toByteArray())
                z.closeEntry()
            }
            if (packData != null) {
                z.putNextEntry(ZipEntry(LibraryZip.PACK_DATA))
                z.write(LibraryZip.packDataJson(packData).toByteArray())
                z.closeEntry()
            }
            // (A PNG deflated again gains nothing: stored as it is.)
            for (out in written) {
                z.putNextEntry(ZipEntry(out.path).apply {
                    method = ZipEntry.STORED
                    size = out.bytes.size.toLong()
                    compressedSize = size
                    crc = CRC32().apply { update(out.bytes) }.value
                })
                z.write(out.bytes)
                z.closeEntry()
            }
        }
    }

    private sealed interface Picture {
        class Done(val bytes: ByteArray, val reshaped: Boolean = false, val resized: Boolean = false, val webp: Boolean = false) : Picture
        class Skip(val why: String) : Picture
    }

    /** One image as it goes into the zip, or why it is left out (as HomeTint would leave it out). */
    private fun picture(img: Library.Image): Picture {
        if (img.size > LibraryZip.MAX_ENTRY_BYTES) return Picture.Skip(Msg.t("larger than 2 MB", "超过 2 MB"))
        val bytes = img.read()
        val (w, h) = ImageHeader.size(bytes) ?: return Picture.Skip(Msg.t("not a PNG or WebP picture", "不是 PNG 或 WebP 图片"))
        if (w > LibraryZip.MAX_IMAGE_SIDE || h > LibraryZip.MAX_IMAGE_SIDE || w < LibraryZip.MIN_IMAGE_SIDE || h < LibraryZip.MIN_IMAGE_SIDE)
            return Picture.Skip(Msg.t("${w}×$h is outside 16–4096 px", "${w}×$h 不在 16–4096 px 范围内"))
        // WebP: the JDK can't decode it, so it goes in as it is.
        if (Pictures.isWebp(bytes)) return Picture.Done(bytes, webp = true)
        var p = Pictures.decode(bytes) ?: return Picture.Skip(Msg.t("the PNG can't be decoded", "PNG 无法解码"))
        var reshaped = false
        var resized = false
        if (!o.lossless) when (img.kind) {
            LibraryZip.Kind.MONO, LibraryZip.Kind.MONO_DAY, LibraryZip.Kind.MONO_CLOCK -> if (p.square && p.hasTransparency()) {
                // (Opaque or not square: HomeTint generates a shape from the picture, so it stays as drawn.)
                // (Counted when a visible pixel wasn't white: colours under full transparency were never seen.)
                if (p.argb.any { (it ushr 24) != 0 && (it and 0xffffff) != 0xffffff }) reshaped = true
                p = Pictures.shapeOnly(p)
                if (p.width > Pictures.MONO_MAX) { p = Pictures.fit(p, Pictures.MONO_MAX); resized = true }
            }
            LibraryZip.Kind.COLOR, LibraryZip.Kind.DAY, LibraryZip.Kind.LAYER, LibraryZip.Kind.CLOCK, LibraryZip.Kind.DATE_BACKGROUND -> if (!p.square || p.width > Pictures.COLOR_MAX) {
                p = Pictures.fit(p, minOf(Pictures.COLOR_MAX, maxOf(p.width, p.height)))
                resized = true
            }
            // (The fallback's pictures are laid over each other as drawn: left as they are.)
            LibraryZip.Kind.COVER, LibraryZip.Kind.FALLBACK -> {}
        }
        val encoded = PngCompress.encode(p.width, p.height, p.argb, o.thorough)
        // Lossless and already smaller as it was (rare): kept, the pixels are the same either way.
        val out = if (!reshaped && !resized && !p.bitDepth16 && bytes.size <= encoded.size) bytes else encoded
        return Picture.Done(out, reshaped, resized)
    }

    /**
     * [out]'s path in package-folder form when its name says its app another way and that path is free; [redraw]: the
     * library has no info file yet (System redraw's layout).
     */
    private fun tidy(out: Out, redraw: Boolean, used: Set<String>): String {
        if (out.kind != LibraryZip.Kind.MONO) return out.path
        val item = LibraryZip.Item(out.path, out.path, out.kind)
        val ext = out.path.substringAfterLast('.').lowercase()
        if (redraw && (LibraryZip.colorTarget(out.path) != null || out.path == "cover.png" || out.path == "cover.webp")) {
            // Without an info file "<package>/icon.png" (and "cover.png") is a Monet icon matching nothing: with the info
            // file added it would turn into a colour icon (a cover), so it moves to "icons/" (a Monet icon to pick by hand).
            val p = "icons/" + out.path.replace('/', '-')
            return if (p !in used) p else out.path
        }
        if (LibraryZip.target(item) != null) return out.path
        val app = LibraryZip.appOf(item) ?: return out.path
        val pkg = app.substringBefore('/')
        val act = app.substringAfter('/', "")
        val p = if (act.isEmpty()) "$pkg/monochrome.$ext" else "$pkg/${act}_monochrome.$ext"
        return if (p !in used && Safe.zipPath(p) != null) p else out.path
    }

    /** The info file: the given one with every field kept as written (own "x-" fields too), [aliases] in order. */
    private fun infoJson(aliases: Map<String, String>): ByteArray {
        val m = LinkedHashMap<String, Any?>()
        val given = lib.infoJson
        if (given != null) m.putAll(given)
        if (given?.get("format") == null) m["format"] = LibraryZip.FORMAT
        if (given == null) {
            val name = o.name ?: lib.source.canonicalFile.let { if (lib.isZip) it.nameWithoutExtension else it.name }
            m["name"] = name
        } else if (o.name != null) m["name"] = o.name
        // ("format" first, as people read it.)
        val ordered = LinkedHashMap<String, Any?>()
        ordered["format"] = m.remove("format")
        ordered.putAll(m)
        if (aliases.isNotEmpty()) ordered["aliases"] = java.util.TreeMap(aliases) else ordered.remove("aliases")
        return Json.write(ordered).toByteArray()
    }

    /** Reads the written zip back as HomeTint does and checks every app gets exactly the icons that went in. */
    private fun verify(placed: List<Out>, aliases: Map<String, String>) {
        val want = HashMap<String, String>()
        fun add(map: HashMap<String, String>, app: String, kind: LibraryZip.Kind, key: String) { map.putIfAbsent("${kind.name}:$app", key) }
        val byPath = placed.associateBy { it.path }
        for (out in placed) {
            if (out.kind == LibraryZip.Kind.COVER) continue
            // (What it keeps of an icon pack by its paths: written as it is.)
            if (out.kind.extra) { add(want, out.path, out.kind, out.key); continue }
            val app = LibraryZip.appOf(LibraryZip.Item(out.path, out.path, out.kind)) ?: continue
            add(want, app, out.kind, out.key)
        }
        // (What aliases add, with the same rule, over the pictures as they went in.)
        val scanIn = LibraryZip.Scan("", lib.info.copy(aliases = aliases), placed.filter { it.kind == LibraryZip.Kind.MONO || it.kind == LibraryZip.Kind.COLOR }.map { LibraryZip.Item(it.path, it.path, it.kind) })
        for ((alias, item) in LibraryZip.aliased(scanIn)) add(want, alias, item.kind, byPath.getValue(item.path).key)

        val got = HashMap<String, String>()
        LibraryZip.open(o.out).use { z ->
            val scan = LibraryZip.scan(z) { e -> z.getInputStream(e).use(ImageHeader::usable) }
            val bytes = HashMap<String, String>()
            fun key(item: LibraryZip.Item) = bytes.getOrPut(item.raw) { Pictures.sha256(z.getInputStream(z.getEntry(item.raw)).use { it.readBytes() }) }
            for (item in scan.items) {
                if (item.kind == LibraryZip.Kind.COVER) continue
                if (item.kind.extra) { add(got, item.path, item.kind, key(item)); continue }
                val app = LibraryZip.appOf(item) ?: continue
                add(got, app, item.kind, key(item))
            }
            for ((alias, item) in LibraryZip.aliased(scan)) add(got, alias, item.kind, key(item))
        }
        if (want != got) {
            val missing = (want.keys - got.keys) + want.keys.filter { it in got && got[it] != want[it] }
            throw IllegalStateException("verification failed: ${missing.take(5)}")
        }
    }
}
