// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.content.res.Resources
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf
import androidx.core.content.edit
import moe.shiomi.hometint.R
import moe.shiomi.hometint.format.bestEffort
import org.json.JSONObject

/**
 * What went wrong, kept until it is closed or no longer true: an action that failed on the page it was started on, and
 * what failed in the background on the start page (kept in a file too, as the process rarely lives until HomeTint is
 * opened). Shown by ui/FailureCard.kt. Small things that didn't work are still said in a snackbar. Main thread only,
 * except [background] and [solved].
 */
object Failures {
    /**
     * [tag]: what failed, one card each on a [page]; [text]: said in the page's language; [detail]: the system's own
     * words, behind "Details"; [action] (a string resource) runs [act], which puts the card away first.
     */
    class Failure(
        val page: String,
        val tag: String,
        val text: (Resources) -> String,
        val detail: String? = null,
        val action: Int? = null,
        val act: (() -> Unit)? = null,
    )

    /** The start page's failures: the background's are shown there. */
    const val START = "start"

    /** The libraries page's: also a library job's started elsewhere (Libraries.Task). */
    const val LIBRARIES = "libraries"

    /** The Make page's: also a library's that couldn't be installed to be made into an icon pack. */
    const val MAKE = "make"

    val shown = mutableStateListOf<Failure>()

    /** The newest first; one with the same tag on the page takes its place. */
    fun show(f: Failure) {
        shown.removeAll { it.page == f.page && it.tag == f.tag }
        shown.add(0, f)
    }

    /** [tag] on [page] works now, or was closed. */
    fun clear(page: String, tag: String) {
        shown.removeAll { it.page == page && it.tag == tag }
    }

    // ---- in the background ---------------------------------------------------------------------------------------------

    /** What a background job was doing: [text] with the name of what it was doing it to. */
    enum class Job(val key: String, val text: Int) {
        /** A library set to update by itself. */
        LIBRARY("library", R.string.library_update_failed),

        /** An icon pack set to update by itself. */
        PACK("pack", R.string.library_update_failed),

        /** The packs' update as a whole. */
        PACKS("packs", R.string.background_failed),

        /** The automatic backup ([AutoBackup]). */
        BACKUP("backup", R.string.auto_backup_failed),

        /** A library being imported, made or updated when HomeTint was killed ([begun]). */
        CUT_OFF("cut", R.string.library_cut_off),
    }

    /** One of the background's failures, as kept in the file. */
    class Kept(val job: Job, val id: String, val name: String, val detail: String?) {
        val tag: String get() = job.key + ":" + id
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("failures", Context.MODE_PRIVATE)

    /** [job] failed on [id] ([name], as the user knows it): on the start page until closed or [solved]. Any thread. */
    fun background(ctx: Context, job: Job, id: String, name: String, detail: String?) {
        prefs(ctx).edit { putString(job.key + ":" + id, JSONObject().put("name", name).put("detail", detail.orEmpty()).toString()) }
        changed()
    }

    /** [job] went through on [id] since (or it is gone, or the card was closed). Any thread. */
    fun solved(ctx: Context, job: Job, id: String) {
        val key = job.key + ":" + id
        if (!prefs(ctx).contains(key)) return
        prefs(ctx).edit { remove(key) }
        changed()
    }

    /**
     * Work on library [name] starts, which nothing says the end of if HomeTint is killed meanwhile: said at the next
     * start ([recover]) unless [ended]. Any thread.
     */
    fun begun(ctx: Context, name: String) = work(ctx).edit(commit = true) { putString(WORK, name) }

    fun ended(ctx: Context) = work(ctx).edit(commit = true) { remove(WORK) }

    /** What HomeTint was killed in the middle of becomes one of the background's failures: at the start of the process. */
    fun recover(ctx: Context) {
        val name = work(ctx).getString(WORK, null) ?: return
        ended(ctx)
        background(ctx, Job.CUT_OFF, "", name, null)
    }

    private fun work(ctx: Context) = ctx.getSharedPreferences("work", Context.MODE_PRIVATE)
    private const val WORK = "library"

    /** Bumped when the background's failures change. */
    val tick = androidx.compose.runtime.mutableIntStateOf(0)

    private fun changed() {
        Handler(Looper.getMainLooper()).post { tick.intValue++ }
    }

    fun kept(ctx: Context): List<Kept> = prefs(ctx).all.entries.sortedBy { it.key }.mapNotNull { (k, v) ->
        val job = Job.entries.firstOrNull { it.key == k.substringBefore(':') } ?: return@mapNotNull null
        var kept: Kept? = null
        bestEffort {
            val o = JSONObject(v as String)
            kept = Kept(job, k.substringAfter(':'), o.optString("name"), o.optString("detail").ifEmpty { null })
        }
        kept
    }
}

/** What an exception says, for a failure's details: its kind and message, and its cause's. */
fun Throwable.said(): String = generateSequence(this) { it.cause?.takeIf { c -> c !== it } }.take(4)
    .joinToString("\n") { it.javaClass.simpleName + (it.message?.let { m -> ": $m" } ?: "") }
