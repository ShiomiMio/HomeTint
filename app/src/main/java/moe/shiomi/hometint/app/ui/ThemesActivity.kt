// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.HwtThemes
import moe.shiomi.hometint.app.data.HwtThemes.Op
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks

/**
 * Huawei / Honor themes (app/data/HwtThemes.kt): the folder the theme app reads them from, chosen once (newer Android
 * versions let an app write there only so); the themes in it; libraries installed there as themes, updated when the
 * library or its colours changed; other themes' icons replaced with a library's (all else in them kept); a theme
 * imported as a library; removed (with Undo).
 */
class ThemesActivity : ComposeActivity() {
    override val dest get() = Dest.Themes

    @Composable
    override fun Content() = ThemesScreen(ActivityNav(this))
}

/** A theme in the folder: whether HomeTint's theme of it is behind its library ([outdated]), and that library. */
private class ThemeRow(val theme: HwtThemes.Installed, val outdated: Boolean, val library: LibraryRef?)

/** The libraries a theme can be made of (with icons). */
private fun themeLibraries() = Store.config.libraries.filter { it.count + it.color > 0 }

@Composable
fun ThemesScreen(nav: Nav) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val locale = LocalConfiguration.current.locales[0]
    val chinese = locale.language == "zh"
    val tick = HwtThemes.tick.intValue
    val storeTick = Store.tick.intValue
    val resumed = LocalResumeCount.current
    val running = HwtThemes.Job.running
    val snackbar = remember { SnackbarHostState() }
    // Messages (what a write gave, a theme removed with its Undo): held outside the page, so a rotation keeps them.
    val held = heldKey("themes")
    HeldMessages(held, snackbar)
    fun say(text: Int) = UiTasks.say(held, UiTasks.Message({ it.getString(text) }, dismissible = true))

    val folder = remember(tick, resumed) { HwtThemes.folderLabel(ctx) }
    val lost = remember(tick, resumed) { HwtThemes.folderLost(ctx) }
    val themeApp = remember(resumed) { HwtThemes.hasThemeApp(ctx) }
    // The themes in the folder, read off the main thread (again when the folder, the libraries or the page's turn
    // in front change: the theme app or a file manager may have changed the folder meanwhile).
    val rows by produceState<List<ThemeRow>?>(null, tick, storeTick, resumed) {
        value = withContext(Dispatchers.IO) {
            runCatching { HwtThemes.list(app) }.getOrNull()?.map { t ->
                val lib = t.record?.library?.let { id -> Store.config.libraries.firstOrNull { it.id == id } }
                ThemeRow(t, runCatching { HwtThemes.outdated(app, t) }.getOrDefault(false), lib)
            }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) HwtThemes.setFolder(ctx, tree)
    }
    fun chooseFolder() {
        if (runCatching { pick.launch(HwtThemes.initialUri()) }.isFailure) say(R.string.theme_write_failed)
    }

    // How a write went: handed to the held messages, which outlive this effect (clearing it changes this effect's key).
    val finished = HwtThemes.Job.finished
    LaunchedEffect(finished) {
        val f = finished ?: return@LaunchedEffect
        HwtThemes.Job.finished = null
        f.result.onSuccess {
            val text = when (f.op) {
                is Op.Install -> R.string.theme_installed
                is Op.Update -> R.string.theme_updated
                is Op.Replace -> R.string.theme_icons_replaced
            }
            // (Applied in the theme app: opened from here when it is installed.)
            val open = HwtThemes.hasThemeApp(app)
            UiTasks.say(held, UiTasks.Message({ it.getString(text) }, action = if (open) R.string.open_theme_app else null,
                act = if (open) ({ HwtThemes.openThemeApp(app) }) else null))
        }.onFailure { e ->
            say(when (e) {
                is HwtThemes.FolderException -> R.string.themes_folder_lost
                is HwtThemes.LibraryGoneException -> R.string.theme_library_gone
                is Libraries.TooLargeException -> R.string.theme_too_large
                else -> R.string.theme_write_failed
            })
        }
    }

    // Removing (swipe or menu) takes effect at once; the snackbar offers Undo (m3 lists: swipe, snackbar: undo).
    fun delete(row: ThemeRow) {
        val title = row.theme.title(chinese)
        UiTasks.scope.launch {
            val removed = withContext(Dispatchers.IO) { runCatching { HwtThemes.remove(app, row.theme) }.getOrNull() }
            if (removed == null) say(R.string.theme_write_failed)
            else UiTasks.say(held, UiTasks.Message({ it.getString(R.string.theme_deleted, title) }, action = R.string.undo,
                act = { withContext(Dispatchers.IO) { runCatching { HwtThemes.restore(app, removed) } } }))
        }
    }

    // Choosing a library: to install as a new theme, or for a theme's icons (by its file name). Kept across rotation.
    var installing by rememberSaveable { mutableStateOf(false) }
    var replacing by rememberSaveable { mutableStateOf<String?>(null) }
    if (installing) {
        ChoiceDialog(
            title = stringResource(R.string.install_hwt),
            options = themeLibraries().map { it.id to it.title(locale) },
            selected = null,
            confirm = stringResource(R.string.install),
            onDismiss = { installing = false },
        ) { id ->
            installing = false
            HwtThemes.Job.start(ctx, Op.Install(id))
        }
    }
    replacing?.let { file ->
        ChoiceDialog(
            title = stringResource(R.string.theme_replace_icons),
            options = themeLibraries().map { it.id to it.title(locale) },
            selected = rows?.firstOrNull { it.theme.file == file }?.theme?.record?.library,
            confirm = stringResource(R.string.apply),
            onDismiss = { replacing = null },
        ) { id ->
            replacing = null
            HwtThemes.Job.start(ctx, Op.Replace(file, id))
        }
    }

    val newText = stringResource(R.string.new_theme)
    val canWrite = folder != null && !lost
    Page(
        title = stringResource(R.string.themes),
        onBack = nav.back,
        snackbar = snackbar,
        fabSpace = true,
        fab = {
            if (canWrite && running == null && themeLibraries().isNotEmpty()) SmallExtendedFloatingActionButton(
                text = { Text(newText) },
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = newText) },
                onClick = { installing = true },
            )
        },
    ) {
        // The folder: where it is, whether HomeTint may still write there, how a theme in it is applied.
        group(null, if (themeApp) 2 else 1, id = "folder") { i, shapes ->
            if (i == 0) SegmentedListItem(
                onClick = { chooseFolder() },
                shapes = shapes,
                colors = segmentedColors(),
                verticalAlignment = listItemAlignment(),
                leadingContent = {
                    if (lost) Icon(painterResource(R.drawable.ic_error), contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    else IconRes(R.drawable.ic_file_open)
                },
                supportingContent = {
                    when {
                        lost -> Text(stringResource(R.string.themes_folder_lost), color = MaterialTheme.colorScheme.error)
                        folder == null -> Text(stringResource(R.string.themes_folder_choose, HwtThemes.defaultFolder()))
                        // (Another folder than the one the theme app reads: said, as themes there don't show up.)
                        !folder.equals(HwtThemes.defaultFolder(), ignoreCase = true) ->
                            Text(lines(folder, stringResource(R.string.themes_folder_other, HwtThemes.defaultFolder())))
                        else -> Text(folder)
                    }
                },
            ) { Text(stringResource(R.string.themes_folder)) }
            else SegmentedListItem(
                onClick = { HwtThemes.openThemeApp(ctx) },
                shapes = shapes,
                colors = segmentedColors(),
                verticalAlignment = listItemAlignment(),
                leadingContent = { IconRes(R.drawable.ic_arrow_forward) },
                supportingContent = { Text(stringResource(R.string.themes_apply_hint)) },
            ) { Text(stringResource(R.string.open_theme_app)) }
        }
        if (running is Op.Install) {
            group(null, 1, id = "installing") { _, shapes ->
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    shapes = shapes,
                    colors = segmentedColors(),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    leadingContent = { LoadingIndicator(Modifier.size(Spacing.Space300)) },
                ) { Text(stringResource(R.string.creating)) }
            }
        }
        val list = rows.orEmpty()
        if (canWrite && rows != null && list.isEmpty() && running == null) {
            item(contentType = "empty") { EmptyState(stringResource(R.string.themes_empty), R.drawable.ic_collections) }
        }
        group(null, list.size, key = { list[it].theme.file }, id = "themes") { i, shapes ->
            val row = list[i]
            val t = row.theme
            val busy = running != null
            // (Being written: not removed meanwhile. A library's install writes over the theme installed from it.)
            val writing = when (val op = running) {
                is Op.Update -> op.file == t.file
                is Op.Replace -> op.file == t.file
                is Op.Install -> t.record?.own == true && t.record.library == op.library
                null -> false
            }
            var menu by remember { mutableStateOf(false) }
            // Not saveable: a theme brought back with Undo has the same key and must not come back dismissed.
            val positional = SwipeToDismissBoxDefaults.positionalThreshold
            val swipe = remember(t.file) { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, positional) }
            SwipeToDismissBox(
                state = swipe,
                enableDismissFromStartToEnd = false,
                enableDismissFromEndToStart = !writing,
                onDismiss = { delete(row) },
                // Only while swiping: the row's pressed shape would show it at the corners otherwise.
                backgroundContent = {
                    if (swipe.dismissDirection == SwipeToDismissBoxValue.EndToStart) SwipeAction(R.drawable.ic_delete, stringResource(R.string.delete)) { delete(row) }
                },
            ) {
                Box {
                    SegmentedListItem(
                        onClick = { menu = true },
                        modifier = Modifier.secondaryClick { menu = true },
                        shapes = shapes,
                        colors = segmentedColors(),
                        verticalAlignment = listItemAlignment(),
                        leadingContent = {
                            // Its cover (the middle of its preview picture).
                            val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
                            PreviewImage("hwt:${t.uri}:${t.size}:${t.modified}:$px", Spacing.Space700) { HwtThemes.cover(app, t, px) }
                        },
                        trailingContent = if (writing) ({ LoadingIndicator(Modifier.size(Spacing.Space300)) }) else null,
                        supportingContent = {
                            // Who made it, and the library its icons are from (HomeTint's record); a newer state of that
                            // library as a label under them.
                            Column(verticalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
                                val facts = listOf(
                                    t.description?.author?.ifEmpty { t.description.designer },
                                    if (t.description == null) stringResource(R.string.theme_unreadable) else null,
                                    row.library?.let { stringResource(R.string.theme_from, it.title(locale)) },
                                    if (t.record != null && row.library == null) stringResource(R.string.theme_library_gone) else null,
                                )
                                if (facts.any { !it.isNullOrEmpty() }) Text(lines(facts))
                                if (row.outdated && !writing) StatusLabel(stringResource(R.string.update_available),
                                    MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        },
                    ) { Text(t.title(chinese)) }
                    // (label, icon, action); every item carries its icon.
                    val actions = buildList<Triple<Int, Int, () -> Unit>> {
                        // HomeTint's: from its library as it is now.
                        if (!busy && t.record != null && row.library != null) add(Triple(R.string.update, R.drawable.ic_refresh) {
                            HwtThemes.Job.start(ctx, Op.Update(t.file))
                        })
                        // Its icons from a library; everything else in it stays.
                        if (!busy && t.description != null && themeLibraries().isNotEmpty()) add(Triple(R.string.theme_replace_icons, R.drawable.ic_edit) {
                            replacing = t.file
                        })
                        // Someone else's theme: its icons as a library.
                        if (t.record == null && t.description != null) add(Triple(R.string.theme_import, R.drawable.ic_library_add) {
                            ImportPreviewActivity.open(ctx, t.uri, t.title(chinese))
                        })
                        if (!writing) add(Triple(R.string.delete, R.drawable.ic_delete) { delete(row) })
                    }
                    DropdownMenuPopup(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                            actions.forEachIndexed { index, (label, icon, run) ->
                                DropdownMenuItem(
                                    onClick = {
                                        menu = false
                                        run()
                                    },
                                    text = { Text(stringResource(label)) },
                                    leadingIcon = { Icon(painterResource(icon), contentDescription = null) },
                                    shape = MenuDefaults.itemShape(index, actions.size).shape,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
