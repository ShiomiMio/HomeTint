// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import moe.shiomi.hometint.format.Safe
import org.json.JSONArray
import org.json.JSONObject

/**
 * How the icons looked when it was saved, under a [name], to go back to at once: the libraries in use and their order,
 * the icons changed one by one and the icon look ([look]: a configuration of those alone). The libraries themselves
 * aren't kept: one removed since is left out, and one added since is not in use.
 */
data class Scheme(val id: String, val name: String, val look: Config, val libraries: List<Used>) {
    /** A library as it was used: [shape], what its colour icons are cut to. */
    data class Used(val id: String, val on: Boolean, val shape: ColorShape)

    /** [c] with this scheme's look. What isn't the icons' look (system icon files, the log, the menu) stays as it is. */
    fun apply(c: Config): Config {
        val here = c.libraries.associateBy { it.id }
        val listed = libraries.mapNotNull { u -> here[u.id]?.copy(enabled = u.on, shape = u.shape) }
        val ids = listed.mapTo(HashSet()) { it.id }
        return look.copy(
            libraries = listed + c.libraries.filter { it.id !in ids }.map { it.copy(enabled = false) },
            schemes = c.schemes, debug = c.debug, systemIcons = c.systemIcons, launcherMenu = c.launcherMenu, packShape = c.packShape,
        )
    }

    /** Whether [c] looks like this now. */
    fun isUsed(c: Config): Boolean {
        fun shown(x: Config) = x.copy(libraries = x.libraries.filter { it.enabled })
        return shown(apply(c)) == shown(c)
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("look", look.toJson())
        .put("libraries", JSONArray().apply { libraries.forEach { put(JSONObject().put("id", it.id).put("on", it.on).put("shape", it.shape.id)) } })

    companion object {
        const val NAME_MAX = 40

        /** More than anyone switches between; each holds the choices made for every app. */
        const val MAX = 20

        /** What [c] looks like now, as a scheme. */
        fun of(id: String, name: String, c: Config) = Scheme(
            id, name,
            c.copy(libraries = emptyList(), schemes = emptyList(), debug = false, systemIcons = false, launcherMenu = false, packShape = PackShape.SYSTEM),
            c.libraries.map { Used(it.id, it.enabled, it.shape) },
        )

        fun from(o: JSONObject?): Scheme? {
            val id = o?.optString("id")?.takeIf(Config::isLibraryId) ?: return null
            val name = Safe.text(o.optString("name"), NAME_MAX).takeIf { it.isNotEmpty() } ?: return null
            val look = o.optJSONObject("look") ?: return null
            // (A scheme inside a scheme's look means nothing.)
            look.remove("schemes")
            val used = o.optJSONArray("libraries") ?: JSONArray()
            val libraries = (0 until used.length()).mapNotNull(used::optJSONObject).filter { Config.isLibraryId(it.optString("id")) }
                .map { Used(it.optString("id"), it.optBoolean("on", true), ColorShape.of(it.optString("shape"))) }.distinctBy { it.id }
            return of(id, name, Config.fromJson(look)).copy(libraries = libraries)
        }
    }
}
