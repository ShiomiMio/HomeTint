// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe
import org.json.JSONArray
import org.json.JSONObject

/**
 * What a library converted from an icon pack keeps of the pack beside its icons, so icon packs made from it
 * (IconPackBuild) have it too, even once the pack is gone: what the pack draws for apps it has no icon for ([fallback]),
 * its calendars' icons for each day ([calendars]: target -> the colour files of days 1 to 31), and every entry point it
 * names for each package the library covers ([components]: package -> full class names), so apps that aren't on the
 * phone a pack is made on get their icons too. Kept beside the library's icon list (Store.packExtras); a library zip
 * holds them as docs/LIBRARY_FORMAT.md §2.4 and §2.5 say (Libraries.writeZip, Libraries.packExtras).
 */
data class PackExtras(
    val fallback: Fallback? = null,
    val calendars: Map<String, List<String>> = emptyMap(),
    val components: Map<String, List<String>> = emptyMap(),
    /** Calendars' Monet icons for each day: target -> the mask files of days 1 to 31. */
    val monoCalendars: Map<String, List<String>> = emptyMap(),
    /**
     * The pack's list of icons to pick by hand, in its order and categories (its drawable.xml): each category's title
     * ("" for icons listed before any) and its icons' files (colour or mask), the library's own.
     */
    val categories: List<Category> = emptyList(),
    /** Adaptive colour icons' layers: the icon's colour file -> its foreground's and background's colour files. */
    val layers: Map<String, Layers> = emptyMap(),
    /** Clocks whose hands turn with the time: target -> their layers and the time the pictures show. */
    val clocks: Map<String, Clock> = emptyMap(),
    /** Icons for launchers' keywords instead of apps (":BROWSER" -> the icons' files, colour or mask). */
    val special: Map<String, List<String>> = emptyMap(),
    /** Calendars' backgrounds the launcher draws the date on (an hwt theme's): target -> colour file. */
    val dateBackgrounds: Map<String, String> = emptyMap(),
    /** The colours of the text Huawei's and Honor's launchers draw on calendars (an hwt theme's). */
    val calendarText: LibraryZip.CalendarText? = null,
    /** Pictures of Huawei's and Honor's dynamic icons (an hwt theme's, as a weather icon's): package -> name -> colour file. */
    val dynamic: Map<String, Map<String, String>> = emptyMap(),
    /**
     * Pictures for dark mode (§2.12) of colour icons, calendars' days and backgrounds and clocks' colour layers: the
     * picture's colour file -> its dark one's. (Files are named by their content: the same picture has one dark version
     * wherever a library uses it.)
     */
    val darks: Map<String, String> = emptyMap(),
) {
    /** A calendar's [days] in dark mode; null unless every one of them has a dark picture (LibraryZip.darkDays). */
    fun darkDays(days: List<String>): List<String>? = days.mapNotNull { darks[it] }.takeIf { it.size == days.size }

    /** A clock's colour [layers] in dark mode, those without a dark picture as they are; null when none has one (LibraryZip.darkLayers). */
    fun darkLayers(layers: List<ClockLayer>): List<ClockLayer>? =
        if (layers.none { it.file in darks }) null else layers.map { it.copy(file = darks[it.file] ?: it.file) }

    /** A category of icons to pick (drawable.xml's `<category title>`) and its icons' files. */
    data class Category(val title: String, val files: List<String>)

    /** An adaptive icon's two layers (colour files; one may be missing). */
    data class Layers(val foreground: String?, val background: String?) {
        val files: List<String> get() = listOfNotNull(foreground, background)
    }

    /** One layer of a clock: what it is and its picture (colour file, or mask for a Monet clock). */
    data class ClockLayer(val role: LibraryZip.ClockRole, val file: String)

    /** A clock's colour and Monet layers, drawn first to last, and the time ([hour] 0–11, [minute], [second]) they show as they are. */
    data class Clock(val layers: List<ClockLayer>, val monoLayers: List<ClockLayer>, val hour: Int, val minute: Int, val second: Int) {
        val files: List<String> get() = layers.map { it.file } + monoLayers.map { it.file }
    }

    /** The pack's back plates, mask and picture on top (colour files) and the [scale] of the app's icon (IconPacks.Fallback). */
    data class Fallback(val backs: List<String>, val mask: String?, val upon: String?, val scale: Float)

    /** The files it refers to: colour files ("c…") and masks ("i…"). */
    val files: List<String> get() = fallback?.let { f -> f.backs + listOfNotNull(f.mask, f.upon) }.orEmpty() + calendars.values.flatten() +
        monoCalendars.values.flatten() + categories.flatMap { it.files } + layers.flatMap { (icon, l) -> listOf(icon) + l.files } +
        clocks.values.flatMap { it.files } + special.values.flatten() + dateBackgrounds.values + dynamic.values.flatMap { it.values } +
        darks.flatMap { (icon, dark) -> listOf(icon, dark) }

    val isEmpty: Boolean get() = fallback == null && calendars.isEmpty() && components.isEmpty() && monoCalendars.isEmpty() && categories.isEmpty() &&
        layers.isEmpty() && clocks.isEmpty() && special.isEmpty() && dateBackgrounds.isEmpty() && calendarText == null &&
        dynamic.isEmpty() && darks.isEmpty()

    fun toJson(): JSONObject = JSONObject().apply {
        fallback?.let { f ->
            put("fallback", JSONObject().apply {
                put("backs", JSONArray(f.backs))
                f.mask?.let { put("mask", it) }
                f.upon?.let { put("upon", it) }
                put("scale", f.scale.toString().toDouble())
            })
        }
        if (calendars.isNotEmpty()) put("calendars", JSONObject().apply { calendars.forEach { (t, days) -> put(t, JSONArray(days)) } })
        if (components.isNotEmpty()) put("components", JSONObject().apply { components.forEach { (p, acts) -> put(p, JSONArray(acts)) } })
        if (monoCalendars.isNotEmpty()) put("monoCalendars", JSONObject().apply { monoCalendars.forEach { (t, days) -> put(t, JSONArray(days)) } })
        if (categories.isNotEmpty()) put("categories", JSONArray().apply {
            categories.forEach { c -> put(JSONObject().put("title", c.title).put("files", JSONArray(c.files))) }
        })
        if (layers.isNotEmpty()) put("layers", JSONObject().apply {
            layers.forEach { (icon, l) -> put(icon, JSONObject().apply { l.foreground?.let { put("foreground", it) }; l.background?.let { put("background", it) } }) }
        })
        if (clocks.isNotEmpty()) put("clocks", JSONObject().apply {
            fun list(ls: List<ClockLayer>) = JSONArray().apply { ls.forEach { put(JSONObject().put("role", it.role.id).put("file", it.file)) } }
            clocks.forEach { (t, c) ->
                put(t, JSONObject().put("layers", list(c.layers)).put("monoLayers", list(c.monoLayers))
                    .put("default", JSONArray(listOf(c.hour, c.minute, c.second))))
            }
        })
        if (special.isNotEmpty()) put("special", JSONObject().apply { special.forEach { (k, fs) -> put(k, JSONArray(fs)) } })
        if (dateBackgrounds.isNotEmpty()) put("dateBackgrounds", JSONObject().apply { dateBackgrounds.forEach { (t, f) -> put(t, f) } })
        calendarText?.let { t ->
            fun colors(o: LibraryZip.CalendarText): JSONObject = JSONObject().apply {
                o.weekday?.let { put("weekday", LibraryZip.colorText(it)) }
                o.date?.let { put("date", LibraryZip.colorText(it)) }
                o.shadow?.let { put("shadow", LibraryZip.colorText(it)) }
                o.dark?.let { put("dark", colors(it)) }
            }
            put("calendarText", colors(t))
        }
        if (dynamic.isNotEmpty()) put("dynamic", JSONObject().apply {
            dynamic.forEach { (t, m) -> put(t, JSONObject().apply { m.forEach { (name, f) -> put(name, f) } }) }
        })
        if (darks.isNotEmpty()) put("darks", JSONObject().apply { darks.forEach { (icon, dark) -> put(icon, dark) } })
    }

    /**
     * The same with its files renamed by [id] (a backup's files get new ids when restored): a part whose file is missing
     * goes (a back plate alone, else the mask or picture on top; a calendar missing a day as a whole). Null when nothing
     * is left.
     */
    fun mapFiles(id: (String) -> String?): PackExtras? {
        val f = fallback?.let { f ->
            Fallback(f.backs.mapNotNull(id), f.mask?.let(id), f.upon?.let(id), f.scale).takeIf { it.backs.isNotEmpty() || it.mask != null || it.upon != null }
        }
        fun days(m: Map<String, List<String>>): Map<String, List<String>> {
            val out = LinkedHashMap<String, List<String>>()
            for ((t, days) in m) {
                val mapped = days.mapNotNull(id)
                if (mapped.size == DAYS) out[t] = mapped
            }
            return out
        }
        val cats = categories.map { Category(it.title, it.files.mapNotNull(id)) }.filter { it.files.isNotEmpty() }
        val ls = LinkedHashMap<String, Layers>()
        for ((icon, l) in layers) {
            val i = id(icon) ?: continue
            Layers(l.foreground?.let(id), l.background?.let(id)).takeIf { it.files.isNotEmpty() }?.let { ls[i] = it }
        }
        val cs = LinkedHashMap<String, Clock>()
        for ((t, c) in clocks) {
            // (A clock missing a layer would draw its hands in the wrong places: it goes as a whole.)
            val a = c.layers.map { l -> ClockLayer(l.role, id(l.file) ?: return@map null) }
            val m = c.monoLayers.map { l -> ClockLayer(l.role, id(l.file) ?: return@map null) }
            val layers = if (a.all { it != null }) a.filterNotNull() else emptyList()
            val mono = if (m.all { it != null }) m.filterNotNull() else emptyList()
            Clock(layers, mono, c.hour, c.minute, c.second).takeIf { it.turns }?.let { cs[t] = it }
        }
        val sp = special.mapValues { (_, fs) -> fs.mapNotNull(id) }.filterValues { it.isNotEmpty() }
        val db = dateBackgrounds.mapNotNull { (t, f) -> id(f)?.let { t to it } }.toMap()
        val dy = dynamic.mapValues { (_, m) -> m.mapNotNull { (n, f) -> id(f)?.let { n to it } }.toMap() }.filterValues { it.isNotEmpty() }
        val dk = LinkedHashMap<String, String>()
        for ((icon, dark) in darks) {
            val i = id(icon) ?: continue
            id(dark)?.let { dk[i] = it }
        }
        return PackExtras(f, days(calendars), components, days(monoCalendars), cats, ls, cs, sp, db, calendarText, dy, dk).takeIf { !it.isEmpty }
    }

    /** The same without the calendars, clocks, calendars' backgrounds and dynamic pictures of [targets] (aliases, which take their app's). */
    fun withoutTargets(targets: Set<String>): PackExtras =
        if (targets.isEmpty()) this
        else copy(calendars = calendars - targets, monoCalendars = monoCalendars - targets, clocks = clocks - targets, dateBackgrounds = dateBackgrounds - targets,
            dynamic = dynamic - targets)

    /**
     * The same without what would be drawn instead of a picture the user gave one of [icons] (all of the library's) by
     * hand (LibIcon.edited): that app's calendar, clock, calendar background and dynamic pictures, of the icon's kind only.
     */
    fun withoutLive(icons: List<LibIcon>): PackExtras {
        fun gone(keys: Set<String>, color: Boolean): Set<String> {
            val same = icons.filter { it.color == color }
            val edited = same.filter { it.edited }.mapNotNullTo(HashSet()) { it.target }
            if (edited.isEmpty()) return emptySet()
            // (An entry point without a live icon of its own takes its package's, and a package's icon is that of the entry
            // points without one of their own.)
            val packages = edited.mapTo(HashSet()) { it.substringBefore('/') }
            val own = same.mapNotNullTo(HashSet()) { it.target }
            return keys.filterTo(HashSet()) { it in edited || it in packages || (it.substringBefore('/') in edited && it !in own) }
        }
        val colored = gone(calendars.keys + clocks.keys + dateBackgrounds.keys + dynamic.keys, true)
        val monet = gone(monoCalendars.keys + clocks.keys, false)
        if (colored.isEmpty() && monet.isEmpty()) return this
        val cs = LinkedHashMap<String, Clock>()
        for ((t, c) in clocks) {
            val left = c.copy(layers = if (t in colored) emptyList() else c.layers, monoLayers = if (t in monet) emptyList() else c.monoLayers)
            if (left == c || left.turns) cs[t] = left
        }
        return copy(calendars = calendars - colored, monoCalendars = monoCalendars - monet, clocks = cs, dateBackgrounds = dateBackgrounds - colored,
            dynamic = dynamic - colored)
    }

    /**
     * What of it goes with a library of Monet icons ([mono]) and/or colour icons ([color]) for apps [targets] (null: every
     * one, and what isn't for an app too: launchers' keywords' icons, the list to pick from), the layers of its icons'
     * [files] (null: all). Null when nothing is left.
     */
    fun only(mono: Boolean, color: Boolean, targets: Set<String>? = null, files: Set<String>? = null): PackExtras? {
        fun kind(f: String) = if (Config.isColorId(f)) color else mono
        fun target(t: String) = targets == null || t in targets
        val cs = LinkedHashMap<String, Clock>()
        for ((t, c) in clocks) {
            if (!target(t)) continue
            Clock(if (color) c.layers else emptyList(), if (mono) c.monoLayers else emptyList(), c.hour, c.minute, c.second)
                .takeIf { it.turns }?.let { cs[t] = it }
        }
        val packages = targets?.mapTo(HashSet()) { it.substringBefore('/') }
        val db = if (color) dateBackgrounds.filterKeys(::target) else emptyMap()
        val cals = if (color) calendars.filterKeys(::target) else emptyMap()
        // (Dark pictures go with what they are for: the icons' [files], and the calendars and clocks that go.)
        val live = cs.values.flatMapTo(HashSet()) { c -> c.layers.map { it.file } }.apply { addAll(db.values); cals.values.forEach { addAll(it) } }
        return PackExtras(
            fallback.takeIf { color },
            cals,
            if (packages == null) components else components.filterKeys { it in packages },
            if (mono) monoCalendars.filterKeys(::target) else emptyMap(),
            if (targets != null) emptyList() else categories.map { Category(it.title, it.files.filter(::kind)) }.filter { it.files.isNotEmpty() },
            if (color) layers.filterKeys { files == null || it in files } else emptyMap(),
            cs,
            if (targets != null) emptyMap() else special.mapValues { (_, fs) -> fs.filter(::kind) }.filterValues { it.isNotEmpty() },
            db,
            // (The launcher's for every calendar: with some apps' only, it goes with their calendars' backgrounds.)
            calendarText.takeIf { color && (targets == null || db.isNotEmpty()) },
            // (A package's, for any of its entry points too.)
            if (color) dynamic.filterKeys { packages == null || it in packages } else emptyMap(),
            if (color) darks.filterKeys { files == null || it in files || it in live } else emptyMap(),
        ).takeIf { !it.isEmpty }
    }

    companion object {
        /** Days a calendar has an icon for (launchers add the day of the month, 1 to 31, to the pack's prefix). */
        const val DAYS = LibraryZip.DAYS
        private const val MAX_BACKS = LibraryZip.MAX_BACKS
        internal const val MAX_CALENDARS = LibraryZip.MAX_CALENDARS
        /** Entry points in all (a whole pack names about as many as it has icons, rarely over 20,000). */
        internal const val MAX_COMPONENTS = LibraryZip.MAX_ENTRY_POINTS
        /** Categories of icons to pick, and icons listed in them in all. */
        internal const val MAX_CATEGORIES = 500
        internal const val MAX_CATEGORY_FILES = 60_000

        internal const val MAX_LAYERED = LibraryZip.MAX_ENTRIES
        internal const val MAX_CLOCKS = LibraryZip.MAX_CLOCKS
        internal const val MAX_SPECIAL = LibraryZip.MAX_SPECIAL

        /** A mask's file id: "i" + SHA-1 of its PNG. */
        fun isMaskId(s: String?) = s != null && s.length == 41 && s[0] == 'i' && s.drop(1).all { it in '0'..'9' || it in 'a'..'f' }

        private fun isFileId(s: String?) = Config.isColorId(s) || isMaskId(s)

        /** True when a hand of [c] turns (a clock without one is just an icon). */
        internal val Clock.turns: Boolean get() = (layers + monoLayers).any { it.role.turns }

        internal val LibraryZip.ClockRole.turns: Boolean
            get() = this == LibraryZip.ClockRole.HOUR || this == LibraryZip.ClockRole.MINUTE || this == LibraryZip.ClockRole.SECOND

        /**
         * Read back as [toJson] writes it; anything that isn't valid is left out (a file that isn't a colour file, a
         * target or entry point that isn't one, a calendar without all its days, a scale out of range), as a library's
         * own list is read.
         */
        fun fromJson(o: JSONObject): PackExtras {
            val f = o.optJSONObject("fallback")?.let { j ->
                val backs = j.optJSONArray("backs")?.let { a -> (0 until minOf(a.length(), MAX_BACKS)).map { a.optString(it) } }.orEmpty()
                    .filter(Config::isColorId).distinct()
                val mask = j.optString("mask").takeIf(Config::isColorId)
                val upon = j.optString("upon").takeIf(Config::isColorId)
                val scale = j.optDouble("scale", 1.0).toFloat().takeIf { it >= LibraryZip.MIN_FALLBACK_SCALE && it <= LibraryZip.MAX_FALLBACK_SCALE } ?: 1f
                Fallback(backs, mask, upon, scale).takeIf { backs.isNotEmpty() || mask != null || upon != null }
            }
            fun days(name: String, valid: (String?) -> Boolean): Map<String, List<String>> {
                val out = LinkedHashMap<String, List<String>>()
                o.optJSONObject(name)?.let { j ->
                    for (key in j.keys()) {
                        if (out.size >= MAX_CALENDARS) break
                        val t = Safe.target(key) ?: continue
                        val a = j.optJSONArray(key) ?: continue
                        val days = (0 until minOf(a.length(), DAYS)).map { a.optString(it) }
                        if (days.size == DAYS && days.all(valid)) out[t] = days
                    }
                }
                return out
            }
            val cals = days("calendars", Config::isColorId)
            val monoCals = days("monoCalendars", ::isMaskId)
            val cats = ArrayList<Category>()
            var listed = 0
            o.optJSONArray("categories")?.let { a ->
                for (i in 0 until minOf(a.length(), MAX_CATEGORIES)) {
                    val c = a.optJSONObject(i) ?: continue
                    val files = c.optJSONArray("files") ?: continue
                    val ids = ArrayList<String>()
                    for (k in 0 until files.length()) {
                        if (listed >= MAX_CATEGORY_FILES) break
                        val f = files.optString(k)
                        if (Config.isColorId(f) || isMaskId(f)) {
                            ids += f
                            listed++
                        }
                    }
                    if (ids.isNotEmpty()) cats += Category(Safe.text(c.optString("title"), 80), ids)
                }
            }
            val comps = LinkedHashMap<String, List<String>>()
            var n = 0
            o.optJSONObject("components")?.let { j ->
                for (pkg in j.keys()) {
                    if (!Safe.isPackage(pkg)) continue
                    val a = j.optJSONArray(pkg) ?: continue
                    val acts = ArrayList<String>()
                    for (i in 0 until a.length()) {
                        if (n >= MAX_COMPONENTS) break
                        val act = a.optString(i)
                        if (Safe.target("$pkg/$act") == "$pkg/$act" && act !in acts) {
                            acts += act
                            n++
                        }
                    }
                    if (acts.isNotEmpty()) comps[pkg] = acts
                    if (n >= MAX_COMPONENTS) break
                }
            }
            val ls = LinkedHashMap<String, Layers>()
            o.optJSONObject("layers")?.let { j ->
                for (icon in j.keys()) {
                    if (ls.size >= MAX_LAYERED) break
                    if (!Config.isColorId(icon)) continue
                    val l = j.optJSONObject(icon) ?: continue
                    Layers(l.optString("foreground").takeIf(Config::isColorId), l.optString("background").takeIf(Config::isColorId))
                        .takeIf { it.files.isNotEmpty() }?.let { ls[icon] = it }
                }
            }
            val cs = LinkedHashMap<String, Clock>()
            o.optJSONObject("clocks")?.let { j ->
                for (key in j.keys()) {
                    if (cs.size >= MAX_CLOCKS) break
                    val t = Safe.target(key)?.takeIf { it == key } ?: continue
                    val c = j.optJSONObject(key) ?: continue
                    fun list(name: String, valid: (String?) -> Boolean): List<ClockLayer>? {
                        val a = c.optJSONArray(name) ?: return emptyList()
                        if (a.length() > LibraryZip.MAX_CLOCK_LAYERS) return null
                        return (0 until a.length()).map { i ->
                            val l = a.optJSONObject(i) ?: return null
                            val file = l.optString("file").takeIf(valid) ?: return null
                            ClockLayer(LibraryZip.ClockRole.of(l.optString("role")) ?: return null, file)
                        }
                    }
                    val time = c.optJSONArray("default")
                    val clock = Clock(
                        list("layers", Config::isColorId).orEmpty(), list("monoLayers", ::isMaskId).orEmpty(),
                        Math.floorMod(time?.optInt(0) ?: 0, 12), Math.floorMod(time?.optInt(1) ?: 0, 60), Math.floorMod(time?.optInt(2) ?: 0, 60),
                    )
                    if (clock.turns) cs[t] = clock
                }
            }
            val sp = LinkedHashMap<String, List<String>>()
            o.optJSONObject("special")?.let { j ->
                for (k in j.keys()) {
                    if (sp.size >= MAX_SPECIAL) break
                    if (!LibraryZip.SPECIAL.matches(k)) continue
                    val a = j.optJSONArray(k) ?: continue
                    (0 until minOf(a.length(), 2)).map { a.optString(it) }.filter(::isFileId).distinct().takeIf { it.isNotEmpty() }?.let { sp[k] = it }
                }
            }
            val db = LinkedHashMap<String, String>()
            o.optJSONObject("dateBackgrounds")?.let { j ->
                for (key in j.keys()) {
                    if (db.size >= MAX_CALENDARS) break
                    val t = Safe.target(key)?.takeIf { it == key } ?: continue
                    j.optString(key).takeIf(Config::isColorId)?.let { db[t] = it }
                }
            }
            val text = o.optJSONObject("calendarText")?.let { j ->
                fun colors(o: JSONObject, dark: LibraryZip.CalendarText?): LibraryZip.CalendarText? {
                    fun c(k: String) = LibraryZip.color(o.opt(k) as? String)
                    return LibraryZip.CalendarText(c("weekday"), c("date"), c("shadow"), dark).takeIf { !it.isEmpty }
                }
                colors(j, j.optJSONObject("dark")?.let { colors(it, null) })
            }
            val dy = LinkedHashMap<String, Map<String, String>>()
            o.optJSONObject("dynamic")?.let { j ->
                for (key in j.keys()) {
                    if (dy.size >= LibraryZip.MAX_DYNAMIC_APPS) break
                    if (!Safe.PACKAGE.matches(key)) continue
                    val m = j.optJSONObject(key) ?: continue
                    val pictures = LinkedHashMap<String, String>()
                    for (name in m.keys()) {
                        if (pictures.size >= LibraryZip.MAX_DYNAMIC_PICTURES) break
                        if (!LibraryZip.DYNAMIC_NAME.matches(name)) continue
                        m.optString(name).takeIf(Config::isColorId)?.let { pictures[name] = it }
                    }
                    if (pictures.isNotEmpty()) dy[key] = pictures
                }
            }
            val dk = LinkedHashMap<String, String>()
            o.optJSONObject("darks")?.let { j ->
                for (icon in j.keys()) {
                    if (dk.size >= MAX_LAYERED) break
                    if (!Config.isColorId(icon)) continue
                    j.optString(icon).takeIf(Config::isColorId)?.let { dk[icon] = it }
                }
            }
            return PackExtras(f, cals, comps, monoCals, cats, ls, cs, sp, db, text, dy, dk)
        }
    }
}
