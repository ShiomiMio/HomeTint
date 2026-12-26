// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.libtools

import moe.shiomi.hometint.format.Dedupe
import moe.shiomi.hometint.format.ImageHeader
import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.Limits
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.Versions
import moe.shiomi.hometint.format.asObject
import moe.shiomi.hometint.format.obj

/**
 * Everything HomeTint (and the community server) would do differently from what the author meant, found before
 * anyone imports the library: errors (the zip or a part of it is refused), warnings (something is left out, changed or
 * won't match an app) and notes (fine, but worth knowing; `pack` often does it for you). Each rule is the reader's own
 * (docs/LIBRARY_FORMAT.md), applied through the same :format code.
 */
class Check(private val lib: Library, private val decodeImages: Boolean = true) {
    enum class Level { ERROR, WARNING, NOTE }

    data class Finding(val level: Level, val code: String, val path: String?, val message: String)

    val findings = ArrayList<Finding>()

    /** App -> its Monet and colour icon paths as the reader matches them (aliases not expanded). */
    val monoByApp = LinkedHashMap<String, MutableList<String>>()
    val colorByApp = LinkedHashMap<String, MutableList<String>>()
    val extraIcons get() = extraMonoPaths.size
    /** Colour icons for no app (§2.6). */
    val extraColorIcons get() = extraColorPaths.size
    /** Those icons, to pick by hand. */
    val extraMonoPaths = ArrayList<String>()
    val extraColorPaths = ArrayList<String>()
    var aliasAdded = 0L
    var usableImages = 0
    var imageBytes = 0L
    var cover = false
    /** Apps whose icons are byte-for-byte the same as an earlier app's: `pack` writes them as aliases. */
    var dedupable = 0
    var oversized = 0
    /** An icon pack's extras (§2.4, §2.5): complete calendars, the fallback's pictures, entry points read. */
    var calendars = 0
    /** Apps with a complete calendar, colour or Monet (one calendar each). */
    private val calendarApps = HashSet<String>()
    var fallbackPictures = 0
    var entryPoints = 0
    var layered = 0
    /** Colour icons with a dark picture beside them (§2.12). */
    var darks = 0
    var clocks = 0
    var dateBackgrounds = 0
    /** Clocks, calendars and calendars' backgrounds with a dark version (§2.12), aliases' included. */
    var darkClocks = 0
    var darkCalendars = 0
    var darkDateBackgrounds = 0
    /** Apps with dynamic pictures (§2.11), aliases' included. */
    var dynamicApps = 0
    var categories = 0
    var special = 0
    private val days = LinkedHashMap<String, MutableSet<Int>>()
    private val monoDays = LinkedHashMap<String, MutableSet<Int>>()

    val errors get() = findings.count { it.level == Level.ERROR }
    val warnings get() = findings.count { it.level == Level.WARNING }

    private fun error(code: String, path: String?, en: String, zh: String) { findings += Finding(Level.ERROR, code, path, Msg.t(en, zh)) }
    private fun warn(code: String, path: String?, en: String, zh: String) { findings += Finding(Level.WARNING, code, path, Msg.t(en, zh)) }
    private fun note(code: String, path: String?, en: String, zh: String) { findings += Finding(Level.NOTE, code, path, Msg.t(en, zh)) }

    fun run(): Check {
        structure()
        info()
        images()
        aliases()
        extras()
        totals()
        dedupable()
        return this
    }

    /** What a reader keeps of the library in all: icons with what aliases add, bytes of pictures (§6). */
    private fun totals() {
        val own = monoByApp.values.sumOf { it.size } + colorByApp.values.sumOf { it.size } + extraIcons + extraColorIcons
        if (own + aliasAdded == 0L)
            error("no_icons", null, "no Monet or colour icon: HomeTint and the community server refuse it", "没有莫奈图标或彩色图标：HomeTint 和社区服务器都会拒绝它")
        if (aliasAdded <= LibraryZip.MAX_ALIASED && own + aliasAdded > LibraryZip.MAX_ICONS)
            warn("icon_count", LibraryZip.INFO, "${own + aliasAdded} icons with what aliases add: HomeTint keeps ${LibraryZip.MAX_ICONS}, aliases' last, so ${own + aliasAdded - LibraryZip.MAX_ICONS} are left out",
                "算上别名添加的共有 ${own + aliasAdded} 个图标：HomeTint 只保留 ${LibraryZip.MAX_ICONS} 个（别名的排在最后），会省去 ${own + aliasAdded - LibraryZip.MAX_ICONS} 个")
        if (imageBytes > LibraryZip.MAX_PICTURE_BYTES)
            error("picture_bytes", null, "the pictures take ${imageBytes shr 20} MB uncompressed, over ${LibraryZip.MAX_PICTURE_BYTES shr 20} MB: HomeTint refuses the import (`pack` makes them much smaller)",
                "图片解压后共 ${imageBytes shr 20} MB，超过 ${LibraryZip.MAX_PICTURE_BYTES shr 20} MB：HomeTint 会拒绝导入（`pack` 能大幅缩小它们）")
    }

