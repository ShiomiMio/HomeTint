// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import androidx.annotation.WorkerThread
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.Community
import moe.shiomi.hometint.app.data.DiffIcon
import moe.shiomi.hometint.app.data.Feedbacks
import moe.shiomi.hometint.app.data.LibIcon
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.LibraryDiff
import moe.shiomi.hometint.app.data.LibraryMaker
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.Store

/** One library: whether it is used, its icons (each can be replaced by a picture), and what can be done with it. */
class LibraryDetailActivity : ComposeActivity() {
    override val dest get() = intent.getStringExtra(EXTRA_ID)?.let { Dest.Library(it) }

    @Composable
    override fun Content() {
        val id = intent.getStringExtra(EXTRA_ID)
        if (id == null) LaunchedEffect(Unit) { finish() } else NamesIcons { LibraryDetailScreen(id, ActivityNav(this)) }
    }

    companion object {
        const val EXTRA_ID = "id"
    }
}

@Composable
internal fun LibraryDetailScreen(id: String, nav: Nav) {
    val ctx = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val tick = Store.tick.intValue
    val libs = remember(tick) { Store.config.libraries }
    val at = libs.indexOfFirst { it.id == id }
    val lib = libs.getOrNull(at)
    val page = "library:$id"
    val held = heldKey(page)
    val snackbar = remember { SnackbarHostState() }
    HeldMessages(held, snackbar)
    // (Removed: the page closes, and the libraries page says so, with its Undo.)
    val actions = rememberLibraryActions(nav, page, held, deletedHeld = heldKey("libraries"))
    val replace = rememberIconReplacer(page, held)
    if (lib == null) {
        LaunchedEffect(Unit) { nav.back?.invoke() }
        return
    }
    // A new version of it being made (started here): the libraries page shows how it goes, beside this one or in its place.
    val alone = LocalPane.current == Embedding.Pane.ALONE
    val earlier = remember { Libraries.Task.finished }
    val updating = Libraries.Task.running && Libraries.Task.owner == null && Libraries.Task.replacing == id ||
        Libraries.Task.finished?.let { it !== earlier && it.owner == null && it.replace == id } == true
    LaunchedEffect(updating, alone) {
        if (!updating || !alone) return@LaunchedEffect
        nav.open(Dest.Libraries)
        nav.back?.invoke()
    }
    val title = lib.title(locale)
    val icons by produceState<List<LibIcon>?>(null, id, tick) {
        value = withContext(Dispatchers.IO) { runCatching { Libraries.hereFirst(ctx, Store.libraryIcons(id)) { it.target } }.getOrNull() } ?: value
    }
    val newer by produceState<NewerVersion?>(null, id, tick, LocalResumeCount.current) {
        value = withContext(Dispatchers.IO) { runCatching { newerVersion(ctx, lib) }.getOrNull() }
    }
    val download = rememberLibraryDownload(held)
    val community = lib.community?.takeIf { CommunityFeature.enabled }
    // Where it came from, when wishes can be made there and problems told (as it was at the last visit).
    val there by produceState<Pair<String, Community.Entry>?>(null, id, tick, LocalResumeCount.current) {
        value = withContext(Dispatchers.IO) { CommunityFeature.remembered(ctx, lib) }
    }
    val tell = there?.takeIf { it.second.feedback == true }
    // The icons shown under it: colour or Monet ones.
    var showColor by rememberSaveable(id) { mutableStateOf(true) }
    val listState = rememberLazyListState()
    val (columns) = iconGridCells()
    Page(
        title = title, onBack = nav.back, snackbar = snackbar, failures = page, toolbar = true, listState = listState,
        actions = {
            TooltipIconButton(R.drawable.ic_search, stringResource(R.string.search_icons), TooltipAnchorPosition.Below) {
                ctx.startActivity(Intent(ctx, IconPickerActivity::class.java).putExtra(IconPickerActivity.EXTRA_MODE, IconPickerActivity.MODE_BROWSE)
                    .putExtra(IconPickerActivity.EXTRA_LIBRARY, id))
            }
            val more = buildList<Triple<Int, Int, () -> Unit>> {
                // Made here: a new version can be made (from the same apps or the same pack).
                if (lib.source != null) add(Triple(R.string.update, R.drawable.ic_refresh) { actions.update(lib) })
                // Installed from a community: its page there (ratings, reviews, its uploader).
                community?.let { c -> add(Triple(R.string.library_view_community, R.drawable.ic_reviews) { CommunityLibraryActivity.open(ctx, c, name = title) }) }
                there?.takeIf { it.second.wishes == true }?.let { (s, e) -> add(Triple(R.string.wish_make, R.drawable.ic_wand_stars) { WishActivity.open(ctx, s, e.id) }) }
                tell?.let { (s, e) -> add(Triple(R.string.feedback_write, R.drawable.ic_feedback) { FeedbackWriteActivity.open(ctx, s, e.id) }) }
                add(Triple(R.string.rename, R.drawable.ic_edit) { actions.rename(lib) })
                add(Triple(R.string.delete, R.drawable.ic_delete) { actions.delete(lib) })
            }
            ActionsMenu(more)
        },
        fab = { LibraryToolbar(lib, actions) },
    ) {
        val about = lib.about(locale)
        val facts = buildList {
            add("use")
            if (community != null) add("auto")
            if (newer != null) add("newer")
            if (lib.license.isNotEmpty()) add("license")
            if (lib.homepage != null) add("homepage")
        }
        exports()
        // (With its cover, a group of its own: the rows with icons line up with each other.)
        group(null, 1, id = "about") { _, shapes ->
            val version = lib.version.ifEmpty { null }?.let { stringResource(R.string.version_value, it) }
            SegmentedListItem(
                verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
                leadingContent = { LibraryCover(lib) },
                supportingContent = (if (largeText()) detailed(lib.author, version) else lib.author.ifEmpty { null })?.let { { Text(it) } },
                trailingContent = trailing(version.takeUnless { largeText() }),
            ) { Text(pluralStringResource(R.plurals.covers_apps, lib.matched, lib.matched)) }
        }
        // (What its author says about it, as an item of its own: supporting text is one to three lines, m3 Lists.)
        if (about.isNotEmpty()) group(null, 1, id = "text") { _, shapes ->
            SegmentedListItem(verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors()) {
                Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        group(null, facts.size, key = { facts[it] }, id = "facts") { i, shapes ->
            when (facts[i]) {
                "use" -> SettingItem(R.drawable.ic_check_circle, stringResource(R.string.use_library), null, lib.enabled, shapes) { on ->
                    if (on) actions.apply(lib) else actions.disable(lib)
                }
                "auto" -> SettingItem(R.drawable.ic_sync, stringResource(R.string.pack_auto_update), null, lib.autoUpdate, shapes) { actions.setAutoUpdate(lib, it) }
                "newer" -> {
                    // (From its community: downloaded and shown in the import preview first, as from the catalog.)
                    val listed = newer?.listed
                    val busy = listed != null && download.running == listed.second.id
                    val button = @Composable {
                        FilledTonalButton(shapes = ButtonDefaults.shapes(), enabled = listed == null || download.running == null, onClick = {
                            if (listed == null) actions.update(lib) else download.start(listed.first, listed.second.id, listed.second)
                        }) { Text(stringResource(R.string.update)) }
                    }
                    val under = buttonUnder(stringResource(R.string.update))
                    SegmentedListItem(
                        verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
                        leadingContent = { ListIcon(R.drawable.ic_download) },
                        trailingContent = button.takeIf { !busy && !under },
                        supportingContent = if (busy) ({ FractionProgress(download.fraction, stringResource(R.string.downloading)) })
                        else textAndButton(newer?.version?.ifEmpty { null }, button.takeIf { under }),
                    ) { Text(stringResource(R.string.update_available)) }
                }
                "license" -> SegmentedListItem(
                    verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
                    leadingContent = { ListIcon(R.drawable.ic_license) },
                    supportingContent = { Text(lib.license) },
                ) { Text(stringResource(R.string.library_license)) }
                else -> NavItem(R.drawable.ic_link, stringResource(R.string.library_homepage), lib.homepage, shapes) {
                    lib.homepage?.let { openOrSay(ctx, page, Intent(Intent.ACTION_VIEW, it.toUri())) }
                }
            }
        }
        val all = icons.orEmpty()
        val (color, mono) = all.partition { it.color }
        iconKinds(listState, mono.isNotEmpty(), color.isNotEmpty(), showColor) { showColor = it }
        val inColor = color.isNotEmpty() && (showColor || mono.isEmpty())
        editableIcons(if (inColor) color else mono, columns, if (inColor) "color" else "mono",
            onTell = tell?.let { (s, e) -> { icon, name -> FeedbackWriteActivity.open(ctx, s, e.id, Feedbacks.App(name, icon.target.orEmpty().substringBefore('/'))) } }) { icon, how -> replace(id, icon, how) }
    }
}

/** A newer version of a library: of the icon pack it was made from, or the one its community lists ([listed]: where, and its entry there). */
internal class NewerVersion(val version: String, val listed: Pair<String, Community.Entry>? = null)

/**
 * The version [lib] can be updated to, if any: of the icon pack it was made from, else in its community's catalog as read
 * last. (One the user ignored too: the notices are quiet about it, its own page is where it is looked for.)
 */
@WorkerThread
internal fun newerVersion(ctx: Context, lib: LibraryRef): NewerVersion? =
    LibraryMaker.packUpdates(ctx, listOf(lib))[lib.id]?.let { NewerVersion(it) }
        ?: CommunityFeature.newerVersions(ctx, listOf(lib))[lib.id]?.let { NewerVersion(it.second.version, it) }

/** A library's [icons] in rows of [columns] cells: each opens what can be done to it. */
private fun LazyListScope.editableIcons(
    icons: List<LibIcon>, columns: Int, id: String, onTell: ((LibIcon, String) -> Unit)?, onReplace: (LibIcon, ReplaceHow) -> Unit,
) {
    items(icons.zip(LibraryDiff.stored(icons)).chunked(columns).withIndex().toList(), contentType = { "row" }, key = { "r:$id:${it.index}" }) { (_, row) ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.Space100)) {
            row.forEach { (icon, shown) -> EditableIcon(icon, shown, Modifier.weight(1f), onTell) { onReplace(icon, it) } }
            // (A short last row keeps the cells' width.)
            repeat(columns - row.size) { Box(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun EditableIcon(icon: LibIcon, shown: DiffIcon, modifier: Modifier, onTell: ((LibIcon, String) -> Unit)?, onReplace: (ReplaceHow) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val label = iconLabel(shown)
    Box(modifier) {
        Column(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(role = Role.Button) { menu = true }.padding(vertical = Spacing.Space100),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            DiffImage(shown, Spacing.Space700, null)
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Spacing.Space50),
            )
        }
        // (An icon for an app: what is wrong with it can be told its author.)
        ReplaceMenu(icon, menu, { menu = false }, onTell?.takeIf { !icon.target.isNullOrEmpty() }?.let { { it(icon, label) } }, onReplace)
    }
}

/** What can be done with [lib] (m3 floating toolbar): given to others, and what it can be made into on its button. */
@Composable
private fun LibraryToolbar(lib: LibraryRef, actions: LibraryActions) {
    val ctx = LocalContext.current
    var making by remember { mutableStateOf(false) }
    val make = stringResource(R.string.tab_make)
    HorizontalFloatingToolbar(
        expanded = true,
        colors = FloatingToolbarDefaults.standardFloatingToolbarColors(),
        floatingActionButton = {
            Box {
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                    tooltip = { PlainTooltip { Text(make) } },
                    state = rememberTooltipState(),
                ) {
                    FloatingToolbarDefaults.StandardFloatingActionButton(onClick = { making = true }) {
                        Icon(painterResource(R.drawable.ic_design_services), contentDescription = make)
                    }
                }
                DropdownMenuPopup(expanded = making, onDismissRequest = { making = false }) { ActionItems(actions.makes(lib)) { making = false } }
            }
        },
    ) {
        TooltipIconButton(R.drawable.ic_share, stringResource(R.string.share)) { actions.share(lib) }
        // (One installed from the community is there already.)
        if (CommunityFeature.enabled && lib.community == null) {
            TooltipIconButton(R.drawable.ic_backup, stringResource(R.string.upload_title)) { CommunityFeature.upload(ctx, lib.id) }
        }
    }
}
