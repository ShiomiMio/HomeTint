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
 * folder per app) and the info file loses "aliases"; `pack` writes them again.
 */
object Unpack {
    class Result(val files: Int, val expanded: Int)

    fun run(lib: Library, dest: File, expandAliases: Boolean, force: Boolean): Result {
        if (!lib.isZip) throw UserError(Msg.t("unpack takes a zip", "unpack 需要一个 zip 文件"))
        if (lib.escaping.isNotEmpty() || lib.duplicates.isNotEmpty())
            throw UserError(Msg.t("This zip has entries outside the archive or named twice: HomeTint refuses it, and so does unpack", "这个压缩包有指向外部或重名的条目：HomeTint 会拒绝它，unpack 也不会解压"))
        if (dest.isFile) throw UserError(Msg.t("$dest is a file, not a folder", "$dest 是文件，不是文件夹"))
        if (dest.exists() && (dest.listFiles()?.isNotEmpty() == true) && !force)
            throw UserError(Msg.t("$dest is not empty (use --force to write into it)", "$dest 不是空文件夹（加 --force 写入）"))
        dest.mkdirs()
        val root = dest.canonicalFile
        fun write(path: String, bytes: ByteArray) {
            val f = File(root, path).canonicalFile
            // (Paths were checked already; this keeps every write inside the folder whatever happens.)
            check(f.toPath().startsWith(root.toPath())) { "outside the folder: $path" }
            f.parentFile.mkdirs()
            f.writeBytes(bytes)
        }
        var files = 0
        val info = lib.infoJson?.let { LinkedHashMap(it) }
        // Every file of the library from its top (images, and READMEs or licences kept beside them), not system litter.
        for (e in lib.entries) {
            if (!e.name.startsWith(lib.base) || e.name == lib.base + LibraryZip.INFO) continue
            val path = Safe.zipPath(e.name.removePrefix(lib.base)) ?: continue
            val file = path.substringAfterLast('/')
            // (An icon pack's calendars and fallback start with "." too, §2.4: kept.)
            val extra = LibraryZip.kind(path, lib.described).let { it == LibraryZip.Kind.DAY || it == LibraryZip.Kind.FALLBACK }
            if (path.contains("__MACOSX") || (file.startsWith(".") && !extra)) continue
            write(path, e.read())
            files++
        }
        var expanded = 0
        if (expandAliases && lib.info.aliases.isNotEmpty() && info != null) {
            val scan = LibraryZip.Scan(lib.base, lib.info, lib.images.map { it.item })
            val byPath = lib.images.associateBy { it.path }
            for ((alias, item) in LibraryZip.aliased(scan)) {
                val ext = item.path.substringAfterLast('.')
                val suffix = if (item.kind == LibraryZip.Kind.COLOR) "icon" else "monochrome"
                val pkg = alias.substringBefore('/')
                val act = alias.substringAfter('/', "")
                val path = if (act.isEmpty()) "$pkg/$suffix.$ext" else "$pkg/${act}_$suffix.$ext"
                if (Safe.zipPath(path) == null || File(root, path).exists()) continue
                write(path, byPath.getValue(item.path).read())
                expanded++
            }
            info.remove("aliases")
        }
        if (info != null) {
            write(LibraryZip.INFO, (pretty(info) + "\n").toByteArray())
            files++
        } else if (lib.infoBytes != null) {
            write(LibraryZip.INFO, lib.infoBytes)
            files++
        }
        return Result(files, expanded)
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
