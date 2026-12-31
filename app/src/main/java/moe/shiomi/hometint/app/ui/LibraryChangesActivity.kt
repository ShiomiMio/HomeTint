// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Diff
import moe.shiomi.hometint.app.data.DiffIcon
import moe.shiomi.hometint.app.data.IconSrc
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.LibraryDiff
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.LibraryUpdates
import moe.shiomi.hometint.app.data.Provenance
import moe.shiomi.hometint.app.data.Store

/**
 * What changed in a library: after an update it installed by itself (the version before against the one now, with Undo),
 * or, for a library made here, its icons whose source library changed them (its icon now against the source's new one,
 * with Update). Opened from the start page's and the libraries page's notices.
 */
class LibraryChangesActivity : ComposeActivity() {
    @Composable
    override fun Content() {
        val lib = intent.getStringExtra(EXTRA_LIBRARY)
        val source = intent.getStringExtra(EXTRA_SOURCE)
        if (lib == null) {
            LaunchedEffect(Unit) { finish() }
            return
        }
        NamesIcons {
            if (source != null) SourceChangesScreen(ActivityNav(this), lib, source, intent.getStringExtra(EXTRA_OWNER)) { finish() }
            else RecordChangesScreen(ActivityNav(this), lib, intent.getLongExtra(EXTRA_AT, 0)) { finish() }
        }
    }

    companion object {
        const val EXTRA_LIBRARY = "library"
        private const val EXTRA_AT = "at"
        const val EXTRA_SOURCE = "source"
        const val EXTRA_OWNER = "owner"

        /** The changes of update [r], installed by itself. */
        fun openRecord(ctx: Context, r: LibraryUpdates.Record) =
            ctx.startActivity(Intent(ctx, LibraryChangesActivity::class.java).putExtra(EXTRA_LIBRARY, r.lib).putExtra(EXTRA_AT, r.at))

        /** Library [own]'s icons that changed in library [source]; [owner]: the page the update reports to. */
        fun openSource(ctx: Context, own: String, source: String, owner: String?) =
            ctx.startActivity(Intent(ctx, LibraryChangesActivity::class.java).putExtra(EXTRA_LIBRARY, own).putExtra(EXTRA_SOURCE, source)
                .putExtra(EXTRA_OWNER, owner))
    }
}

/** A short note at the top of the page, in the list's text style. */
private fun androidx.compose.foundation.lazy.LazyListScope.note(text: String) {
    item(contentType = "notice", key = "note") {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = Spacing.Space200, end = Spacing.Space200, top = Spacing.Space100))
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.loading(label: String) {
    item(contentType = "loading") {
        Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
            LoadingIndicator(Modifier.semantics { contentDescription = label })
        }
    }
}

/**
 * Update [at] of library [libId], installed by itself: what it changed. Being looked at, it no longer shows on the start
 * page; Undo here puts the version before back (and ignores this one).
 */
@Composable
internal fun RecordChangesScreen(nav: Nav, libId: String, at: Long, done: () -> Unit) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val locale = resources.configuration.locales[0]
    val scope = rememberCoroutineScope()
    // Null while it is read; a failure when the update or the library is gone (undone or removed meanwhile).
    val found by produceState<Result<Pair<LibraryUpdates.Record, Diff>>?>(null, libId, at) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val r = LibraryUpdates.records(ctx).firstOrNull { it.lib == libId && it.at == at } ?: throw NoSuchElementException("update")
                val lib = Store.config.libraries.firstOrNull { it.id == libId } ?: throw NoSuchElementException("library")
                if (!r.seen) LibraryUpdates.markSeen(ctx, libId, at)
                r to LibraryDiff.ofStored(r.undo.lib, r.undo.icons, lib, Store.libraryIcons(libId))
            }.onFailure { if (it !is NoSuchElementException) android.util.Log.w("HomeTint", "changes: unreadable", it) }
        }
    }
    val loaded = found?.getOrNull()
    val lib = Store.config.libraries.firstOrNull { it.id == libId }
    val title = lib?.title(locale) ?: loaded?.first?.undo?.lib?.title(locale)
    val (columns, cell) = iconGridCells()
    val undoText = stringResource(R.string.undo)
    val snackbar = remember { SnackbarHostState() }
    Page(
        title = title?.let { stringResource(R.string.changes_of, it) } ?: stringResource(R.string.library_changes),
        onBack = nav.back,
        snackbar = snackbar,
        fabSpace = true,
        fab = {
            val r = loaded?.first
            if (r != null && !Libraries.Task.running) SmallExtendedFloatingActionButton(
                text = { Text(undoText) },
                icon = { Icon(painterResource(R.drawable.ic_undo), contentDescription = undoText) },
                onClick = {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { LibraryUpdates.undo(ctx, r) }.isSuccess }
                        if (ok) {
                            LibraryUpdates.undone.value = r.lib
                            done()
                        } else snackbar.showSnackbar(resources.getString(R.string.undo_failed), withDismissAction = true, duration = SnackbarDuration.Long)
                    }
                },
            )
        },
    ) {
        if (found == null) {
            loading(resources.getString(R.string.loading))
            return@Page
        }
        // (Nothing to show: the update was undone or the library removed meanwhile.)
        val l = loaded
        if (l == null) {
            item(contentType = "empty") { LaunchedEffect(Unit) { done() } }
            return@Page
        }
        val (r, diff) = l
        note(if (r.from.isNotEmpty() && r.to.isNotEmpty()) resources.getString(R.string.auto_updated_from_to, r.from, r.to) else resources.getString(R.string.auto_updated))
        diffSections(diff, columns, cell, "record", resources)
    }
}

