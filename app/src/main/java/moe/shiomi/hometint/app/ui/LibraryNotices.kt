// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// Library updates as the start page and the libraries page show them (no notifications): new versions to update to or
// ignore, libraries made here whose icons changed in the library they came from, updates installed by themselves.
package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.Covers
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.LibraryMaker
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.LibraryUpdates
import moe.shiomi.hometint.app.data.Provenance
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.format.bestEffort

/** A newer version of [lib]: [version], from its community catalog ([community]) or the icon pack it was made from. */
class LibraryOffer(val lib: LibraryRef, val version: String, val community: Boolean)

/**
 * The community update being downloaded for its preview, one at a time and outside any page: turning the phone or
 * opening another page meanwhile doesn't lose it. Main thread.
 */
private object UpdateDownload {
    /** The library it is for. */
    var running by mutableStateOf<String?>(null)
        private set

    /** What a page is to open now: the preview, or signing in. */
    var ready by mutableStateOf<Intent?>(null)

    /** Downloads the newer version of [lib]; what keeps it from being shown is said in the message held for [held]. */
    fun start(ctx: Context, lib: LibraryRef, held: String) {
        if (running != null) return
        running = lib.id
        val app = ctx.applicationContext
        UiTasks.scope.launch {
            val (intent, signedIn) = withContext(Dispatchers.IO) { CommunityFeature.downloadUpdate(app, lib.id).let { it to (it != null || CommunityFeature.signedIn(app)) } }
            running = null
            when {
                intent != null -> ready = intent
                // (Signed out, the server may ask for an account beyond a day's downloads.)
                !signedIn -> UiTasks.say(held, UiTasks.Message({ it.getString(R.string.community_sign_in_to_download) },
                    action = R.string.community_sign_in_short, act = { ready = CommunityFeature.signInIntent(app) }, dismissible = true))
                else -> UiTasks.say(held, notUpdated(lib))
            }
        }
    }
}

private fun notUpdated(lib: LibraryRef) =
    UiTasks.Message({ it.getString(R.string.library_update_failed, lib.title(it.configuration.locales[0])) }, dismissible = true)

/** Undoes update [u], outside the page (a rotation doesn't cut it off); that it failed is said in the message held for [held]. */
internal fun undoUpdate(held: String, u: Libraries.UpdateUndo) {
    UiTasks.scope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { synchronized(Libraries.lock) { Libraries.undo(u) } } }
        r.onFailure {
            Log.w("HomeTint", "update not undone", it)
            UiTasks.say(held, notUpdated(u.lib))
        }
    }
}

/** What the notices show and what their buttons do (see [rememberLibraryNotices]). */
class LibraryNotices(
    val offers: List<LibraryOffer>,
    val prompts: List<Provenance.Prompt>,
    val done: List<LibraryUpdates.Record>,
    val downloading: String?,
    val update: (LibraryOffer) -> Unit,
    val ignore: (LibraryOffer) -> Unit,
    val changes: (LibraryUpdates.Record) -> Unit,
    val undo: (LibraryUpdates.Record) -> Unit,
    val preview: (Provenance.Prompt) -> Unit,
    val skip: (Provenance.Prompt) -> Unit,
    /** A library from a community to ask a rating of ([moe.shiomi.hometint.app.data.RatingPrompt]): start page only. */
    val rating: LibraryRef? = null,
    val rate: (LibraryRef) -> Unit = {},
    val noRating: (LibraryRef) -> Unit = {},
)

/**
 * The library notices for a page: worked out off the main thread whenever the configuration, the records of updates
 * installed by themselves or the page's visibility change. [owner]: the page jobs started here report to
 * (Libraries.Task.OWNER_START, or null for the libraries page). Messages are held for the page under [held]
 * (HeldMessages, which the page shows).
 */