    private fun utf8(b: ByteArray): Boolean = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(b))
        true
    } catch (e: java.nio.charset.CharacterCodingException) {
        false
    }

    /** Icons and extras of apps by content, for what `pack` would write as aliases ([Dedupe], as `pack` applies it). */
    private val pictures = ArrayList<Dedupe.Picture>()
    private val extraKeys = ArrayList<Pair<LibraryZip.Item, String>>()
    var packDataRead = LibraryZip.PackData()
        private set

    private fun dedupable() {
        val existing = lib.info.aliases
        val candidates = pictures.filter { p -> Dedupe.appOf(p).let { it == null || it !in existing } }
        dedupable = Dedupe.aliases(candidates, fixed = existing.values.toSet(), extras = Dedupe.extrasKeys(extraKeys, packDataRead)).size
    }

    private fun structure() {
        for (n in lib.escaping) error("escape", n, "points outside the archive: HomeTint refuses the whole zip", "指向压缩包以外的位置：HomeTint 会拒绝整个压缩包")
        for (n in lib.duplicates) error("duplicate", n, "this name is in the zip twice: HomeTint refuses the whole zip", "压缩包中有两个同名条目：HomeTint 会拒绝整个压缩包")
        if (lib.isZip && lib.source.length() > 256L shl 20) error("zip_size", null, "larger than 256 MB: HomeTint refuses it", "超过 256 MB：HomeTint 会拒绝导入")
        if (lib.base.isNotEmpty()) note("top_folder", lib.base, "everything is in one folder: HomeTint reads it as the top (fine)", "所有文件都在同一个文件夹中：HomeTint 会把它当作根目录（没问题）")
        if (lib.overLimit > 0) error("too_many", null, "${lib.overLimit} images past the limits (${LibraryZip.MAX_ENTRIES} icons, ${LibraryZip.MAX_EXTRA_ENTRIES} other pictures): they are not read",
            "超出上限（${LibraryZip.MAX_ENTRIES} 个图标、${LibraryZip.MAX_EXTRA_ENTRIES} 张其他图片）的 ${lib.overLimit} 张图片不会被读取")
        val hidden = lib.ignored.count { it.hidden }
        val harmless = lib.ignored.filter { it.harmless }
        for (i in lib.ignored) if (!i.hidden && !i.harmless) warn("ignored", i.path, "left out: ${i.why}", "不会被读取：${i.why}")
        if (harmless.size in 1..5) for (i in harmless) note("side_file", i.path, i.why, i.why)
        else if (harmless.isNotEmpty()) note("side_file", null, "${harmless.size} files that aren't images are left out (fine to keep): ${harmless.take(3).joinToString { it.path }}…",
            "${harmless.size} 个不是图片的文件不会被读取（保留也没关系）：${harmless.take(3).joinToString("、") { it.path }}……")
        if (hidden > 0) note("hidden", null, "$hidden hidden or system files (.DS_Store, __MACOSX…) are left out", "$hidden 个隐藏文件或系统文件（.DS_Store、__MACOSX 等）不会被读取")
    }

    private fun info() {
        val json = lib.infoJson
        when {
            lib.infoBytes == null && lib.entries.any { it.name == lib.base + LibraryZip.INFO } -> {
                error("info_size", LibraryZip.INFO, "larger than 1 MB: not read (the library loses its name, id, aliases and translations)", "超过 1 MB，不会被读取（图标库会失去名称、id、别名和翻译）")
                return
            }
            lib.infoBytes == null -> {
                note("no_info", null, "no ${LibraryZip.INFO}: read as a System redraw zip (Monet icons only, named after the file). `pack --name …` or `init` adds one",
                    "没有 ${LibraryZip.INFO}：按 System redraw 压缩包读取（只有莫奈图标，名称取文件名）。可以用 `pack --name …` 或 `init` 添加")
                return
            }
            json == null -> {
                error("info_json", LibraryZip.INFO, "not valid JSON: HomeTint shows the file name and says the info can't be read", "不是有效的 JSON：HomeTint 会显示文件名，并提示信息文件无法读取")
                return
            }
        }
        if (!utf8(lib.infoBytes)) warn("info_encoding", LibraryZip.INFO, "not UTF-8: names and descriptions come out garbled. Save it as UTF-8", "不是 UTF-8 编码：名称和描述会显示成乱码。请以 UTF-8 保存")
        if (lib.info.format > LibraryZip.FORMAT) note("format", LibraryZip.INFO, "\"format\" ${lib.info.format} is newer than this tool knows (${LibraryZip.FORMAT}): checked by the rules it knows", "\"format\" ${lib.info.format} 比本工具认识的（${LibraryZip.FORMAT}）新：按本工具已知的规则检查")

        text(json, "name", Limits.NAME_MAX, false, lib.info.name ?: "")
        if (lib.info.name == null) warn("name", LibraryZip.INFO, "no \"name\": HomeTint shows the file name instead", "没有 \"name\"：HomeTint 会改用文件名")
        text(json, "author", Limits.AUTHOR_MAX, false, lib.info.author)
        text(json, "designer", Limits.AUTHOR_MAX, false, lib.info.designer)
        text(json, "description", Limits.DESCRIPTION_MAX, true, lib.info.description)
        text(json, "version", Limits.VERSION_MAX, false, lib.info.version)
        text(json, "license", Limits.LICENSE_MAX, false, lib.info.license)
        if (lib.info.license.isEmpty()) note("license", LibraryZip.INFO, "no \"license\": the community server takes no library without one", "没有 \"license\"：社区服务器不接受没有许可的图标库")
        if (lib.info.version.isNotEmpty() && Versions.compare(lib.info.version, lib.info.version) == null)
            warn("version", LibraryZip.INFO, "\"version\" doesn't start with a number: newer and older versions can't be told apart", "\"version\" 不以数字开头：无法比较新旧版本")
        if (lib.info.version.isEmpty()) note("version", LibraryZip.INFO, "no \"version\": add one (e.g. \"1.0\") so updates can be compared", "没有 \"version\"：建议加上（例如 \"1.0\"），以便比较新旧版本")
        if (lib.info.id == null) {
            if (json["id"] != null) warn("id", LibraryZip.INFO, "\"id\" is not valid (3–100 letters, digits, . _ -): ignored, so updates won't find this library", "\"id\" 不合规则（3–100 个字母、数字、. _ -）：会被忽略，更新时找不到这个图标库")
            else note("id", LibraryZip.INFO, "no \"id\": add one (e.g. io.github.you.icons) so a new version updates this library instead of being a second one", "没有 \"id\"：建议加上（例如 io.github.你的名字.图标库名），这样新版本会更新原有的图标库，而不是另装一个")
        }
        val homepage = json["homepage"]
        if (homepage != null && (homepage as? String)?.isNotBlank() != false && lib.info.homepage == null)
            warn("homepage", LibraryZip.INFO, "\"homepage\" must be a full https:// address: ignored", "\"homepage\" 必须是 https:// 开头的完整网址：会被忽略")
        val shape = json["shape"]
        if (shape != null && shape != "keep" && shape != "system") warn("shape", LibraryZip.INFO, "\"shape\" is \"keep\" or \"system\": read as \"keep\"", "\"shape\" 只能是 \"keep\" 或 \"system\"：会按 \"keep\" 处理")

        val translations = json["translations"]
        if (translations != null) {
            val o = translations.asObject()
            if (o == null) warn("translations", LibraryZip.INFO, "\"translations\" must be an object: ignored", "\"translations\" 必须是对象：会被忽略")
            else {
                for ((tag, v) in o) {
                    if (Safe.languageTag(tag) == null) warn("translations", LibraryZip.INFO, "\"$tag\" is not a language code (en, ja, zh-TW…): ignored", "\"$tag\" 不是语言代码（en、ja、zh-TW 等）：会被忽略")
                    else if (v.asObject() == null) warn("translations", LibraryZip.INFO, "translation \"$tag\" must be an object with \"name\" / \"description\"", "翻译 \"$tag\" 必须是含 \"name\" / \"description\" 的对象")
                }
                if (o.count { (tag, v) -> Safe.languageTag(tag) != null && v.asObject() != null } > Limits.LANGUAGES_MAX) warn("translations", LibraryZip.INFO, "more than ${Limits.LANGUAGES_MAX} languages: the rest are ignored", "超过 ${Limits.LANGUAGES_MAX} 种语言：多出的会被忽略")
            }
        }
        val aliases = json["aliases"]
        if (aliases != null) {
            val o = aliases.asObject()
            if (o == null) warn("aliases", LibraryZip.INFO, "\"aliases\" must be an object: ignored", "\"aliases\" 必须是对象：会被忽略")
            else {
                for ((k, v) in o) {
                    val key = Safe.target(k)
                    val value = Safe.target(v as? String)
                    when {
                        key == null -> warn("alias", LibraryZip.INFO, "alias \"$k\": not a package name (or package/Activity): ignored", "别名 \"$k\"：不是合法的包名（或 包名/Activity）：会被忽略")
                        value == null -> warn("alias", LibraryZip.INFO, "alias \"$k\" → \"$v\": the value is not a package name (or package/Activity): ignored", "别名 \"$k\" → \"$v\"：值不是合法的包名（或 包名/Activity）：会被忽略")
                        key == value -> warn("alias", LibraryZip.INFO, "alias \"$k\" names itself: ignored", "别名 \"$k\" 指向自己：会被忽略")
                    }
                }
                if (o.count { (k, v) -> Safe.target(k).let { it != null && it != Safe.target(v as? String) } && Safe.target(v as? String) != null } > LibraryZip.MAX_ALIASES)
                    warn("aliases", LibraryZip.INFO, "more than ${LibraryZip.MAX_ALIASES} aliases: the rest are ignored", "别名超过 ${LibraryZip.MAX_ALIASES} 条：多出的会被忽略")
            }
        }
        val fallback = json["fallback"]
        if (fallback != null) {
            val scale = fallback.asObject()?.get("scale")
            when {
                fallback.asObject() == null -> warn("fallback", LibraryZip.INFO, "\"fallback\" must be an object: ignored", "\"fallback\" 必须是对象：会被忽略")
                scale != null && (scale !is Number || scale.toFloat() < LibraryZip.MIN_FALLBACK_SCALE || scale.toFloat() > LibraryZip.MAX_FALLBACK_SCALE) ->
                    warn("fallback", LibraryZip.INFO, "\"fallback\": \"scale\" is a number from 0.01 to 2: read as 1", "\"fallback\"：\"scale\" 必须是 0.01 到 2 之间的数字：会按 1 处理")
            }
        }
        val known = setOf("format", "name", "id", "author", "designer", "description", "version", "license", "homepage", "shape", "translations", "aliases", "fallback", "app", "app_version")
        for (k in json.keys) if (k !in known && !k.startsWith("x-"))
            note("unknown_field", LibraryZip.INFO, "\"$k\" is not a known field (ignored). Own fields are best named \"x-…\" so a future field can't clash", "\"$k\" 不是已知字段（会被忽略）。自用的字段建议以 \"x-\" 开头，以免与将来的字段重名")
    }

    /** A text field: wrong type, cleaned or cut. */
    private fun text(json: Map<String, Any?>, key: String, max: Int, multiline: Boolean, read: String) {
        val v = json[key] ?: return
        if (v !is String) {
            warn("field_type", LibraryZip.INFO, "\"$key\" must be text: ignored", "\"$key\" 必须是文本：会被忽略")
            return
        }
        val cleaned = Safe.text(v, v.length, multiline)
        when {
            cleaned.codePointCount(0, cleaned.length) > max -> warn("too_long", LibraryZip.INFO, "\"$key\" is longer than $max characters: cut to \"${read.take(24)}…\"", "\"$key\" 超过 $max 个字符：会被截断为 \"${read.take(24)}…\"")
            cleaned != v.trim() && v.isNotBlank() -> note("cleaned", LibraryZip.INFO, "\"$key\": control or invisible characters (or extra spaces) are removed", "\"$key\"：控制字符、不可见字符或多余空白会被移除")
        }
    }

    private fun images() {
        val seenApps = HashMap<String, String>()
        for (img in lib.images) {
            val item = img.item
            if (img.size > LibraryZip.MAX_ENTRY_BYTES) {
                warn("image_bytes", img.path, "larger than 2 MB: left out", "超过 2 MB：不会被读取")
                continue
            }
            val bytes = try {
                img.read()
            } catch (_: DamagedError) {
                warn("image_broken", img.path, "damaged in the zip: HomeTint leaves it out", "在压缩包中已损坏：HomeTint 不会使用它")
                continue
            }
            val size = ImageHeader.size(bytes)
            if (size == null) {
                warn("image_type", img.path, "not a PNG or WebP picture inside (whatever its name says): left out", "文件内容不是 PNG 或 WebP（与扩展名无关）：不会被读取")
                continue
            }
            val (w, h) = size
            if (w > LibraryZip.MAX_IMAGE_SIDE || h > LibraryZip.MAX_IMAGE_SIDE) {
                warn("image_large", img.path, "${w}×$h is over ${LibraryZip.MAX_IMAGE_SIDE} px: left out unread", "${w}×$h 超过 ${LibraryZip.MAX_IMAGE_SIDE} px：不会被读取")
                continue
            }
            if (w < LibraryZip.MIN_IMAGE_SIDE || h < LibraryZip.MIN_IMAGE_SIDE) {
                warn("image_small", img.path, "${w}×$h is under ${LibraryZip.MIN_IMAGE_SIDE} px: left out", "${w}×$h 小于 ${LibraryZip.MIN_IMAGE_SIDE} px：不会被读取")
                continue
            }
            usableImages++
            imageBytes += bytes.size
            val pixels = if (decodeImages && Pictures.isPng(bytes)) Pictures.decode(bytes) else null
            if (decodeImages && Pictures.isPng(bytes) && pixels == null) {
                warn("image_broken", img.path, "the PNG can't be decoded: HomeTint leaves it out", "PNG 无法解码：HomeTint 不会使用它")
                continue
            }
            if (pixels?.bitDepth16 == true) note("png16", img.path, "16 bits per channel: readers use 8 (`pack` converts it)", "每通道 16 位：读取时按 8 位处理（`pack` 会转换）")
            if (img.kind.extra) extraKeys += item to Pictures.sha256(bytes)
            when (img.kind) {
                LibraryZip.Kind.COVER -> {
                    if (cover) warn("cover_twice", img.path, "a second cover: HomeTint and the community server show the first", "第二张封面：HomeTint 和社区服务器只显示第一张")
                    cover = true
                }
                LibraryZip.Kind.MONO -> {
                    if (w != h) warn("mono_square", img.path, "${w}×$h is not square: HomeTint centres it on a square as wide as its longer side, so it no longer matches the 108 dp canvas", "${w}×$h 不是正方形：HomeTint 会把它居中放到边长等于长边的正方形上，图形就不再对应 108 dp 画布")
                    else if (w > Pictures.MONO_MAX) { oversized++; note("mono_size", img.path, "${w} px: HomeTint keeps ${Pictures.MONO_MAX} px (`pack` scales it ahead, for a smaller zip)", "${w} px：HomeTint 保存为 ${Pictures.MONO_MAX} px（`pack` 会提前缩小，压缩包更小）") }
                    if (pixels != null && !pixels.hasTransparency())
                        warn("mono_opaque", img.path, "no transparency HomeTint counts (alpha under ${LibraryZip.TRANSPARENT_ALPHA}): read as a picture, and HomeTint generates a shape from it. A Monet icon is a white shape on transparency", "没有 HomeTint 认可的透明区域（alpha 低于 ${LibraryZip.TRANSPARENT_ALPHA}）：会被当作普通图片，由 HomeTint 生成图形。莫奈图标应为白色图形加透明背景")
                    val file = img.path.substringAfterLast('/').substringBeforeLast('.')
                    val inPackage = img.path.split('/').let { it.size == 2 && Safe.isPackage(it[0]) }
                    if ((file == "icon" || file.endsWith("_icon")) && LibraryZip.colorTarget(img.path) == null && lib.described) {
                        if (inPackage) warn("activity_name", img.path, "\"${file.removeSuffix("_icon")}\" is not a full Activity class name: not a colour icon, read as a Monet icon for no app", "\"${file.removeSuffix("_icon")}\" 不是完整的 Activity 类名：不会被当作彩色图标，而是当作不对应任何应用的莫奈图标")
                        else warn("color_place", img.path, "named like a colour icon, but colour icons must be in a package folder (<package>/icon.png): read as a Monet icon", "名称像彩色图标，但彩色图标必须放在包名文件夹中（<包名>/icon.png）：会被当作莫奈图标")
                    }
                    val app = LibraryZip.appOf(item)
                    if (app == null) {
                        extraMonoPaths += img.path
                        val parts = img.path.split('/')
                        val dir = parts.getOrNull(parts.size - 2)
                        if ((file == "monochrome" || file.endsWith("_monochrome")) && dir != null && !Safe.isPackage(dir))
                            warn("package_name", img.path, "\"$dir\" is not a valid package name: this icon matches no app (it can still be picked by hand)", "\"$dir\" 不是合法的包名：这个图标不会匹配任何应用（仍可手动选用）")
                        else if (file.endsWith("_monochrome") && dir != null && Safe.isPackage(dir) && !(dir == "com.android.contacts" && file == "dialer_monochrome"))
                            warn("activity_name", img.path, "\"${file.removeSuffix("_monochrome")}\" is not a full Activity class name: this icon matches no app", "\"${file.removeSuffix("_monochrome")}\" 不是完整的 Activity 类名：这个图标不会匹配任何应用")
                    } else {
                        monoByApp.getOrPut(app) { ArrayList() } += img.path
                        seenApps.putIfAbsent("m:$app", img.path)?.let { first ->
                            warn("mono_twice", img.path, "a second Monet icon for $app (also $first): only one is used", "$app 有第二个莫奈图标（另一个是 $first）：只会使用其中一个")
                        }
                    }
                    pictures += Dedupe.Picture(img.path, false, Pictures.sha256(bytes))
                }
                LibraryZip.Kind.COLOR -> {
                    if (w != h) note("color_square", img.path, "${w}×$h is not square: HomeTint centres it on a transparent square (`pack` does it ahead)", "${w}×$h 不是正方形：HomeTint 会把它居中放到透明的正方形上（`pack` 会提前处理）")
                    else if (w > Pictures.COLOR_MAX) { oversized++; note("color_size", img.path, "${w} px: HomeTint keeps ${Pictures.COLOR_MAX} px (`pack` scales it ahead, for a smaller zip)", "${w} px：HomeTint 保存为 ${Pictures.COLOR_MAX} px（`pack` 会提前缩小，压缩包更小）") }
                    val app = LibraryZip.appOf(item)
                    if (app == null) {
                        // (".<name>_icon.png": a colour icon to pick by hand, §2.6.)
                        extraColorPaths += img.path
                        continue
                    }
                    colorByApp.getOrPut(app) { ArrayList() } += img.path
                    seenApps.putIfAbsent("c:$app", img.path)?.let { first ->
                        warn("color_twice", img.path, "a second colour icon for $app (also $first): only one is used", "$app 有第二个彩色图标（另一个是 $first）：只会使用其中一个")
                    }
                    pictures += Dedupe.Picture(img.path, true, Pictures.sha256(bytes))
                }
                LibraryZip.Kind.DAY -> {
                    if (w != h) note("color_square", img.path, "${w}×$h is not square: HomeTint centres it on a transparent square (`pack` does it ahead)", "${w}×$h 不是正方形：HomeTint 会把它居中放到透明的正方形上（`pack` 会提前处理）")
                    val (t, day) = LibraryZip.dayOf(img.path) ?: continue
                    days.getOrPut(t) { java.util.TreeSet() } += day
                }
                LibraryZip.Kind.MONO_DAY -> {
                    if (w != h) warn("mono_square", img.path, "${w}×$h is not square: HomeTint centres it on a square as wide as its longer side, so it no longer matches the 108 dp canvas", "${w}×$h 不是正方形：HomeTint 会把它居中放到边长等于长边的正方形上，图形就不再对应 108 dp 画布")
                    if (pixels != null && !pixels.hasTransparency())
                        warn("mono_opaque", img.path, "no transparency HomeTint counts (alpha under ${LibraryZip.TRANSPARENT_ALPHA}): read as a picture, and HomeTint generates a shape from it. A Monet icon is a white shape on transparency", "没有 HomeTint 认可的透明区域（alpha 低于 ${LibraryZip.TRANSPARENT_ALPHA}）：会被当作普通图片，由 HomeTint 生成图形。莫奈图标应为白色图形加透明背景")
                    val (t, day) = LibraryZip.dayOf(img.path, mono = true) ?: continue
                    monoDays.getOrPut(t) { java.util.TreeSet() } += day
                }
                LibraryZip.Kind.FALLBACK -> fallbackPictures++
                LibraryZip.Kind.LAYER, LibraryZip.Kind.DARK, LibraryZip.Kind.CLOCK, LibraryZip.Kind.DATE_BACKGROUND, LibraryZip.Kind.DYNAMIC ->
                    if (w != h) note("color_square", img.path, "${w}×$h is not square: HomeTint centres it on a transparent square (`pack` does it ahead)", "${w}×$h 不是正方形：HomeTint 会把它居中放到透明的正方形上（`pack` 会提前处理）")
                LibraryZip.Kind.MONO_CLOCK -> {
                    if (w != h) warn("mono_square", img.path, "${w}×$h is not square: HomeTint centres it on a square as wide as its longer side, so it no longer matches the 108 dp canvas", "${w}×$h 不是正方形：HomeTint 会把它居中放到边长等于长边的正方形上，图形就不再对应 108 dp 画布")
                    if (pixels != null && !pixels.hasTransparency())
                        warn("mono_opaque", img.path, "no transparency HomeTint counts (alpha under ${LibraryZip.TRANSPARENT_ALPHA}): read as a picture, and HomeTint generates a shape from it. A Monet icon is a white shape on transparency", "没有 HomeTint 认可的透明区域（alpha 低于 ${LibraryZip.TRANSPARENT_ALPHA}）：会被当作普通图片，由 HomeTint 生成图形。莫奈图标应为白色图形加透明背景")
                }
            }
        }
    }

    private fun aliases() {
        val aliases = lib.info.aliases
        if (aliases.isEmpty()) return
        for ((alias, of) in aliases) {
            val hasImages = monoByApp.containsKey(of) || colorByApp.containsKey(of)
            when {
                of in aliases -> warn("alias_chain", LibraryZip.INFO, "alias \"$alias\" → \"$of\", but \"$of\" is itself an alias: aliases don't chain, so this one does nothing", "别名 \"$alias\" → \"$of\"，但 \"$of\" 本身也是别名：别名不会连锁，这一条不起作用")
                !hasImages -> warn("alias_target", LibraryZip.INFO, "alias \"$alias\" → \"$of\": \"$of\" has no images in the library, so this does nothing", "别名 \"$alias\" → \"$of\"：图标库中没有 \"$of\" 的图片，这一条不起作用")
            }
            if (monoByApp.containsKey(alias) || colorByApp.containsKey(alias))
                warn("alias_own", LibraryZip.INFO, "\"$alias\" is an alias and has images of its own too: keep one of the two", "\"$alias\" 既是别名，又有自己的图片：请只保留其中一种")
        }
        val scan = LibraryZip.Scan(lib.base, lib.info, lib.images.map { it.item })
        aliasAdded = LibraryZip.aliasCount(scan)
        if (aliasAdded > LibraryZip.MAX_ALIASED) error("alias_count", LibraryZip.INFO, "aliases add $aliasAdded icons, over ${LibraryZip.MAX_ALIASED}: HomeTint and the community server refuse the zip", "别名一共添加 $aliasAdded 个图标，超过 ${LibraryZip.MAX_ALIASED}：HomeTint 和社区服务器都会拒绝这个压缩包")
    }

    /** An icon pack's extras (§2.4, §2.5): calendars with every day, the fallback, the entry points file. */
    private fun extras() {
        for ((mono, all) in listOf(false to days, true to monoDays)) for ((t, d) in all) {
            val suffix = if (mono) "monochrome" else "icon"
            val path = (if ('/' in t) t.substringBefore('/') + "/." + t.substringAfter('/') + "_${suffix}_" else "$t/.${suffix}_") + "<day>.png"
            val byApp = if (mono) monoByApp else colorByApp
            when {
                d.size < LibraryZip.DAYS -> warn("calendar_days", path, "${d.size} of ${LibraryZip.DAYS} day icons for $t: a calendar needs all of them, so none is used",
                    "$t 只有 ${d.size} / ${LibraryZip.DAYS} 张日期图标：日历需要全部 31 张，否则一张都不会使用")
                else -> {
                    if (calendarApps.add(t)) calendars++
                    val alias = lib.info.aliases[t]
                    if (!byApp.containsKey(t) && (alias == null || !byApp.containsKey(alias))) {
                        if (mono) note("calendar_icon", path, "$t has no Monet icon in the library: its day icons are used only where its Monet icon comes from this library",
                            "图标库中没有 $t 的莫奈图标：只有当它的莫奈图标来自这个图标库时，日期图标才会被使用")
                        else note("calendar_icon", path, "$t has no colour icon in the library: its day icons are used only where its colour icon comes from this library",
                            "图标库中没有 $t 的彩色图标：只有当它的彩色图标来自这个图标库时，日期图标才会被使用")
                    }
                }
            }
        }
        packExtras()
        if (fallbackPictures == 0 && lib.infoJson?.get("fallback") != null)
            note("fallback_files", LibraryZip.INFO, "\"fallback\" without .iconback_<n>.png, .iconmask.png or .iconupon.png does nothing",
                "没有 .iconback_<n>.png、.iconmask.png 或 .iconupon.png 时，\"fallback\" 不起作用")
        val e = lib.entryPoints ?: return
        if (!lib.described) {
            warn("entry_points", e.name, "without ${LibraryZip.INFO} this file is not read", "没有 ${LibraryZip.INFO} 时，这个文件不会被读取")
            return
        }
        if (e.size > LibraryZip.MAX_ENTRY_POINTS_BYTES) {
            warn("entry_points_size", e.name, "larger than 4 MB: not read", "超过 4 MB：不会被读取")
            return
        }
        val bytes = e.read()
        val json = moe.shiomi.hometint.format.Json.obj(bytes)
        if (json == null) {
            warn("entry_points", e.name, "not a JSON object: not read", "不是 JSON 对象：不会被读取")
            return
        }
        val read = LibraryZip.entryPoints(bytes)
        entryPoints = read.values.sumOf { it.size }
        val given = json.values.sumOf { (it as? List<*>)?.size ?: 1 }
        if (given > entryPoints) warn("entry_points", e.name, "${given - entryPoints} entries are not a package name with full Activity class names (or are listed twice): ignored",
            "${given - entryPoints} 条不是“包名 → 完整 Activity 类名”的形式（或重复）：会被忽略")
        val packages = apps().mapTo(HashSet()) { it.substringBefore('/') }
        val unused = read.keys.filter { it !in packages }
        if (unused.isNotEmpty()) note("entry_points_unused", e.name,
            "${unused.size} packages have no icon in the library (${unused.take(3).joinToString()}${if (unused.size > 3) "…" else ""}): their entry points are not used (`pack` leaves them out)",
            "${unused.size} 个包名在图标库中没有图标（${unused.take(3).joinToString("、")}${if (unused.size > 3) "……" else ""}）：它们的入口不会被使用（`pack` 会省去）")
    }

    /** Adaptive icons' layers, clocks, calendars' backgrounds (§2.7–§2.9) and the pack data file (§2.10). */
    private fun packExtras() {
        val data = lib.packData?.let { e ->
            when {
                !lib.described -> { warn("pack_data", e.name, "without ${LibraryZip.INFO} this file is not read", "没有 ${LibraryZip.INFO} 时，这个文件不会被读取"); null }
                e.size > LibraryZip.MAX_PACK_DATA_BYTES -> { warn("pack_data_size", e.name, "larger than 4 MB: not read", "超过 4 MB：不会被读取"); null }
                else -> LibraryZip.packData(e.read()) ?: run { warn("pack_data", e.name, "not a JSON object: not read", "不是 JSON 对象：不会被读取"); null }
            }
        } ?: LibraryZip.PackData()
        packDataRead = data
        val items = lib.images.map { it.item }
        val scan = LibraryZip.Scan(lib.base, lib.info, items, packData = data)
        val layeredIcons = LibraryZip.layered(scan)
        layered = layeredIcons.size
        val withIcon = layeredIcons.flatMap { listOfNotNull(it.foreground, it.background) }.mapTo(HashSet()) { it.path }
        for (item in items) if (item.kind == LibraryZip.Kind.LAYER && item.path !in withIcon)
            warn("layer_icon", item.path, "no colour icon beside it (${LibraryZip.layerOf(item.path)?.icons?.first()}): this layer is not used",
                "旁边没有对应的彩色图标（${LibraryZip.layerOf(item.path)?.icons?.first()}）：这个图层不会被使用")
        val dark = LibraryZip.darks(scan)
        darks = dark.keys.count { it.kind == LibraryZip.Kind.COLOR }
        val darkUsed = dark.values.mapTo(HashSet()) { it.path }
        for (item in items) if (item.kind == LibraryZip.Kind.DARK && item.path !in darkUsed)
            warn("dark_icon", item.path, "no picture beside it that it is the dark one of (${LibraryZip.darkOf(item.path)?.first()}): not used",
                "旁边没有它对应的图片（${LibraryZip.darkOf(item.path)?.first()}）：这张深色图片不会被使用")
        darkLive(scan, dark)
        val clockIcons = LibraryZip.clocks(scan)
        clocks = clockIcons.size
        val clockTargets = items.mapNotNull { if (it.kind == LibraryZip.Kind.CLOCK || it.kind == LibraryZip.Kind.MONO_CLOCK) LibraryZip.clockOf(it.path)?.target else null }.toSet()
        for (t in clockTargets) {
            val c = data.clocks[t]
            val used = clockIcons.firstOrNull { it.target == t }
            when {
                c == null -> warn("clock_data", t, "clock layers without an entry under \"clocks\" in ${LibraryZip.PACK_DATA}: they are not used",
                    "有时钟图层，但 ${LibraryZip.PACK_DATA} 的 \"clocks\" 中没有它：这些图层不会被使用")
                used == null -> warn("clock_layers", t, "a layer for each role in ${LibraryZip.PACK_DATA} is missing, or no hand turns: the clock is not used",
                    "缺少 ${LibraryZip.PACK_DATA} 中某个角色对应的图层，或没有会转动的指针：这个时钟不会被使用")
                (c.layers.isNotEmpty() && used.layers.isEmpty()) || (c.monoLayers.isNotEmpty() && used.monoLayers.isEmpty()) ->
                    warn("clock_layers", t, "a layer of its colour or Monet set is missing: that set is not used", "彩色或莫奈图层中缺了一张：这一组不会被使用")
            }
            val alias = lib.info.aliases[t]
            if (used != null && t !in colorByApp && t !in monoByApp && (alias == null || (alias !in colorByApp && alias !in monoByApp)))
                note("clock_icon", t, "$t has no icon in the library: launchers that don't turn hands show nothing for it", "图标库中没有 $t 的图标：不会转动指针的启动器不会为它显示图标")
        }
        for (t in data.clocks.keys - clockTargets) note("clock_data", LibraryZip.PACK_DATA, "\"clocks\" names $t, which has no clock layers: ignored", "\"clocks\" 中的 $t 没有时钟图层：会被忽略")
        dateBackgrounds = LibraryZip.dateBackgrounds(scan).size
        dynamicApps = LibraryZip.dynamicPictures(scan).size
        limits(scan)
        val listed = data.categories.sumOf { it.second.size } + data.special.values.sumOf { it.size }
        val found = LibraryZip.categories(scan).sumOf { it.second.size } + LibraryZip.special(scan).values.sumOf { it.size }
        categories = LibraryZip.categories(scan).size
        special = LibraryZip.special(scan).size
        if (found < listed) warn("pack_data_paths", LibraryZip.PACK_DATA, "${listed - found} paths name no icon in the library: ignored", "${listed - found} 个路径没有对应的图标：会被忽略")
    }

    /**
     * Clocks, calendars and calendars' backgrounds in dark mode (§2.12), of [dark] ([LibraryZip.darks]): a calendar's dark
     * days that aren't all there; one that stays light beside an icon of its app that has a dark picture; the text on a
     * dark background, whose colours are light mode's.
     */
    private fun darkLive(scan: LibraryZip.Scan, dark: Map<LibraryZip.Item, LibraryZip.Item>) {
        val darkPaths = dark.keys.filter { it.kind == LibraryZip.Kind.COLOR }.mapTo(HashSet()) { it.path }
        // (Whether app [t]'s colour icon turns dark: its own first one, its alias's app's without one.)
        fun iconTurns(t: String) = (colorByApp[t] ?: lib.info.aliases[t]?.let { colorByApp[it] })?.first()?.let { it in darkPaths } == true
        val calendars = LibraryZip.calendars(scan)
        darkCalendars = calendars.count { LibraryZip.darkDays(it, dark) != null }
        for (c in calendars) {
            if (LibraryZip.dayOf(c.days[0].path)?.first != c.target) continue
            val path = LibraryZip.appExtraPath(c.target, "icon_<day>_dark.png")
            val n = c.days.count { it in dark }
            if (n in 1 until LibraryZip.DAYS) warn("calendar_dark_days", path, "$n of ${LibraryZip.DAYS} dark day icons for ${c.target}: all of them are needed, so none is used",
                "${c.target} 只有 $n / ${LibraryZip.DAYS} 张深色日期图标：需要全部 31 张，否则一张都不会使用")
            else if (n == 0 && iconTurns(c.target)) note("calendar_dark", path, "${c.target}'s icon has a dark version, its calendar doesn't: the day's icon stays light in dark mode",
                "${c.target} 的图标有深色版本，日历没有：深色模式下日期图标仍是浅色")
        }
        val clocks = LibraryZip.clocks(scan)
        darkClocks = clocks.count { LibraryZip.darkLayers(it, dark) != null }
        for (c in clocks) {
            if (c.layers.isEmpty() || LibraryZip.clockOf(c.layers[0].second.path)?.target != c.target) continue
            if (LibraryZip.darkLayers(c, dark) == null && iconTurns(c.target)) note("clock_dark", LibraryZip.appExtraPath(c.target, "clock_<n>_dark.png"),
                "${c.target}'s icon has a dark version, its clock doesn't: the clock stays light in dark mode", "${c.target} 的图标有深色版本，时钟没有：深色模式下时钟仍是浅色")
        }
        val backgrounds = LibraryZip.dateBackgrounds(scan)
        darkDateBackgrounds = backgrounds.values.count { it in dark }
        if (darkDateBackgrounds > 0 && scan.packData.calendarText?.dark == null) note("calendar_text_dark", LibraryZip.PACK_DATA,
            "calendar backgrounds have a dark version, \"calendarText\" has no \"dark\" colours: the date on them is written in light mode's",
            "日历底图有深色版本，但 \"calendarText\" 中没有 \"dark\" 颜色：深色底图上的日期会使用浅色模式的颜色")
    }

    /**
     * What is read only up to a limit: clocks, categories and keywords the pack data file names past theirs are left out,
     * and HomeTint keeps at most [LibraryZip.MAX_CALENDARS] calendars of each kind and calendars' backgrounds and
     * [LibraryZip.MAX_CLOCKS] clocks, aliases' included (theirs last).
     */
    private fun limits(scan: LibraryZip.Scan) {
        val raw = lib.packData?.takeIf { lib.described && it.size <= LibraryZip.MAX_PACK_DATA_BYTES }?.read()?.let(Json::obj)
        raw?.obj("calendarText")?.let { m ->
            // (Dark mode's in an object of the same colours, "dark".)
            val dark = m.obj("dark")
            val given = m.filter { (k, _) -> k != "dark" || dark == null }.entries + dark.orEmpty().entries
            for ((k, v) in given) if (k !in listOf("weekday", "date", "shadow") || LibraryZip.color(v as? String) == null)
                warn("calendar_text", LibraryZip.PACK_DATA, "\"calendarText\" has \"$k\", which is not weekday, date or shadow with a colour (#RRGGBB or #AARRGGBB): ignored",
                    "\"calendarText\" 中的 \"$k\" 不是带颜色值（#RRGGBB 或 #AARRGGBB）的 weekday、date 或 shadow：会被忽略")
        }
        val given = raw?.obj("clocks")?.size ?: 0
        if (given > LibraryZip.MAX_CLOCKS) warn("clock_count", LibraryZip.PACK_DATA, "\"clocks\" names $given clocks: only the first ${LibraryZip.MAX_CLOCKS} are read",
            "\"clocks\" 中有 $given 个时钟：只会读取前 ${LibraryZip.MAX_CLOCKS} 个")
        else LibraryZip.clocks(scan).size.takeIf { it > LibraryZip.MAX_CLOCKS }?.let { n ->
            warn("clock_count", LibraryZip.INFO, "$n clocks with aliases': HomeTint keeps the first ${LibraryZip.MAX_CLOCKS} (aliases' last)",
                "算上别名共有 $n 个时钟：HomeTint 只保留前 ${LibraryZip.MAX_CLOCKS} 个（别名的排在最后）")
        }
        val categories = (raw?.get("categories") as? List<*>)?.size ?: 0
        if (categories > LibraryZip.MAX_CATEGORIES) warn("category_count", LibraryZip.PACK_DATA, "$categories categories: only the first ${LibraryZip.MAX_CATEGORIES} are read",
            "有 $categories 个分类：只会读取前 ${LibraryZip.MAX_CATEGORIES} 个")
        val listed = (raw?.get("categories") as? List<*>).orEmpty().sumOf { ((it.asObject()?.get("icons")) as? List<*>)?.size ?: 0 }
        if (listed > LibraryZip.MAX_CATEGORY_ICONS) warn("category_count", LibraryZip.PACK_DATA, "the categories list $listed icons: only the first ${LibraryZip.MAX_CATEGORY_ICONS} are read",
            "分类中一共列出 $listed 个图标：只会读取前 ${LibraryZip.MAX_CATEGORY_ICONS} 个")
        val keywords = raw?.obj("special")?.size ?: 0
        if (keywords > LibraryZip.MAX_SPECIAL) warn("special_count", LibraryZip.PACK_DATA, "\"special\" names $keywords keywords: only the first ${LibraryZip.MAX_SPECIAL} are read",
            "\"special\" 中有 $keywords 个关键字：只会读取前 ${LibraryZip.MAX_SPECIAL} 个")
        for (mono in listOf(false, true)) {
            val n = LibraryZip.calendars(scan, mono).size
            if (n > LibraryZip.MAX_CALENDARS) warn("calendar_count", null,
                "$n ${if (mono) "Monet" else "colour"} calendars with aliases': HomeTint keeps the first ${LibraryZip.MAX_CALENDARS} (aliases' last)",
                "算上别名共有 $n 个${if (mono) "莫奈" else "彩色"}日历：HomeTint 只保留前 ${LibraryZip.MAX_CALENDARS} 个（别名的排在最后）")
        }
        val backgrounds = LibraryZip.dateBackgrounds(scan).size
        if (backgrounds > LibraryZip.MAX_CALENDARS) warn("calendar_count", null,
            "$backgrounds calendar backgrounds with aliases': HomeTint keeps the first ${LibraryZip.MAX_CALENDARS} (aliases' last)",
            "算上别名共有 $backgrounds 个日历底图：HomeTint 只保留前 ${LibraryZip.MAX_CALENDARS} 个（别名的排在最后）")
        val dynamicByApp = HashMap<String, Int>()
        for (item in scan.items) if (item.kind == LibraryZip.Kind.DYNAMIC) LibraryZip.dynamicOf(item.path)?.let { dynamicByApp.merge(it.target, 1, Int::plus) }
        if (dynamicByApp.size > LibraryZip.MAX_DYNAMIC_APPS) warn("dynamic_count", null,
            "dynamic pictures of ${dynamicByApp.size} apps: HomeTint keeps those of the first ${LibraryZip.MAX_DYNAMIC_APPS}",
            "共有 ${dynamicByApp.size} 个应用的动态图：HomeTint 只保留前 ${LibraryZip.MAX_DYNAMIC_APPS} 个应用的")
        for ((t, n) in dynamicByApp) if (n > LibraryZip.MAX_DYNAMIC_PICTURES) warn("dynamic_count", t,
            "$n dynamic pictures: HomeTint keeps the first ${LibraryZip.MAX_DYNAMIC_PICTURES}",
            "有 $n 张动态图：HomeTint 只保留前 ${LibraryZip.MAX_DYNAMIC_PICTURES} 张")
    }

    /** Apps with any icon, aliases included. */
    fun apps(): Set<String> {
        val all = LinkedHashSet<String>()
        all += monoByApp.keys
        all += colorByApp.keys
        for ((alias, of) in lib.info.aliases) if (of in monoByApp || of in colorByApp) all += alias
        return all
    }
}
