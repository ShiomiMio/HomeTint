// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.libtools

import java.io.File
import java.io.PrintStream
import java.util.Locale
import java.util.concurrent.ExecutionException
import kotlin.system.exitProcess
import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Limits
import moe.shiomi.hometint.format.SystemApps
import moe.shiomi.hometint.format.Versions

fun main(args: Array<String>) {
    exitProcess(Cli(System.out, System.err).run(args))
}

/**
 * `java -jar hometint-libtools.jar <command> …`: check, pack, unpack, init. Exit codes: 0 done (check: no errors),
 * 1 errors found or the work failed, 2 the command line itself is wrong.
 */
class Cli(private val out: PrintStream, private val err: PrintStream, private val interactive: Boolean = System.console() != null) {
    private class Args(val positional: List<String>, val flags: Set<String>, val values: Map<String, String>)

    private class UsageError(override val message: String) : Exception(message)

    private val version = Cli::class.java.`package`?.implementationVersion ?: "dev"

    private fun t(en: String, zh: String) = Msg.t(en, zh)

    /** [s] with control characters and those that change the text's direction as \uXXXX: a zip's names could steer the terminal. */
    private fun plain(s: String): String = if (s.none(::steers)) s else buildString {
        for (c in s) if (steers(c)) append("\\u%04X".format(c.code)) else append(c)
    }

    private fun steers(c: Char) = c.isISOControl() || c in '\u200E'..'\u200F' || c in '\u2028'..'\u202E' || c in '\u2066'..'\u2069'

    /** [v] as one line of JSON in ASCII alone: the same bytes whatever the console's encoding is (Windows' is not UTF-8). */
    private fun ascii(v: Any?): String = buildString {
        for (c in Json.write(v)) if (c.code < 0x7F) append(c) else append("\\u%04x".format(c.code))
    }

    /** "1 app", "2 apps" (English messages only). */
    private fun n(count: Number, one: String, many: String = one + "s") = "$count " + if (count.toLong() == 1L) one else many

    fun run(argv: Array<String>): Int {
        // (The language first: every message after it uses it.)
        val lang = argv.indexOf("--lang").takeIf { it >= 0 }?.let { argv.getOrNull(it + 1) }
            ?: argv.firstOrNull { it.startsWith("--lang=") }?.substringAfter('=')
        when (lang?.lowercase()) {
            null -> {}
            "zh", "zh-cn", "zh-hans" -> { Msg.zh = true; Msg.hant = false; Msg.ja = false }
            "zh-tw", "zh-hant" -> { Msg.zh = true; Msg.hant = true; Msg.ja = false }
            "en" -> { Msg.zh = false; Msg.ja = false }
            else -> return usage(t("--lang is en or zh", "--lang 只能是 en 或 zh"))
        }
        val command = argv.firstOrNull { !it.startsWith("-") && it != lang }
        return try {
            val rest = argv.toMutableList().apply { command?.let { remove(it) } }
            when (command) {
                null -> if ("--version" in argv) { out.println("$TOOL $version"); 0 } else { out.print(help(null)); if (argv.any { it == "-h" || it == "--help" }) 0 else 2 }
                "help" -> { out.print(help(rest.firstOrNull { !it.startsWith("-") && it != lang })); 0 }
                "check" -> check(parse(rest, CHECK_FLAGS, emptySet()))
                "pack" -> pack(parse(rest, PACK_FLAGS, setOf("-o", "--out", "--name")))
                "unpack" -> unpack(parse(rest, UNPACK_FLAGS, setOf("-o", "--out")))
                "init" -> init(parse(rest, INIT_FLAGS, setOf("--name", "--author", "--id")))
                "from-theme" -> fromTheme(parse(rest, FROM_THEME_FLAGS, setOf("-o", "--out")))
                "system-apps" -> systemApps(parse(rest, SYSTEM_APPS_FLAGS, emptySet()))
                "upgrade" -> upgrade(parse(rest, UPGRADE_FLAGS, setOf("-o", "--out", "--version")))
                "preview" -> preview(parse(rest, PREVIEW_FLAGS, setOf("-o", "--out")))
                else -> usage(t("Unknown command \"$command\"", "未知命令 \"$command\""))
            }
        } catch (e: UsageError) {
            usage(e.message, command)
        } catch (e: ExecutionException) {
            failed(e.cause ?: e)
        } catch (e: Exception) {
            failed(e)
        } catch (_: OutOfMemoryError) {
            err.println(t("Error: out of memory. Give Java more (java -Xmx4g -jar …), or check the input with `$TOOL check`.",
                "错误：内存不足。请给 Java 更多内存（java -Xmx4g -jar …），或先用 `$TOOL check` 检查输入。"))
            1
        } catch (e: StackOverflowError) {
            // (Its trace is a thousand lines of the same.)
            failed(e)
        }
    }

    private fun failed(e: Throwable): Int {
        if (e is UserError) {
            err.println(t("Error: ", "错误：") + plain(e.message.orEmpty()))
            return 1
        }
        if (e is java.io.IOException) {
            // (A folder that can't be written to, a full disk, a file in use: what the system says of it.)
            val why = if (e is java.nio.file.FileSystemException) e.file.orEmpty() + ": " + (e.reason ?: e.javaClass.simpleName) else e.message ?: e.javaClass.simpleName
            err.println(t("Error: can't read or write: ", "错误：无法读取或写入：") + plain(why))
            return 1
        }
        err.println(t("Failed: ", "失败：") + plain(e.message ?: e.javaClass.simpleName))
        err.println(t("This is a bug in the tool if the input looks fine: please report it with the line below.", "如果输入看起来没有问题，这是工具的缺陷：请附上下面这行反馈。"))
        err.println("  $TOOL $version · ${e.javaClass.name} · ${e.stackTrace.firstOrNull()}")
        return 1
    }

    private fun usage(message: String, command: String? = null): Int {
        err.println(t("Error: ", "错误：") + message)
        err.println(t("Run `$TOOL help${command?.let { " $it" } ?: ""}` for the options.", "运行 `$TOOL help${command?.let { " $it" } ?: ""}` 查看用法。"))
        return 2
    }

    private fun parse(rest: List<String>, flags: Set<String>, valued: Set<String>): Args {
        val positional = ArrayList<String>()
        val set = HashSet<String>()
        val values = HashMap<String, String>()
        var i = 0
        while (i < rest.size) {
            val a = rest[i++]
            val (key, inline) = if (a.startsWith("--") && '=' in a) a.substringBefore('=') to a.substringAfter('=') else a to null
            val switch = key in flags || key == "-h" || key == "--help"
            when {
                key == "--lang" -> if (inline == null) i++
                // (An option in the value's place: the value was forgotten. One that looks like it goes as --name=….)
                key in valued -> values[if (key == "--out") "-o" else key] = inline
                    ?: rest.getOrNull(i++)?.takeIf { it !in flags && it !in valued && it != "--help" && it != "--lang" } ?: throw UsageError(t("$key needs a value", "$key 需要一个值"))
                switch && inline != null -> throw UsageError(t("$key takes no value", "$key 不带值"))
                switch -> set += if (key == "-h") "--help" else key
                a.startsWith("-") && a.length > 1 -> throw UsageError(t("Unknown option $a", "未知选项 $a"))
                else -> positional += a
            }
        }
        return Args(positional, set, values)
    }

