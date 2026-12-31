// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import moe.shiomi.hometint.core.ColorLook
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.format.Safe
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

data class StageEntry(val stage: Rules.Stage, val enabled: Boolean)

/** Where a file rule's mask came from, so it can be regenerated with another mode or shown in the UI. */
data class Origin(
    /** [KIND_IMAGE], [KIND_PACK], [KIND_MONO] or [KIND_LIBRARY]. */
    val kind: String,
    /** Source image id ("s…") for image and pack origins. */
    val src: String? = null,
    val pack: String? = null,
    val library: String? = null,
    /** Display name: file, drawable or library icon name. */
    val name: String? = null,
) {
    companion object {
        const val KIND_IMAGE = "image"
        const val KIND_PACK = "pack"
        const val KIND_MONO = "mono"
        const val KIND_LIBRARY = "library"
    }
}

/** One app's rule as edited in the app; [line] is what the launcher hook parses. */
data class AppRule(
    val kind: Rules.Kind,
    /** PKG: "pkg[/act]"; REDRAW: package; FILE: mask id. */
    val arg: String? = null,
    /** GENERATED: null = global mode; FILE from an image or icon pack: the mode the mask was made with. */
    val mode: GenMode? = null,
    val scale: Float = 1f,
    val origin: Origin? = null,
) {
    fun line(): String {
        val src = when (kind) {
            Rules.Kind.GENERATED -> if (mode == null) "generated" else "generated:${mode.id}"
            Rules.Kind.PKG -> "pkg:$arg"
            Rules.Kind.REDRAW -> "redraw:$arg"
            Rules.Kind.FILE -> "file:$arg"
            else -> kind.name.lowercase()
        }
        return if (scale == 1f) src else src + " " + Rules.formatScale(scale)
    }

    /** True when the rule changes nothing (auto source at 100 %). */
    val isNoop get() = kind == Rules.Kind.AUTO && scale == 1f
}

/** How a library's colour icons are drawn: as their author made them, or cut to the system's icon shape. */
enum class ColorShape(val id: String) {
    KEEP("keep"), SYSTEM("system");

    companion object {
        fun of(s: String?) = entries.firstOrNull { it.id == s } ?: KEEP
    }
}

/**
 * Where Monet icons show: only on the home screen, folders and dock (HomeTint's own behaviour), or wherever the
 * system's themed-icon switch puts them (the launcher decides, as without HomeTint).
 */
enum class ThemedScope(val id: String) {
    HOME("home"), SYSTEM("system");

    companion object {
        fun of(s: String?) = entries.firstOrNull { it.id == s } ?: HOME
    }
}

/** A library's name and description in one language (its info's "translations"); null: the main text. */
typealias LocalText = moe.shiomi.hometint.format.LocalText

/**
 * An icon library; [saved] marks the one HomeTint fills itself (icons saved from an app page, borrowed icons).
 * [count] is its Monet icons, [color] its colour icons; [author], [description], [version], [license], [homepage],
 * [translations] and [cover] come from a library's info. [shape] is how its colour icons are drawn: the
 * author's suggestion until it is chosen when the library is applied.
 */