/**
 * Library [own]'s icons from library [source] that changed there: each icon here now against the source's new one, and
 * the ones the source no longer has (they go too). Update makes them so, as a new version of [own] (Undo in the message
 * of the page it reports to, [owner]).
 */
@Composable
internal fun SourceChangesScreen(nav: Nav, own: String, source: String, owner: String?, done: () -> Unit) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val locale = resources.configuration.locales[0]
    val tick = Store.tick.intValue
    val prompt by produceState<Result<Triple<LibraryRef, LibraryRef, List<Provenance.Affected>>>?>(null, own, source, tick) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val libs = Store.config.libraries
                val o = libs.first { it.id == own }
                val s = libs.first { it.id == source }
                Triple(o, s, Provenance.affected(o, Store.libraryIcons(own), s, Store.libraryIcons(source), libs))
            }
        }
    }
    val p = prompt?.getOrNull()
    val (columns, cell) = iconGridCells()
    val updateText = stringResource(R.string.update)
    Page(
        title = p?.first?.title(locale)?.let { stringResource(R.string.changes_of, it) } ?: stringResource(R.string.library_changes),
        onBack = nav.back,
        fabSpace = true,
        fab = {
            if (p != null && p.third.isNotEmpty() && !Libraries.Task.running) SmallExtendedFloatingActionButton(
                text = { Text(updateText) },
                icon = { Icon(painterResource(R.drawable.ic_refresh), contentDescription = updateText) },
                onClick = {
                    Libraries.Task.applySource(ctx, own, source, from = owner)
                    done()
                },
            )
        },
    ) {
        val r = prompt
        if (r == null) {
            loading(resources.getString(R.string.loading))
            return@Page
        }
        // (A library removed meanwhile: nothing to show.)
        if (p == null) {
            item(contentType = "empty") { LaunchedEffect(Unit) { done() } }
            return@Page
        }
        val (_, s, affected) = p
        note(resources.getQuantityString(R.plurals.source_icons_changed, affected.size, affected.size, s.title(locale)))
        fun side(i: moe.shiomi.hometint.app.data.LibIcon) = DiffIcon(i.name, i.target, false, i.file, IconSrc.Stored(i.file))
        val changed = affected.mapNotNull { a -> a.now?.let { side(a.icon) to side(it).copy(name = a.icon.name) } }
        val removed = affected.filter { it.now == null }.map { side(it.icon) }
        changedIcons(resources.getQuantityString(R.plurals.diff_changed, changed.size, changed.size), changed, "source:changed")
        iconGrid(resources.getQuantityString(R.plurals.diff_removed, removed.size, removed.size), removed, columns, cell, "source:removed")
        // (Nothing left to update: the library was updated meanwhile.)
        if (affected.isEmpty()) item(contentType = "empty") { EmptyState(resources.getString(R.string.diff_no_icon_changes), R.drawable.ic_check_circle) }
    }
}
