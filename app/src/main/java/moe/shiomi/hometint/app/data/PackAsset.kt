// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import moe.shiomi.hometint.format.LibraryInfo
import org.json.JSONArray
import org.json.JSONObject

/**
 * The library an icon pack HomeTint makes of one library holds as it is (IconPacks.HOMETINT_ASSET in its assets), so
 * HomeTint makes exactly the same library of the pack again: what icon maps can't say (Monet icons of a colour pack and
 * colour icons of a Monet one, icons for a package without an entry point known, calendars' backgrounds…) included.
 * Pictures are the pack's own drawables, by name ("files": a library file's id -> the drawable with its picture).
 *
 * `{"format": 1, "library": {its info as a library zip's}, "files": {id: drawable}, "icons": [{"n", "f", "t", "k"}],
 * "extras": {PackExtras}, "cover": id}`
 */
internal object PackAsset {
    const val FORMAT = 1

    /** [lib]'s info, [icons] and [extras] as the pack holds them, its files by [drawable] (null: not in the pack, left out). */
    fun json(lib: LibraryRef, icons: List<LibIcon>, extras: PackExtras?, drawable: (String) -> String?): JSONObject {
        val files = LinkedHashMap<String, String>()
        fun has(id: String): Boolean = id in files || drawable(id)?.also { files[id] = it } != null
        val kept = icons.filter { has(it.file) }.map { it.copy(from = null) }
        val x = extras?.mapFiles { id -> id.takeIf(::has) }
        val cover = lib.cover?.takeIf(::has)
        return JSONObject().apply {
            put("format", FORMAT)
            put("library", JSONObject().apply {
                put("name", lib.name)
                lib.libId?.let { put("id", it) }
                if (lib.author.isNotEmpty()) put("author", lib.author)
                if (lib.designer.isNotEmpty()) put("designer", lib.designer)
                if (lib.description.isNotEmpty()) put("description", lib.description)
                if (lib.version.isNotEmpty()) put("version", lib.version)
                if (lib.license.isNotEmpty()) put("license", lib.license)
                lib.homepage?.let { put("homepage", it) }
                if (lib.shape != ColorShape.KEEP) put("shape", lib.shape.id)
                if (lib.translations.isNotEmpty()) put("translations", LibraryRef.translationsJson(lib.translations))
            })
            put("files", JSONObject().apply { files.forEach { (id, d) -> put(id, d) } })
            put("icons", Config.libIconsToJson(kept).getJSONArray("icons"))
            x?.let { put("extras", it.toJson()) }
            cover?.let { put("cover", it) }
        }
    }

    /** A pack's library as read: its info, icons (files stored here) and extras, its cover. */
    class Read(val info: LibraryInfo, val icons: List<LibIcon>, val extras: PackExtras?, val cover: String?)

    /**
     * [o] read back: each file's picture stored by [store] (a drawable's name and whether it is a colour picture -> the
     * stored file's id, null when it can't be read), and what refers to a file that isn't there left out. Null when it
     * isn't a format HomeTint knows.
     */
    fun read(o: JSONObject, store: (String, Boolean) -> String?): Read? {
        if (o.optInt("format", 0) != FORMAT) return null
        val info = LibraryInfo.parse(o.optJSONObject("library")?.toString()?.toByteArray() ?: return null)?.takeIf { it.name != null } ?: return null
        val ids = HashMap<String, String>()
        o.optJSONObject("files")?.let { f ->
            for (id in f.keys()) {
                if (ids.size >= Config.MAX_LIBRARY_ICONS * 4) break
                val color = Config.isColorId(id)
                if (!color && !PackExtras.isMaskId(id)) continue
                val d = f.optString(id).takeIf { IconPacks.Fallback.isDrawableName(it) } ?: continue
                store(d, color)?.let { ids[id] = it }
            }
        }
        val icons = Config.libIconsFromJson(JSONObject().put("icons", o.optJSONArray("icons") ?: JSONArray()))
            .mapNotNull { i -> ids[i.file]?.let { i.copy(file = it, from = null) } }
        val extras = o.optJSONObject("extras")?.let(PackExtras::fromJson)?.mapFiles(ids::get)
        val cover = o.optString("cover").takeIf { it.isNotEmpty() }?.let(ids::get)?.takeIf(Config::isColorId)
        return Read(info, icons, extras, cover).takeIf { icons.isNotEmpty() }
    }

}