@Composable
fun rememberLibraryNotices(owner: String?, held: String): LibraryNotices {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val tick = Store.tick.intValue
    val resumed = LocalResumeCount.current
    val records = LibraryUpdates.tick.intValue
    // (Asked again when the page comes back: a rating may have been given meanwhile.)
    var ratingAnswered by remember { mutableIntStateOf(0) }
    val rating by produceState<LibraryRef?>(null, tick, resumed, ratingAnswered) {
        value = if (owner == null || !CommunityFeature.enabled) null else withContext(Dispatchers.IO) {
            runCatching { moe.shiomi.hometint.app.data.RatingPrompt.candidate(ctx, Store.config.libraries) }.getOrNull()
        }
    }
    val data by produceState(Triple(emptyList<LibraryOffer>(), emptyList<Provenance.Prompt>(), emptyList<LibraryUpdates.Record>()), tick, resumed, records) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val libs = Store.config.libraries
                // Converted from an icon pack updated since; from a community catalog whose last copy (nothing is fetched
                // for this) lists a newer version. Without the versions the user ignored.
                val packs = LibraryMaker.packUpdates(ctx, libs)
                val community = LibraryUpdates.offered(ctx, libs)
                val offers = libs.mapNotNull { l ->
                    packs[l.id]?.takeIf { it != l.ignored }?.let { LibraryOffer(l, it, false) } ?: community[l.id]?.let { LibraryOffer(l, it, true) }
                }
                val prompts = Provenance.prompts(libs, Store::libraryIcons)
                val done = LibraryUpdates.records(ctx).filter { r -> !r.seen && libs.any { it.id == r.lib } }
                Triple(offers, prompts, done)
            }.getOrDefault(value)
        }
    }
    val locale = resources.configuration.locales[0]

    // (Held outside the page: a rotation keeps the message and its Undo.)
    fun say(text: String, undo: (suspend () -> Unit)? = null) =
        UiTasks.say(held, UiTasks.Message({ text }, action = undo?.let { R.string.undo }, act = undo, dismissible = undo == null))

    // A community update: downloaded (size and SHA-256 checked) and shown in the import preview first, with what it
    // changes, as every download is; from an icon pack: made again at once (Undo in the job's message).
    fun update(o: LibraryOffer) {
        if (!o.community) {
            Libraries.Task.updateFromPack(ctx, o.lib, from = owner)
            return
        }
        UpdateDownload.start(ctx, o.lib, held)
    }
    // (By whichever page with the notices is in front then: the one it was started on may be gone.)
    val ready = UpdateDownload.ready
    LaunchedEffect(ready) {
        if (ready == null || UpdateDownload.ready !== ready) return@LaunchedEffect
        UpdateDownload.ready = null
        bestEffort { ctx.startActivity(ready) }
    }

    // Ignoring a version: not offered (nor installed by itself) until a later one; Undo takes it back.
    fun ignore(o: LibraryOffer) {
        val before = o.lib.ignored
        fun set(v: String?) = Store.update { c -> c.copy(libraries = c.libraries.map { if (it.id == o.lib.id) it.copy(ignored = v) else it }) }
        set(o.version)
        say(resources.getString(R.string.update_ignored)) { set(before) }
    }

    fun skip(p: Provenance.Prompt) {
        fun set(v: String?) = Store.update { c ->
            c.copy(libraries = c.libraries.map { l ->
                if (l.id != p.own.id) l else l.copy(skip = if (v == null) l.skip - p.source.id else l.skip + (p.source.id to v))
            })
        }
        val before = p.own.skip[p.source.id]
        set(p.token)
        say(resources.getString(R.string.update_ignored)) { set(before) }
    }

    // (Outside the page: what follows the undo isn't lost when the page is made anew meanwhile.)
    val app = ctx.applicationContext
    fun undo(r: LibraryUpdates.Record) = UiTasks.scope.launch {
        val ok = withContext(Dispatchers.IO) { runCatching { LibraryUpdates.undo(app, r) }.isSuccess }
        val name = Store.config.libraries.firstOrNull { it.id == r.lib }
        UiTasks.say(held, UiTasks.Message({ res ->
            if (ok) res.getString(R.string.update_undone) else res.getString(R.string.library_update_failed, name?.title(res.configuration.locales[0]).orEmpty())
        }, dismissible = true))
    }

    // An Undo made on the changes page: said here, where the page returns to.
    val undone = LibraryUpdates.undone.value
    LaunchedEffect(undone) {
        if (undone == null) return@LaunchedEffect
        LibraryUpdates.undone.value = null
        say(resources.getString(R.string.update_undone))
    }

    val (offers, prompts, done) = data
    return LibraryNotices(
        offers, prompts, done, UpdateDownload.running,
        update = ::update, ignore = ::ignore,
        changes = { r -> LibraryChangesActivity.openRecord(ctx, r) },
        undo = { undo(it) },
        preview = { p -> LibraryChangesActivity.openSource(ctx, p.own.id, p.source.id, owner) },
        skip = ::skip,
        rating = rating,
        // Rating it opens its page with the dialog; the question comes back in a week unless a rating is posted.
        rate = { l ->
            l.community?.let { c ->
                moe.shiomi.hometint.app.data.RatingPrompt.later(ctx)
                ratingAnswered++
                CommunityLibraryActivity.open(ctx, c, name = l.title(locale), compose = true)
            }
        },
        noRating = { l ->
            l.community?.let { c -> moe.shiomi.hometint.app.data.RatingPrompt.done(ctx, c) }
            ratingAnswered++
        },
    )
}

/**
 * The notices as list groups: "Update available" (new versions, and changes in libraries a library made here took icons
 * from), then the updates installed by themselves. Nothing when there is nothing to say. [res]: the page's resources.
 */
