// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.ListItemShapes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.said
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.LibraryMaker
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks

/** The libraries on this phone: which are used, in which order (first match wins); each opens its page. */
class LibraryActivity : ComposeActivity() {
    override val dest get() = Dest.Libraries

    /**
     * A zip opened or shared from another app (Files), with when it arrived: each one is asked about once, also one
     * that arrives while this page is open, and the same file shared again.
     */
    private val incoming = androidx.compose.runtime.mutableStateOf<Incoming?>(null)

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        // After rotating: the zip and arrival kept, so it isn't asked about again.
        val savedUri = savedInstanceState?.let { androidx.core.os.BundleCompat.getParcelable(it, KEY_URI, Uri::class.java) }
        incoming.value = if (savedUri != null) Incoming(savedUri, savedInstanceState.getLong(KEY_AT))
        else incomingZip(intent)?.let { Incoming(it, android.os.SystemClock.elapsedRealtimeNanos()) }
        super.onCreate(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: android.os.Bundle) {
        super.onSaveInstanceState(outState)
        incoming.value?.let {
            outState.putParcelable(KEY_URI, it.uri)
            outState.putLong(KEY_AT, it.at)
        }
    }

    // (Shared while this page is open: the system hands the zip to it instead of opening another page.)
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingZip(intent)?.let { incoming.value = Incoming(it, android.os.SystemClock.elapsedRealtimeNanos()) }
    }

    @Composable
    override fun Content() {
        LibraryScreen(ActivityNav(this), incoming.value)
    }

    private companion object {
        const val KEY_URI = "incoming_uri"
        const val KEY_AT = "incoming_at"
    }

    /**
     * A zip another app hands over. Only content addresses: a file path would have this app open a file the sender may
     * not be able to read itself.
     */
    private fun incomingZip(i: Intent?): Uri? = when (i?.action) {
        Intent.ACTION_VIEW -> i.data
        Intent.ACTION_SEND -> androidx.core.content.IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    }?.takeIf { it.scheme == android.content.ContentResolver.SCHEME_CONTENT }
}

/** A zip handed to the page and when it arrived. */
internal data class Incoming(val uri: Uri, val at: Long)

/** The libraries page's failures (data/Failures.kt), and its held messages (UiTasks). */
private const val LIBRARIES = "libraries"