    private fun one(a: Args, what: String): File {
        if (a.positional.isEmpty()) throw UsageError(t("Which $what?", "请给出$what"))
        if (a.positional.size > 1) throw UsageError(t("One $what at a time (got ${a.positional.size})", "一次只能处理一个$what（给出了 ${a.positional.size} 个）"))
        return File(a.positional[0])
    }

    /** [dest] names a file to write: --force replaces a file, never a folder. */
    private fun notAFolder(dest: File) {
        if (dest.isDirectory) throw UserError(t("${dest.path} is a folder: name a file with -o", "${dest.path} 是文件夹：请用 -o 指定文件名"))
    }

    // ---- check ----

    private fun check(a: Args): Int {
        if ("--help" in a.flags) { out.print(help("check")); return 0 }
        val lib = Library.open(one(a, t("folder or zip", "文件夹或 zip")))
        val c = Check(lib, decodeImages = "--fast" !in a.flags).run()
        val strict = "--strict" in a.flags
        val failed = c.errors > 0 || (strict && c.warnings > 0)
        if ("--json" in a.flags) {
            out.println(ascii(checkJson(lib, c, "--list" in a.flags, failed)))
            return if (failed) 1 else 0
        }
        printSummary(lib, c)
        printFindings(c.findings, "--all" in a.flags, "--quiet" in a.flags)
        out.println()
        val notes = c.findings.size - c.errors - c.warnings
        out.println(t("Result: ${n(c.errors, "error")}, ${n(c.warnings, "warning")}, ${n(notes, "note")}.", "结果：${c.errors} 个错误，${c.warnings} 个警告，$notes 条提示。"))
        out.println(when {
            c.errors > 0 -> t("Fix the errors first: HomeTint refuses this library (or part of it).", "请先修正错误：HomeTint 会拒绝这个图标库（或其中一部分）。")
            c.warnings > 0 -> t("HomeTint can import it. The warnings say what it would leave out or read differently.", "HomeTint 可以导入。警告说明了哪些内容不会被读取，或会被以不同方式读取。")
            else -> t("Ready: HomeTint reads it exactly as written.", "可以发布：HomeTint 会完全按照写法读取。")
        })
        if (c.dedupable > 0 || c.oversized > 0 || !lib.isZip) {
            val parts = ArrayList<String>()
            if (c.dedupable > 0) parts += t("write ${n(c.dedupable, "app")} with another app's icons as aliases", "把 ${c.dedupable} 个与其他应用图标相同的应用写成别名")
            if (c.oversized > 0) parts += t("scale ${n(c.oversized, "oversized image")} to the size HomeTint keeps", "把 ${c.oversized} 张过大的图片缩小到 HomeTint 保存的尺寸")
            parts += t("compress every PNG losslessly", "无损压缩每一张 PNG")
            out.println(t("Tip: `$TOOL pack` would ", "提示：`$TOOL pack` 可以") + parts.joinToString(t(", ", "，")) + t(".", "。"))
        }
        if ("--list" in a.flags) {
            out.println()
            out.println(t("Apps (M = Monet icon, C = colour icon, A = through an alias):", "应用列表（M = 莫奈图标，C = 彩色图标，A = 通过别名）："))
            for (app in c.apps().sorted()) {
                val alias = lib.info.aliases[app]
                val mark = buildString {
                    append(if (c.monoByApp.containsKey(app) || (alias != null && c.monoByApp.containsKey(alias))) 'M' else ' ')
                    append(if (c.colorByApp.containsKey(app) || (alias != null && c.colorByApp.containsKey(alias))) 'C' else ' ')
                    append(if (alias != null) 'A' else ' ')
                }
                out.println("  $mark  $app" + (alias?.let { " → $it" } ?: ""))
            }
        }
        return if (failed) 1 else 0
    }

    private fun printSummary(lib: Library, c: Check) {
        val info = lib.info
        out.println(t("Library: ", "图标库：") + lib.source.path)
        val head = ArrayList<String>()
        head += info.name ?: lib.source.canonicalFile.let { if (lib.isZip) it.nameWithoutExtension else it.name }
        head += if (!lib.described) t("System redraw zip (no info file)", "System redraw 压缩包（没有信息文件）") else t("format ${info.format}", "格式 ${info.format}")
        if (info.version.isNotEmpty()) head += t("version ${info.version}", "版本 ${info.version}")
        info.id?.let { head += "id $it" }
        out.println("  " + head.joinToString(" · "))
        out.println("  " + t("${n(c.apps().size, "app")}: ${c.monoByApp.size} with a Monet icon, ${c.colorByApp.size} with a colour icon", "覆盖 ${c.apps().size} 个应用：${c.monoByApp.size} 个有莫奈图标，${c.colorByApp.size} 个有彩色图标"))
        if (info.aliases.isNotEmpty()) out.println("  " + t("${n(info.aliases.size, "alias", "aliases")}, adding ${n(c.aliasAdded, "icon")}", "${info.aliases.size} 条别名，共添加 ${c.aliasAdded} 个图标"))
        if (c.extraIcons > 0) out.println("  " + t("${n(c.extraIcons, "more Monet icon")} to pick by hand", "另有 ${c.extraIcons} 个可手动选用的莫奈图标"))
        if (c.extraColorIcons > 0) out.println("  " + t("${n(c.extraColorIcons, "more colour icon")} to pick by hand", "另有 ${c.extraColorIcons} 个可手动选用的彩色图标"))
        if (c.darks > 0) out.println("  " + t("${n(c.darks, "colour icon")} with a dark version", "${c.darks} 个彩色图标有深色版本"))
        if (c.calendars > 0 || c.fallbackPictures > 0 || c.entryPoints > 0 || c.layered > 0 || c.clocks > 0 || c.dateBackgrounds > 0 || c.dynamicApps > 0 || c.categories > 0 || c.special > 0) {
            val parts = ArrayList<String>()
            // (How many of them have a dark version, §2.12.)
            fun dark(n: Int) = if (n > 0) t(" ($n with a dark version)", "（$n 个有深色版本）") else ""
            if (c.calendars > 0) parts += t(n(c.calendars, "calendar"), "${c.calendars} 个日历") + dark(c.darkCalendars)
            if (c.dateBackgrounds > 0) parts += t(n(c.dateBackgrounds, "calendar background"), "${c.dateBackgrounds} 个日历底图") + dark(c.darkDateBackgrounds)
            if (c.dynamicApps > 0) parts += t(n(c.dynamicApps, "app") + " with dynamic pictures", "${c.dynamicApps} 个应用的动态图")
            if (c.clocks > 0) parts += t(n(c.clocks, "clock"), "${c.clocks} 个时钟") + dark(c.darkClocks)
            if (c.layered > 0) parts += t(n(c.layered, "adaptive icon"), "${c.layered} 个分层图标")
            if (c.categories > 0) parts += t(n(c.categories, "category", "categories"), "${c.categories} 个分类")
            if (c.special > 0) parts += t(n(c.special, "launcher keyword"), "${c.special} 个启动器关键字")
            if (c.fallbackPictures > 0) parts += t("fallback (${n(c.fallbackPictures, "picture")})", "后备样式（${c.fallbackPictures} 张图片）")
            if (c.entryPoints > 0) parts += t(n(c.entryPoints, "entry point"), "${c.entryPoints} 个入口")
            out.println("  " + t("For icon packs made from it: ", "用于由它制作的图标包：") + parts.joinToString(t(", ", "，")))
        }
        val zip = if (lib.isZip) t(" (zip ${size(lib.source.length())})", "（压缩包 ${size(lib.source.length())}）") else ""
        out.println("  " + t("${n(c.usableImages, "image")}, ${size(c.imageBytes)}", "${c.usableImages} 张图片，${size(c.imageBytes)}") + zip + (if (c.cover) t(", with a cover", "，含封面") else ""))
    }