data class LibraryRef(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val count: Int,
    val matched: Int,
    val saved: Boolean = false,
    val author: String = "",
    val description: String = "",
    val version: String = "",
    val color: Int = 0,
    val cover: String? = null,
    val shape: ColorShape = ColorShape.KEEP,
    val translations: Map<String, LocalText> = emptyMap(),
    val license: String = "",
    val homepage: String? = null,
    /** The community catalog entry it was installed from (docs/COMMUNITY.md), if any. */
    val community: String? = null,
    /** The source [community] is an entry of (its address), when that isn't the build's own: only that one can update it. */
    val communitySource: String? = null,
    /** The library's own id from its info (docs/LIBRARY_FORMAT.md §4.4): a newer version with the same id updates it. */
    val libId: String? = null,
    /** Where its icons came from on this phone, so it can be made again (an update); null: a zip or older. */
    val source: LibSource? = null,
    /** The user renamed it: an update keeps that name. */
    val renamed: Boolean = false,
    /** From a community catalog: a newer version there is installed by itself (LibraryUpdates), off until switched on. */
    val autoUpdate: Boolean = false,
    /** A version the user chose not to update to (its update is no longer offered, nor installed by itself). */
    val ignored: String? = null,
    /**
     * Changes in other libraries this one has icons from that the user chose to leave as they are: that library's id ->
     * what was ignored (Provenance.token: its version, or the changed icons when it has none).
     */
    val skip: Map<String, String> = emptyMap(),
    /** Who drew the icons, when not the author (an hwt theme's designer; "designer" in a library's info). */
    val designer: String = "",
) {
    /** The name to show in [locale]: its translation if the library has one, else [name]. */
    fun title(locale: Locale): String = local(locale)?.name ?: name

    /** The description to show in [locale]. */
    fun about(locale: Locale): String = local(locale)?.description ?: description

    private fun local(locale: Locale) = Safe.pickLanguage(translations.keys, locale, "$name $description")?.let { translations[it] }

    companion object {
        const val NAME_MAX = moe.shiomi.hometint.format.Limits.NAME_MAX
        const val AUTHOR_MAX = moe.shiomi.hometint.format.Limits.AUTHOR_MAX
        const val DESCRIPTION_MAX = moe.shiomi.hometint.format.Limits.DESCRIPTION_MAX
        const val VERSION_MAX = moe.shiomi.hometint.format.Limits.VERSION_MAX
        const val LICENSE_MAX = moe.shiomi.hometint.format.Limits.LICENSE_MAX
        const val LANGUAGES_MAX = moe.shiomi.hometint.format.Limits.LANGUAGES_MAX

        /** "translations" as a library's info or the configuration writes it: {"zh-CN": {"name": …, "description": …}}. */
        fun translationsJson(t: Map<String, LocalText>, name: String = "name", description: String = "description") =
            JSONObject().apply {
                t.forEach { (tag, text) ->
                    put(tag, JSONObject().apply {
                        text.name?.let { put(name, it) }
                        text.description?.let { put(description, it) }
                    })
                }
            }

        /** Reads "translations": valid language tags, cleaned non-empty text, at most [LANGUAGES_MAX] languages. */
        fun translationsFrom(o: JSONObject?, name: String = "name", description: String = "description"): Map<String, LocalText> {
            if (o == null) return emptyMap()
            val out = LinkedHashMap<String, LocalText>()
            for (key in o.keys()) {
                if (out.size >= LANGUAGES_MAX) break
                val tag = Safe.languageTag(key) ?: continue
                val e = o.optJSONObject(key) ?: continue
                val n = Safe.text(e.optString(name), NAME_MAX).ifEmpty { null }
                val d = Safe.text(e.optString(description), DESCRIPTION_MAX, multiline = true).ifEmpty { null }
                if (n != null || d != null) out.putIfAbsent(tag, LocalText(n, d))
            }
            return out
        }
    }
}

/**
 * The colour icon chosen for one app: [file] is the icon (null: the system's own icon, even where an applied library
 * has one); [from] says where it was picked ("library", "pack", "image") and [label] names it.
 */
data class ColorRule(val file: String?, val shape: ColorShape = ColorShape.KEEP, val from: String = "", val label: String = "")

/**
 * An icon in a library; [target] is the app it is matched to, if any. [source] is set on a copy of a borrowed icon:
 * the rule it was borrowed for ("redraw:pkg", "pkg:pkg/Activity"); the copy only matches while that rule is in place.
 */
data class LibIcon(
    val name: String,
    val file: String,
    val target: String?,
    val source: String? = null,
    val color: Boolean = false,
    /** A Monet icon made from another library's icon (a library created here): which one, so its changes can be offered. */
    val from: LibFrom? = null,
    /** Replaced by hand with a picture: a new version of a library made here keeps it. */
    val edited: Boolean = false,
)