@Composable
internal fun LibraryScreen(nav: Nav, incoming: Incoming? = null) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val tick = Store.tick.intValue
    val libs = remember(tick) { Store.config.libraries }
    val importing = Libraries.Task.running
    val imported = Libraries.Task.progress
    val snackbar = remember { SnackbarHostState() }
    // Messages with an Undo (a library removed, settings replaced, an update ignored): held outside the page, so a
    // rotation keeps them (UiTasks).
    val held = heldKey(LIBRARIES)
    HeldMessages(held, snackbar)
    val actions = rememberLibraryActions(nav, LIBRARIES, held)
    val openFile = rememberLibraryOpener(LIBRARIES, snackbar)
    // A zip opened or shared from another app: asked about once (not again after rotating), counted as asked only once
    // it was handed on: a rotation while the file is looked at asks again rather than dropping it.
    var asked by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(incoming) {
        val i = incoming
        if (i != null && asked != i.at) openFile(i.uri) { asked = i.at }
    }
    val shareText = stringResource(R.string.share)
    val applyText = stringResource(R.string.apply)

    // Libraries converted from an icon pack that has been updated since: offered a new version (pack -> its version).
    var packUpdates by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(Unit) {
        // Matched-app counts change when apps are installed or removed.
        val counts = withContext(Dispatchers.IO) { Store.config.libraries.associate { it.id to Libraries.matchedCount(ctx, it.id) } }
        Store.update { c -> c.copy(libraries = c.libraries.map { l -> counts[l.id]?.let { l.copy(matched = it) } ?: l }) }
    }
    LaunchedEffect(tick) {
        packUpdates = withContext(Dispatchers.IO) { LibraryMaker.packUpdates(ctx, Store.config.libraries) }
    }

    // (Not an update started on the start page: that page says how it went.)
    val done = Libraries.Task.finished?.takeIf { it.owner == null }
    LaunchedEffect(done) {
        if (done == null) return@LaunchedEffect
        // Cleared only after it is shown: clearing first changes the key and cancels this effect mid-message.
        done.result.onSuccess { ref ->
            val title = ref.title(resources.configuration.locales[0])
            when (done.kind) {
                Libraries.Task.Kind.CREATE -> {
                    // Made to be shared: offer it at once.
                    val r = snackbar.showSnackbar(resources.getString(R.string.library_created, title), actionLabel = shareText,
                        duration = SnackbarDuration.Long)
                    if (r == SnackbarResult.ActionPerformed) Store.config.libraries.firstOrNull { it.id == ref.id }?.let { actions.share(it) }
                    return@onSuccess
                }
                // Someone else's icons: not offered for sharing (the screen said why); offered to apply, the step a pack
                // moved over from another app is made for (it comes switched off, like an installed library).
                Libraries.Task.Kind.CONVERT -> {
                    val r = snackbar.showSnackbar(resources.getString(R.string.library_created, title), actionLabel = applyText,
                        duration = SnackbarDuration.Long)
                    if (r == SnackbarResult.ActionPerformed) Store.config.libraries.firstOrNull { it.id == ref.id }?.let { actions.apply(it) }
                    return@onSuccess
                }
                // Updated in place: Undo brings back the library and the settings as they were.
                Libraries.Task.Kind.UPDATE -> {
                    // (Cleared once the message is gone: shown again after a rotation, Undo is still there.)
                    val before = Libraries.Task.undo
                    val text = if (ref.version.isNotEmpty()) resources.getString(R.string.library_updated_to, title, ref.version)
                    else resources.getString(R.string.library_updated, title)
                    val r = snackbar.showSnackbar(text, actionLabel = if (before != null) resources.getString(R.string.undo) else null, duration = SnackbarDuration.Long)
                    if (Libraries.Task.undo === before) Libraries.Task.undo = null
                    if (r == SnackbarResult.ActionPerformed && before != null) withContext(Dispatchers.IO) { Libraries.undo(before) }
                    return@onSuccess
                }
                Libraries.Task.Kind.INSTALL -> Unit
            }
            // Installed (switched off, like a downloaded theme): offer to apply it.
            val r = snackbar.showSnackbar(resources.getString(R.string.library_installed, title), actionLabel = applyText,
                duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed) Store.config.libraries.firstOrNull { it.id == ref.id }?.let { actions.apply(it) }
        }.onFailure { e ->
            Failures.show(Failures.Failure(LIBRARIES, "job", {
                it.getString(when (e) {
                    is Libraries.NoIconsException -> R.string.import_no_icons
                    is Libraries.TooLargeException -> R.string.import_too_large
                    else -> R.string.import_failed
                })
            }, e.said()))
        }
        if (Libraries.Task.finished === done) Libraries.Task.finished = null
    }

    // Library updates, as on the start page (outcomes of jobs started here are said here).
    val notices = rememberLibraryNotices(snackbar, null, held)
    val listing = LocalPane.current == Embedding.Pane.LIST
    val task = LocalTaskId.current
    // Drag and drop: a zip dropped on the page is imported like a picked one.
    DropTarget(accept = { it.endsWith("zip") || it == "application/octet-stream" }, onDrop = { uri -> openFile(uri) { } }) {
        Page(
            title = stringResource(R.string.libraries),
            onBack = nav.back,
            snackbar = snackbar,
            failures = LIBRARIES,
            // (Room under the last row: its switch stays clear of the button.)
            fabSpace = true,
            fab = {
                // One job at a time: the button returns when the running import or creation ends.
                if (!importing) {
                    val label = stringResource(R.string.library_actions)
                    SmallExtendedFloatingActionButton(
                        text = { Text(label) },
                        icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = label) },
                        onClick = { nav.open(Dest.AddLibrary) },
                    )
                }
            },
        ) {
            if (importing) {
                group(null, 1, id = "importing") { _, shapes ->
                    SegmentedListItem(
                        verticalAlignment = listItemAlignment(),
                        shapes = shapes,
                        colors = segmentedColors(),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        leadingContent = { LoadingIndicator(Modifier.size(Spacing.Space300)) },
                    ) {
                        Text(when {
                            imported > 0 -> pluralStringResource(R.plurals.icon_count, imported, imported)
                            Libraries.Task.kind != Libraries.Task.Kind.INSTALL -> stringResource(R.string.creating)
                            else -> stringResource(R.string.importing)
                        })
                    }
                }
            }
            libraryNotices(notices, resources)
            if (!importing && libs.isEmpty()) {
                item(contentType = "empty") {
                    EmptyState(stringResource(R.string.libraries_empty), R.drawable.ic_collections, modifier = Modifier.fillParentMaxHeight(), supporting = stringResource(R.string.guide_library_summary))
                }
            }
            group(null, libs.size, key = { libs[it].id }, id = "libraries") { i, shapes ->
                val lib = libs[i]
                var menu by remember { mutableStateOf(false) }
                // Not saveable: a library brought back with Undo has the same key and must not come back dismissed.
                val positional = SwipeToDismissBoxDefaults.positionalThreshold
                val swipe = remember(lib.id) { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, positional) }
                SwipeToDismissBox(
                    state = swipe,
                    enableDismissFromStartToEnd = false,
                    onDismiss = { actions.delete(lib) },
                    // Only while swiping: the row's pressed shape would show it at the corners otherwise.
                    backgroundContent = {
                        if (swipe.dismissDirection == SwipeToDismissBoxValue.EndToStart) SwipeAction(R.drawable.ic_delete, stringResource(R.string.delete)) { actions.delete(lib) }
                    },
                ) {
                    Box {
                        LibraryRow(
                            lib, shapes, if (listing) Embedding.isOpen(task, Dest.Library(lib.id).key) else null, packUpdates[lib.id] != null,
                            onOpen = { nav.open(Dest.Library(lib.id)) }, onMenu = { menu = true },
                        ) { on -> if (on) actions.apply(lib) else actions.disable(lib) }
                        // (Holding the row, or a secondary click: the everyday ones; the rest is on its page.)
                        val items = buildList<Triple<Int, Int, () -> Unit>> {
                            // Made here: a new version can be made (from the same apps or the same pack, which may be newer).
                            if (lib.source != null) add(Triple(R.string.update, R.drawable.ic_refresh) { actions.update(lib) })
                            add(Triple(R.string.rename, R.drawable.ic_edit) { actions.rename(lib) })
                            add(Triple(R.string.share, R.drawable.ic_share) { actions.share(lib) })
                            if (i > 0) add(Triple(R.string.move_up, R.drawable.ic_arrow_upward) { actions.reorder(lib, -1) })
                            if (i < libs.lastIndex) add(Triple(R.string.move_down, R.drawable.ic_arrow_downward) { actions.reorder(lib, 1) })
                            add(Triple(R.string.delete, R.drawable.ic_delete) { actions.delete(lib) })
                        }
                        DropdownMenuPopup(expanded = menu, onDismissRequest = { menu = false }) { ActionItems(items) { menu = false } }
                    }
                }
            }
        }
    }
}