    private fun printFindings(findings: List<Check.Finding>, all: Boolean, quiet: Boolean) {
        for (level in Check.Level.values()) {
            if (quiet && level == Check.Level.NOTE) continue
            val of = findings.filter { it.level == level }
            if (of.isEmpty()) continue
            out.println()
            out.println(when (level) {
                Check.Level.ERROR -> t("Errors (${of.size})", "错误（${of.size}）")
                Check.Level.WARNING -> t("Warnings (${of.size})", "警告（${of.size}）")
                Check.Level.NOTE -> t("Notes (${of.size})", "提示（${of.size}）")
            })
            for ((code, group) in of.groupBy { it.code }) {
                val shown = if (all || group.size <= 5) group else group.take(3)
                for (f in shown) out.println("  " + plain((f.path?.let { "$it: " } ?: "") + f.message) + "  [$code]")
                if (shown.size < group.size) out.println("  " + t("… and ${group.size - shown.size} more like this (--all lists every one)", "……还有 ${group.size - shown.size} 条同类（加 --all 全部列出）"))
            }
        }
    }

    /** The pictures `pack` and `upgrade` had to leave out, a few of them unless [all]. */
    private fun printSkipped(skipped: List<Pair<String, String>>, all: Boolean) {
        if (skipped.isEmpty()) return
        out.println(t("Left out, as HomeTint would leave them out (${skipped.size}):", "以下文件未打包，HomeTint 本来也不会读取（${skipped.size} 个）："))
        val shown = if (all || skipped.size <= 5) skipped else skipped.take(3)
        for ((path, why) in shown) out.println("  " + plain("$path: $why"))
        if (shown.size < skipped.size) out.println("  " + t("… and ${skipped.size - shown.size} more", "……还有 ${skipped.size - shown.size} 个") +
            t(" (`pack --all` lists every one)", "（`pack --all` 会全部列出）"))
    }

    private fun checkJson(lib: Library, c: Check, list: Boolean, failed: Boolean): Map<String, Any?> {
        val info = lib.info
        val m = LinkedHashMap<String, Any?>()
        m["tool"] = TOOL
        m["version"] = version
        m["source"] = lib.source.path
        m["ok"] = !failed
        m["errors"] = c.errors
        m["warnings"] = c.warnings
        m["notes"] = c.findings.size - c.errors - c.warnings
        m["library"] = linkedMapOf(
            "name" to info.name, "id" to info.id, "version" to info.version.ifEmpty { null },
            "author" to info.author.ifEmpty { null }, "format" to if (!lib.described) null else info.format,
        )
        m["stats"] = linkedMapOf(
            "apps" to c.apps().size, "monetApps" to c.monoByApp.size, "colorApps" to c.colorByApp.size,
            "extraMonetIcons" to c.extraIcons, "extraColorIcons" to c.extraColorIcons, "aliases" to info.aliases.size, "aliasIcons" to c.aliasAdded,
            "images" to c.usableImages, "imageBytes" to c.imageBytes, "zipBytes" to if (lib.isZip) lib.source.length() else null,
            "cover" to c.cover, "dedupableApps" to c.dedupable, "oversizedImages" to c.oversized,
            "calendars" to c.calendars, "fallbackPictures" to c.fallbackPictures, "entryPoints" to c.entryPoints,
            "layeredIcons" to c.layered, "darkIcons" to c.darks, "clocks" to c.clocks, "calendarBackgrounds" to c.dateBackgrounds, "dynamicApps" to c.dynamicApps,
            "darkClocks" to c.darkClocks, "darkCalendars" to c.darkCalendars, "darkCalendarBackgrounds" to c.darkDateBackgrounds,
            "categories" to c.categories, "launcherKeywords" to c.special,
        )
        m["findings"] = c.findings.map { linkedMapOf("level" to it.level.name.lowercase(), "code" to it.code, "path" to it.path, "message" to it.message) }
        if (list) m["apps"] = c.apps().sorted()
        return m
    }

    // ---- pack ----

