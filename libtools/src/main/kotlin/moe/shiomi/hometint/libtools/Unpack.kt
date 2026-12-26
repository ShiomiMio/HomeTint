// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.libtools

import java.io.File
import java.security.SecureRandom
import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe

/**
 * A library zip as a folder to edit: its info file (written readably) and images, from the library's top. With
 * [expandAliases] every alias becomes copies of its app's files under the alias's own names (the plain layout, one
 * folder per app): its icons, their adaptive layers, and its calendars, clock (with its entry in the pack data file)
 * and calendar background where the alias has none of its own (§4.3); the info file loses "aliases". `pack` writes
 * them again.
 */
object Unpack {
    /** [clocksLeft]: aliases' clocks not written out, the pack data file naming at most [LibraryZip.MAX_CLOCKS]. */
    class Result(val files: Int, val expanded: Int, val clocksLeft: Int = 0)

    /** Most bytes of one file unpacked, and of all of them (as the community server takes a library zip). */
    private const val MAX_FILE_BYTES = 64L shl 20
    private const val MAX_TOTAL_BYTES = 512L shl 20

    /** Most bytes with aliases written out: a small zip can name one app's pictures 20,000 times. */
    private const val MAX_EXPANDED_BYTES = 2L shl 30

    fun run(lib: Library, dest: File, expandAliases: Boolean, force: Boolean): Result {
        if (!lib.isZip) throw UserError(Msg.t("unpack takes a zip", "unpack 需要一个 zip 文件"))
        if (lib.escaping.isNotEmpty() || lib.duplicates.isNotEmpty())
            throw UserError(Msg.t("This zip has entries outside the archive or named twice: HomeTint refuses it, and so does unpack", "这个压缩包有指向外部或重名的条目：HomeTint 会拒绝它，unpack 也不会解压"))
        if (dest.isFile) throw UserError(Msg.t("$dest is a file, not a folder", "$dest 是文件，不是文件夹"))
        if (dest.exists() && (dest.listFiles()?.isNotEmpty() == true) && !force)
            throw UserError(Msg.t("$dest is not empty (use --force to write into it)", "$dest 不是空文件夹（加 --force 写入）"))
        dest.mkdirs()
        val root = dest.canonicalFile
        val written = HashMap<File, String>()
        fun badName(path: String) = UserError(Msg.t("$path can't be a file name on this system: rename it in the zip, or unpack on another system", "$path 不能在这个系统上用作文件名：请在压缩包里改名，或在其他系统上解压"))
        /** The file for [path], taken by it from now on. */
        fun place(path: String): File {
            val f = try {
                // (Paths were checked already; this keeps every write inside the folder whatever happens: "NUL" is a
                // device on Windows.)
                File(root, path).canonicalFile.takeIf { it.toPath().startsWith(root.toPath()) }
            } catch (_: Exception) {
                // (A name a zip allows but this system's files don't, e.g. "a:b.png" or a trailing dot on Windows.)
                null
            } ?: throw badName(path)
            // (Names that differ only in case are one file where case doesn't count, as on Windows and macOS. The same name
            // again is the pack data file written anew.)
            written.put(f, path)?.takeIf { it != path }?.let { other ->
                throw UserError(Msg.t("$path and $other are the same file on this system (names differ only in case): rename one in the zip", "$path 和 $other 在这个系统上是同一个文件（名称只有大小写不同）：请在压缩包里改掉其中一个"))
            }
            return f
        }
        fun write(path: String, bytes: ByteArray) {
            val f = place(path)
            f.parentFile.mkdirs()
            f.writeBytes(bytes)
        }
        /** Written in this run ([dest] may hold files of an earlier one, which --force replaces). */
        fun has(path: String) = File(root, path).canonicalFile in written
        var total = 0L
        val info = lib.infoJson?.let { LinkedHashMap(it) }
        // (What `check` names as misspelt pictures (".iconback.png"…) comes out too, to be renamed; system litter doesn't.)
        val hidden = lib.ignored.filter { it.hidden }.mapTo(HashSet()) { it.path }
        val take = LinkedHashMap<String, Entry>()
        // Every file of the library from its top (images, and READMEs or licences kept beside them), not system litter.
        for (e in lib.entries) {
            if (!e.name.startsWith(lib.base) || e.name == lib.base + LibraryZip.INFO) continue
            val path = Safe.zipPath(e.name.removePrefix(lib.base)) ?: continue
            val file = path.substringAfterLast('/')
            // (An icon pack's calendars and fallback, and colour icons to pick by hand, start with "." too, §2.4, §2.6: kept.)
            val extra = LibraryZip.kind(path, lib.described) != null
            if (path.contains("__MACOSX") || (file.startsWith(".") && !extra && (path in hidden || file.startsWith("._")))) continue
            // (Sizes as the zip says them, which reading holds it to: nothing larger than a reader takes is unpacked.)
            if (e.size !in 0..MAX_FILE_BYTES) throw UserError(Msg.t("$path unpacks to more than ${MAX_FILE_BYTES shr 20} MB: not a library's file", "$path 解压后超过 ${MAX_FILE_BYTES shr 20} MB：不是图标库的文件"))
            total += e.size
            if (total > MAX_TOTAL_BYTES) throw UserError(Msg.t("The zip unpacks to more than ${MAX_TOTAL_BYTES shr 20} MB: not a library", "压缩包解压后超过 ${MAX_TOTAL_BYTES shr 20} MB：不是图标库"))
            take[path] = e
        }
        // (Every name first, then the files: a name that can't be stops it before anything is written.)
        for (path in take.keys) place(path)
        for ((path, e) in take) write(path, e.read())
        var files = take.size
        var expanded = 0
        fun writeOut(path: String, from: Library.Image) {
            total += from.size
            if (total > MAX_EXPANDED_BYTES) throw UserError(Msg.t("With its aliases written out the library takes more than ${MAX_EXPANDED_BYTES shr 30} GB: not a library",
                "写出别名后图标库超过 ${MAX_EXPANDED_BYTES shr 30} GB：不是图标库"))
            write(path, from.read())
            expanded++
        }
        var clocksLeft = 0
        var packData: String? = null
        if (expandAliases && lib.info.aliases.isNotEmpty() && info != null) {
            val data = lib.packData?.takeIf { it.size <= LibraryZip.MAX_PACK_DATA_BYTES }?.let { LibraryZip.packData(it.read()) } ?: LibraryZip.PackData()
            val scan = LibraryZip.Scan(lib.base, lib.info, lib.images.map { it.item }, packData = data)
            val byPath = lib.images.associateBy { it.path }
            fun copy(path: String?, from: LibraryZip.Item) {
                if (path == null || Safe.zipPath(path) == null || has(path)) return
                writeOut(path, byPath.getValue(from.path))
            }
            val layered = LibraryZip.layered(scan).associateBy { it.icon }
            val darks = LibraryZip.darks(scan)
            /** The dark picture of [from] (§2.12) beside its copy at [path]. */
            fun copyDark(path: String, from: LibraryZip.Item) {
                darks[from]?.let { d -> copy(LibraryZip.darkPath(path, d.path.substringAfterLast('.')), d) }
            }
            /** [from], a calendar's or a clock's picture, for [target] as [name], with its dark one. */
            fun copyExtra(target: String, name: String, from: LibraryZip.Item) {
                val path = LibraryZip.appExtraPath(target, name + "." + from.path.substringAfterLast('.')) ?: return
                copy(path, from)
                copyDark(path, from)
            }
            for ((alias, item) in LibraryZip.aliased(scan)) {
                val ext = item.path.substringAfterLast('.')
                val suffix = if (item.kind == LibraryZip.Kind.COLOR) "icon" else "monochrome"
                val pkg = alias.substringBefore('/')
                val act = alias.substringAfter('/', "")
                val path = if (act.isEmpty()) "$pkg/$suffix.$ext" else "$pkg/${act}_$suffix.$ext"
                if (Safe.zipPath(path) == null || has(path)) continue
                writeOut(path, byPath.getValue(item.path))
                // (Its dark picture and layers beside its copy, each keeping its own extension.)
                copyDark(path, item)
                val l = layered[item] ?: continue
                val (fg, bg) = LibraryZip.layerPaths("$pkg/" + path.substringAfter('/').substringBeforeLast('.') + ".png") ?: continue
                l.foreground?.let { copy(fg.removeSuffix(".png") + "." + it.path.substringAfterLast('.'), it) }
                l.background?.let { copy(bg.removeSuffix(".png") + "." + it.path.substringAfterLast('.'), it) }
            }
            // What an alias takes of its app besides icons (LibraryZip.calendars and the rest list it under the alias).
            val aliases = lib.info.aliases.keys
            for (mono in listOf(false, true)) for (c in LibraryZip.calendars(scan, mono)) {
                if (c.target !in aliases || LibraryZip.dayOf(c.days[0].path, mono)?.first == c.target) continue
                c.days.forEachIndexed { i, d -> copyExtra(c.target, (if (mono) "monochrome_" else "icon_") + "${i + 1}", d) }
            }
            val clocks = LinkedHashMap(data.clocks)
            for (c in LibraryZip.clocks(scan)) {
                // (An alias's own clock has its own layers; one taken from its app has the app's.)
                val first = (c.layers + c.monoLayers).first().second
                if (c.target !in aliases || LibraryZip.clockOf(first.path)?.target == c.target) continue
                // (The pack data file names at most 64 clocks: the rest stay with their aliases' apps.)
                if (c.target !in clocks && clocks.size >= LibraryZip.MAX_CLOCKS) { clocksLeft++; continue }
                c.layers.forEachIndexed { i, (_, item) -> copyExtra(c.target, "clock_${i + 1}", item) }
                c.monoLayers.forEachIndexed { i, (_, item) -> copyExtra(c.target, "clock_mono_${i + 1}", item) }
                clocks[c.target] = c.clock
            }
            if (clocks.size > data.clocks.size) packData = pretty(Json.parse(LibraryZip.packDataJson(data.copy(clocks = clocks)).toByteArray())) + "\n"
            for ((t, item) in LibraryZip.dateBackgrounds(scan)) {
                if (t !in aliases || LibraryZip.dateBackgroundOf(item.path) == t) continue
                copyExtra(t, "calendar_background", item)
            }
            for ((t, pictures) in LibraryZip.dynamicPictures(scan)) {
                // (An alias of one of its entry points gives a package its app's dynamic pictures too: §2.11.)
                if (t !in aliases && aliases.none { it.substringBefore('/') == t }) continue
                for ((name, item) in pictures) {
                    if (LibraryZip.dynamicOf(item.path)?.target == t) continue
                    copy(LibraryZip.appExtraPath(t, "dynamic_$name." + item.path.substringAfterLast('.')), item)
                }
            }
            info.remove("aliases")
        }
        packData?.let { write(LibraryZip.PACK_DATA, it.toByteArray()) }
        val rawInfo = lib.infoBytes ?: lib.entries.firstOrNull { it.name == lib.base + LibraryZip.INFO }?.let { it.read() }
        if (info != null) {
            write(LibraryZip.INFO, (pretty(info) + "\n").toByteArray())
            files++
        } else if (rawInfo != null) {
            // (An info file HomeTint can't read, too large or not JSON, as it is: the folder stays a library to fix.)
            write(LibraryZip.INFO, rawInfo)
            files++
        }
        return Result(files, expanded, clocksLeft)
    }

