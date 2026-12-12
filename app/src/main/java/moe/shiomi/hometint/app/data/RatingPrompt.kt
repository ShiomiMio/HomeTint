// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import androidx.annotation.WorkerThread
import androidx.core.content.edit

/**
 * When to ask for a rating of a library installed from a community: only once it has been switched on for [USE_MS]
 * (in use, not just installed), signed in where it came from, never about one the user rated or said no to, one at a
 * time, and at most once in [GAP_MS]. The question is a row on the start page (no dialog, no notification) and stays for
 * the day it first shows ([SHOW_MS]) unless answered. Kept on the device only.
 */
object RatingPrompt {
    private const val PREFS = "rating_prompt"
    private const val USE_MS = 3 * 86_400_000L
    private const val GAP_MS = 7 * 86_400_000L
    private const val SHOW_MS = 86_400_000L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * The library to ask about now, if any. Notes when each community library was first seen switched on (switched off,
     * it starts again), and which library the question is about while it shows.
     */
    @WorkerThread
    fun candidate(ctx: Context, libs: List<LibraryRef>, now: Long = System.currentTimeMillis()): LibraryRef? {
        val p = prefs(ctx)
        p.edit {
            for (l in libs) {
                val k = "since:" + l.id
                if (l.community != null && l.enabled) { if (!p.contains(k)) putLong(k, now) } else if (p.contains(k)) remove(k)
            }
            val ids = libs.map { "since:" + it.id }.toSet()
            p.all.keys.filter { it.startsWith("since:") && it !in ids }.forEach { remove(it) }
        }
        val shownAt = p.getLong("shownAt", 0)
        val shownLib = p.getString("shownLib", null)
        fun open(l: LibraryRef) = l.community?.let { !p.getBoolean("done:$it", false) } == true
        if (shownLib != null && now - shownAt in 0 until SHOW_MS) return libs.firstOrNull { it.id == shownLib && open(it) && it.enabled }
        if (now - maxOf(shownAt, p.getLong("last", 0)) < GAP_MS) return null
        val pick = libs.firstOrNull { l ->
            val c = l.community
            c != null && l.enabled && open(l) && now - p.getLong("since:" + l.id, now) >= USE_MS && signedInFor(ctx, c)
        } ?: return null
        p.edit {
            putString("shownLib", pick.id)
            putLong("shownAt", now)
        }
        return pick
    }

    private fun signedInFor(ctx: Context, community: String): Boolean = moe.shiomi.hometint.app.CommunityFeature.signedInAt(ctx, community)

    /** Not now: the question goes, and none comes for [GAP_MS]. */
    fun later(ctx: Context, now: Long = System.currentTimeMillis()) = prefs(ctx).edit {
        putLong("last", now)
        remove("shownLib")
    }

    /** Rated, or no rating wanted: never asked about community library [community] again. */
    fun done(ctx: Context, community: String, now: Long = System.currentTimeMillis()) = prefs(ctx).edit {
        putBoolean("done:$community", true)
        putLong("last", now)
        remove("shownLib")
    }
}
