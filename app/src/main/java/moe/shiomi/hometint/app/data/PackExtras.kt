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
) {
    /** The pack's back plates, mask and picture on top (colour files) and the [scale] of the app's icon (IconPacks.Fallback). */
    data class Fallback(val backs: List<String>, val mask: String?, val upon: String?, val scale: Float)

    /** The colour files it refers to. */
    val files: List<String> get() = fallback?.let { f -> f.backs + listOfNotNull(f.mask, f.upon) }.orEmpty() + calendars.values.flatten()

    val isEmpty: Boolean get() = fallback == null && calendars.isEmpty() && components.isEmpty()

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
        val cals = LinkedHashMap<String, List<String>>()
        for ((t, days) in calendars) {
            val mapped = days.mapNotNull(id)
            if (mapped.size == DAYS) cals[t] = mapped
        }
        return PackExtras(f, cals, components).takeIf { !it.isEmpty }
    }

    companion object {
        /** Days a calendar has an icon for (launchers add the day of the month, 1 to 31, to the pack's prefix). */
        const val DAYS = LibraryZip.DAYS
        private const val MAX_BACKS = LibraryZip.MAX_BACKS
        internal const val MAX_CALENDARS = 256
        /** Entry points in all (a whole pack names about as many as it has icons, rarely over 20,000). */
        internal const val MAX_COMPONENTS = LibraryZip.MAX_ENTRY_POINTS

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
            val cals = LinkedHashMap<String, List<String>>()
            o.optJSONObject("calendars")?.let { j ->
                for (key in j.keys()) {
                    if (cals.size >= MAX_CALENDARS) break
                    val t = Safe.target(key) ?: continue
                    val a = j.optJSONArray(key) ?: continue
                    val days = (0 until minOf(a.length(), DAYS)).map { a.optString(it) }
                    if (days.size == DAYS && days.all(Config::isColorId)) cals[t] = days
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
            return PackExtras(f, cals, comps)
        }
    }
}
