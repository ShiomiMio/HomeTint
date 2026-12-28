// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.Community

/**
 * Whether the community has something the signed-in user hasn't seen: a wish that came true, feedback, reviews or answers.
 * The tab shows a dot then, until it is opened; nothing is ever notified.
 */
internal object CommunityNews {
    /** Asked again at most this often (ms), and only while the app is open. */
    private const val EVERY = 3_600_000L

    var unseen by mutableStateOf(false)
        private set

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("community_news", Context.MODE_PRIVATE)

    /** What is new in [me], as one text: other news make another. Empty: nothing. */
    internal fun of(me: Community.Me): String {
        val n = listOf(me.newReviews, me.newReplies, me.wishes?.granted ?: 0, me.wishes?.new ?: 0, me.wishes?.confirm ?: 0,
            me.feedback?.fixed ?: 0, me.feedback?.new ?: 0, me.feedback?.confirm ?: 0)
        return if (n.all { it == 0 }) "" else me.login + n.joinToString(",", prefix = ":")
    }

    /** The server's latest answer [me]; [seen]: on the community's own page, where its news are shown. */
    fun read(ctx: Context, me: Community.Me, seen: Boolean) {
        val now = of(me)
        prefs(ctx).edit {
            putLong("asked", System.currentTimeMillis())
            putString("now", now)
            if (seen) putString("seen", now)
        }
        show(ctx)
    }

    private fun show(ctx: Context) {
        val now = prefs(ctx).getString("now", "")
        unseen = !now.isNullOrEmpty() && now != prefs(ctx).getString("seen", "") && CommunityFeature.signedIn(ctx)
    }

    /** Asks the server, when someone is signed in there and it wasn't asked lately. */
    suspend fun check(ctx: Context) {
        withContext(Dispatchers.IO) { show(ctx) }
        val since = System.currentTimeMillis() - prefs(ctx).getLong("asked", 0)
        if (!CommunityFeature.enabled || since in 0 until EVERY) return
        val me = withContext(Dispatchers.IO) { CommunityFeature.me(ctx) } ?: return
        read(ctx, me, seen = false)
    }
}