fun LazyListScope.libraryNotices(n: LibraryNotices, res: android.content.res.Resources) {
    val offers = n.offers
    val prompts = n.prompts
    group(res.getString(R.string.update_available), offers.size + prompts.size,
        key = { if (it < offers.size) "u:" + offers[it].lib.id else "p:" + prompts[it - offers.size].own.id + ":" + prompts[it - offers.size].source.id },
        id = "updates") { i, shapes ->
        if (i < offers.size) {
            val o = offers[i]
            val busy = n.downloading == o.lib.id || Libraries.Task.running && Libraries.Task.replacing == o.lib.id
            OfferItem(o, busy, enabled = !Libraries.Task.running && n.downloading == null, shapes, { n.update(o) }) { n.ignore(o) }
        } else {
            val p = prompts[i - offers.size]
            PromptItem(p, busy = Libraries.Task.running && Libraries.Task.replacing == p.own.id, enabled = !Libraries.Task.running, shapes,
                { n.preview(p) }) { n.skip(p) }
        }
    }
    n.rating?.let { lib ->
        group(null, 1, key = { "rate:" + lib.id }, id = "rating") { _, shapes ->
            val locale = LocalResources.current.configuration.locales[0]
            NoticeItem(lib, "rating", stringResource(R.string.rating_prompt_title, lib.title(locale)), null, shapes,
                stringResource(R.string.rating_prompt_rate), busy = false, enabled = true, onAction = { n.rate(lib) },
                second = stringResource(R.string.rating_prompt_no), onSecond = { n.noRating(lib) })
        }
    }
    group(res.getString(R.string.recently_updated), n.done.size, key = { n.done[it].lib + ":" + n.done[it].at }, id = "updated") { i, shapes ->
        val r = n.done[i]
        DoneItem(r, enabled = !Libraries.Task.running, shapes, { n.changes(r) }) { n.undo(r) }
    }
}

/** A library's picture as its row on the libraries page shows it: its cover, else one made of its icons; a pack's icon. */
@Composable
private fun LibraryPicture(lib: LibraryRef?, key: String) {
    val ctx = LocalContext.current
    val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
    val pack = lib?.source?.pack
    PreviewImage("notice:$key:${lib?.id}:$pack:${lib?.cover}:${lib?.version}", Spacing.Space700) {
        when {
            lib == null -> null
            pack != null -> runCatching { ctx.packageManager.getApplicationIcon(pack).toBitmap(px, px) }.getOrNull()
            else -> Covers.forLibrary(ctx, lib, px)
        }
    }
}

/**
 * A notice row: the library's picture and name, a line about it, and its buttons under that line (as on the status
 * card: labels stay whole at large font sizes); a loading indicator in place of the first button while it runs.
 */
@Composable
private fun NoticeItem(
    lib: LibraryRef?, pictureKey: String, title: String, line: String?, shapes: ListItemShapes,
    action: String, busy: Boolean, enabled: Boolean, onAction: () -> Unit, second: String, onSecond: () -> Unit,
) {
    SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        shapes = shapes,
        colors = segmentedColors(),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        leadingContent = { LibraryPicture(lib, pictureKey) },
        supportingContent = {
            Column {
                if (line != null) Text(line)
                Spacer(Modifier.height(Spacing.Space100))
                FlowRow(horizontalArrangement = ButtonGroupDefaults.HorizontalArrangement) {
                    if (busy) {
                        val label = stringResource(R.string.loading)
                        LoadingIndicator(Modifier.size(Spacing.Space600).semantics { contentDescription = label })
                    } else FilledTonalButton(shapes = ButtonDefaults.shapes(), enabled = enabled, onClick = onAction) { Text(action) }
                    TextButton(shapes = ButtonDefaults.shapes(), enabled = enabled && !busy, onClick = onSecond) { Text(second) }
                }
            }
        },
    ) { Text(title) }
}

@Composable
private fun OfferItem(o: LibraryOffer, busy: Boolean, enabled: Boolean, shapes: ListItemShapes, onUpdate: () -> Unit, onIgnore: () -> Unit) {
    val locale = LocalResources.current.configuration.locales[0]
    // (A pack may raise only its version code: then its version name says it once.)
    val line = if (o.lib.version.isEmpty() || o.lib.version == o.version) o.version else stringResource(R.string.value_change, o.lib.version, o.version)
    NoticeItem(o.lib, "offer", o.lib.title(locale), line, shapes, stringResource(R.string.update), busy, enabled, onUpdate,
        stringResource(R.string.ignore), onIgnore)
}

@Composable
private fun PromptItem(p: Provenance.Prompt, busy: Boolean, enabled: Boolean, shapes: ListItemShapes, onPreview: () -> Unit, onSkip: () -> Unit) {
    val locale = LocalResources.current.configuration.locales[0]
    val n = p.affected.size
    NoticeItem(p.own, "prompt", p.own.title(locale), pluralStringResource(R.plurals.source_icons_changed, n, n, p.source.title(locale)), shapes,
        stringResource(R.string.preview_and_update), busy, enabled, onPreview, stringResource(R.string.ignore), onSkip)
}

@Composable
private fun DoneItem(r: LibraryUpdates.Record, enabled: Boolean, shapes: ListItemShapes, onChanges: () -> Unit, onUndo: () -> Unit) {
    val locale = LocalResources.current.configuration.locales[0]
    val lib = Store.config.libraries.firstOrNull { it.id == r.lib }
    val line = if (r.from.isNotEmpty() && r.to.isNotEmpty()) stringResource(R.string.auto_updated_from_to, r.from, r.to) else stringResource(R.string.auto_updated)
    NoticeItem(lib, "done", lib?.title(locale) ?: r.undo.lib.title(locale), line, shapes, stringResource(R.string.view_changes), false, enabled, onChanges,
        stringResource(R.string.undo), onUndo)
}
