// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.data.Convert
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.IconPacks
import moe.shiomi.hometint.app.data.LauncherOverrides
import moe.shiomi.hometint.app.data.LibSource
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.said

/** This page's failures (data/Failures.kt). */
private const val ADD = "add_library"

/** Every way to a library: from the community, a file, icons picked here, an icon pack, a theme on this phone, another app. */
class AddLibraryActivity : ComposeActivity() {
    override val dest get() = Dest.AddLibrary

    @Composable
    override fun Content() = AddLibraryScreen(ActivityNav(this))
}

@Composable
internal fun AddLibraryScreen(nav: Nav) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val tick = Store.tick.intValue
    val snackbar = remember { SnackbarHostState() }
    val openFile = rememberLibraryOpener(ADD, snackbar)
    val pickZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) openFile(uri) { } }
    // A library being made or installed (this page, or one opened from it, started it): the libraries page shows how it goes
    // (one to be made into an icon pack: the Make page, already opened).
    // (A short one may be through before this page is in front again.)
    val earlier = remember { Libraries.Task.finished }
    val importing = Libraries.Task.running && Libraries.Task.owner == null || Libraries.Task.finished?.let { it !== earlier && it.owner == null } == true
    LaunchedEffect(importing) {
        if (!importing) return@LaunchedEffect
        nav.open(Dest.Libraries)
        nav.back?.invoke()
    }

    // Installed themed-icon sources (Lawnicons, Arcticons…) no library was made from yet: offered to move over.
    val migratable by produceState<List<Pair<IconPacks.Pack, IconPacks.Meta>>>(emptyList(), tick) {
        value = withContext(Dispatchers.IO) {
            val converted = Store.config.libraries.mapNotNullTo(HashSet()) { l -> l.source?.takeIf { it.kind == LibSource.PACK }?.pack }
            runCatching { IconPacks.migratable(ctx, converted) }.getOrDefault(emptyList())
        }
    }

    // Launchers with icons set app by app (Lawnchair, Kvaesitso): offered as a row until read once, then from the
    // menu (to read again after more were set there).
    var readTick by remember { mutableIntStateOf(0) }
    val installedLaunchers by produceState<List<Pair<LauncherOverrides.Launcher, Boolean>>>(emptyList(), tick, readTick) {
        value = withContext(Dispatchers.IO) {
            // (Read through root: the LSPosed edition only.)
            if (!Edition.MODULE) emptyList()
            else runCatching { LauncherOverrides.installed(ctx).map { it to LauncherOverrides.isRead(ctx, it) } }.getOrDefault(emptyList())
        }
    }
    val launchers = installedLaunchers.filter { !it.second }.map { it.first }
    val readLaunchers = installedLaunchers.filter { it.second }.map { it.first }
    var choosingLauncher by rememberSaveable { mutableStateOf(false) }
    // The launcher being read (one at a time, outside the page: LauncherOverrides.Job), and what it gave.
    val reading = if (Edition.MODULE) LauncherOverrides.Job.running else null
    fun moveOver(l: LauncherOverrides.Launcher) {
        Failures.clear(ADD, "launcher")
        if (Edition.MODULE) LauncherOverrides.Job.start(ctx, l)
    }
    val moved = if (Edition.MODULE) LauncherOverrides.Job.finished else null
    if (Edition.MODULE) LaunchedEffect(moved) {
        if (moved == null) return@LaunchedEffect
        val l = moved.launcher
        val outcome = moved.outcome
        val applied = moved.applied
        readTick++
        run {
            snackbar.currentSnackbarData?.dismiss()
            when {
                outcome is LauncherOverrides.Outcome.NoRoot ->
                    Failures.show(Failures.Failure(ADD, "launcher", { it.getString(R.string.system_icons_no_root) }, null, R.string.retry) { moveOver(l) })
                applied == null ->
                    Failures.show(Failures.Failure(ADD, "launcher", { it.getString(R.string.migrate_failed, l.label) }, null, R.string.retry) { moveOver(l) })
                applied.applied == 0 && applied.skipped == 0 -> snackbar.showSnackbar(resources.getString(R.string.migrate_none, l.label))
                else -> {
                    val text = resources.getQuantityString(R.plurals.migrated_count, applied.applied, applied.applied) +
                        if (applied.skipped > 0) resources.getQuantityString(R.plurals.migrate_skipped, applied.skipped, applied.skipped) else ""
                    if (applied.applied == 0) {
                        snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Long)
                    } else {
                        val r = snackbar.showSnackbar(text, actionLabel = resources.getString(R.string.undo), duration = SnackbarDuration.Long)
                        if (r == SnackbarResult.ActionPerformed) LauncherOverrides.undo(applied.before)
                    }
                }
            }
        }
        // (Cleared only after it is shown: clearing first changes the key and cancels this effect mid-message.)
        if (LauncherOverrides.Job.finished === moved) LauncherOverrides.Job.finished = null
    }

    val rows = buildList {
        // (Unless the community libraries are switched off.)
        if (CommunityFeature.enabled) add("community")
        add("import")
        add("new")
        add("pack")
        add("themes")
        // A launcher read before: its icons set app by app again (after more were set there).
        if (readLaunchers.isNotEmpty() && reading == null) add("launcher")
    }
    val migrateHeader = stringResource(R.string.migrate_header)
    if (choosingLauncher) {
        ChoiceDialog(
            title = stringResource(R.string.migrate_from_launcher),
            options = readLaunchers.map { it.pkg to it.label },
            selected = null,
            confirm = stringResource(R.string.select),
            onDismiss = { choosingLauncher = false },
        ) { pkg ->
            choosingLauncher = false
            readLaunchers.firstOrNull { it.pkg == pkg }?.let { moveOver(it) }
        }
    }
    DropTarget(accept = { it.endsWith("zip") || it == "application/octet-stream" }, onDrop = { uri -> openFile(uri) { } }) {
        Page(title = stringResource(R.string.library_actions), onBack = nav.back, snackbar = snackbar, failures = ADD) {
            group(null, rows.size, key = { rows[it] }, id = "ways") { i, shapes ->
                when (rows[i]) {
                    "community" -> NavItem(R.drawable.ic_groups, stringResource(R.string.community), null, shapes) { nav.open(Dest.Community) }
                    "import" -> NavItem(R.drawable.ic_file_open, stringResource(R.string.import_zip), null, shapes) {
                        Failures.clear(ADD, "open")
                        // (A phone may have no file picker.)
                        runCatching { pickZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", Convert.APK_TYPE)) }
                            .onFailure { e -> Failures.show(Failures.Failure(ADD, "open", { it.getString(R.string.page_open_failed) }, e.said())) }
                    }
                    "new" -> NavItem(R.drawable.ic_library_add, stringResource(R.string.new_library), null, shapes) {
                        ctx.startActivity(Intent(ctx, CreateLibraryActivity::class.java))
                    }
                    "pack" -> NavItem(R.drawable.ic_grid_view, stringResource(R.string.convert_pack), null, shapes) {
                        ctx.startActivity(Intent(ctx, CreateLibraryActivity::class.java).putExtra(CreateLibraryActivity.EXTRA_FROM_PACK, true))
                    }
                    "themes" -> NavItem(R.drawable.ic_palette, stringResource(R.string.system_themes), null, shapes) { nav.open(Dest.SystemThemes) }
                    else -> NavItem(R.drawable.ic_apps, stringResource(R.string.migrate_from_launcher), null, shapes) {
                        if (readLaunchers.size == 1) moveOver(readLaunchers[0]) else choosingLauncher = true
                    }
                }
            }
            // Each opens the create page with the pack chosen and its details filled in: creating is the last step. (Its
            // licence, when HomeTint knows it, is said here and on that page; converted libraries aren't offered for
            // sharing.)
            val moving = migratable.size + launchers.size
            group(migrateHeader, moving, key = { if (it < migratable.size) migratable[it].first.pkg else "launcher:" + launchers[it - migratable.size].pkg },
                id = "migrate") { i, shapes ->
                if (i >= migratable.size) {
                    // Its icons set app by app become HomeTint's per-app settings at once (Undo in the message).
                    val l = launchers[i - migratable.size]
                    SegmentedListItem(
                        verticalAlignment = listItemAlignment(),
                        onClick = { moveOver(l) },
                        enabled = reading == null,
                        shapes = shapes,
                        colors = segmentedColors(),
                        leadingContent = {
                            val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
                            PreviewImage("launcher-app:${l.pkg}", Spacing.Space700) {
                                runCatching { ctx.packageManager.getApplicationIcon(l.pkg).toBitmap(px, px) }.getOrNull()
                            }
                        },
                        trailingContent = if (reading == l.pkg) ({ LoadingIndicator(Modifier.size(Spacing.Space300)) }) else null,
                        supportingContent = { Text(stringResource(R.string.migrate_launcher)) },
                    ) { Text(l.label) }
                    return@group
                }
                val (p, meta) = migratable[i]
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = {
                        ctx.startActivity(Intent(ctx, CreateLibraryActivity::class.java).putExtra(CreateLibraryActivity.EXTRA_PACK, p.pkg))
                    },
                    shapes = shapes,
                    colors = segmentedColors(),
                    leadingContent = {
                        val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
                        PreviewImage("pack-app:${p.pkg}:${meta.versionCode}", Spacing.Space700) {
                            runCatching { ctx.packageManager.getApplicationIcon(p.pkg).toBitmap(px, px) }.getOrNull()
                        }
                    },
                    supportingContent = {
                        val parts = listOf(meta.author, meta.license).filter { it.isNotEmpty() }
                        if (parts.isNotEmpty()) Text(lines(parts))
                    },
                ) { Text(meta.name.ifEmpty { p.label }) }
            }
        }
    }
}
