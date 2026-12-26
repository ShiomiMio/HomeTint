// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

/**
 * Aliases for a library being written (docs/LIBRARY_FORMAT.md §4.3): an app whose icons (Monet and colour, as many as it
 * has) are all the same as an earlier app's is written as an alias of that app instead of a second copy of its files.
 * One rule for every writer: the app's export and the library tool (libtools) both use it.
 */
object Dedupe {
    /** Bytes the aliases may take in the info file, leaving room for the rest of it. */
    private const val INFO_BUDGET = LibraryZip.MAX_INFO_BYTES - (64 shl 10)

    /** One picture of the library: its path in the zip, whether it is a colour icon, its content (the same picture, the same key). */
    data class Picture(val path: String, val color: Boolean, val key: String)

    /**
     * The app [p] is for as readers match it ([LibraryZip.appOf]: also "icons/com.example.png"), so an app's first icon of
     * a kind here is the one readers take; null for an icon of no app.
     */
    fun appOf(p: Picture): String? =
        LibraryZip.appOf(LibraryZip.Item(p.path, p.path, if (p.color) LibraryZip.Kind.COLOR else LibraryZip.Kind.MONO))

    /**
     * The aliases for [pictures]: app -> the first app (in [pictures]' order) with exactly the same icons. An alias uses
     * all of its app's icons, so only apps alike in every icon qualify; it also takes its app's calendars, clock,
     * calendar background and dynamic pictures (§4.3), so only apps with the same [extras] do too (app -> a key of those: the same key, the
     * same pictures and data; none for an app without any), and an alias's own are left out of the zip. [fixed]: apps
     * that keep their own files whatever they hold (an alias already names them, and aliases don't chain). Aliases stop
     * where they would take more than [budget] bytes of the info file (compact JSON), or be more than [room]: the
     * remaining apps keep their own files. An app with two icons of one kind is known by the first, in [pictures]' order
     * (the zip's, as readers take it).
     */
    fun aliases(pictures: List<Picture>, fixed: Set<String> = emptySet(), budget: Int = INFO_BUDGET, extras: Map<String, String> = emptyMap(), room: Int = LibraryZip.MAX_ALIASES): Map<String, String> {
        val icons = LinkedHashMap<String, Array<String?>>() // app -> [Monet key, colour key]
        for (p in pictures) {
            val app = appOf(p) ?: continue
            val keys = icons.getOrPut(app) { arrayOfNulls(2) }
            val i = if (p.color) 1 else 0
            if (keys[i] == null) keys[i] = p.key
        }
        val first = HashMap<String, String>() // the same icons -> the first app with them
        val aliases = java.util.TreeMap<String, String>()
        var left = budget
        for ((app, keys) in icons) {
            val key = keys[0] + "|" + keys[1] + "|" + extras[app].orEmpty()
            val of = first.putIfAbsent(key, app) ?: continue
            if (app in fixed) continue
            // ("app":"of", in the compact JSON's UTF-8.)
            left -= app.toByteArray().size + of.toByteArray().size + 6
            if (left < 0 || aliases.size >= room) break
            aliases[app] = of
        }
        return aliases
    }

    /** A key of an app's extras for [aliases] from its parts, each one picture or datum (e.g. "day:3:<content>"), in any order. */
    fun extrasKey(parts: Collection<String>): String = parts.sorted().joinToString("\n")

    /**
     * Each app's calendars, clock, calendar background and dynamic pictures, and its adaptive icon's layers, as one key for [aliases]:
     * from [extras] (images of what a library keeps of an icon pack, each with its content's key: the same picture, the
     * same key) by app ([LibraryZip.extraAppOf]: day, layer number) and [packData]'s clocks. Apps with none have no key.
     * (An alias takes its app's icon, and with it that icon's layers: they count too.)
     */
    fun extrasKeys(extras: List<Pair<LibraryZip.Item, String>>, packData: LibraryZip.PackData? = null): Map<String, String> {
        val parts = HashMap<String, MutableList<String>>()
        for ((item, key) in extras) {
            val app = LibraryZip.extraAppOf(item) ?: continue
            val which = when (item.kind) {
                LibraryZip.Kind.DAY, LibraryZip.Kind.MONO_DAY -> LibraryZip.dayOf(item.path, item.kind == LibraryZip.Kind.MONO_DAY)?.second?.toString()
                LibraryZip.Kind.CLOCK, LibraryZip.Kind.MONO_CLOCK -> LibraryZip.clockOf(item.path)?.number?.toString()
                LibraryZip.Kind.LAYER -> LibraryZip.layerOf(item.path)?.foreground?.toString()
                // (Which picture it is the dark one of: the icon, a day, a clock's layer or the calendar's background.)
                LibraryZip.Kind.DARK -> LibraryZip.darkOf(item.path)?.first()?.let { p ->
                    LibraryZip.dayOf(p)?.second?.let { "day$it" } ?: LibraryZip.clockOf(p)?.number?.let { "clock$it" }
                        ?: LibraryZip.dateBackgroundOf(p)?.let { "background" } ?: "icon"
                }
                LibraryZip.Kind.DYNAMIC -> LibraryZip.dynamicOf(item.path)?.name
                else -> ""
            }
            parts.getOrPut(app) { ArrayList() } += "${item.kind}:$which:$key"
        }
        for ((t, c) in packData?.clocks.orEmpty()) parts.getOrPut(t) { ArrayList() } += "clock:$c"
        return parts.mapValues { (_, p) -> extrasKey(p) }
    }

    /** [pictures] without those of the apps [aliases] replaces. */
    fun kept(pictures: List<Picture>, aliases: Map<String, String>): List<Picture> =
        if (aliases.isEmpty()) pictures else pictures.filter { p -> appOf(p).let { it == null || it !in aliases } }
}