/** One library: its picture, who made it and how many apps here it has icons for, and its switch. [selected]: see [NavItem]. */
@Composable
private fun LibraryRow(
    lib: LibraryRef, shapes: ListItemShapes, selected: Boolean?, updatable: Boolean, onOpen: () -> Unit, onMenu: () -> Unit,
    onSwitch: (Boolean) -> Unit,
) {
    val title = lib.title(LocalConfiguration.current.locales[0])
    val more = stringResource(R.string.more_choices)
    val leading = @Composable { LibraryCover(lib) }
    val supporting = @Composable {
        // (What it holds is on its page; a newer version of it as a label under them.)
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
            Text(lines(lib.author, pluralStringResource(R.plurals.covers_apps, lib.matched, lib.matched)))
            if (updatable) StatusLabel(stringResource(R.string.update_available),
                MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
    val trailing = @Composable { SettingSwitch(lib.enabled, label = title, onCheckedChange = onSwitch) }
    val content = @Composable { Text(title) }
    if (selected != null) SegmentedListItem(
        selected = selected, onClick = onOpen, onLongClick = onMenu, onLongClickLabel = more, modifier = Modifier.secondaryClick(onMenu),
        verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
        leadingContent = leading, supportingContent = supporting, trailingContent = trailing, content = content,
    ) else SegmentedListItem(
        onClick = onOpen, onLongClick = onMenu, onLongClickLabel = more, modifier = Modifier.secondaryClick(onMenu),
        verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
        leadingContent = leading, supportingContent = supporting, trailingContent = trailing, content = content,
    )
}

/** A heading above a group of choices in a dialog. */
@Composable
internal fun ChoiceLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = Spacing.Space200, bottom = Spacing.Space50))
}

/** One choice in a dialog: a plain 56 dp row with its radio button (as the other choice dialogs). */
@Composable
internal fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Spacing.Space700).selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = Spacing.Space200))
    }
}