/**
 * Where an icon of a library made here came from: library [lib] (its id here, its own [libId] and [community] entry, so
 * it is found again after a reinstall) at [version], its icon [file] for app [target] (or named [name] when it has no
 * app). Only ever written here; read back from this app's own files.
 */
data class LibFrom(
    val lib: String,
    val libId: String? = null,
    val community: String? = null,
    val version: String = "",
    val file: String,
    val target: String? = null,
    val name: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("l", lib).put("f", file).apply {
        libId?.let { put("i", it) }
        community?.let { put("c", it) }
        if (version.isNotEmpty()) put("v", version)
        target?.let { put("t", it) }
        if (name.isNotEmpty()) put("n", name)
    }

    companion object {
        fun from(o: JSONObject?): LibFrom? {
            if (o == null) return null
            val lib = o.optString("l").takeIf(Config::isLibraryId) ?: return null
            val file = o.optString("f").takeIf(Keys::isFileId) ?: return null
            return LibFrom(
                lib, Safe.libraryId(o.optString("i")), Safe.communityId(o.optString("c")),
                Safe.text(o.optString("v"), LibraryRef.VERSION_MAX), file, Safe.target(o.optString("t")), Safe.text(o.optString("n"), 120),
            )
        }
    }
}

/**
 * How a library was made on this phone: [CREATED] from the icons HomeTint shows, [PACK] from installed icon pack [pack]
 * (at its version [packVersion]; [whole]: every icon of the pack, not only this phone's apps; [direct]: its icons are
 * monochrome and were taken as Monet icons as they are). [mono] / [color]: the kinds of icon it was made with.
 */
data class LibSource(
    val kind: String,
    val pack: String? = null,
    val packVersion: Long = 0,
    val mono: Boolean = true,
    val color: Boolean = false,
    val whole: Boolean = false,
    val direct: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("k", kind).put("m", mono).put("c", color).apply {
        pack?.let { put("p", it) }
        if (packVersion > 0) put("pv", packVersion)
        if (whole) put("w", true)
        if (direct) put("d", true)
    }

    companion object {
        const val CREATED = "created"
        const val PACK = "pack"

        fun from(o: JSONObject?): LibSource? {
            if (o == null) return null
            val kind = o.optString("k").takeIf { it == CREATED || it == PACK } ?: return null
            val pack = o.optString("p").takeIf(Safe::isPackage)
            if (kind == PACK && pack == null) return null
            return LibSource(kind, pack, o.optLong("pv").coerceAtLeast(0), o.optBoolean("m", true), o.optBoolean("c", false),
                o.optBoolean("w", false), o.optBoolean("d", false))
        }
    }
}

