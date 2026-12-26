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
 * - apps whose icons, calendars, clock, calendar background and dynamic pictures are all the same as another app's written as aliases of
 *   it ([Dedupe], the app's export rule), without their own copies of those (an alias takes its app's, §4.3);
 * - System redraw's names ("com.example.png") moved into package folders, an info file added when there is none;
 * - entry points (§2.5) of packages the library has no icon for left out (nothing uses them);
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
        /** Pictures of aliases' calendars, clocks, calendar backgrounds and dynamic pictures left out: the same as their apps'. */
        val aliasExtras: Int = 0,
        /** Packages whose entry points were left out: the library has no icon for them. */
        val entryPointsDropped: Int = 0,
        /** READMEs, licences and the like kept beside the library (at most [MAX_SIDE_BYTES] each). */
        val sideFiles: Int = 0,
    )

    /** Most bytes of a picture `pack` reads: larger than readers take, as scaled down or compressed it may fit. */
    private val MAX_SOURCE_BYTES = 32L shl 20

    /** Most bytes of a README, licence or notice `pack` keeps. */
    private val MAX_SIDE_BYTES = 1L shl 20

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
            }.map { (img, f) ->
                val picture: Picture = f.get()
                img to picture
            }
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

        // The pack data file (§2.10) as it is read.
        val packDataIn = lib.packData?.takeIf { lib.described && it.size <= LibraryZip.MAX_PACK_DATA_BYTES }?.let { LibraryZip.packData(it.read()) }

        // Aliases: the app's rule; apps an alias already names keep their files (aliases don't chain).
        val existing = lib.info.aliases
        val pictures = placed.filter { it.kind == LibraryZip.Kind.MONO || it.kind == LibraryZip.Kind.COLOR }.map { Dedupe.Picture(it.path, it.kind == LibraryZip.Kind.COLOR, it.key) }
        // (An app that is already an alias and has files of its own too keeps them, and nothing is made an alias of it.)
        val candidates = pictures.filter { p -> Dedupe.appOf(p).let { it == null || it !in existing } }
        // (As many as the info file has room for beside what it holds already, and at most MAX_ALIASES in all.)
        val budget = LibraryZip.MAX_INFO_BYTES - infoJson(existing).size - 16
        val added = if (o.aliases) Dedupe.aliases(candidates, fixed = existing.values.toSet(), budget = budget, room = LibraryZip.MAX_ALIASES - existing.size,
            extras = Dedupe.extrasKeys(placed.filter { it.kind.extra }.map { LibraryZip.Item(it.path, it.path, it.kind) to it.key }, packDataIn)) else emptyMap()
        val keptPaths = Dedupe.kept(pictures, added).mapTo(HashSet()) { it.path }
        // What it keeps of an icon pack (§2.4, §2.7–§2.9): its own files, but a new alias's calendars, clock and calendar
        // background, the same as its app's (Dedupe made it an alias only then), which it takes from its app.
        fun aliasExtra(out: Out) = out.kind.extra && LibraryZip.extraAppOf(LibraryZip.Item(out.path, out.path, out.kind))?.let { it in added } == true
        val aliasExtras = placed.count(::aliasExtra)
        val written = placed.filter { it.kind == LibraryZip.Kind.COVER || (it.kind.extra && !aliasExtra(it)) || it.path in keptPaths }
            // (In the order read, cover first: where an app has two icons of one kind, readers take the same one as before.)
            .sortedBy { it.kind != LibraryZip.Kind.COVER }
        // (Readers would leave out what is past their limits. An icon counts as an alias too; the other pictures of apps
        // alike are in the zip once.)
        val icons = placed.count { !it.kind.extra }
        val others = written.count { it.kind.extra }
        if (icons > LibraryZip.MAX_ENTRIES) throw UserError(Msg.t("$icons icons, over ${LibraryZip.MAX_ENTRIES} (aliases count too): split the library", "共有 $icons 个图标，超过 ${LibraryZip.MAX_ENTRIES} 个（别名也计算在内）：请拆分图标库"))
        if (others > LibraryZip.MAX_EXTRA_ENTRIES) throw UserError(Msg.t("$others other pictures (layers, day icons…), over ${LibraryZip.MAX_EXTRA_ENTRIES}: split the library", "共有 $others 张其他图片（图层、日期图标等），超过 ${LibraryZip.MAX_EXTRA_ENTRIES} 张：请拆分图标库"))
        // The entry points file (§2.5) as it is read: its valid entries, compact, for the packages the library has icons
        // for (its own or an alias's).
        val packages = (placed.mapNotNull { LibraryZip.appOf(LibraryZip.Item(it.path, it.path, it.kind)) } + (existing + added).keys)
            .mapTo(HashSet()) { it.substringBefore('/') }
        val entryPointsAll = lib.entryPoints?.takeIf { lib.described && it.size <= LibraryZip.MAX_ENTRY_POINTS_BYTES }
            ?.let { LibraryZip.entryPoints(it.read()) }.orEmpty()
        val entryPoints = entryPointsAll.filterKeys { it in packages }.takeIf { it.isNotEmpty() }
        // The pack data file, its icons' paths following the icons (a path moved above, or an app's picture now an
        // alias's: the path of the same picture that stays), without a new alias's clock (it takes its app's).
        val packData = packDataIn?.let { d ->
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
                d.clocks - added.keys,
                d.calendarText,
            )
        }?.takeIf { !it.isEmpty }

        val info = infoJson(existing + added)
        // READMEs, licences, notices (§2: files readers leave alone): kept as they were, a licence's attribution with it.
        val side = lib.ignored.filter { it.side }.mapNotNull { i ->
            lib.entries.firstOrNull { it.name == lib.base + i.path }?.takeIf { it.size in 0..MAX_SIDE_BYTES }?.let { i.path to it.read() }
        }
        if (o.out.exists() && !o.force) throw UserError(Msg.t("${o.out} exists (use --force to replace it)", "${o.out} 已存在（加 --force 覆盖）"))
        o.out.absoluteFile.parentFile?.mkdirs()
        val tmp = File(o.out.absolutePath + ".part")
        // (Checked before it takes FILE's place: a file --force would replace stays as it was when the check fails.)
        try {
            write(tmp, info, written, entryPoints, packData, side)
            verify(tmp, placed, packDataIn ?: LibraryZip.PackData())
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
        val inputBytes = if (lib.isZip) lib.source.length() else lib.entries.sumOf { it.size }
        return Result(inputBytes, o.out.length(), written.size, added.size, reshaped, resized, webp, moved, legacyIcons, skipped,
            aliasExtras, entryPointsAll.size - (entryPoints?.size ?: 0), side.size)
    }

    private fun write(tmp: File, info: ByteArray, written: List<Out>, entryPoints: Map<String, List<String>>?, packData: LibraryZip.PackData?,
                      side: List<Pair<String, ByteArray>>) {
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
            for ((path, bytes) in side) {
                z.putNextEntry(ZipEntry(path))
                z.write(bytes)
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
        if (img.size > MAX_SOURCE_BYTES) return Picture.Skip(tooLarge())
        val bytes = try {
            img.read()
        } catch (_: DamagedError) {
            return Picture.Skip(Msg.t("damaged in the zip", "在压缩包中已损坏"))
        }
        val p = small(img, bytes)
        return if (p is Picture.Done && p.bytes.size > LibraryZip.MAX_ENTRY_BYTES) Picture.Skip(tooLarge()) else p
    }

    private fun tooLarge() = Msg.t("larger than 2 MB", "超过 2 MB")

    /** [bytes] of [img] in the form the zip holds it (see [Pack]). */
    private fun small(img: Library.Image, bytes: ByteArray): Picture {
        val (w, h) = ImageHeader.size(bytes) ?: return Picture.Skip(Msg.t("not a PNG or WebP picture", "不是 PNG 或 WebP 图片"))
        if (w > LibraryZip.MAX_IMAGE_SIDE || h > LibraryZip.MAX_IMAGE_SIDE || w < LibraryZip.MIN_IMAGE_SIDE || h < LibraryZip.MIN_IMAGE_SIDE)
            return Picture.Skip(Msg.t("${w}×$h is outside 16–4096 px", "${w}×$h 不在 16–4096 px 范围内"))
        // WebP: the JDK can't decode it, so it goes in as it is.
        if (Pictures.isWebp(bytes)) return Picture.Done(bytes, webp = true)
        var p = Pictures.decode(bytes) ?: return Picture.Skip(Msg.t("the PNG can't be decoded", "PNG 无法解码"))
        var reshaped = false
        var resized = false
        // (Colours made sRGB's already, or none left to make: a white shape.)
        var inSrgb = false
        if (!o.lossless) when (img.kind) {
            LibraryZip.Kind.MONO, LibraryZip.Kind.MONO_DAY, LibraryZip.Kind.MONO_CLOCK -> if (p.square && p.hasTransparency()) {
                // (Opaque or not square: HomeTint generates a shape from the picture, so it stays as drawn.)
                // (Counted when a visible pixel wasn't white: colours under full transparency were never seen.)
                if (p.argb.any { (it ushr 24) != 0 && (it and 0xffffff) != 0xffffff }) reshaped = true
                p = Pictures.shapeOnly(p)
                inSrgb = true
                if (p.width > Pictures.MONO_MAX) { p = Pictures.fit(p, Pictures.MONO_MAX); resized = true }
            }
            LibraryZip.Kind.COLOR, LibraryZip.Kind.DAY, LibraryZip.Kind.LAYER, LibraryZip.Kind.DARK, LibraryZip.Kind.CLOCK, LibraryZip.Kind.DATE_BACKGROUND,
            LibraryZip.Kind.DYNAMIC -> if (!p.square || p.width > Pictures.COLOR_MAX) {
                // (Drawn again without its colour profile: in sRGB first.)
                p = Pictures.fit(Pictures.inSrgb(bytes, p), minOf(Pictures.COLOR_MAX, maxOf(p.width, p.height)))
                inSrgb = true
                resized = true
            }
            // (The fallback's pictures are laid over each other as drawn: left as they are.)
            LibraryZip.Kind.COVER, LibraryZip.Kind.FALLBACK -> {}
        }
        // Unchanged with its own colour profile (a theme's Display P3 pictures): kept without its metadata, as written
        // again it would lose its colours; written again otherwise (16 bits a channel, reshaped), in sRGB.
        val profiled = PngCompress.hasColorProfile(bytes)
        if (profiled && !reshaped && !resized && !p.bitDepth16) return Picture.Done(PngCompress.stripped(bytes) ?: bytes)
        if (profiled && !inSrgb) p = Pictures.inSrgb(bytes, p)
        val encoded = PngCompress.encode(p.width, p.height, p.argb, o.thorough)
        // Lossless and already smaller as it was (rare): kept without its metadata, the pixels are the same either way.
        val kept = if (!reshaped && !resized && !p.bitDepth16) PngCompress.stripped(bytes) else null
        val out = if (kept != null && kept.size <= encoded.size) kept else encoded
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
            // (A name too long under "icons/" keeps its end, which says what it is.)
            val p = "icons/" + out.path.replace('/', '-').takeLast(Safe.MAX_ZIP_PATH - 6).trimStart('.', '-')
            return if (p !in used && Safe.zipPath(p) != null) p else out.path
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
        } else if (o.name != null) {
            m["name"] = o.name
            // (A translated name is the old one's: with it left, a phone in that language would go on showing that.)
            val translations = (m["translations"] as? Map<*, *>)?.mapValues { (_, t) -> if (t is Map<*, *>) t - "name" else t }
                ?.filterValues { it !is Map<*, *> || it.isNotEmpty() }
            if (translations != null) if (translations.isEmpty()) m.remove("translations") else m["translations"] = translations
        }
        // ("format" first, as people read it.)
        val ordered = LinkedHashMap<String, Any?>()
        ordered["format"] = m.remove("format")
        ordered.putAll(m)
        // (The aliases written before in their order, then the new ones: where a limit applies, readers keep the first.)
        if (aliases.isNotEmpty()) ordered["aliases"] = LinkedHashMap(aliases) else ordered.remove("aliases")
        return Json.write(ordered).toByteArray()
    }

    /**
     * Reads the written zip back as HomeTint does and checks every app gets exactly what went in: its icons, an icon for
     * no app at its path, the fallback's pictures, its adaptive icon's layers, its calendars, clock, calendar
     * background and dynamic pictures, aliases' included (an alias takes its app's icons, and its app's calendars,
     * clock, calendar background and dynamic pictures where it has none of its own).
     */
    private fun verify(zip: File, placed: List<Out>, packData: LibraryZip.PackData) {
        val byPath = placed.associateBy { it.path }
        val scanIn = LibraryZip.Scan("", lib.info, placed.map { LibraryZip.Item(it.path, it.path, it.kind) }, packData = packData)
        val want = readAs(scanIn) { byPath.getValue(it.path).key }
        val got = LibraryZip.open(zip).use { z ->
            val scan = LibraryZip.scan(z) { e -> z.getInputStream(e).use(ImageHeader::usable) }
            val bytes = HashMap<String, String>()
            readAs(scan) { item -> bytes.getOrPut(item.raw) { Pictures.sha256(z.getInputStream(z.getEntry(item.raw)).use { it.readBytes() }) } }
        }
        if (want != got) {
            val missing = (want.keys - got.keys) + (got.keys - want.keys) + want.keys.filter { it in got && got[it] != want[it] }
            throw IllegalStateException("verification failed: ${missing.take(5)}")
        }
    }

    /** What a reader gets of [scan], by app (or path, for what no app has) and part -> the picture's [key] (or the datum). */
    private fun readAs(scan: LibraryZip.Scan, key: (LibraryZip.Item) -> String): Map<String, String> {
        val m = HashMap<String, String>()
        fun add(k: String, v: String) { m.putIfAbsent(k, v) }
        fun app(item: LibraryZip.Item) = LibraryZip.appOf(item) ?: ("path:" + item.path)
        val icons = ArrayList<Pair<String, LibraryZip.Item>>()
        for (item in scan.items) if (item.kind == LibraryZip.Kind.MONO || item.kind == LibraryZip.Kind.COLOR) icons += app(item) to item
        icons += LibraryZip.aliased(scan)
        for ((a, item) in icons) add("${item.kind}:$a", key(item))
        for (item in scan.items) if (item.kind == LibraryZip.Kind.FALLBACK) add("fallback:${item.path}", key(item))
        // (An icon's layers go with it, to an alias too.)
        val layered = LibraryZip.layered(scan).associateBy { it.icon }
        for ((a, item) in icons) layered[item]?.let { l ->
            l.foreground?.let { add("foreground:$a", key(it)) }
            l.background?.let { add("background:$a", key(it)) }
        }
        // (Dark pictures go with what they are for, §2.12: an icon, a day, a clock's layer, a calendar's background.)
        val darks = LibraryZip.darks(scan)
        fun dark(k: String, item: LibraryZip.Item) { darks[item]?.let { add("dark:$k", key(it)) } }
        for ((a, item) in icons) dark(a, item)
        for (mono in listOf(false, true)) for (c in LibraryZip.calendars(scan, mono)) c.days.forEachIndexed { i, d ->
            add("day:$mono:${c.target}:${i + 1}", key(d))
            dark("day:${c.target}:${i + 1}", d)
        }
        for (c in LibraryZip.clocks(scan)) {
            add("clock:${c.target}", "${c.clock.hour}:${c.clock.minute}:${c.clock.second}")
            c.layers.forEachIndexed { i, (role, item) ->
                add("clock:${c.target}:$i", "$role:" + key(item))
                dark("clock:${c.target}:$i", item)
            }
            c.monoLayers.forEachIndexed { i, (role, item) -> add("clock_mono:${c.target}:$i", "$role:" + key(item)) }
        }
        for ((t, item) in LibraryZip.dateBackgrounds(scan)) {
            add("date:$t", key(item))
            dark("date:$t", item)
        }
        for ((t, pictures) in LibraryZip.dynamicPictures(scan)) for ((name, item) in pictures) add("dynamic:$t:$name", key(item))
        return m
    }
}