    private fun pack(a: Args): Int {
        if ("--help" in a.flags) { out.print(help("pack")); return 0 }
        val src = one(a, t("folder or zip", "文件夹或 zip"))
        // (All its images: those past the limits may be the same as others.)
        val lib = Library.open(src, limits = false)
        // Errors that make the input unreadable stop it (its size, and its pictures' size, don't: the result is new and
        // checked again).
        val pre = Check(lib, decodeImages = false).run()
        val blocking = pre.findings.filter { it.level == Check.Level.ERROR && it.code !in Upgrade.PACK_FIXES }
        if (blocking.isNotEmpty()) {
            printFindings(blocking, true, true)
            err.println(t("Nothing written: fix these first (`$TOOL check` shows everything).", "没有写入任何文件：请先修正这些问题（`$TOOL check` 会列出全部）。"))
            return 1
        }
        a.values["--name"]?.let {
            if (it.isBlank() || it.length > Limits.NAME_MAX) throw UserError(t("--name takes 1 to ${Limits.NAME_MAX} characters", "--name 须为 1 到 ${Limits.NAME_MAX} 个字符"))
        }
        val dest = a.values["-o"]?.let(::File) ?: defaultPackOut(lib)
        if (dest.canonicalFile == lib.source.canonicalFile) throw UserError(t("The output can't replace the input: choose another name with -o", "输出不能覆盖输入：请用 -o 指定另一个文件名"))
        val o = Pack.Options(
            out = dest,
            lossless = "--lossless" in a.flags,
            aliases = "--no-aliases" !in a.flags,
            thorough = "--thorough" in a.flags,
            name = a.values["--name"],
            force = "--force" in a.flags,
        )
        notAFolder(dest)
        if (dest.exists() && !o.force) throw UserError(t("$dest exists (use --force to replace it)", "$dest 已存在（加 --force 覆盖）"))
        out.println(t("Packing ${n(lib.images.size, "image")} from ${lib.source.path}…", "正在打包 ${lib.source.path} 中的 ${lib.images.size} 张图片……"))
        val started = System.nanoTime()
        var lastShown = 0L
        val progress: ((Int, Int) -> Unit)? = if (!interactive) null else { done, total ->
            synchronized(this) {
                val now = System.nanoTime()
                if (done == total || now - lastShown > 200_000_000L) {
                    lastShown = now
                    err.print("\r  $done / $total")
                    if (done == total) err.print("\r" + " ".repeat(24) + "\r")
                    err.flush()
                }
            }
        }
        val r = Pack(lib, o, progress).run()
        val seconds = (System.nanoTime() - started) / 1e9
        out.println(t("Wrote ", "已写入 ") + dest.path + t(String.format(Locale.ROOT, " in %.1f s", seconds), String.format(Locale.ROOT, "，用时 %.1f 秒", seconds)))
        val saved = if (r.inputBytes > 0) Math.round((1 - r.outputBytes.toDouble() / r.inputBytes) * 100) else 0
        out.println("  " + t("Size: ${size(r.inputBytes)} → ${size(r.outputBytes)}", "大小：${size(r.inputBytes)} → ${size(r.outputBytes)}") + if (saved > 0) " (−$saved%)" else "")
        val counts = ArrayList<String>()
        counts += t(n(r.pictures, "image"), "${r.pictures} 张图片")
        if (r.aliasesAdded > 0) counts += t("${n(r.aliasesAdded, "app")} written as aliases", "${r.aliasesAdded} 个应用写成了别名")
        if (r.aliasExtras > 0) counts += t("${n(r.aliasExtras, "image")} of aliases' calendars, clocks and layers left out (aliases take their app's)", "省去了别名的 ${r.aliasExtras} 张日历、时钟和图层图片（别名会使用对应应用的）")
        if (r.entryPointsDropped > 0) counts += t("entry points of ${n(r.entryPointsDropped, "package")} without icons left out", "${r.entryPointsDropped} 个没有图标的包名的入口已省去")
        if (r.reshaped > 0) counts += t("${n(r.reshaped, "Monet icon")} reduced to their shape", "${r.reshaped} 个莫奈图标只保留了图形")
        if (r.resized > 0) counts += t("${n(r.resized, "image")} scaled down", "${r.resized} 张图片已缩小")
        if (r.moved > 0) counts += t("${n(r.moved, "file")} moved into package folders", "${r.moved} 个文件移入了包名文件夹")
        if (r.webp > 0) counts += t("${n(r.webp, "WebP image")} kept as they are", "${r.webp} 张 WebP 图片保持原样")
        if (r.sideFiles > 0) counts += t("${n(r.sideFiles, "README or licence file")} kept", "保留了 ${r.sideFiles} 个说明或许可文件")
        out.println("  " + counts.joinToString(" · "))
        if (o.name != null && (lib.infoJson?.get("translations") as? Map<*, *>)?.values.orEmpty().any { (it as? Map<*, *>)?.containsKey("name") == true })
            out.println("  " + t("The old name's translations are left out: every language shows the new name.", "原名称的翻译已去掉：所有语言都显示新名称。"))
        out.println("  " + t("Checked: read back as HomeTint reads it, every app gets its icons, none missing or extra.", "已核对：按 HomeTint 的方式重新读取，每个应用都得到了对应的图标，没有遗漏或多出。"))
        printSkipped(r.skipped, "--all" in a.flags)
        if (!clean(dest)) return 1
        if (r.legacyIcons > 0) out.println(t(
            "Note: there is no ${INFO}, so ${n(r.legacyIcons, "file")} named <package>/icon.png were read as Monet icons (System redraw's layout) and now sit in icons/. If they are colour icons, run `$TOOL init` on the folder and pack again.",
            "注意：没有 ${INFO}，所以 ${r.legacyIcons} 个名为 <包名>/icon.png 的文件按 System redraw 布局当作莫奈图标处理，现在放在 icons/ 中。如果它们是彩色图标，请先对文件夹运行 `$TOOL init`，再重新打包。",
        ))
        if (pre.warnings > 0) out.println(t(
            "The original has ${n(pre.warnings, "warning")} `pack` can't fix for you: `$TOOL check ${src.path}` lists them.",
            "原图标库有 ${pre.warnings} 个警告是 `pack` 无法代为修正的：`$TOOL check ${src.path}` 会列出它们。",
        ))
        return 0
    }

    private fun defaultPackOut(lib: Library): File {
        // (Canonical: "." packs to "<this folder's name>.zip" beside it.)
        val src = lib.source.canonicalFile
        val parent = src.parentFile ?: File(".")
        return if (lib.isZip) File(parent, src.nameWithoutExtension + "-packed.zip") else File(parent, src.name + ".zip")
    }

    // ---- unpack ----

    private fun unpack(a: Args): Int {
        if ("--help" in a.flags) { out.print(help("unpack")); return 0 }
        val lib = Library.open(one(a, t("zip", "zip 文件")))
        val dest = a.values["-o"]?.let(::File) ?: File(lib.source.absoluteFile.parentFile ?: File("."), lib.source.nameWithoutExtension)
        val r = Unpack.run(lib, dest, "--expand-aliases" in a.flags, "--force" in a.flags)
        out.println(t("Unpacked ${n(r.files, "file")} into ${dest.path}", "已把 ${r.files} 个文件解压到 ${dest.path}"))
        if (r.clocksLeft > 0) out.println(t(
            "Warning: ${n(r.clocksLeft, "alias's clock", "aliases' clocks")} not written out: ${LibraryZip.PACK_DATA} names at most ${LibraryZip.MAX_CLOCKS} clocks.",
            "警告：${r.clocksLeft} 个别名的时钟没有写出：${LibraryZip.PACK_DATA} 最多列出 ${LibraryZip.MAX_CLOCKS} 个时钟。",
        ))
        if (r.expanded > 0) out.println("  " + t(
            "${n(r.expanded, "file")} written out from aliases as plain files (icons, and their layers, calendars, clocks, calendar backgrounds and dynamic pictures); $INFO no longer lists aliases (`pack` writes them again).",
            "别名对应的 ${r.expanded} 个文件已写成普通文件（图标及其图层、日历、时钟、日历底图和动态图）；$INFO 中不再列出别名（`pack` 会重新写入）。",
        ))
        else if (lib.info.aliases.isNotEmpty() && "--expand-aliases" !in a.flags) out.println("  " + t(
            "The library has ${n(lib.info.aliases.size, "alias", "aliases")} (kept in $INFO). --expand-aliases writes them out as plain files.",
            "这个图标库有 ${lib.info.aliases.size} 条别名（保留在 $INFO 中）。加 --expand-aliases 可以把它们写成普通文件。",
        ))
        return 0
    }

    // ---- init ----

    private fun init(a: Args): Int {
        if ("--help" in a.flags) { out.print(help("init")); return 0 }
        val dest = one(a, t("folder", "文件夹"))
        Init.run(dest, a.values["--name"], a.values["--author"], a.values["--id"], "--force" in a.flags)
        val d = dest.path
        out.println(t("Created ${File(dest, INFO).path} and ${File(dest, "icons").path}", "已创建 ${File(dest, INFO).path} 和 ${File(dest, "icons").path}"))
        out.println()
        out.println(t("Next:", "接下来："))
        out.println(t("  1. Fill in $INFO: name, author, description, license (the id is already unique).", "  1. 填写 $INFO：名称、作者、简介、许可协议（id 已自动生成，不会重复）。"))
        out.println(t("  2. Put the icons in, one folder per app (named after its package):", "  2. 放入图标，每个应用一个文件夹（以包名命名）："))
        out.println(t("       com.example.app/monochrome.png   Monet icon: a white shape on transparency", "       com.example.app/monochrome.png   莫奈图标：透明背景上的白色图形"))
        out.println(t("       com.example.app/icon.png         colour icon", "       com.example.app/icon.png         彩色图标"))
        out.println(t("       icons/anything.png               more Monet icons to pick by hand", "       icons/任意名称.png                可手动选用的其他莫奈图标"))
        out.println(t("     Apps with the same icon: copy the files, `pack` turns copies into aliases.", "     图标相同的应用：直接复制文件即可，`pack` 会把重复的副本写成别名。"))
        out.println(t("  3. $TOOL check $d", "  3. $TOOL check $d"))
        out.println(t("  4. $TOOL pack $d", "  4. $TOOL pack $d"))
        return 0
    }

