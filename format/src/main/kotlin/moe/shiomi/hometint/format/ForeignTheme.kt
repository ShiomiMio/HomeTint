// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Other systems' theme files, read for their app icons and rewritten in a Huawei theme's layout ([toHwt]), which
 * [HwtTheme.toLibrary] then reads as any Huawei theme: so a library, an icon pack and a Huawei / Honor theme can be made
 * of them. Only pictures and the description are read: nothing a theme declares is followed, nested zips are copied
 * out with the same limits as the theme itself, and names that are not a package or class name are skipped.
 *
 * - HyperOS / MIUI (".mtz"): "description.xml" and an "icons" zip of "res/drawable[-sw720dp][-<density>]/<name>.png",
 *   the name a package, an activity's class name, or "<package>#<class>" (miui.content.res.ThemeResourcesSystem,
 *   IconCustomizer); "icon_mask.png", "icon_background.png", "icon_border.png" beside them; a "dynamicicons" zip of
 *   calendars', clocks' and weather icons ("layer_animating_icons/<package>/<layer>/{fancy,quiet}/…").
 * - OriginOS (".itz"): "description.xml" (vivo's, root element "theme") and "icons/<package or class>.png", or the
 *   same in "themeicon/icons.zip"; the look for other apps in "launcher/" ("icon_mask.png", "icon_bg.png",
 *   "icon_border.png").
 * - ColorOS / OxygenOS (the theme store's ".ctd", or a theme's folder): "themeInfo.xml" (title, author, version) and
 *   an icons module, a zip in "resources/" or the folder itself: "allApps.xml" ("<icon name=… package=…/>", one picture
 *   for one or more packages) and the pictures in "res/drawable-xxhdpi/" (com.heytap.themestore's IconImporter).
 *   ColorOS's built-in theme (/my_product/media/theme) has its icons in "uxicons/<density>/<package>/" instead.
 *   A paid theme's modules are encrypted: none of them is a zip, and the theme has no icons that can be read.
 */
object ForeignTheme {
    enum class Kind { HYPEROS, ORIGINOS, COLOROS }

    /** A theme with no icons that can be read; [locked]: its modules are encrypted (a paid ColorOS theme). */
    class EmptyException(val locked: Boolean = false) : java.io.IOException(if (locked) "encrypted" else "no icons")

    /** What kind of theme [zip] is; null for a Huawei / Honor theme, a library and anything else. */
    fun kindOf(zip: ZipFile): Kind? {
        val names = ArrayList<String>()
        for (e in zip.entries()) {
            if (names.size >= LibraryZip.MAX_ENTRIES) return null
            names += if (e.isDirectory && !e.name.endsWith("/")) e.name + "/" else e.name
        }
        return kindOf(names) { n -> zip.getEntry(n)?.let { e -> zip.getInputStream(e).use { LibraryZip.readLimited(it, MAX_DESCRIPTION) } } }
    }

    /** [kindOf] told from a zip's entry [names] (folders end in "/"), [read] giving an entry's bytes. */
    fun kindOf(names: List<String>, read: (String) -> ByteArray?): Kind? {
        var description = false
        var iconsZip = false
        var iconsFolder = false
        var vivo = false
        var vivoMask = false
        var oppo = false
        for ((i, raw) in names.withIndex()) {
            if (i >= LibraryZip.MAX_ENTRIES) return null
            val name = raw.replace('\\', '/')
            val file = name.trimEnd('/').substringAfterLast('/')
            if (file == LibraryZip.INFO) return null
            // (ColorOS's modules are in "resources/"; its icons module is "resources/icons"; its built-in theme's icons
            // are in "uxicons/".)
            if (file == COLOROS_INFO || file == COLOROS_ICONS || name == "resources/icons" || UX_FILE.containsMatchIn(name)) oppo = true
            when {
                name == HwtTheme.DESCRIPTION -> description = true
                name == HwtTheme.ICONS -> iconsZip = true
                name.startsWith("icons/") -> iconsFolder = true
                name == "themeicon/icons.zip" || name.startsWith("launcher/icon_") -> vivo = true
            }
            if (name == "launcher/icon_mask.png") vivoMask = true
        }
        val text = (if (description) read(HwtTheme.DESCRIPTION) else null)?.let(HwtTheme::decode)
        if (text != null && text.contains("<HwTheme")) return null
        if (text != null && text.contains("<theme")) when {
            iconsZip -> return Kind.HYPEROS
            iconsFolder || vivo -> return Kind.ORIGINOS
        }
        // A theme as a system keeps it in use (no description), or one whose description is another: told by what it has.
        return when {
            oppo -> Kind.COLOROS
            iconsZip -> Kind.HYPEROS
            iconsFolder && vivoMask -> Kind.ORIGINOS
            else -> null
        }
    }

    /** The first four bytes of [i] (fewer at its end). */
    private fun head(i: InputStream): ByteArray {
        val b = ByteArray(4)
        var got = 0
        while (got < 4) {
            val n = i.read(b, got, 4 - got)
            if (n < 0) return b.copyOf(got)
            got += n
        }
        return b
    }

    private fun isZipHead(b: ByteArray) = b.size >= 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() &&
        (b[2].toInt() == 3 && b[3].toInt() == 4 || b[2].toInt() == 5 && b[3].toInt() == 6)

    /**
     * Whether ColorOS theme [zip] is locked: modules in "resources/" none of which is a zip (encrypted for the buyer)
     * and no icons list of its own. Told from each module's first bytes, nothing copied.
     */
    fun locked(zip: ZipFile): Boolean {
        var modules = 0
        for (e in zip.entries()) {
            if (e.isDirectory) continue
            val name = e.name.replace('\\', '/')
            if (name == COLOROS_ICONS || name.endsWith("/$COLOROS_ICONS")) return false
            if (!name.startsWith("resources/")) continue
            if (++modules > 256) return false
            if (zip.getInputStream(e).use { isZipHead(head(it)) }) return false
        }
        return modules > 0
    }

    /** A theme file's system, as [identify] tells it. */
    enum class System { HUAWEI, HYPEROS, ORIGINOS, COLOROS, ONEUI }

    /** What a theme file is: its [system], what it says about itself, and the entry of its cover picture. */
    class Identity(val system: System, val description: HwtTheme.Description, val cover: String?)

    /**
     * What a file is, told from its zip entry [names] and a few small entries ([read]: an entry's bytes up to a limit):
     * a theme of one of the systems HomeTint reads (One UI's packages by their "assets/themes.json"), or null.
     */
    fun identify(names: List<String>, read: (String, Int) -> ByteArray?): Identity? {
        if (names.any { it == LibraryZip.INFO }) return null
        if ("AndroidManifest.xml" in names && "assets/themes.json" in names) {
            val json = read("assets/themes.json", 256 shl 10)?.let { String(it, Charsets.UTF_8) } ?: return null
            val title = Regex("\"header\"\\s*:\\s*\\{[^}]*?\"title\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)?.groupValues?.get(1)
                ?.replace("\\\"", "\"")?.replace("\\\\", "\\").orEmpty()
            return Identity(System.ONEUI, HwtTheme.Description(title = Safe.text(title, Limits.NAME_MAX)), cover(names))
        }
        if (HwtTheme.DESCRIPTION in names && HwtTheme.ICONS in names) {
            val d = read(HwtTheme.DESCRIPTION, MAX_DESCRIPTION)
            if (d != null && HwtTheme.decode(d).contains("<HwTheme")) return Identity(System.HUAWEI, HwtTheme.description(d), cover(names))
        }
        val kind = kindOf(names) { read(it, MAX_DESCRIPTION) } ?: return null
        val d = when (kind) {
            Kind.COLOROS -> names.firstOrNull { it == COLOROS_INFO || it.endsWith("/$COLOROS_INFO") }?.let { read(it, MAX_DESCRIPTION) }?.let(::colorOsDescription)
            else -> read(HwtTheme.DESCRIPTION, MAX_DESCRIPTION)?.let(::description)
        } ?: HwtTheme.Description()
        val system = when (kind) {
            Kind.HYPEROS -> System.HYPEROS
            Kind.ORIGINOS -> System.ORIGINOS
            Kind.COLOROS -> System.COLOROS
        }
        return Identity(system, d, cover(names))
    }

    private val PREVIEW_FOLDERS = listOf("preview/", "previews/", "preview_vos/", "assets/preview/")
    private val PICTURE = Regex(".*\\.(jpe?g|png|webp)$", RegexOption.IGNORE_CASE)

    /** A theme's cover among [names]: in a preview folder, a cover first, then a home screen or icons preview. */
    private fun cover(names: List<String>): String? {
        val pictures = names.filter { n -> PREVIEW_FOLDERS.any { n.startsWith(it) } && PICTURE.matches(n) && n.count { it == '/' } <= 2 }
        if (pictures.isEmpty()) return null
        val sorted = pictures.sorted()
        fun first(vararg words: String) = words.firstNotNullOfOrNull { w -> sorted.firstOrNull { it.substringAfterLast('/').contains(w, ignoreCase = true) } }
        return first("cover", "thumbnail", "launcher", "desktop", "icons", "icon") ?: sorted.first()
    }

    /** What [zip], a theme of [kind], says about itself (read without its icons). */
    fun describe(zip: ZipFile, kind: Kind): HwtTheme.Description {
        fun read(name: String) = zip.entries().asSequence().firstOrNull { !it.isDirectory && it.name.replace('\\', '/').let { n -> n == name || n.endsWith("/$name") } }
            ?.let { e -> zip.getInputStream(e).use { LibraryZip.readLimited(it, MAX_DESCRIPTION) } }
        return when (kind) {
            Kind.COLOROS -> read(COLOROS_INFO)?.let(::colorOsDescription)
            else -> zip.getEntry(HwtTheme.DESCRIPTION)?.let { e -> zip.getInputStream(e).use { LibraryZip.readLimited(it, MAX_DESCRIPTION) } }?.let(::description)
        } ?: HwtTheme.Description()
    }

    /** What a theme says about itself, as a Huawei theme's description has it. */
    fun description(bytes: ByteArray): HwtTheme.Description {
        val text = HwtTheme.decode(bytes)
        fun clean(s: String?, max: Int, multiline: Boolean = false) = s?.let { Safe.text(HwtTheme.unescape(it), max, multiline) }.orEmpty()
        fun localized(group: String, tag: String, max: Int, multiline: Boolean = false): Pair<String, String> {
            val block = HwtTheme.element(text, group) ?: return "" to ""
            val all = Regex("<$tag(\\s[^>]*)?>").findAll(block).mapNotNull { m ->
                val locale = Regex("locale\\s*=\\s*[\"']([A-Za-z_-]{1,12})[\"']").find(m.groupValues[1])?.groupValues?.get(1).orEmpty()
                val end = block.indexOf("</$tag", m.range.last + 1).takeIf { it >= 0 } ?: return@mapNotNull null
                locale.lowercase().replace('-', '_') to clean(block.substring(m.range.last + 1, end), max, multiline)
            }.filter { it.second.isNotEmpty() }.toList()
            val cn = all.firstOrNull { it.first == "zh_cn" }?.second ?: all.firstOrNull { it.first.startsWith("zh") }?.second.orEmpty()
            val en = all.firstOrNull { it.first.startsWith("en") }?.second ?: all.firstOrNull { !it.first.startsWith("zh") }?.second.orEmpty()
            return en to cn
        }
        val (title, titleCn) = localized("titles", "title", Limits.NAME_MAX)
        val (author, authorCn) = localized("authors", "author", Limits.AUTHOR_MAX)
        val (designer, designerCn) = localized("designers", "designer", Limits.AUTHOR_MAX)
        val (brief, briefCn) = localized("descriptions", "description", Limits.DESCRIPTION_MAX, multiline = true)
        val plainTitle = clean(HwtTheme.element(text, "title"), Limits.NAME_MAX)
        return HwtTheme.Description(
            title = title.ifEmpty { plainTitle.takeIf { titleCn.isEmpty() }.orEmpty() },
            titleCn = titleCn,
            author = author.ifEmpty { authorCn }.ifEmpty { clean(HwtTheme.element(text, "author"), Limits.AUTHOR_MAX) },
            designer = designer.ifEmpty { designerCn }.ifEmpty { clean(HwtTheme.element(text, "designer"), Limits.AUTHOR_MAX) },
            version = clean(HwtTheme.element(text, "version"), Limits.VERSION_MAX),
            brief = briefCn.ifEmpty { brief }.ifEmpty { clean(HwtTheme.element(text, "description"), Limits.DESCRIPTION_MAX, true) },
        )
    }

    /**
     * Theme [zip] of [kind] written to [out] as a Huawei theme: its description, and an icons module with each app's
     * icon ("<package or class>.png", the largest a HyperOS theme has), its look for other apps (icon_mask.png,
     * icon_background.png, icon_border.png; HyperOS's icon shape drawn as icon_mask.png when it has no such picture),
     * calendars' backgrounds ("dynamic_icons/<package>/calendar_background.png"), HyperOS's clocks as Huawei's
     * ("dynamic_icons/<package>/ic_deskclock_dial.png", "…_hour", "…_minute", "…_second": hands placed on the dial's
     * canvas by [pictures]; none without) and HyperOS's icons for dark mode ("<package or class>/dark.png", which
     * [HwtTheme.toLibrary] reads; Huawei's themes have none). Nested zips are copied into [temp] (deleted again), all of
     * it counted against [budget] bytes ([HwtTheme.TooLargeException] past it). Returns the icons written;
     * [EmptyException] when there are none.
     */
    fun toHwt(zip: ZipFile, kind: Kind, out: OutputStream, budget: Long, temp: File, pictures: HwtTheme.Pictures? = null): Int {
        val reader = Reader(budget, temp)
        try {
            val icons = LinkedHashMap<String, Source>()
            val fallback = LinkedHashMap<String, Source>()
            val dynamic = LinkedHashMap<String, Source>()
            val darks = LinkedHashMap<String, Source>()
            val made = LinkedHashMap<String, ByteArray>()
            val outer = Tree.of(zip, reader)
            var description = outer.read(HwtTheme.DESCRIPTION, MAX_DESCRIPTION)?.let(::description) ?: HwtTheme.Description()
            var locked = false
            when (kind) {
                Kind.HYPEROS -> {
                    hyperOs(outer, icons, fallback, dynamic, darks, made, pictures)
                    // (An icons module with ColorOS's list in it: ColorOS's theme in use.)
                    if (icons.isEmpty()) outer.nested(HwtTheme.ICONS)?.let { colorOs(it, icons) {} }
                }
                Kind.ORIGINOS -> originOs(outer, icons, fallback)
                Kind.COLOROS -> colorOs(outer, icons) { locked = true }?.let { description = it }
            }
            val built = if (kind == Kind.COLOROS) colorOsBuiltIn(outer, icons.keys, made, pictures) else 0
            if (icons.isEmpty() && built == 0) throw EmptyException(locked)
            write(out, description, icons, fallback, dynamic, temp, darks, made)
            return icons.size + built
        } finally {
            reader.close()
        }
    }

    private const val MAX_DESCRIPTION = 64 shl 10

    // ---- HyperOS ---------------------------------------------------------------------------------------------------

    private val DRAWABLE = Regex("^res/drawable(-sw\\d{1,4}dp)?(?:-(xxxhdpi|xxhdpi|xhdpi|hdpi|mdpi|ldpi|tvdpi|nodpi|anydpi|\\d{2,4}dpi))?(?:-v\\d{1,2})?/([^/]+)$")

    private fun density(q: String?): Int = when (q) {
        null, "", "nodpi", "anydpi" -> 0
        "xxxhdpi" -> 640
        "xxhdpi" -> 480
        "xhdpi" -> 320
        "hdpi" -> 240
        "tvdpi" -> 213
        "mdpi" -> 160
        "ldpi" -> 120
        else -> q.removeSuffix("dpi").toIntOrNull() ?: 0
    }

    /**
     * HyperOS's own names for apps that are another app's on HyperOS (IconCustomizer.sIconMapping: the launcher reads
     * the second name's icon for the first app): an icon under the second name only is also the first app's.
     */
    internal val HYPEROS_ALIASES = listOf(
        "com.android.contacts.activities.TwelveKeyDialer" to "com.android.contacts.TwelveKeyDialer",
        "com.miui.weather2" to "com.miui.weather",
        "com.miui.gallery" to "com.android.gallery",
        "com.android.gallery3d" to "com.cooliris.media",
        "com.xiaomi.market" to "com.miui.supermarket",
        "com.wali.miui.networkassistant" to "com.android.monitor",
        "com.xiaomi.scanner" to "com.miui.barcodescanner",
        "com.miui.calculator" to "com.android.calculator2",
        "com.xiaomi.misettings" to "com.android.settings",
        "com.miui.themestore" to "com.android.thememanager",
        "com.miui.securitymanager" to "com.miui.securitycenter",
    )

    private val CALENDARS = setOf("com.android.calendar", "com.xiaomi.calendar", "com.miui.calendar")

    private fun hyperOs(outer: Tree, icons: MutableMap<String, Source>, fallback: MutableMap<String, Source>,
                        dynamic: MutableMap<String, Source>, darks: MutableMap<String, Source>, made: MutableMap<String, ByteArray>,
                        pictures: HwtTheme.Pictures?) {
        val inner = outer.nested(HwtTheme.ICONS) ?: return
        // The largest picture of each name (a phone's own screen width first: no "-sw720dp"); in dark mode, those under
        // "nightmode/" (the same tree again, IconCustomizer's night icons).
        class Best(val src: Source, val rank: Int)
        val best = LinkedHashMap<String, Best>()
        val night = LinkedHashMap<String, Best>()
        for (full in inner.names) {
            val dark = full.startsWith(NIGHT)
            val name = full.removePrefix(NIGHT)
            val m = DRAWABLE.find(name)
            val file = m?.groupValues?.get(3) ?: name.takeIf { '/' !in it } ?: continue
            val rank = density(m?.groupValues?.get(2)) * 2 + if (m?.groupValues?.get(1).isNullOrEmpty()) 1 else 0
            val stem = picture(file) ?: continue
            val key = when (stem.lowercase()) {
                "icon_mask", "icon_background", "icon_border" -> "#" + stem.lowercase()
                else -> {
                    // "<package>#<class>": the class's icon (a class starting with "." is the package's).
                    val pkg = stem.substringBefore('#')
                    val cls = stem.substringAfter('#', "").let { if (it.startsWith(".")) pkg + it else it }
                    (cls.ifEmpty { pkg }).takeIf { HwtTheme.stemOf("$it.png") != null } ?: continue
                }
            }
            val into = if (dark) night else best
            val had = into[key]
            if (had == null || rank > had.rank) into[key] = Best(Source(inner, full), rank)
        }
        for ((key, b) in best) {
            if (key.startsWith("#")) fallback[key.substring(1)] = b.src else icons[key] = b.src
        }
        for ((key, b) in night) if (key in icons) darks[key] = b.src
        for ((app, named) in HYPEROS_ALIASES) {
            if (app !in icons) icons[named]?.let { icons[app] = it; darks[named]?.let { d -> darks[app] = d } }
        }
        // The icon shape (an SVG path) when the theme has no mask picture: what the launcher cuts other apps' icons to.
        if ("icon_mask" !in fallback) {
            inner.read(HyperOsParts.TRANSFORM_CONFIG, MAX_DESCRIPTION)?.let(HyperOsParts::iconMaskPath)?.let(HyperOsParts::maskPng)
                ?.let { made["icon_mask.png"] = it }
        }
        // Calendars' backgrounds and still pictures of other dynamic icons (clocks, weather) an app has no icon for.
        val dyn = outer.nested("dynamicicons") ?: return
        val quiet = LinkedHashMap<String, Pair<Int, String>>()
        for (name in dyn.names) {
            val parts = name.split('/')
            val pkg = parts.getOrNull(1)?.takeIf { Safe.PACKAGE.matches(it) } ?: continue
            when {
                parts.size == 5 && parts[0] == "layer_animating_icons" && parts[3] == "fancy" && parts[4] == "bg.png" && pkg in CALENDARS && parts[2] == "0" ->
                    dynamic.putIfAbsent("$pkg/calendar_background", Source(dyn, name))
                parts.size == 5 && parts[0] == "layer_animating_icons" && parts[3] == "quiet" && parts[4] == "quietImage.png" -> {
                    val layer = parts[2].toIntOrNull() ?: continue
                    if (quiet[pkg].let { it == null || layer < it.first }) quiet[pkg] = layer to name
                }
                parts.size == 4 && (parts[0] == "animating_icons" || parts[0] == "fancy_icons") && parts[3] == "quietImage.png" ->
                    quiet.putIfAbsent(pkg, Int.MAX_VALUE to name)
            }
        }
        for ((pkg, q) in quiet) if (pkg !in icons && pkg !in CALENDARS) icons[pkg] = Source(dyn, q.second)
        if (pictures != null) hyperOsClocks(dyn, made, pictures)
    }

    private const val NIGHT = "nightmode/"

    /**
     * Clocks among [dyn]'s dynamic icons ("layer_animating_icons/<package>/<layer>/fancy/manifest.xml": the first layer
     * shown when icons move that is a clock HyperOsParts.clock reads, with a dial) as Huawei's clock pictures in [made],
     * each placed on the clock's canvas by [pictures].
     */
    private fun hyperOsClocks(dyn: Tree, made: MutableMap<String, ByteArray>, pictures: HwtTheme.Pictures) {
        val layers = LinkedHashMap<String, java.util.TreeMap<Int, String>>()
        for (name in dyn.names) {
            val parts = name.split('/')
            if (parts.size != 5 || parts[0] != "layer_animating_icons" || parts[3] != "fancy" || parts[4] != "manifest.xml") continue
            val pkg = parts[1].takeIf { Safe.PACKAGE.matches(it) } ?: continue
            val n = parts[2].toIntOrNull()?.takeIf { it in 0..99 } ?: continue
            if (layers.size >= LibraryZip.MAX_CLOCKS && pkg !in layers) continue
            layers.getOrPut(pkg) { java.util.TreeMap() }[n] = name
        }
        for ((pkg, byNumber) in layers) {
            // (Layers HyperOS shows only while icons stand still: config.xml's layer_only_quiet<N>.)
            val config = dyn.read("layer_animating_icons/$pkg/config.xml", MAX_DESCRIPTION)?.let { String(it, Charsets.UTF_8) }.orEmpty()
            val quietOnly = Regex("name\\s*=\\s*\"layer_only_quiet(\\d{1,2})\"\\s+value\\s*=\\s*\"true\"").findAll(config)
                .mapNotNull { m ->
                    val i = m.groupValues[1]
                    Regex("name\\s*=\\s*\"layer$i\"\\s+value\\s*=\\s*\"(\\d{1,2})\"").find(config)?.groupValues?.get(1)?.toIntOrNull() ?: i.toIntOrNull()
                }.toSet()
            for ((n, manifest) in byNumber) {
                if (n in quietOnly) continue
                val folder = manifest.substringBeforeLast('/')
                val bytes = dyn.read(manifest, MAX_DESCRIPTION) ?: continue
                val read = HashMap<String, ByteArray?>()
                fun picture(src: String) = read.getOrPut(src) { dyn.read("$folder/$src")?.takeIf { ImageHeader.usable(it.inputStream()) } }
                val clock = HyperOsParts.clock(bytes) { src -> picture(src)?.let { ImageHeader.size(it) } } ?: continue
                if (clock.parts.first().role != LibraryZip.ClockRole.BACKGROUND) continue
                val out = LinkedHashMap<String, ByteArray>()
                for (p in clock.parts) {
                    val b = picture(p.src) ?: break
                    val size = ImageHeader.size(b) ?: break
                    val whole = p.left == 0.0 && p.top == 0.0 && size.first == clock.width && size.second == clock.height
                    val placed = if (whole) b else pictures.placed(b, clock.width, clock.height, p.left, p.top) ?: break
                    out["dynamic_icons/$pkg/${HwtTheme.clockPart(p.role)}.png"] = placed
                }
                if (out.size == clock.parts.size) made.putAll(out)
                break
            }
        }
    }

    // ---- OriginOS --------------------------------------------------------------------------------------------------

    /** Widget variants beside an app's icon ("<name>_1x1.png", "_special_1x1", "_single_2x2"). */
    private val VIVO_VARIANT = Regex("_(?:special_|single_)?\\d+x\\d+$")

    private fun originOs(outer: Tree, icons: MutableMap<String, Source>, fallback: MutableMap<String, Source>) {
        fun take(tree: Tree, prefix: String) {
            for (name in tree.names) {
                if (!name.startsWith(prefix)) continue
                val file = name.removePrefix(prefix)
                val stem = picture(file) ?: continue
                if ('/' in stem || VIVO_VARIANT.containsMatchIn(stem)) continue
                if (HwtTheme.stemOf("$stem.png") == null) continue
                icons.putIfAbsent(stem, Source(tree, name))
            }
        }
        take(outer, "icons/")
        outer.nested("themeicon/icons.zip")?.let { z ->
            take(z, "icons/")
            take(z, "")
        }
        for ((file, as_) in listOf("icon_mask" to "icon_mask", "icon_bg" to "icon_background", "icon_border" to "icon_border", "icon_cover" to "icon_border")) {
            val name = outer.names.firstOrNull { it == "launcher/$file.png" || it == "launcher/$file.webp" } ?: continue
            fallback.putIfAbsent(as_, Source(outer, name))
        }
    }

    // ---- ColorOS ---------------------------------------------------------------------------------------------------

    private const val COLOROS_INFO = "themeInfo.xml"
    private const val COLOROS_ICONS = "allApps.xml"
    private val COLOROS_DENSITIES = listOf("xxhdpi", "xxxhdpi", "xhdpi", "hdpi", "mdpi")

    /** ColorOS's theme description (themeInfo.xml: OppoSmartPhoneThemeInfo). */
    internal fun colorOsDescription(bytes: ByteArray): HwtTheme.Description {
        val text = HwtTheme.decode(bytes)
        fun f(tag: String, max: Int, multiline: Boolean = false) = HwtTheme.element(text, tag)?.let { Safe.text(HwtTheme.unescape(it), max, multiline) }.orEmpty()
        val title = f("Summary", Limits.NAME_MAX).ifEmpty { f("Title", Limits.NAME_MAX) }
        val chinese = title.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
        return HwtTheme.Description(
            title = if (chinese) "" else title,
            titleCn = if (chinese) title else "",
            author = f("Author", Limits.AUTHOR_MAX),
            version = f("VersionName", Limits.VERSION_MAX),
            brief = f("Description", Limits.DESCRIPTION_MAX, multiline = true).takeIf { it != title }.orEmpty(),
        )
    }

    /** The icons of a ColorOS theme ([outer] or a module in its "resources/"); its description, when it has one. */
    private fun colorOs(outer: Tree, icons: MutableMap<String, Source>, locked: () -> Unit): HwtTheme.Description? {
        fun take(tree: Tree): Boolean {
            val list = tree.names.filter { it == COLOROS_ICONS || it.endsWith("/$COLOROS_ICONS") }.minByOrNull { it.length } ?: return false
            val base = list.removeSuffix(COLOROS_ICONS)
            val xml = tree.read(list, MAX_DESCRIPTION * 4)?.let(HwtTheme::decode) ?: return false
            val before = icons.size
            for (m in Regex("<icon\\s([^>]*)/?>").findAll(xml)) {
                val attrs = m.groupValues[1]
                fun attr(n: String) = Regex("\\b$n\\s*=\\s*[\"']([^\"']{1,200})[\"']").find(attrs)?.groupValues?.get(1)
                val file = attr("name")?.takeIf { it.matches(Regex("[A-Za-z0-9_.-]+")) } ?: continue
                val pkg = attr("package")?.takeIf { Safe.PACKAGE.matches(it) } ?: continue
                val path = COLOROS_DENSITIES.map { base + "res/drawable-$it/" + file }.firstOrNull { it in tree.names } ?: continue
                icons.putIfAbsent(pkg, Source(tree, path))
            }
            return icons.size > before
        }
        if (!take(outer)) {
            var modules = 0
            var zips = 0
            // (Its icons module first: the others, wallpapers and the like, may be large.)
            for (name in outer.names.sortedByDescending { it == "resources/icons" || "icon" in it.substringAfterLast('/') }) {
                if (!name.startsWith("resources/")) continue
                modules++
                val module = outer.nested(name) ?: continue
                zips++
                if (take(module)) break
            }
            // (Modules none of which is a zip: encrypted, AES with a key the store gets for the buyer.)
            if (modules > 0 && zips == 0) locked()
        }
        return outer.names.firstOrNull { it == COLOROS_INFO || it.endsWith("/$COLOROS_INFO") }?.let { outer.read(it, MAX_DESCRIPTION) }?.let(::colorOsDescription)
    }

    /**
     * ColorOS's own icons in its built-in theme ("uxicons/<density>/<package>/", android.app.uxicons): the Rectangle
     * style's background and foreground layers ("recbg.png", "recfg.png"; "<Activity>_" before them for an entry
     * point, "dialer_" for Contacts' dialer) and the foreground it draws in dark mode over a gradient from #383838 to
     * #151515 ("rec_night.png"; RectangleStyle.tryLoadThemeContent). Its layers fill the icon: they are written as
     * Huawei's layers, the adaptive margin added ("<name>/foreground.png", "…/background.png"), and the dark mode
     * picture of the dark layers drawn as an icon by [pictures] ("<name>/dark.png"; none without). Names [taken]
     * already are skipped. Returns how many icons were written.
     */
    private fun colorOsBuiltIn(outer: Tree, taken: Set<String>, made: MutableMap<String, ByteArray>, pictures: HwtTheme.Pictures?): Int {
        // package -> prefix ("" for the app) -> the layers of the densest folder with its foreground (layer -> path).
        class Found(val dpi: Int, val layers: Map<String, String>)
        val byFolder = LinkedHashMap<String, Pair<Int, HashMap<String, HashMap<String, String>>>>()
        for (n in outer.names) {
            val m = UX_FILE.find(n) ?: continue
            val l = UX_LAYER.find(n.substring(m.groupValues[1].length)) ?: continue
            val pkg = m.groupValues[3].takeIf { Safe.PACKAGE.matches(it) } ?: continue
            val folder = byFolder.getOrPut(m.groupValues[1]) { density(m.groupValues[2]) to HashMap() }.second
            folder.getOrPut(pkg + "|" + l.groupValues[1]) { HashMap() }[l.groupValues[2]] = n
        }
        val best = LinkedHashMap<String, LinkedHashMap<String, Found>>()
        for ((dpi, folder) in byFolder.values) for ((key, layers) in folder) {
            if ("recfg" !in layers) continue
            val sets = best.getOrPut(key.substringBefore('|')) { LinkedHashMap() }
            val prefix = key.substringAfter('|')
            if ((sets[prefix]?.dpi ?: -1) < dpi) sets[prefix] = Found(dpi, layers)
        }
        var count = 0
        for ((pkg, found) in best) {
            for ((prefix, f) in found) {
                val layers = f.layers
                val name = when (prefix) {
                    "" -> pkg
                    "dialer" -> if (pkg == "com.android.contacts") SystemApps.DIALER_CLASS else continue
                    else -> prefix.takeIf { '.' in it && Safe.target("$pkg/$it") != null } ?: continue
                }
                if (name in taken || made.containsKey("$name/foreground.png")) continue
                val fg = layers["recfg"]?.let { outer.read(it) }?.takeIf { ImageHeader.usable(it.inputStream()) } ?: continue
                val (w, h) = ImageHeader.read(fg.inputStream()) ?: continue
                if (w != h || w > LibraryZip.MAX_IMAGE_SIDE * 2 / 3) continue
                fun padded(layer: ByteArray): ByteArray? = pictures?.placed(layer, w * 3 / 2, w * 3 / 2, w / 4.0, w / 4.0)
                val bg = layers["recbg"]?.let { outer.read(it) }?.takeIf { ImageHeader.read(it.inputStream()) == w to h }
                val fgLayer = padded(fg) ?: continue
                made["$name/foreground.png"] = fgLayer
                bg?.let(::padded)?.let { made["$name/background.png"] = it }
                val night = layers["rec_night"]?.let { outer.read(it) }?.takeIf { ImageHeader.read(it.inputStream()) == w to h }
                if (night != null && pictures != null) {
                    val dark = pictures.flat(padded(night), padded(darkPlate(w)))
                    if (dark != null) made["$name/${HwtTheme.DARK}.png"] = dark
                }
                count++
            }
        }
        return count
    }

    /** "…uxicons/<density>/<package>/<file>.png": the folder (to the package), density and package. */
    private val UX_FILE = Regex("^((?:.*/)?uxicons/(xxxhdpi|xxhdpi|xhdpi|hdpi|mdpi)/([^/]{1,200})/)[^/]+\\.png$")

    /** A Rectangle-style layer's file in a package folder: its prefix ("" for the app) and layer. */
    private val UX_LAYER = Regex("^(?:([A-Za-z0-9_.$]{1,200})_)?(recbg|recfg|rec_night)\\.png$")

    /** ColorOS's dark mode background for its icons, [side] px a side: #383838 at the top to #151515 at the bottom. */
    internal fun darkPlate(side: Int): ByteArray {
        val argb = IntArray(side * side)
        for (y in 0 until side) {
            val t = if (side > 1) (y + 0.5) / side else 0.5
            val v = (0x38 + (0x15 - 0x38) * t + 0.5).toInt()
            val c = (0xff shl 24) or (v shl 16) or (v shl 8) or v
            argb.fill(c, y * side, (y + 1) * side)
        }
        return PngCompress.encode(side, side, argb)
    }

    // ---- reading ---------------------------------------------------------------------------------------------------

    /** "name.png" / "name.webp" -> "name"; null for other files. */
    private fun picture(file: String): String? {
        val lower = file.lowercase()
        return when {
            lower.endsWith(".png") -> file.dropLast(4)
            lower.endsWith(".webp") -> file.dropLast(5)
            else -> null
        }?.takeIf { it.isNotEmpty() }
    }

    /** A picture in a [Tree]. */
    class Source internal constructor(internal val tree: Tree, internal val name: String)

    /** Counts what is read against the budget and holds nested zips' copies. */
    internal class Reader(private val budget: Long, private val temp: File) : AutoCloseable {
        private var read = 0L
        private val opened = ArrayList<Pair<ZipFile, File>>()

        fun count(n: Long) {
            read += n
            if (read > budget) throw HwtTheme.TooLargeException()
        }

        /** [raw] (a nested zip) copied into a file of its own and opened; null when it isn't a zip (told before copying). */
        fun nested(raw: InputStream): ZipFile? {
            val input = java.io.BufferedInputStream(raw, 64 * 1024)
            input.mark(4)
            if (!isZipHead(head(input))) return null
            input.reset()
            val f = File.createTempFile("theme", ".zip", temp.apply { mkdirs() })
            try {
                f.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        count(n.toLong())
                        o.write(buf, 0, n)
                    }
                }
                val z = try {
                    LibraryZip.open(f)
                } catch (_: ZipException) {
                    f.delete()
                    return null
                }
                opened += z to f
                return z
            } catch (t: Throwable) {
                f.delete()
                throw t
            }
        }

        override fun close() {
            for ((z, f) in opened) {
                bestEffort { z.close() }
                f.delete()
            }
            opened.clear()
        }
    }

    /** The files of a zip, by their names ("/" between parts); entries leaving the zip refuse it all. */
    internal class Tree private constructor(private val zip: ZipFile, private val reader: Reader) {
        val names: List<String>
        private val entries = HashMap<String, ZipEntry>()

        init {
            for ((i, e) in zip.entries().asSequence().withIndex()) {
                if (i >= LibraryZip.MAX_ENTRIES) throw HwtTheme.TooLargeException()
                if (Safe.escapes(e.name)) throw Safe.UnsafeZipException()
                if (e.isDirectory) continue
                entries.putIfAbsent(e.name.replace('\\', '/'), e)
            }
            names = entries.keys.sorted()
        }

        /** File [name], at most [max] bytes (null when larger, missing or unreadable). */
        fun read(name: String, max: Int = LibraryZip.MAX_ENTRY_BYTES): ByteArray? {
            val e = entries[name] ?: return null
            if (e.size > max) return null
            val bytes = zip.getInputStream(e).use { LibraryZip.readLimited(it, max) } ?: return null
            reader.count(bytes.size.toLong())
            return bytes
        }

        /** Nested zip [name] as a tree of its own; null when there is none. */
        fun nested(name: String): Tree? {
            val e = entries[name] ?: return null
            val z = zip.getInputStream(e).use { reader.nested(it) } ?: return null
            return Tree(z, reader)
        }

        companion object {
            fun of(zip: ZipFile, reader: Reader) = Tree(zip, reader)
        }
    }

    // ---- writing ---------------------------------------------------------------------------------------------------

    private fun write(out: OutputStream, d: HwtTheme.Description, icons: Map<String, Source>, fallback: Map<String, Source>,
                      dynamic: Map<String, Source>, temp: File, darks: Map<String, Source> = emptyMap(), made: Map<String, ByteArray> = emptyMap()) {
        withModule(out, d, temp) { z ->
            for ((stem, src) in icons) src.tree.read(src.name)?.let { if (ImageHeader.usable(it.inputStream())) put(z, "$stem.png", it) }
            for ((name, src) in fallback) src.tree.read(src.name)?.let { if (ImageHeader.usable(it.inputStream())) put(z, "$name.png", it) }
            for ((name, src) in dynamic) src.tree.read(src.name)?.let { if (ImageHeader.usable(it.inputStream())) put(z, "dynamic_icons/$name.png", it) }
            for ((stem, src) in darks) src.tree.read(src.name)?.let { if (ImageHeader.usable(it.inputStream())) put(z, "$stem/${HwtTheme.DARK}.png", it) }
            for ((name, bytes) in made) put(z, name, bytes)
        }
    }

    /**
     * A Huawei theme of [d] on [out], its icons module written by [fill] into a file in [temp] first (not in memory: a
     * module may be hundreds of megabytes) and then copied in, stored.
     */
    private fun withModule(out: OutputStream, d: HwtTheme.Description, temp: File?, fill: (ZipOutputStream) -> Unit) {
        val module = File.createTempFile("hwt-icons", ".zip", temp?.apply { mkdirs() })
        try {
            ZipOutputStream(module.outputStream().buffered()).use(fill)
            val crc = CRC32()
            module.inputStream().buffered().use { i ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    crc.update(buf, 0, n)
                }
            }
            ZipOutputStream(out).use { z ->
                put(z, HwtTheme.DESCRIPTION, descriptionXml(d).toByteArray(Charsets.UTF_8))
                z.putNextEntry(ZipEntry(HwtTheme.ICONS).apply {
                    method = ZipEntry.STORED
                    size = module.length()
                    compressedSize = module.length()
                    this.crc = crc.value
                })
                module.inputStream().use { it.copyTo(z, 64 * 1024) }
                z.closeEntry()
            }
        } finally {
            module.delete()
        }
    }

    /**
     * A Huawei theme of [d] and [files] (names in its icons module, as [toHwt] writes them: "<package or class>.png",
     * "icon_mask.png"…, each a picture) on [out]: for themes read elsewhere (One UI's, whose pictures are resources).
     */
    fun writeHwt(out: OutputStream, d: HwtTheme.Description, files: Iterable<Pair<String, ByteArray>>, temp: File? = null) {
        withModule(out, d, temp) { z ->
            val seen = HashSet<String>()
            for ((name, bytes) in files) if (seen.add(name)) put(z, name, bytes)
        }
    }

    private fun descriptionXml(d: HwtTheme.Description): String {
        fun x(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<HwTheme>\n")
            append("  <title>").append(x(d.title)).append("</title>\n")
            append("  <title-cn>").append(x(d.titleCn)).append("</title-cn>\n")
            append("  <author>").append(x(d.author)).append("</author>\n")
            append("  <designer>").append(x(d.designer)).append("</designer>\n")
            append("  <version>").append(x(d.version)).append("</version>\n")
            if (d.brief.isNotEmpty()) append("  <briefinfo>").append(x(d.brief)).append("</briefinfo>\n")
            append("</HwTheme>\n")
        }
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
}
