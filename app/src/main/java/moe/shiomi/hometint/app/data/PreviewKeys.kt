// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import androidx.annotation.WorkerThread
import java.io.File
import java.util.UUID
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules

/**
 * What tells an app's pictures (Previews) from those it had before: made of everything they are drawn from, so that a
 * change draws again the apps it is about and no others. [rules] and [colors] are what gives them their icons (Store.colorMap;
 * several where a picture goes by more than one), [common] is all that counts for every app ([settings],
 * Previews.surroundings), [phone] the files and apps those name.
 */
internal class PreviewKeys(private val rules: Rules, private val colors: List<Map<String, String>>, private val common: String, private val phone: Phone) {
    /** What is looked up on the phone. */
    interface Phone {
        /** Where app [pkg] is installed, another place after every update; null: it isn't. */
        fun place(pkg: String): String?

        /** The system's redraws for entry point [act] of app [pkg]: Resolver.redrawStamp. */
        fun redraws(pkg: String, act: String?): String

        /** How large the file of picture [id] is; 0 while there is none, and another icon stands in. */
        fun size(id: String): Long
    }

    /**
     * App [pkg]'s, by its entry point [act], installed at [place]. One for its Monet and its colour icon: an app without a
     * glyph shows the launcher's picture as its Monet icon, which is its colour icon there.
     */
    fun of(pkg: String, act: String, place: String?): String {
        val rule = rules.find(pkg, act)
        val file = rules.libraryFile(pkg, act)
        val given = colors.map { it["$pkg/$act"] ?: it[pkg] }
        val files = listOfNotNull(rule?.file, file) + given.flatMap { it.orEmpty().split(':').filter(Config::isColorId) }
        val parts = listOf(
            common, pkg, act, place, phone.redraws(pkg, act), rule?.formatWithScale(),
            // (An icon borrowed from another app, or from its redraw, changes with that app.)
            rule?.pkg?.let { phone.place(it) to phone.redraws(it, null) },
            file, given, files.map(phone::size),
        )
        return UUID.nameUUIDFromBytes(parts.joinToString("\n").toByteArray()).toString()
    }

    companion object {
        /**
         * What of settings [c] counts for every app: all but its rules and libraries, which [of] has as far as they are about
         * an app, and what shows in no icon. (By what is left out: a setting added later counts until it is named here.)
         */
        fun settings(c: Config): String = c.copy(
            rules = emptyMap(), colorRules = emptyMap(), libraries = emptyList(), schemes = emptyList(), debug = false, launcherMenu = false,
        ).toString()

        /** The phone as it is now. */
        @WorkerThread
        fun here(ctx: Context): Phone = object : Phone {
            private val masks = Store.iconsDir
            private val pictures = Store.colorsDir

            override fun place(pkg: String) = Apps.place(ctx, pkg)
            override fun redraws(pkg: String, act: String?) = Resolver.redrawStamp(pkg, act)
            override fun size(id: String) = File(if (Config.isColorId(id)) pictures else masks, "$id.png").length()
        }
    }
}