    /** JSON for people to edit: two spaces a level, one field a line. */
    fun pretty(v: Any?, indent: String = ""): String = when (v) {
        is Map<*, *> -> if (v.isEmpty()) "{}" else v.entries.joinToString(",\n", "{\n", "\n$indent}") { (k, x) ->
            "$indent  " + Json.write(k.toString()) + ": " + pretty(x, "$indent  ")
        }
        is List<*> -> if (v.isEmpty()) "[]" else v.joinToString(",\n", "[\n", "\n$indent]") { "$indent  " + pretty(it, "$indent  ") }
        else -> Json.write(v)
    }
}

/** A new library folder: its info file to fill in, and where the icons go. */
object Init {
    fun run(dest: File, name: String?, author: String?, id: String?, force: Boolean) {
        val info = File(dest, LibraryZip.INFO)
        if (dest.isFile) throw UserError(Msg.t("$dest is a file, not a folder", "$dest 是文件，不是文件夹"))
        if (info.exists() && !force) throw UserError(Msg.t("$info exists (use --force to replace it)", "$info 已存在（加 --force 覆盖）"))
        if (id != null && Safe.libraryId(id) == null) throw UserError(Msg.t("--id: 3–100 letters, digits, . _ - (e.g. io.github.you.icons)", "--id：3–100 个字母、数字、. _ -（例如 io.github.你的名字.图标库名）"))
        dest.mkdirs()
        val m = LinkedHashMap<String, Any?>()
        m["format"] = LibraryZip.FORMAT
        m["name"] = name ?: dest.canonicalFile.name
        m["id"] = id ?: ("hometint-" + ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) })
        m["author"] = author ?: ""
        m["description"] = ""
        m["version"] = "1.0"
        m["license"] = ""
        info.writeText(Unpack.pretty(m) + "\n")
        File(dest, "icons").mkdirs()
    }
}
