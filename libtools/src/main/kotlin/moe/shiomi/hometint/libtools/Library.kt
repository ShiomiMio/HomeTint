// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.libtools

import java.io.File
import java.util.Locale
import java.util.zip.ZipFile
import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.LibraryInfo
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe

/** Messages in English, or in Chinese when the system speaks it (or `--lang zh`). */
object Msg {
    var zh = Locale.getDefault().language == "zh"
    /** Traditional Chinese wanted (Taiwan, Hong Kong, Macau, or "--lang zh-Hant"): only the guide's link differs. */
    var hant = Locale.getDefault().let { it.script == "Hant" || it.country in setOf("TW", "HK", "MO") }
    /** A Japanese system, no "--lang": English messages, the Japanese guide. */
    var ja = Locale.getDefault().language == "ja"
    fun t(en: String, zh: String) = if (this.zh) zh else en
}

/** One file of a library as given: its name with "/" (as in the zip, or from the folder's top), its size, how to read it. */
class Entry(val name: String, val size: Long, val read: () -> ByteArray)

/**
 * A library to work on, read from a folder or a zip into the same shape and classified exactly as HomeTint's reader
 * classifies a zip ([LibraryZip.scan]): the top folder, the info file, each image's path and kind, and what is left out.
 */
class Library(
    /** The folder or zip it came from. */
    val source: File,
    val isZip: Boolean,
    /** Every file, by its name with "/" (the zip's or the folder's). */
    val entries: List<Entry>,
    /** Names a zip refuses outright: outside the archive, or given twice. */
    val escaping: List<String>,
    val duplicates: List<String>,
    /** "<folder>/" when everything is in one folder with the info file in it (HomeTint reads that folder as the top). */
    val base: String,
    val infoBytes: ByteArray?,
    /** The info file as JSON (null: none, or not a JSON object). */
    val infoJson: Map<String, Any?>?,
    val info: LibraryInfo,
    val images: List<Image>,
    /** Files that are not part of the library, and why. */
    val ignored: List<Ignored>,
    /** Images past the reader's [LibraryZip.MAX_ENTRIES] icons or [LibraryZip.MAX_EXTRA_ENTRIES] other pictures (not read at all). */
    val overLimit: Int,
    /** The entry points file (§2.5), if there is one. */
    val entryPoints: Entry? = null,
    /** The pack data file (§2.10), if there is one. */
    val packData: Entry? = null,
) : java.io.Closeable {
    /** The open zip its entries are read from (null for a folder). */
    internal var zip: ZipFile? = null

    /** Lets go of the zip (a zip stays open while it is read; Windows can't replace or delete an open file). */
    override fun close() {
        zip?.close()
        zip = null
    }

    /** An image of the library: its path from the top, its kind, its size, its bytes. */
    class Image(val path: String, val kind: LibraryZip.Kind, val size: Long, val read: () -> ByteArray) {
        val item get() = LibraryZip.Item(path, path, kind)
    }

    /** The library has an info file (else it is read in System redraw's layout: Monet icons only). */
    val described get() = infoBytes != null || info.broken

    /** A file left out: [harmless] (a README, a licence, a work file: nothing meant as an icon), [hidden] (system litter). */
    class Ignored(val path: String, val why: String, val harmless: Boolean = false, val hidden: Boolean = false, val side: Boolean = false)

    companion object {
        /** Files in a folder that are clearly not meant to be part of the library (said once, not listed). */
        private val SIDE_FILES = Regex("(?i)^(readme|license|licence|notice|changelog|copying)(\\..*)?$")

        /** Picture formats HomeTint doesn't read: an icon in one of them is worth a warning (convert it to PNG). */
        private val OTHER_PICTURES = setOf("jpg", "jpeg", "gif", "bmp", "svg", "avif", "heic", "heif", "tif", "tiff", "ico", "psd", "ai", "xcf", "kra")

        /** Why the picture [file] at [path], named with a leading "." but as none of §2.1's files, isn't read. */
        private fun dotName(path: String, file: String): String {
            val stem = file.substringBeforeLast('.')
            val dir = path.split('/').let { it.getOrNull(it.size - 2) }
            val day = Regex("(?:^\\.|_)(?:icon_(\\d+)(?:_dark)?|monochrome_(\\d+))$").find(stem)?.groupValues?.get(1)
            return when {
                stem == ".iconback" -> Msg.t("back plates are numbered: .iconback_1.png", "底板需要编号：.iconback_1.png")
                day != null && day.startsWith("0") -> Msg.t("day numbers have no leading zero: .icon_1.png to .icon_31.png", "日期没有前导零：.icon_1.png 到 .icon_31.png")
                day != null && day.toIntOrNull() !in 1..LibraryZip.DAYS -> Msg.t("days go from 1 to 31", "日期从 1 到 31")
                day != null -> Msg.t("day icons go in their app's package folder: <package>/.icon_$day.png", "日期图标要放在对应应用的包名文件夹中：<包名>/.icon_$day.png")
                dir != null && Safe.isPackage(dir) && stem.endsWith("_monochrome") ->
                    Msg.t("an entry point's icon has no leading \".\" and names the full class: <package>/com.example.app.MainActivity_monochrome.png",
                        "入口的图标名称前面没有“.”，并且要写完整类名：<包名>/com.example.app.MainActivity_monochrome.png")
                else -> Msg.t("named with a leading \".\" but none of the names of Library format §2.1", "名称以“.”开头，但不是图标库格式 §2.1 中的任何一种")
            }
        }

        /**
         * [file] (a folder or a zip) as a library. [limits] false: every image, also those past the reader's limits (for
         * `pack`, which may bring a library within them: icons many apps share are one picture in its zip).
         */
        fun open(file: File, limits: Boolean = true): Library {
            if (!file.exists()) throw UserError(Msg.t("Not found: $file", "找不到：$file"))
            return if (file.isDirectory) folder(file, limits) else zip(file, limits)
        }

        private fun folder(dir: File, limits: Boolean): Library {
            val root = dir.canonicalFile
            // (Hidden folders such as .git or .github are never part of a library: a repository can be checked as it is.)
            val entries = root.walkTopDown()
                .onEnter { it == root || (!it.name.startsWith(".") && !java.nio.file.Files.isSymbolicLink(it.toPath())) }
                .filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) }
                .map { f -> Entry(f.relativeTo(root).invariantSeparatorsPath, f.length()) { f.readBytes() } }
                .sortedBy { it.name }
                .toList()
            return classify(dir, false, entries, emptyList(), emptyList(), limits)
        }

        private fun notUtf8(file: File) = UserError(Msg.t("File names in $file aren't UTF-8, so HomeTint can't read this zip: zip it again with 7-Zip, or `pack` the folder",
            "$file 中的文件名不是 UTF-8，HomeTint 无法读取这个压缩包：请用 7-Zip 重新压缩，或用 `pack` 打包文件夹"))

        /** Why the zip can't be opened: what [e] says of an entry Java has no way to read, else that it is no zip. */
        private fun notReadable(file: File, e: java.io.IOException): UserError {
            val why = e.message.orEmpty()
            return when {
                "encrypted" in why -> UserError(Msg.t("$file is password-protected: zip it again without a password", "$file 有密码保护：请重新压缩，不要设置密码"))
                "compression method" in why -> UserError(Msg.t("$file uses a compression method HomeTint can't read: zip it again with Deflate", "$file 使用了 HomeTint 无法读取的压缩方法：请用 Deflate 重新压缩"))
                else -> UserError(Msg.t("Not a zip file or a folder: $file", "不是 zip 文件或文件夹：$file"))
            }
        }

        private fun zip(file: File, limits: Boolean): Library {
            val z = try {
                ZipFile(file)
            } catch (e: java.util.zip.ZipException) {
                // (Java 16 and later refuse names that aren't UTF-8 here, before any entry is read.)
                if (e.message?.contains("bad entry name") == true) throw notUtf8(file)
                throw notReadable(file, e)
            } catch (e: java.io.IOException) {
                throw notReadable(file, e)
            }
            // (Asked while it is open: a closed zip doesn't say.)
            val count = z.size()
            if (count > LibraryZip.MAX_ZIP_ENTRIES) {
                z.close()
                throw UserError(Msg.t("$file has $count entries, over ${LibraryZip.MAX_ZIP_ENTRIES}: HomeTint and the community server refuse it",
                    "$file 有 $count 个条目，超过 ${LibraryZip.MAX_ZIP_ENTRIES}：HomeTint 和社区服务器都会拒绝它"))
            }
            val escaping = ArrayList<String>()
            val duplicates = ArrayList<String>()
            val seen = HashSet<String>()
            val entries = ArrayList<Entry>()
            try {
                for (e in z.entries()) {
                    if (Safe.escapes(e.name)) escaping += e.name
                    val name = e.name.replace('\\', '/')
                    if (!seen.add(name)) duplicates += e.name
                    if (e.isDirectory) continue
                    // (Read no further than the zip says it unpacks to: a zip may say less than it holds.)
                    val max = if (e.size in 0..Int.MAX_VALUE.toLong()) e.size.toInt() else LibraryZip.MAX_ENTRY_BYTES
                    entries += Entry(name, e.size) {
                        val bytes = try {
                            z.getInputStream(e).use { LibraryZip.readLimited(it, max) }
                        } catch (_: java.io.IOException) {
                            throw DamagedError(Msg.t("$name in $file is damaged: it can't be unpacked", "$file 中的 $name 已损坏，无法解压"))
                        }
                        bytes ?: throw UserError(Msg.t("$name in $file unpacks to more than the zip says", "$file 中的 $name 解压后比压缩包标明的大"))
                    }
                }
            } catch (e: IllegalArgumentException) {
                // (Names in a local code page, as Windows' own "compressed folder" may write them: not UTF-8, unreadable.)
                throw notUtf8(file)
            }
            return classify(file, true, entries, escaping, duplicates, limits).also { it.zip = z }
        }

        /** "<folder>/" by the zip reader's rule ([LibraryZip.baseFolder]), for names with "/". */
        fun baseFolder(names: Collection<String>): String {
            if (LibraryZip.INFO in names) return ""
            var folder: String? = null
            for (name in names) {
                val first = name.substringBefore('/', "")
                if (first.isEmpty()) return ""
                if (first == "__MACOSX") continue
                if (folder == null) folder = first else if (folder != first) return ""
            }
            val f = folder ?: return ""
            return if ("$f/${LibraryZip.INFO}" in names) "$f/" else ""
        }

        private fun classify(source: File, isZip: Boolean, entries: List<Entry>, escaping: List<String>, duplicates: List<String>, limits: Boolean): Library {
            val base = baseFolder(entries.map { it.name })
            val infoEntry = entries.firstOrNull { it.name == base + LibraryZip.INFO }
            val entryPoints = entries.firstOrNull { it.name == base + LibraryZip.ENTRY_POINTS }
            val packData = entries.firstOrNull { it.name == base + LibraryZip.PACK_DATA }
            val infoBytes = infoEntry?.takeIf { it.size <= LibraryZip.MAX_INFO_BYTES }?.read?.invoke()
            val infoJson = infoBytes?.let(Json::obj)
            val info = when {
                infoEntry == null -> LibraryInfo.PLAIN
                infoJson == null -> LibraryInfo.BROKEN
                else -> LibraryInfo.from(infoJson)
            }
            val images = ArrayList<Image>()
            val ignored = ArrayList<Ignored>()
            var count = 0
            var extraCount = 0
            var over = 0
            for (e in entries) {
                if (e === infoEntry || e === entryPoints || e === packData) continue
                // (As the reader: only __MACOSX can be outside the top folder, and that is left out below.)
                val rel = e.name.removePrefix(base)
                val path = Safe.zipPath(rel)
                if (path == null) {
                    ignored += Ignored(e.name, Msg.t("name not allowed (empty part, control character or longer than 240)", "名称不合规则（有空的路径段、控制字符或超过 240 个字符）"))
                    continue
                }
                val kind = LibraryZip.kind(path, infoEntry != null)
                if (kind == null) {
                    val file = path.substringAfterLast('/')
                    val ext = file.substringAfterLast('.', "").lowercase()
                    ignored += when {
                        // (A picture named with "." but none of the names of §2.1 is most likely a misspelt one: said, not hidden.)
                        file.startsWith(".") && !file.startsWith("._") && ext in setOf("png", "webp") && !path.contains("__MACOSX") -> Ignored(path, dotName(path, file))
                        path.contains("__MACOSX") || file.startsWith(".") -> Ignored(path, Msg.t("hidden or system file", "隐藏文件或系统文件"), hidden = true)
                        Regex("_\\d+x\\d+").containsMatchIn(file.substringBeforeLast('.')) -> Ignored(path, Msg.t("widget size variant (_2x2 etc.)", "小部件尺寸变体（_2x2 等）"))
                        ext in OTHER_PICTURES -> Ignored(path, Msg.t("HomeTint reads PNG and WebP only: convert it to PNG", "HomeTint 只读取 PNG 和 WebP：请转换为 PNG"))
                        SIDE_FILES.matches(file) -> Ignored(path, Msg.t("not an image (fine to keep)", "不是图片（保留也没关系）"), harmless = true, side = true)
                        else -> Ignored(path, Msg.t("not part of the library (fine to keep)", "不属于图标库（保留也没关系）"), harmless = true)
                    }
                    continue
                }
                if ((if (kind.extra) ++extraCount > LibraryZip.MAX_EXTRA_ENTRIES else ++count > LibraryZip.MAX_ENTRIES) && limits) {
                    over++
                    continue
                }
                images += Image(path, kind, e.size, e.read)
            }
            return Library(source, isZip, entries, escaping, duplicates, base, infoBytes, infoJson, info, images, ignored, over, entryPoints, packData)
        }
    }
}

/** A mistake in how the tool was called, or a file it can't use: said in one line, no stack trace. */
open class UserError(message: String) : Exception(message)

/** A file of a zip whose data is damaged: a picture is left out as HomeTint leaves it out, anything else stops the work. */
class DamagedError(message: String) : UserError(message)
