// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.data.Convert
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.ForeignThemes
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.SystemThemes
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.said
import moe.shiomi.hometint.format.ForeignTheme

/**
 * Themes already on this phone (app/data/SystemThemes.kt), of every system HomeTint reads: in folders chosen here (the
 * system's own download folder offered first), One UI's own, and with root (the LSPosed edition) the theme in use and
 * those the system comes with. Each is imported as a library or converted (into an icon pack or a Huawei / Honor
 * theme), as a picked file is; nothing of the system's is changed.
 */
class SystemThemesActivity : ComposeActivity() {
    override val dest get() = Dest.SystemThemes

    @Composable
    override fun Content() = SystemThemesScreen(ActivityNav(this))
}

/** The page's failures (data/Failures.kt) and held messages (UiTasks). */
private const val SYSTEM_THEMES = "system_themes"

@Composable
internal fun SystemThemesScreen(nav: Nav) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val tick = SystemThemes.tick.intValue
    val resumed = LocalResumeCount.current
    val snackbar = remember { SnackbarHostState() }
    val held = heldKey(SYSTEM_THEMES)
    HeldMessages(held, snackbar)
    fun failed(text: Int, e: Throwable?) = Failures.show(Failures.Failure(SYSTEM_THEMES, "open", { it.getString(text) }, e?.said()))
    // (Its picker unused: a theme here is handed to it by [Convert.pick]; it asks where the result goes and says how it went.)
    rememberConverter(SYSTEM_THEMES, held)

    val groups by produceState<List<SystemThemes.Group>?>(null, tick, resumed) {
        value = withContext(Dispatchers.IO) { runCatching { SystemThemes.list(app) }.getOrDefault(emptyList()) }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) SystemThemes.addFolder(app, tree)
    }
    fun addFolder() {
        runCatching { pickFolder.launch(SystemThemes.initialUri()) }.onFailure { failed(R.string.page_open_failed, it) }
    }
    val opening = Opening.key
    // A theme read: imported or converted by the page as it is now (a rotation while it was read made another).
    val opened = Opening.done
    LaunchedEffect(opened) {
        val o = opened ?: return@LaunchedEffect
        Opening.done = null
        if (o.import) {
            runCatching { ImportPreviewActivity.open(ctx, o.uri, o.name) }.onFailure { failed(R.string.file_unreadable, it) }
        } else Convert.pick(app, held, o.uri)
    }
    fun open(f: SystemThemes.Found, import: Boolean, name: String = "") {
        if (Opening.key != null) return
        Opening.key = f.key
        UiTasks.scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { SystemThemes.open(app, f) } }
            Opening.key = null
            val uri = r.getOrNull()
            when {
                uri != null -> Opening.done = Opening.Done(uri, import, name)
                r.exceptionOrNull() is Libraries.TooLargeException -> failed(R.string.import_too_large, r.exceptionOrNull())
                else -> failed(R.string.file_unreadable, r.exceptionOrNull())
            }
        }
    }

    val rootHeader = stringResource(R.string.system_themes_root_header)
    Page(
        title = stringResource(R.string.system_themes),
        onBack = nav.back,
        snackbar = snackbar,
        failures = SYSTEM_THEMES,
        fabSpace = true,
        fab = {
            SmallExtendedFloatingActionButton(
                onClick = { addFolder() },
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.system_themes_add_folder)) },
                text = { Text(stringResource(R.string.system_themes_add_folder)) },
            )
        },
    ) {
        // Reading the system's own folders with root: asked for once (a root manager prompts), the LSPosed edition only.
        if (Edition.MODULE) group(null, 1, id = "root") { _, shapes ->
            val on = remember(tick) { SystemThemes.rootAsked(app) }
            SegmentedListItem(
                onClick = { SystemThemes.setRootAsked(app, !on) },
                shapes = shapes,
                colors = segmentedColors(),
                verticalAlignment = listItemAlignment(),
                modifier = Modifier.switchRow(on),
                trailingContent = { SettingSwitch(on) },
            ) { Text(stringResource(R.string.system_themes_root)) }
        }
        val list = groups
        if (list == null) {
            item(contentType = "loading") {
                val loading = stringResource(R.string.loading)
                Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
                    LoadingIndicator(Modifier.semantics { contentDescription = loading })
                }
            }
            return@Page
        }
        if (list.isEmpty()) item(contentType = "empty") { EmptyState(stringResource(R.string.system_themes_empty), R.drawable.ic_file_open) }
        for (g in list) {
            // A chosen folder: its row first (where it is; to stop reading it), then its themes.
            val header = when {
                g.tree != null -> null
                g.label == "root" -> rootHeader
                else -> g.label
            }
            val folderRow = if (g.tree != null) 1 else 0
            val count = folderRow + g.themes.size
            group(header, count, key = { if (it < folderRow) "folder" else g.themes[it - folderRow].key }, id = g.tree?.toString() ?: g.label) { i, shapes ->
                var menu by remember { mutableStateOf(false) }
                val tree = g.tree
                val actions = buildList<Triple<Int, Int, () -> Unit>> {
                    if (i < folderRow && tree != null) {
                        add(Triple(R.string.remove, R.drawable.ic_delete) { SystemThemes.removeFolder(app, tree) })
                    } else {
                        val f = g.themes[i - folderRow]
                        add(Triple(R.string.theme_import, R.drawable.ic_library_add) {
                            val name = f.identity?.let { ForeignThemes.title(ctx, it.description) }?.takeIf { it.isNotBlank() } ?: f.name.substringBeforeLast('.')
                            open(f, import = true, name)
                        })
                        add(Triple(R.string.convert, R.drawable.ic_sync) { open(f, import = false) })
                    }
                }
                Box {
                    if (i < folderRow) SegmentedListItem(
                        onClick = { menu = true },
                        modifier = Modifier.secondaryClick { menu = true },
                        shapes = shapes,
                        colors = segmentedColors(),
                        verticalAlignment = listItemAlignment(),
                        leadingContent = {
                            if (g.lost) ListIcon(R.drawable.ic_error, tint = MaterialTheme.colorScheme.error)
                            else ListIcon(R.drawable.ic_file_open)
                        },
                        supportingContent = if (g.lost) ({ Text(stringResource(R.string.file_unreadable), color = MaterialTheme.colorScheme.error) }) else null,
                    ) { Text(g.label) }
                    else {
                        val f = g.themes[i - folderRow]
                        val identity = f.identity
                        // Its title (the file's name when it gives none), who made it, and its system.
                        val title = identity?.let { ForeignThemes.title(ctx, it.description) }?.takeIf { it.isNotBlank() } ?: f.name
                        val facts = when (val p = f.place) {
                            is SystemThemes.Place.System -> listOf(stringResource(when (p.kind) {
                                SystemThemes.RootKind.APPLIED -> R.string.system_themes_applied
                                SystemThemes.RootKind.BUILT_IN, SystemThemes.RootKind.DOWNLOADS -> R.string.system_themes_built_in
                                SystemThemes.RootKind.MOD_ICONS -> R.string.system_themes_system_icons
                            }))
                            is SystemThemes.Place.SystemFile -> listOf(f.folder)
                            else -> listOf(
                                identity?.description?.let { d -> d.author.ifEmpty { d.designer } },
                                f.name.takeIf { it != title },
                            )
                        }
                        SegmentedListItem(
                            onClick = { menu = true },
                            modifier = Modifier.secondaryClick { menu = true },
                            shapes = shapes,
                            colors = segmentedColors(),
                            verticalAlignment = listItemAlignment(),
                            leadingContent = {
                                if (identity?.cover != null) {
                                    // Its cover (the middle of its preview picture).
                                    val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
                                    PreviewImage("system-theme:${f.key}:${f.size}:${f.modified}:$px", Spacing.Space700) { SystemThemes.cover(app, f, px) }
                                } else ListIcon(if (f.place is SystemThemes.Place.System) R.drawable.ic_settings else R.drawable.ic_collections)
                            },
                            trailingContent = if (opening == f.key) ({ LoadingIndicator(Modifier.size(Spacing.Space300)) }) else trailing(identity?.system?.takeIf { f.place !is SystemThemes.Place.System && f.place !is SystemThemes.Place.SystemFile }?.let { s -> systemName(s) }),
                            supportingContent = facts.firstOrNull { !it.isNullOrEmpty() }?.let { { Text(it) } },
                        ) { Text(title) }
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
                                    leadingIcon = { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(MenuDefaults.LeadingIconSize)) },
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

/** A theme's system as people know it (brand names stay as they are). */
@Composable
private fun systemName(s: ForeignTheme.System): String = when (s) {
    ForeignTheme.System.HUAWEI -> stringResource(R.string.system_huawei)
    ForeignTheme.System.HYPEROS -> "HyperOS"
    ForeignTheme.System.ORIGINOS -> "OriginOS"
    ForeignTheme.System.COLOROS -> "ColorOS"
    ForeignTheme.System.ONEUI -> "One UI"
}

/** The theme being read for the page (its key), and what it gave, kept outside the page so a rotation keeps them. */
private object Opening {
    class Done(val uri: Uri, val import: Boolean, val name: String)

    var key by mutableStateOf<String?>(null)
    var done by mutableStateOf<Done?>(null)
}