    // ---- from-theme ----

    private fun fromTheme(a: Args): Int {
        if ("--help" in a.flags) { out.print(help("from-theme")); return 0 }
        val theme = one(a, t("theme file", "主题文件"))
        if (!theme.isFile) throw UserError(t("${theme.path} is not a file", "${theme.path} 不是文件"))
        val dest = a.values["-o"]?.let(::File) ?: File(theme.absoluteFile.parentFile, theme.nameWithoutExtension + ".zip")
        if (dest.canonicalFile == theme.canonicalFile) throw UserError(t("The output can't replace the theme: choose another name with -o", "输出不能覆盖主题文件：请用 -o 指定另一个文件名"))
        notAFolder(dest)
        if (dest.exists() && "--force" !in a.flags) throw UserError(t("${dest.path} exists (--force replaces it)", "${dest.path} 已存在（加 --force 覆盖）"))
        dest.absoluteFile.parentFile?.mkdirs()
        val tmp = File.createTempFile("hometint-theme", ".zip", dest.absoluteFile.parentFile)
        // Another system's theme (HyperOS .mtz, OriginOS .itz, ColorOS / OxygenOS): rewritten as a Huawei theme first,
        // as HomeTint does.
        val hwt = File.createTempFile("hometint-theme", ".hwt", dest.absoluteFile.parentFile)
        val parts = File(hwt.path + ".parts")
        val converted = try {
            val kind = try {
                java.util.zip.ZipFile(theme).use { z -> moe.shiomi.hometint.format.ForeignTheme.kindOf(z)?.also { k ->
                    hwt.outputStream().use { moe.shiomi.hometint.format.ForeignTheme.toHwt(z, k, it, MAX_THEME_BYTES, parts, ThemePictures) }
                } }
            } catch (e: moe.shiomi.hometint.format.ForeignTheme.EmptyException) {
                throw UserError(if (e.locked) t("${theme.path}'s icons are encrypted (a paid theme): they can't be read", "${theme.path} 的图标已加密（付费主题），无法读取")
                    else t("${theme.path} has no app icons: there is no library to make of it", "${theme.path} 里没有应用图标，无法生成图标库"))
            }
            val c = java.util.zip.ZipFile(if (kind != null) hwt else theme).use { z ->
                if (!moe.shiomi.hometint.format.HwtTheme.isTheme(z)) throw UserError(t("${theme.path} is not a theme HomeTint reads", "${theme.path} 不是 HomeTint 能读取的主题"))
                // (Huawei's and Honor's Phone icon, named by its entry point only: Android's Contacts package's, as
                // those phones have it.)
                tmp.outputStream().use { o ->
                    moe.shiomi.hometint.format.HwtTheme.toLibrary(z, o, MAX_THEME_BYTES, { stem ->
                        if (stem == moe.shiomi.hometint.format.SystemApps.DIALER_CLASS) "com.android.contacts/$stem" else null
                    }, ThemePictures)
                }
            }
            // (As HomeTint refuses a library without one.)
            if (c.icons == 0) throw UserError(t("${theme.path} has no app icons: there is no library to make of it", "${theme.path} 里没有应用图标，无法生成图标库"))
            java.nio.file.Files.move(tmp.toPath(), dest.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            c
        } catch (e: moe.shiomi.hometint.format.HwtTheme.TooLargeException) {
            throw UserError(t("The theme is too large to read", "主题太大，无法读取"))
        } catch (e: moe.shiomi.hometint.format.Safe.UnsafeZipException) {
            throw UserError(t("${theme.path} has entries outside the archive: HomeTint refuses it", "${theme.path} 有指向压缩包以外的条目：HomeTint 会拒绝它"))
        } catch (e: java.util.zip.ZipException) {
            throw UserError(t("${theme.path} can't be read as a zip", "${theme.path} 无法作为 zip 读取"))
        } finally {
            tmp.delete()
            hwt.delete()
            parts.deleteRecursively()
        }
        out.println(t("Wrote ${dest.path}: ${n(converted.icons, "icon")}", "已写入 ${dest.path}：${converted.icons} 个图标"))
        if (converted.skipped > 0) out.println(t("Left out ${n(converted.skipped, "icon")} no app could be told from (an entry point's name alone).",
            "有 ${converted.skipped} 个图标无法判断属于哪个应用（只有入口名称），没有写入。"))
        out.println(t("Icons keep the theme's package names (its system's). `$TOOL system-apps <folder>` lists the other phones' apps of the same kinds.",
            "图标保留主题里的包名（主题所属系统的）。`$TOOL system-apps <文件夹>` 会列出其他手机上同类应用的包名。"))
        return 0
    }

    // ---- upgrade ----

    private fun upgrade(a: Args): Int {
        if ("--help" in a.flags) { out.print(help("upgrade")); return 0 }
        val src = one(a, t("folder or zip", "文件夹或 zip"))
        val lib = Library.open(src).also { it.close() }
        val dest = a.values["-o"]?.let(::File) ?: run {
            val s = lib.source.canonicalFile
            File(s.parentFile ?: File("."), (if (lib.isZip) s.nameWithoutExtension else s.name) + "-upgraded.zip")
        }
        if (dest.canonicalFile == lib.source.canonicalFile) throw UserError(t("The output can't replace the input: choose another name with -o", "输出不能覆盖输入：请用 -o 指定另一个文件名"))
        notAFolder(dest)
        if (dest.exists() && "--force" !in a.flags) throw UserError(t("$dest exists (use --force to replace it)", "$dest 已存在（加 --force 覆盖）"))
        if (a.values["--version"] != null && "--keep-version" in a.flags) throw UsageError(t("--version and --keep-version can't go together", "--version 和 --keep-version 不能同时使用"))
        a.values["--version"]?.let { v ->
            val old = if (!lib.described) "" else lib.info.version
            if (v.isBlank() || v.length > Limits.VERSION_MAX) throw UserError(t("--version takes 1 to ${Limits.VERSION_MAX} characters", "--version 须为 1 到 ${Limits.VERSION_MAX} 个字符"))
            if (old.isNotEmpty() && Versions.compare(v, old)?.let { it > 0 } == false)
                throw UserError(t("--version $v is not newer than $old: HomeTint wouldn't offer it as an update", "--version $v 不比 $old 新：HomeTint 不会把它当作更新"))
        }
        out.println(t("Upgrading ${lib.source.path}…", "正在升级 ${lib.source.path}……"))
        val work = java.nio.file.Files.createTempDirectory("hometint-upgrade").toFile()
        val r = try {
            Upgrade.run(src, Upgrade.Options(dest, a.values["--version"], "--keep-version" in a.flags, "--no-system-apps" !in a.flags, "--lossless" in a.flags, true), work)
        } finally {
            work.deleteRecursively()
        }
        out.println(t("Wrote ", "已写入 ") + dest.path)
        if (r.oldFormat == null) out.println("  " + t("Information file added (System redraw zip)", "已添加信息文件（System redraw 压缩包）"))
        else if (r.oldFormat < LibraryZip.FORMAT) out.println("  " + t("format ${r.oldFormat} → ${LibraryZip.FORMAT}", "格式 ${r.oldFormat} → ${LibraryZip.FORMAT}"))
        if (r.newVersion != r.oldVersion) out.println("  " + t("Version ${r.oldVersion.ifEmpty { "(none)" }} → ${r.newVersion}", "版本 ${r.oldVersion.ifEmpty { "（无）" }} → ${r.newVersion}"))
        if (r.unusedLayers > 0) out.println("  " + t("${n(r.unusedLayers, "unused layer")} left out", "省去了 ${r.unusedLayers} 个没有用到的图层"))
        if (r.copied.isNotEmpty()) out.println("  " + t("Other phones' system apps: ${n(r.copied.size, "package")} added, as aliases (", "其他手机的系统应用：新增 ${r.copied.size} 个包名，写成别名（") +
            r.copied.mapNotNull { SystemApps.roleOf(it)?.key }.distinct().joinToString(t(", ", "、")) + t(")", "）"))
        out.println("  " + t("Apps: ${r.appsBefore} → ${r.appsAfter}, none left out", "应用：${r.appsBefore} → ${r.appsAfter}，没有遗漏") +
            "  ·  " + t("Size: ${size(r.inputBytes)} → ${size(r.pack.outputBytes)}", "大小：${size(r.inputBytes)} → ${size(r.pack.outputBytes)}"))
        printSkipped(r.skipped, all = false)
        if (!clean(dest)) return 1
        out.println(t("Publish it as a new version of the library (same id).", "请把它作为这个图标库的新版本发布（id 不变）。"))
        return 0
    }

    /** Whether the zip [dest] that was written has no errors left; says them when it has. */
    private fun clean(dest: File): Boolean {
        val errors = Library.open(dest).use { Check(it, decodeImages = false).run() }.findings.filter { it.level == Check.Level.ERROR }
        if (errors.isEmpty()) return true
        printFindings(errors, true, true)
        err.println(t("The zip was written, but HomeTint would still refuse it: fix these and pack again.", "压缩包已写入，但 HomeTint 仍会拒绝它：请修正这些问题后重新打包。"))
        return false
    }

    // ---- preview ----

    private fun preview(a: Args): Int {
        if ("--help" in a.flags) { out.print(help("preview")); return 0 }
        val src = one(a, t("folder or zip", "文件夹或 zip"))
        Library.open(src).use { lib ->
            val dest = a.values["-o"] ?: a.values["--out"]
            val file = if (dest != null) File(dest) else {
                val s = src.canonicalFile
                File(s.parentFile ?: File("."), (if (lib.isZip) s.nameWithoutExtension else s.name) + "-preview.html")
            }
            notAFolder(file)
            if (file.exists() && "--force" !in a.flags) throw UserError(t("${file.path} exists (--force replaces it)", "${file.path} 已存在（--force 可覆盖）"))
            val c = Check(lib).run()
            val r = Preview.write(lib, c, file)
            out.println(t("Wrote ${file.path}: ${n(r.apps, "app")}, ${size(r.bytes)}. Open it in a browser.",
                "已写入 ${file.path}：${r.apps} 个应用，${size(r.bytes)}。请用浏览器打开。"))
            if (c.errors > 0) out.println(t("The check found ${n(c.errors, "error")}; the page lists them.", "检查发现 ${c.errors} 个错误，页面中列出了它们。"))
            return if (c.errors > 0) 1 else 0
        }
    }

    // ---- system-apps ----

    private fun systemApps(a: Args): Int {
        if ("--help" in a.flags) { out.print(help("system-apps")); return 0 }
        val json = "--json" in a.flags
        if (a.positional.isEmpty()) {
            val roles = moe.shiomi.hometint.format.SystemApps.ROLES
            if (json) {
                out.println(ascii(roles.associate { it.key to SystemAppKinds.packages(it) }))
                return 0
            }
            for (r in roles) out.println("${r.key}: " + SystemAppKinds.packages(r).joinToString(", "))
            return 0
        }
        val src = one(a, t("folder or zip", "文件夹或 zip"))
        val lib = Library.open(src)
        val gaps = SystemAppKinds.gaps(lib)
        val copy = "--copy" in a.flags
        if (copy && lib.isZip) throw UserError(t("--copy needs a folder (`$TOOL unpack` makes one)", "--copy 只能用于文件夹（可用 `$TOOL unpack` 解压）"))
        val made = if (copy) SystemAppKinds.copy(src, lib.base, gaps) else emptyList()
        if (json) {
            out.println(ascii(mapOf(
                "kinds" to gaps.map { g -> mapOf("kind" to g.role.key, "from" to g.from, "missing" to g.missing) },
                "copied" to made,
            )))
            return 0
        }
        if (gaps.isEmpty()) {
            out.println(t("Every kind of system app the library has an icon for has one under all its packages.", "图标库里的每一类系统应用，在所有包名下都有图标。"))
            return 0
        }
        for (g in gaps) {
            out.println(t("${g.role.key}: ${g.from} has icons; nothing for ${g.missing.size} more:", "${g.role.key}：${g.from} 有图标；另外 ${g.missing.size} 个没有："))
            out.println("  " + g.missing.joinToString(", "))
        }
        out.println()
        if (copy) {
            out.println(t("Copied into ${n(made.size, "folder")}. `$TOOL pack` writes the copies as aliases.", "已复制到 ${made.size} 个文件夹。`$TOOL pack` 会把这些副本写成别名。"))
        } else {
            out.println(t("On a phone an app gets an icon by its own package. --copy copies each kind's folder to the others (a folder), and `pack` makes them aliases.",
                "在手机上，应用按自己的包名取用图标。加 --copy 会把每类的文件夹复制给其他包名（仅限文件夹），`pack` 会把它们写成别名。"))
        }
        return 0
    }

    // ---- help ----

    private fun help(command: String?): String = when (command) {
        "check" -> t(
            """
            |Usage: $TOOL check <folder|zip> [options]
            |
            |Reads the library exactly as HomeTint and the community server do and says what they would refuse
            |(errors), leave out or read differently (warnings), and what is worth knowing (notes).
            |
            |  --strict   Exit with 1 on warnings too (for CI)
            |  --fast     Don't decode pictures (skips the transparency and broken-PNG checks)
            |  --json     Machine-readable report on stdout
            |  --list     List every app the library covers
            |  --all      List every finding (similar ones are grouped by default)
            |  --quiet    Errors and warnings only
            |
            |Exit code: 0 no errors, 1 errors (or warnings with --strict), 2 wrong command line.
            |""",
            """
            |用法：$TOOL check <文件夹|zip> [选项]
            |
            |按照 HomeTint 和社区服务器的读取方式检查图标库，指出会被拒绝的问题（错误）、
            |会被忽略或以不同方式读取的内容（警告），以及值得了解的情况（提示）。
            |
            |  --strict   有警告时也以 1 退出（适合 CI）
            |  --fast     不解码图片（跳过透明度和损坏 PNG 的检查）
            |  --json     在标准输出中给出机器可读的报告
            |  --list     列出图标库覆盖的所有应用
            |  --all      列出每一条结果（默认把同类结果折叠）
            |  --quiet    只显示错误和警告
            |
            |退出码：0 没有错误；1 有错误（加 --strict 时警告也算）；2 命令行有误。
            |""",
        )
        "pack" -> t(
            """
            |Usage: $TOOL pack <folder|zip> [options]
            |
            |Packs the library as small as it can be, then reads it back as HomeTint does to make sure every app
            |still gets its icons:
            |  - every PNG re-encoded losslessly in its smallest form;
            |  - Monet icons reduced to their shape (white + alpha: only the alpha is ever drawn) and scaled to 432 px;
            |    colour icons made square and at most 512 px (the sizes HomeTint stores);
            |  - apps whose icons repeat another app's written once, as aliases;
            |  - an info file added when there is none; System redraw names moved into package folders.
            |
            |  -o, --out FILE   Where to write (default: <folder>.zip, or <name>-packed.zip for a zip)
            |  --name NAME      Library name, in place of the info file's (without one: the folder's name)
            |  --lossless       Keep every pixel as it is (no shape reduction, no scaling)
            |  --no-aliases     Keep repeated icons as copies
            |  --thorough       Try every PNG filter: about 1% smaller, several times slower
            |  --force          Replace FILE if it exists
            |  --all            List every file left out
            |""",
            """
            |用法：$TOOL pack <文件夹|zip> [选项]
            |
            |把图标库打包成尽可能小的压缩包，写完后按 HomeTint 的方式重新读取，核对每个应用都得到了对应的图标：
            |  - 每张 PNG 以最小的形式无损重新编码；
            |  - 莫奈图标只保留图形（白色 + 透明度：显示时只用透明度），并缩小到 432 px；
            |    彩色图标补成正方形，最大 512 px（即 HomeTint 保存的尺寸）；
            |  - 图标与其他应用相同的应用只存一份，写成别名；
            |  - 没有信息文件时自动添加；System redraw 的文件名移入包名文件夹。
            |
            |  -o, --out 文件   输出位置（默认：<文件夹>.zip；输入是 zip 时为 <名称>-packed.zip）
            |  --name 名称      图标库名称，替换信息文件中的名称（没有信息文件时默认用文件夹名）
            |  --lossless       保留每一个像素（不精简图形，不缩小）
            |  --no-aliases     重复的图标保留为副本
            |  --thorough       尝试所有 PNG 滤波方式：约再小 1%，用时长几倍
            |  --force          输出文件已存在时覆盖
            |  --all            列出所有未打包的文件
            |""",
        )
        "unpack" -> t(
            """
            |Usage: $TOOL unpack <zip> [options]
            |
            |Turns a library zip into a folder to edit, with the info file written one field a line.
            |
            |  -o, --out FOLDER   Where to unpack (default: a folder named after the zip)
            |  --expand-aliases   Write every alias out as plain files (one folder per app) and drop "aliases"
            |  --force            Write into a folder that isn't empty
            |""",
            """
            |用法：$TOOL unpack <zip> [选项]
            |
            |把图标库压缩包解压成可编辑的文件夹，信息文件按每行一个字段重新排版。
            |
            |  -o, --out 文件夹   解压位置（默认：与压缩包同名的文件夹）
            |  --expand-aliases   把每条别名写成普通文件（每个应用一个文件夹），并去掉 "aliases"
            |  --force            允许写入非空文件夹
            |""",
        )
        "init" -> t(
            """
            |Usage: $TOOL init <folder> [options]
            |
            |Starts a library: $INFO to fill in (with a unique id) and an icons/ folder.
            |
            |  --name NAME       Library name (default: the folder's name)
            |  --author AUTHOR   Your name
            |  --id ID           Your own id instead of a generated one (e.g. io.github.you.icons)
            |  --force           Replace an existing $INFO
            |""",
            """
            |用法：$TOOL init <文件夹> [选项]
            |
            |新建图标库：生成待填写的 $INFO（含唯一 id）和 icons/ 文件夹。
            |
            |  --name 名称      图标库名称（默认：文件夹名）
            |  --author 作者    你的名字
            |  --id ID          使用自己的 id，而不是自动生成（例如 io.github.你的名字.图标库名）
            |  --force          覆盖已有的 $INFO
            |""",
        )
        "from-theme" -> t(
            """
            |Usage: $TOOL from-theme <theme> [-o library.zip] [--force]
            |
            |Turns a theme into a library as HomeTint does: a Huawei/Honor theme (.hwt, .hnt), a HyperOS / MIUI theme
            |(.mtz), an OriginOS theme (.itz) or a ColorOS / OxygenOS theme (free themes; a paid theme's icons are
            |encrypted). Its icons become colour icons with their layers, clocks, calendar backgrounds and text colours,
            |the weather icon's pictures, and its look for apps without an icon. Icons keep the theme's package names.
            |WebP icons are kept as they are; the look for apps without an icon needs PNG pictures (the JDK reads no
            |WebP). One UI's theme packages are read by the app only (their icons are Android resources).
            |
            |  -o, --out FILE     The library zip (default: the theme's name, .zip)
            |  --force            Replace an existing file
            |""",
            """
            |用法：$TOOL from-theme <主题> [-o 图标库.zip] [--force]
            |
            |按 HomeTint 的方式把主题转换成图标库：华为/荣耀主题（.hwt、.hnt）、HyperOS / MIUI 主题（.mtz）、
            |OriginOS 主题（.itz）或 ColorOS / OxygenOS 主题（免费主题；付费主题的图标已加密）。图标作为彩色图标
            |（含分层）、时钟、日历背景和日历文字颜色、天气图标的各张图片，以及没有图标的应用的样式。图标保留主题中的
            |包名。WebP 图标原样保留；没有图标的应用的样式只能由 PNG 图片生成（JDK 无法读取 WebP）。One UI 的主题包只能在应用中读取（其图标是 Android 资源）。
            |
            |  -o, --out 文件     输出的图标库 zip（默认：主题文件名，扩展名 .zip）
            |  --force            覆盖已有文件
            |""",
        )
        "preview" -> t(
            """
            |Usage: $TOOL preview <folder|zip> [-o page.html] [--force]
            |
            |Writes one HTML file that any browser opens without a network: every app's Monet icon on the
            |light and dark themed-icon plates (AOSP Launcher3 colours, from a choice of sample wallpaper
            |colours), its colour icon, clock and calendar with their dark versions, the check's errors and
            |warnings, and the library's information.
            |
            |  -o, --out <file>     Where to write it (default: <name>-preview.html beside the library)
            |  --force              Replace the file if it exists
            |
            |Exit status: 0, or 1 if the check finds errors.
            |""",
            """
            |用法：$TOOL preview <文件夹|zip> [-o 页面.html] [--force]
            |
            |生成一个无需联网、可用任何浏览器打开的 HTML 文件：每个应用的莫奈图标分别放在浅色和深色主题图标底板上
            |（AOSP Launcher3 配色，可切换几种示例壁纸颜色），以及彩色图标、时钟、日历和它们的深色版本、检查发现的错误
            |和警告、图标库信息。
            |
            |  -o, --out <文件>     输出位置（默认：图标库旁的 <名称>-preview.html）
            |  --force              文件已存在时覆盖
            |
            |退出码：0；检查发现错误时为 1。
            |""",
        )
        "upgrade" -> t(
            """
            |Usage: $TOOL upgrade <folder|zip> [-o library.zip] [options]
            |
            |Brings a library made with any earlier HomeTint or tool up to date in one step, every app keeping its
            |icons: today's layout and format, unused layers left out, each kind of system app's icon also under the
            |other phones' packages of that kind (as aliases), the version raised, packed as `pack` packs.
            |
            |  -o, --out FILE      The upgraded zip (default: <name>-upgraded.zip beside it)
            |  --version V         The new version (default: the last number raised, 1.2 → 1.3)
            |  --keep-version      Keep the version as it is
            |  --no-system-apps    Don't add other phones' system apps
            |  --lossless          Keep every pixel exactly as it is
            |  --force             Replace an existing file
            |""",
            """
            |用法：$TOOL upgrade <文件夹|zip> [-o 图标库.zip] [选项]
            |
            |一步把用任何旧版 HomeTint 或工具制作的图标库升级到最新，每个应用的图标都保留：采用当前的布局和格式，
            |省去没有用到的图层，每类系统应用的图标也写给其他手机上同类应用的包名（写成别名），提高版本号，
            |并按 `pack` 的方式打包。
            |
            |  -o, --out 文件       升级后的 zip（默认：旁边的 <名称>-upgraded.zip）
            |  --version 版本号     新版本号（默认：最后一位加一，1.2 → 1.3）
            |  --keep-version       保持版本号不变
            |  --no-system-apps     不添加其他手机的系统应用
            |  --lossless           每个像素都保持原样
            |  --force              覆盖已有文件
            |""",
        )
        "system-apps" -> t(
            """
            |Usage: $TOOL system-apps [<folder|zip>] [--copy] [--json]
            |
            |Without a library: every kind of system app HomeTint knows, with its packages on Huawei, Honor, ColorOS,
            |OxygenOS, One UI, OriginOS, MIUI/HyperOS (some kinds), AOSP and Pixel. With one: each kind it has an icon
            |for, and that kind's packages it has nothing for.
            |
            |  --copy    Copy each kind's folder to the packages without one (a folder only); `pack` makes them aliases
            |  --json    Machine-readable output
            |""",
            """
            |用法：$TOOL system-apps [<文件夹|zip>] [--copy] [--json]
            |
            |不指定图标库时：列出 HomeTint 认识的每一类系统应用，以及它们在华为、荣耀、ColorOS、OxygenOS、One UI、
            |OriginOS、MIUI/HyperOS（部分类别）、AOSP 和 Pixel 上的包名。指定图标库时：列出图标库有图标的每一类，以及这一类中还没有图标的包名。
            |
            |  --copy    把每类的文件夹复制给没有图标的包名（仅限文件夹）；`pack` 会把它们写成别名
            |  --json    输出机器可读的格式
            |""",
        )
        else -> t(
            """
            |HomeTint library tools $version
            |
            |Usage: $TOOL <command> [options]
            |
            |  check <folder|zip>   Check a library the way HomeTint reads it
            |  pack <folder|zip>    Optimise it and pack it as small as it can be
            |  unpack <zip>         Turn a library zip back into a folder to edit
            |  init <folder>        Start a new library
            |  upgrade <lib>        Bring a library made with an earlier version up to date
            |  preview <folder|zip> Write an HTML page that shows every icon as phones draw it
            |  from-theme <theme>   Turn a theme (Huawei/Honor, HyperOS, OriginOS, ColorOS) into a library
            |  system-apps [<lib>]  Kinds of system app and their packages on each brand
            |  help <command>       Options of one command
            |
            |  --lang en|zh         Language of the messages (default: the system's)
            |  --version            The tool's version
            |
            |Guide: ${guide()}
            |""",
            """
            |HomeTint 图标库工具 $version
            |
            |用法：$TOOL <命令> [选项]
            |
            |  check <文件夹|zip>   按 HomeTint 的读取方式检查图标库
            |  pack <文件夹|zip>    优化并打包成尽可能小的压缩包
            |  unpack <zip>         把图标库压缩包解压成可编辑的文件夹
            |  init <文件夹>        新建图标库
            |  upgrade <图标库>     把旧版制作的图标库升级到最新
            |  preview <文件夹|zip> 生成 HTML 页面，按手机上的效果显示每个图标
            |  from-theme <主题>    把主题（华为/荣耀、HyperOS、OriginOS、ColorOS）转换成图标库
            |  system-apps [<图标库>]  各类系统应用及其在各品牌上的包名
            |  help <命令>          查看某个命令的选项
            |
            |  --lang en|zh         提示语言（默认跟随系统）
            |  --version            显示版本
            |
            |使用指南：${guide()}
            |""",
        )
    }.trimMargin() + "\n"

    companion object {
        const val TOOL = "hometint-libtools"
        private const val INFO = moe.shiomi.hometint.format.LibraryZip.INFO
        private const val DOCS = "https://github.com/ShiomiMio/HomeTint/blob/main/docs/"
        /** The guide in the messages' language (or the system's: Japanese, Traditional Chinese). */
        internal fun guide() = DOCS + when {
            Msg.zh && Msg.hant -> "LIBRARY_TOOLS.zh-Hant.md"
            Msg.zh -> "LIBRARY_TOOLS.zh-Hans.md"
            Msg.ja -> "LIBRARY_TOOLS.ja.md"
            else -> "LIBRARY_TOOLS.md"
        }
        private val CHECK_FLAGS = setOf("--json", "--strict", "--fast", "--list", "--all", "--quiet")
        private val PACK_FLAGS = setOf("--lossless", "--no-aliases", "--thorough", "--force", "--all")
        private val UNPACK_FLAGS = setOf("--expand-aliases", "--force")
        private val INIT_FLAGS = setOf("--force")
        private val FROM_THEME_FLAGS = setOf("--force")
        private val SYSTEM_APPS_FLAGS = setOf("--copy", "--json")
        private val PREVIEW_FLAGS = setOf("--force")
        private val UPGRADE_FLAGS = setOf("--keep-version", "--no-system-apps", "--lossless", "--force")
        /** Most bytes of a theme's icons read, as HomeTint reads one. */
        private const val MAX_THEME_BYTES = moe.shiomi.hometint.format.LibraryZip.MAX_PICTURE_BYTES

        fun size(bytes: Long): String = when {
            bytes >= 1L shl 20 -> String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)
            bytes >= 1L shl 10 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }
}