data class Config(
    val chain: List<StageEntry> = DEFAULT_CHAIN,
    val scale: Float = 1f,
    val genMode: GenMode = GenMode.AUTO,
    val debug: Boolean = false,
    val rules: Map<String, AppRule> = emptyMap(),
    val libraries: List<LibraryRef> = emptyList(),
    val scope: ThemedScope = ThemedScope.HOME,
    val colorRules: Map<String, ColorRule> = emptyMap(),
    /** Colour icons also in system screens, through ColorOS' icon files (SystemIcons; needs root). */
    val systemIcons: Boolean = false,
    /**
     * A library's icon for a kind of system app (SystemApps: Contacts, Camera, Clock…) under another phone's package
     * also stands in for this phone's app of that kind, when no applied library has one for it (Store.standIns).
     */
    val sameKind: Boolean = true,
    /**
     * The OriginOS shape chosen once for every pack (PackShape), before each pack had its own: kept so that pack records
     * from then take it (IconPackExport); nothing sets it any more.
     */
    val packShape: PackShape = PackShape.SYSTEM,
    /** The icon pack HomeTint draws on a launcher that reads none (Pixel, AOSP Launcher3): its package, "" none. */
    val launcherPack: String = "",
    /**
     * Where HomeTint draws the launcher's icons (in it, or into HyperOS' theme): a colour icon kept in its original shape
     * fills the launcher's icon shape when it is drawn on a plate of its own (square, rounded, round), other pictures
     * larger by their outline (IconRender.isPlate). Off: the whole picture fits inside the circle every shape holds.
     */
    val fillShape: Boolean = false,
    /**
     * The shape every colour icon gets where HomeTint draws them in the launcher (LSPosed edition; never [PackShape.OPEN]);
     * null: each as its library says, or with [fillShape] the launcher's own. Packs have a shape of their own (PackLook).
     */
    val colorShape: PackShape? = null,
    /** How large those are drawn, apart from the Monet icons' [scale]. */
    val colorScale: Float = 1f,
    /** One UI Home, vivo's launcher: Monet icons there too, while no icon pack is chosen (hook/MonetPictures). */
    val monetPictures: Boolean = false,
    /** "Change icon" in the menu of an app touched and held on the home screen (hook/LauncherMenu; experimental). */
    val launcherMenu: Boolean = false,
    /** Looks saved to switch between, in the user's order. */
    val schemes: List<Scheme> = emptyList(),
) {
    /** This configuration and the saved ones: what the files of any of them are kept for. */
    fun looks(): List<Config> = listOf(this) + schemes.map { it.look }

    /** [colorScale] as it is used: icons with a shape of their own fill their place already. */
    val colorSize: Float get() = colorScale.coerceAtMost(ColorLook.largest(colorShape != null || fillShape))

    /** What the launcher does to every colour icon alike; null: nothing. */
    fun colorLook(): ColorLook? = ColorLook.of(colorShape?.cutPath, colorSize, fillShape && colorShape == null)

    /** Whether any app gets a colour icon from HomeTint. */
    fun hasColor(): Boolean = libraries.any { it.enabled && it.color > 0 } || colorRules.values.any { it.file != null }

    fun chainText() = chain.filter { it.enabled }.joinToString(",") { it.stage.id }

    fun rulesText() = rules.entries.sortedBy { it.key }.joinToString("\n") { "${it.key} = ${it.value.line()}" }

    fun toJson(): JSONObject = JSONObject().apply {
        put("chain", JSONArray().apply {
            chain.forEach { put(JSONObject().put("id", it.stage.id).put("on", it.enabled)) }
        })
        put("scale", scale.toDouble())
        put("gen_mode", genMode.id)
        put("debug", debug)
        put("scope", scope.id)
        if (systemIcons) put("system_icons", true)
        if (!sameKind) put("same_kind", false)
        if (packShape != PackShape.SYSTEM) put("pack_shape", packShape.id)
        if (launcherPack.isNotEmpty()) put("launcher_pack", launcherPack)
        if (fillShape) put("fill_shape", true)
        colorShape?.let { put("color_shape", it.id) }
        if (colorScale != 1f) put("color_scale", colorScale.toDouble())
        if (monetPictures) put("monet_pictures", true)
        if (launcherMenu) put("launcher_menu", true)
        if (schemes.isNotEmpty()) put("schemes", JSONArray().apply { schemes.forEach { put(it.toJson()) } })
        put("color_rules", JSONObject().apply {
            colorRules.forEach { (k, v) ->
                put(k, JSONObject().put("s", v.shape.id).put("from", v.from).put("n", v.label).apply { v.file?.let { put("f", it) } })
            }
        })
        put("rules", JSONObject().apply { rules.forEach { (k, v) -> put(k, ruleJson(v)) } })
        put("libraries", JSONArray().apply {
            libraries.forEach {
                put(JSONObject().put("id", it.id).put("name", it.name).put("on", it.enabled)
                    .put("count", it.count).put("matched", it.matched).apply {
                        if (it.saved) put("saved", true)
                        if (it.author.isNotEmpty()) put("author", it.author)
                        if (it.designer.isNotEmpty()) put("designer", it.designer)
                        if (it.description.isNotEmpty()) put("description", it.description)
                        if (it.version.isNotEmpty()) put("lib_version", it.version)
                        if (it.color > 0) put("color", it.color)
                        it.cover?.let { c -> put("cover", c) }
                        if (it.shape != ColorShape.KEEP) put("shape", it.shape.id)
                        if (it.translations.isNotEmpty()) put("tr", LibraryRef.translationsJson(it.translations, "n", "d"))
                        if (it.license.isNotEmpty()) put("license", it.license)
                        it.homepage?.let { h -> put("homepage", h) }
                        it.community?.let { id -> put("community", id) }
                        it.communitySource?.let { s -> put("community_source", s) }
                        it.libId?.let { id -> put("lib_id", id) }
                        it.source?.let { s -> put("src", s.toJson()) }
                        if (it.renamed) put("renamed", true)
                        if (it.autoUpdate) put("auto_update", true)
                        it.ignored?.let { v -> put("ignored", v) }
                        if (it.skip.isNotEmpty()) put("skip", JSONObject().apply { it.skip.forEach { (k, v) -> put(k, v) } })
                    })
            }
        })
    }

    companion object {
        val DEFAULT_CHAIN = listOf(
            StageEntry(Rules.Stage.NATIVE, true),
            StageEntry(Rules.Stage.LIBRARY, true),
            StageEntry(Rules.Stage.SYSTEM, true),
            StageEntry(Rules.Stage.GENERATED, true),
        )

        fun fromJson(o: JSONObject): Config {
            val chain = mutableListOf<StageEntry>()
            o.optJSONArray("chain")?.let { a ->
                for (i in 0 until a.length()) {
                    val e = a.optJSONObject(i) ?: continue
                    val st = Rules.Stage.of(e.optString("id")) ?: continue
                    if (chain.none { it.stage == st }) chain += StageEntry(st, e.optBoolean("on", true))
                }
            }
            // Stages added by later versions go to the end, switched off.
            Rules.Stage.entries.filter { s -> chain.none { it.stage == s } }.forEach { chain += StageEntry(it, false) }
            val rules = LinkedHashMap<String, AppRule>()
            o.optJSONObject("rules")?.let { r ->
                // (Keys and arguments end up in the lines published to the launcher: plain targets only.)
                r.keys().forEach { k ->
                    val target = Safe.target(k) ?: return@forEach
                    parseRule(r.optJSONObject(k))?.let { rules[target] = it }
                }
            }
            val libs = mutableListOf<LibraryRef>()
            o.optJSONArray("libraries")?.let { a ->
                for (i in 0 until a.length()) {
                    val e = a.optJSONObject(i) ?: continue
                    val id = e.optString("id")
                    if (!isLibraryId(id)) continue
                    libs += LibraryRef(id, Safe.text(e.optString("name"), LibraryRef.NAME_MAX).ifEmpty { id }, e.optBoolean("on", true),
                        e.optInt("count").coerceAtLeast(0), e.optInt("matched").coerceAtLeast(0),
                        saved = e.optBoolean("saved", false) && libs.none { it.saved },
                        author = Safe.text(e.optString("author"), LibraryRef.AUTHOR_MAX),
                        designer = Safe.text(e.optString("designer"), LibraryRef.AUTHOR_MAX),
                        description = Safe.text(e.optString("description"), LibraryRef.DESCRIPTION_MAX, multiline = true),
                        version = Safe.text(e.optString("lib_version"), LibraryRef.VERSION_MAX),
                        color = e.optInt("color").coerceAtLeast(0),
                        cover = e.optString("cover").takeIf(::isColorId), shape = ColorShape.of(e.optString("shape")),
                        translations = LibraryRef.translationsFrom(e.optJSONObject("tr"), "n", "d"),
                        license = Safe.text(e.optString("license"), LibraryRef.LICENSE_MAX),
                        homepage = Safe.https(e.optString("homepage")),
                        community = Safe.communityId(e.optString("community")),
                        communitySource = Safe.text(e.optString("community_source"), 200).ifEmpty { null },
                        libId = Safe.libraryId(e.optString("lib_id")),
                        source = LibSource.from(e.optJSONObject("src")),
                        renamed = e.optBoolean("renamed", false),
                        autoUpdate = e.optBoolean("auto_update", false),
                        ignored = Safe.text(e.optString("ignored"), LibraryRef.VERSION_MAX).ifEmpty { null },
                        skip = skipFrom(e.optJSONObject("skip")))
                }
            }
            return Config(
                chain = chain,
                scale = Rules.clampScale(o.optDouble("scale", 1.0).toFloat()),
                genMode = GenMode.of(o.optString("gen_mode")),
                debug = o.optBoolean("debug", false),
                rules = rules,
                libraries = libs,
                scope = ThemedScope.of(o.optString("scope")),
                systemIcons = o.optBoolean("system_icons", false),
                sameKind = o.optBoolean("same_kind", true),
                packShape = PackShape.of(o.optString("pack_shape")),
                launcherPack = o.optString("launcher_pack").takeIf { Safe.isPackage(it) }.orEmpty(),
                fillShape = o.optBoolean("fill_shape", false),
                colorShape = PackShape.entries.firstOrNull { it.cutPath != null && it.id == o.optString("color_shape") },
                colorScale = Rules.clampScale(o.optDouble("color_scale", 1.0).toFloat()),
                monetPictures = o.optBoolean("monet_pictures", false),
                launcherMenu = o.optBoolean("launcher_menu", false),
                schemes = o.optJSONArray("schemes")?.let { a -> (0 until minOf(a.length(), Scheme.MAX)).mapNotNull { Scheme.from(a.optJSONObject(it)) }.distinctBy { it.id } }
                    .orEmpty(),
                colorRules = LinkedHashMap<String, ColorRule>().apply {
                    o.optJSONObject("color_rules")?.let { r ->
                        r.keys().forEach { k ->
                            val target = Safe.target(k) ?: return@forEach
                            val e = r.optJSONObject(k) ?: return@forEach
                            val f = e.optString("f").takeIf(::isColorId)
                            val from = e.optString("from").takeIf { it in COLOR_FROM }.orEmpty()
                            put(target, ColorRule(f, ColorShape.of(e.optString("s")), from, Safe.text(e.optString("n"), LibraryRef.NAME_MAX)))
                        }
                    }
                },
            )
        }

        private val ORIGIN_KINDS = setOf(Origin.KIND_IMAGE, Origin.KIND_PACK, Origin.KIND_MONO, Origin.KIND_LIBRARY)
        private val COLOR_FROM = setOf("library", "pack", "image")
        private val SOURCE_ID = Regex("^s[0-9a-f]{40}$")

        /** More icons than any library holds; a longer list is cut. */
        const val MAX_LIBRARY_ICONS = moe.shiomi.hometint.format.LibraryZip.MAX_ICONS

        /** A borrowed icon's rule ("redraw:<package>" or "pkg:<target>"), or null. */
        private fun sourceOf(s: String?): String? = when {
            s.isNullOrEmpty() -> null
            s.startsWith("redraw:") -> s.takeIf { Safe.isPackage(it.removePrefix("redraw:")) }
            s.startsWith("pkg:") -> Safe.target(s.removePrefix("pkg:"))?.let { "pkg:$it" }
            else -> null
        }

        /** A colour icon's file id: "c" + SHA-1 of its PNG. */
        fun isColorId(s: String?) = s != null && s.length == 41 && s[0] == 'c' && s.drop(1).all { it in '0'..'9' || it in 'a'..'f' }

        fun isLibraryId(s: String?) = s != null && s.length in 2..40 && s[0] == 'L' && s.drop(1).all { it in '0'..'9' || it in 'a'..'f' }

        /** Ignored changes of other libraries: library ids and short tokens only, a bounded number. */
        private fun skipFrom(o: JSONObject?): Map<String, String> {
            if (o == null) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (k in o.keys()) {
                if (out.size >= 200) break
                if (!isLibraryId(k)) continue
                val v = Safe.text(o.optString(k), 64)
                if (v.isNotEmpty()) out[k] = v
            }
            return out
        }

        internal fun ruleJson(r: AppRule) = JSONObject().apply {
            put("kind", r.kind.name.lowercase())
            r.arg?.let { put("arg", it) }
            r.mode?.let { put("mode", it.id) }
            if (r.scale != 1f) put("scale", r.scale.toDouble())
            r.origin?.let { o ->
                put("origin", JSONObject().apply {
                    put("kind", o.kind)
                    o.src?.let { put("src", it) }
                    o.pack?.let { put("pack", it) }
                    o.library?.let { put("library", it) }
                    o.name?.let { put("name", it) }
                })
            }
        }

        private fun parseRule(o: JSONObject?): AppRule? {
            if (o == null) return null
            val kind = Rules.Kind.entries.firstOrNull { it.name.equals(o.optString("kind"), true) } ?: return null
            val raw = o.optString("arg").ifEmpty { null }
            val arg = when (kind) {
                Rules.Kind.PKG -> Safe.target(raw) ?: return null
                Rules.Kind.REDRAW -> raw?.takeIf(Safe::isPackage) ?: return null
                Rules.Kind.FILE -> raw?.takeIf(Keys::isFileId) ?: return null
                else -> null
            }
            val origin = o.optJSONObject("origin")?.let {
                val kindOf = it.optString("kind")
                if (kindOf !in ORIGIN_KINDS) return@let null
                Origin(
                    kind = kindOf,
                    src = it.optString("src").takeIf { s -> SOURCE_ID.matches(s) },
                    pack = it.optString("pack").takeIf(Safe::isPackage),
                    library = it.optString("library").takeIf(::isLibraryId),
                    name = Safe.text(it.optString("name"), LibraryRef.NAME_MAX).ifEmpty { null },
                )
            }
            return AppRule(
                kind = kind,
                arg = arg,
                mode = o.optString("mode").ifEmpty { null }?.let { GenMode.of(it) },
                scale = Rules.clampScale(o.optDouble("scale", 1.0).toFloat()),
                origin = origin,
            )
        }

        fun libIconsToJson(icons: List<LibIcon>): JSONObject = JSONObject().put("icons", JSONArray().apply {
            icons.forEach {
                put(JSONObject().put("n", it.name).put("f", it.file).apply {
                    it.target?.let { t -> put("t", t) }
                    it.source?.let { s -> put("s", s) }
                    if (it.color) put("k", "c")
                    it.from?.let { f -> put("o", f.toJson()) }
                    if (it.edited) put("e", true)
                })
            }
        })

        fun libIconsFromJson(o: JSONObject): List<LibIcon> {
            val a = o.optJSONArray("icons") ?: return emptyList()
            val out = ArrayList<LibIcon>(a.length())
            for (i in 0 until minOf(a.length(), MAX_LIBRARY_ICONS)) {
                val e = a.optJSONObject(i) ?: continue
                val f = e.optString("f")
                val color = e.optString("k") == "c"
                if (if (color) isColorId(f) else Keys.isFileId(f)) {
                    // (An invalid target leaves the icon unmatched; it can still be picked by hand.)
                    out += LibIcon(Safe.text(e.optString("n"), 120), f, Safe.target(e.optString("t")), sourceOf(e.optString("s")), color,
                        if (color) null else LibFrom.from(e.optJSONObject("o")), e.optBoolean("e"))
                }
            }
            return out
        }
    }
}

/**
 * Library [id] used, before the others: the first one that has an app's icon gives it, and what was just chosen is what
 * should show. (Libraries as a source are on then too: off, turning one on would change nothing.)
 */
internal fun Config.using(id: String, change: (LibraryRef) -> LibraryRef = { it }): Config {
    val lib = libraries.firstOrNull { it.id == id } ?: return this
    return copy(
        libraries = listOf(change(lib).copy(enabled = true)) + libraries.filter { it.id != id },
        chain = chain.map { if (it.stage == Rules.Stage.LIBRARY) it.copy(enabled = true) else it },
    )
}

/** The [order]ed libraries (by id) in the places they have among all of them; the rest stay where they are. */
internal fun Config.ordered(order: List<String>): Config {
    val by = libraries.associateBy { it.id }
    val next = order.mapNotNull { by[it] }.iterator()
    return copy(libraries = libraries.map { if (it.id in order && next.hasNext()) next.next() else it })
}
