// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// What can be done to a library here (its menu on the libraries page, its own page), and reading a file as one.
package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.core.graphics.scale
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Backup
import moe.shiomi.hometint.app.data.Convert
import moe.shiomi.hometint.app.data.Covers
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.HwtExport
import moe.shiomi.hometint.app.data.HwtThemes
import moe.shiomi.hometint.app.data.IconPacks
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.LibraryPacks
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.LibraryUpdates
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.said
import moe.shiomi.hometint.format.bestEffort

/** Open dialog, kept across rotation and window changes. */
private sealed interface LibDialog {
    /** Renaming library [libId], whose name is [initial]. */
    data class Name(val libId: String, val initial: String) : LibDialog

    /** Turning a library on: how its colour icons are drawn, and what happens to apps set one by one. */
    data class Apply(val libId: String) : LibDialog
}

private val libDialogSaver = listSaver<LibDialog?, Any?>(
    save = { d ->
        when (d) {
            is LibDialog.Name -> listOf("name", d.libId, d.initial)
            is LibDialog.Apply -> listOf("apply", d.libId)
            null -> emptyList()
        }
    },
    restore = { l ->
        when (l.firstOrNull()) {
            // (Counted from the end: states saved by earlier builds carry an unused address before these two.)
            "name" -> (l[l.size - 2] as? String)?.let { LibDialog.Name(it, l.last() as? String ?: "") }
            "apply" -> LibDialog.Apply(l[1] as String)
            else -> null
        }
    },
)

/**
 * What a page can do to a library: held by the page ([rememberLibraryActions]), with the pickers and dialogs it takes.
 */
internal class LibraryActions(
    val apply: (LibraryRef) -> Unit,
    val disable: (LibraryRef) -> Unit,
    val update: (LibraryRef) -> Unit,
    val rename: (LibraryRef) -> Unit,
    val share: (LibraryRef) -> Unit,
    val delete: (LibraryRef) -> Unit,
    val reorder: (LibraryRef, Int) -> Unit,
    val setAutoUpdate: (LibraryRef, Boolean) -> Unit,
    /** What a library can be made into, or saved as: label, icon, action. */
    val makes: (LibraryRef) -> List<Triple<Int, Int, () -> Unit>>,
)

/** [page]: whose failures its actions' are; [held]: its messages, [deletedHeld] a removed library's; [deleted] runs then. */
@Composable
internal fun rememberLibraryActions(nav: Nav, page: String, held: String, deletedHeld: String = held, deleted: () -> Unit = {}): LibraryActions {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val locale = LocalConfiguration.current.locales[0]
    val tick = Store.tick.intValue
    val libs = remember(tick) { Store.config.libraries }
    var dialog by rememberSaveable(stateSaver = libDialogSaver) { mutableStateOf<LibDialog?>(null) }
    fun say(text: (android.content.res.Resources) -> String) = UiTasks.say(held, UiTasks.Message(text, long = false))
    fun failed(tag: String, text: Int, e: Throwable?) = Failures.show(Failures.Failure(page, tag, { it.getString(text) }, e?.said()))
    /** Shares a library as a zip through the system share sheet. */
    fun share(lib: LibraryRef) = UiTasks.scope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { Libraries.shareFile(ctx, lib) } }
        val uri = r.getOrNull()
        if (uri == null) {
            failed("share", R.string.export_failed, r.exceptionOrNull())
            return@launch
        }
        val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(lib.name, uri)
        openOrSay(ctx, page, Intent.createChooser(send, lib.name))
    }
    // Export: the library being saved while the file picker is open (by id, kept across rotation).
    var exporting by rememberSaveable { mutableStateOf<String?>(null) }
    val exportZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val lib = Store.config.libraries.firstOrNull { it.id == exporting }
        exporting = null
        if (uri == null || lib == null) return@rememberLauncherForActivityResult
        UiTasks.scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { app.contentResolver.openOutputStream(uri)?.use { Libraries.writeZip(lib, it) } ?: error("no stream") }
            }
            r.onSuccess { say { it.getString(R.string.library_exported) } }.onFailure { failed("export", R.string.export_failed, it) }
        }
    }
    // Export as a Huawei / Honor theme (HwtExport), the same way.
    val exportHwt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val lib = Store.config.libraries.firstOrNull { it.id == exporting }
        exporting = null
        if (uri == null) return@rememberLauncherForActivityResult
        UiTasks.scope.launch {
            var left = 0
            val r = withContext(Dispatchers.IO) {
                // (Made in the cache first, the document written only with a finished theme; when that fails, a document
                // written to or just made is removed, an existing file chosen to be written over stays as it was.)
                var wrote = false
                val temp = File(app.cacheDir, "export-" + System.nanoTime() + ".hwt")
                runCatching {
                    if (lib == null) error("library removed")
                    temp.outputStream().use { HwtExport.write(app, lib, it, HwtThemes.takenTitles(app)) { n -> left = n } }
                    wrote = true
                    Convert.writeDocument(app, uri, temp)
                }.onFailure {
                    Log.w("HomeTint", "theme export failed", it)
                    val doc = (it as? Convert.DocumentException)?.doc ?: uri
                    if (wrote) bestEffort { android.provider.DocumentsContract.deleteDocument(app.contentResolver, doc) }
                    else Convert.deleteIfEmpty(app, uri)
                }.also { temp.delete() }
            }
            r.onSuccess { say { if (left > 0) it.getQuantityString(R.plurals.theme_icons_left_out, left, left) else it.getString(R.string.theme_exported) } }
                .onFailure { failed("export", R.string.export_failed, it) }
        }
    }

    /** A new version of a library made here: the create page with its info and choices, the version raised. */
    fun update(lib: LibraryRef): Unit = ctx.startActivity(Intent(ctx, CreateLibraryActivity::class.java).putExtra(CreateLibraryActivity.EXTRA_UPDATE, lib.id))

    /**
     * Turns a library on. Asked first when there is a choice to make: how its colour icons are drawn, and whether
     * apps set one by one keep their settings (HomeTint asks rather than decides).
     */
    fun apply(lib: LibraryRef) {
        val (mono, color) = conflictsOf(lib)
        if (lib.color > 0 || mono.isNotEmpty() || color.isNotEmpty()) {
            dialog = LibDialog.Apply(lib.id)
        } else {
            Store.update { cfg -> cfg.copy(libraries = cfg.libraries.map { if (it.id == lib.id) it.copy(enabled = true) else it }) }
        }
    }

    // The libraries an icon pack was made of (one pack each).
    val recordsTick = moe.shiomi.hometint.app.data.IconPackExport.recordsTick.intValue
    val packed by produceState(emptySet<String>(), recordsTick) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                (moe.shiomi.hometint.app.data.IconPackExport.records(ctx) + moe.shiomi.hometint.app.data.IconPackExport.pending(ctx))
                    .mapNotNullTo(HashSet()) { it.library }
            }.getOrDefault(emptySet())
        }
    }
    // Library [lib] installed as a Huawei / Honor theme: in the theme folder (chosen first when there is none yet, or
    // HomeTint may no longer write there), written on the themes page, which shows how it goes.
    val themesOffered = HwtThemes.shown(ctx)
    var themeOf by rememberSaveable { mutableStateOf<String?>(null) }
    val pickThemeFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val id = themeOf
        themeOf = null
        if (tree == null || id == null) return@rememberLauncherForActivityResult
        HwtThemes.setFolder(ctx, tree)
        HwtThemes.Job.start(ctx, HwtThemes.Op.Install(id))
        nav.open(Dest.Themes)
    }
    fun installAsTheme(lib: LibraryRef) {
        if (HwtThemes.folder(ctx) != null) {
            HwtThemes.Job.start(ctx, HwtThemes.Op.Install(lib.id))
            nav.open(Dest.Themes)
            return
        }
        themeOf = lib.id
        runCatching { pickThemeFolder.launch(HwtThemes.initialUri()) }.onFailure {
            themeOf = null
            failed("open", R.string.page_open_failed, it)
        }
    }
    /** Library [lib] as an icon pack of its own (made and installed on the icon pack page, which shows how it goes). */
    fun installAsPack(lib: LibraryRef) {
        LibraryPacks.install(ctx, lib.id)
        nav.open(Dest.IconPacks)
    }
    /** Whether [lib] (from a community catalog) installs its new versions by itself; switched on, one known now goes at once. */
    fun setAutoUpdate(lib: LibraryRef, on: Boolean) {
        Store.update { c -> c.copy(libraries = c.libraries.map { if (it.id == lib.id) it.copy(autoUpdate = on) else it }) }
        if (on) Thread({ bestEffort { LibraryUpdates.check(ctx.applicationContext, fetch = false) } }, "HomeTintLibraryUpdate").start()
    }

    // Removing (swipe or menu) takes effect at once; the snackbar offers Undo (m3 lists: swipe, snackbar: undo).
    fun delete(lib: LibraryRef) {
        val removed = Store.deleteLibrary(lib.id) ?: return
        UiTasks.say(deletedHeld, UiTasks.Message({ it.getString(R.string.library_deleted, lib.title(it.configuration.locales[0])) },
            action = R.string.undo, act = { Store.restoreLibrary(removed) }))
        deleted()
    }

    fun reorder(lib: LibraryRef, by: Int) = Store.update { c ->
        val l = c.libraries.toMutableList()
        val i = l.indexOfFirst { it.id == lib.id }
        val j = i + by
        if (i < 0 || j !in l.indices) c else c.copy(libraries = l.apply { add(j, removeAt(i)) })
    }


    when (val d = dialog) {
        is LibDialog.Name -> RenameLibraryDialog(d.libId, d.initial) { dialog = null }
        is LibDialog.Apply -> {
            val lib = libs.firstOrNull { it.id == d.libId }
            if (lib == null) dialog = null else ApplyLibraryDialog(lib, tick, held) { dialog = null }
        }
        null -> Unit
    }
    return LibraryActions(
        apply = ::apply,
        disable = { lib -> Store.update { c -> c.copy(libraries = c.libraries.map { if (it.id == lib.id) it.copy(enabled = false) else it }) } },
        update = ::update,
        rename = { lib -> dialog = LibDialog.Name(lib.id, lib.title(locale)) },
        share = { lib -> share(lib) },
        delete = ::delete,
        reorder = ::reorder,
        setAutoUpdate = ::setAutoUpdate,
        makes = { lib ->
            buildList {
                // An icon pack of its own (one per library), which other launchers apply.
                if (lib.id !in packed && lib.count + lib.color > 0) add(Triple(R.string.install_as_pack, R.drawable.ic_grid_view) { installAsPack(lib) })
                // A Huawei / Honor theme in the folder the theme app reads (on those phones, or once a folder was chosen).
                if (themesOffered && lib.count + lib.color > 0 && HwtThemes.Job.running == null) add(Triple(R.string.install_hwt, R.drawable.ic_file_open) { installAsTheme(lib) })
                add(Triple(R.string.export, R.drawable.ic_download) {
                    exporting = lib.id
                    exportZip.launch(Libraries.fileName(lib.title(locale)))
                })
                if (lib.count + lib.color > 0) add(Triple(R.string.export_hwt, R.drawable.ic_download) {
                    exporting = lib.id
                    exportHwt.launch(HwtExport.fileName(lib))
                })
            }
        },
    )
}

/** An actions menu's items, position-shaped, each with its icon (official sample: DropdownMenuPopup + group). */
@Composable
internal fun ActionItems(actions: List<Triple<Int, Int, () -> Unit>>, close: () -> Unit) {
    DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
        actions.forEachIndexed { index, (label, icon, run) ->
            DropdownMenuItem(
                onClick = {
                    close()
                    run()
                },
                text = { Text(stringResource(label)) },
                leadingIcon = { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(MenuDefaults.LeadingIconSize)) },
                shape = MenuDefaults.itemShape(index, actions.size).shape,
            )
        }
    }
}

/** A library's picture: its author's cover (56 dp, as in the import preview), else one made of its icons. */
@Composable
internal fun LibraryCover(lib: LibraryRef) {
    val ctx = LocalContext.current
    val cover = lib.cover
    val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
    when {
        cover != null -> PreviewImage("color:$cover:$px", Spacing.Space700) { Store.color(cover)?.scale(px, px) }
        lib.count + lib.color > 0 -> PreviewImage("auto:${lib.id}:$px:${lib.count}:${lib.color}", Spacing.Space700) { Covers.forLibrary(ctx, lib, px) }
        else -> ListIcon(if (lib.saved) R.drawable.ic_library_add else R.drawable.ic_collections)
    }
}

/**
 * Opens a file as a library: a zip or theme in its preview, an icon pack's APK on the create page; a HomeTint backup is
 * offered to Settings. The second argument runs once the file was handed on.
 */
@Composable
internal fun rememberLibraryOpener(page: String, snackbar: SnackbarHostState): (Uri, () -> Unit) -> Unit {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    // A zip to import: shown first (its info and icons); installed only when confirmed there. The file's name (read
    // off the main thread) stands in for a library without a name of its own.
    // [handled]: once it was handed on (the preview opened, or the backup message answered).
    fun preview(uri: Uri, handled: () -> Unit = {}) = scope.launch {
        // A file HomeTint can't read (shared by an app that gave no access to it): said here, as no page can open it.
        fun unreadable(e: Throwable?) {
            handled()
            Failures.show(Failures.Failure(page, "file", { it.getString(R.string.file_unreadable) }, e?.said()))
        }
        Failures.clear(page, "file")
        val readable = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)?.use { } ?: error("no stream") } }
        if (readable.isFailure) return@launch unreadable(readable.exceptionOrNull())
        // An icon pack's APK file: made into a library from there (nothing installed).
        val name = withContext(Dispatchers.IO) { displayName(ctx, uri) }
        val apk = withContext(Dispatchers.IO) {
            runCatching { ctx.contentResolver.getType(uri) }.getOrNull() == Convert.APK_TYPE || name?.endsWith(".apk", ignoreCase = true) == true
        }
        if (apk) {
            // One UI's theme or icon package: read as a theme (its icons drawn), not as an icon pack.
            val theme = withContext(Dispatchers.IO) { runCatching { moe.shiomi.hometint.app.data.SystemThemes.oneUiApk(ctx.applicationContext, uri) }.getOrNull() }
            if (theme != null) {
                val opened = runCatching { ImportPreviewActivity.open(ctx, theme, name?.substringBeforeLast('.').orEmpty()) }
                if (opened.isFailure) return@launch unreadable(opened.exceptionOrNull())
                handled()
                return@launch
            }
            val opened = runCatching { ctx.startActivity(Intent(ctx, CreateLibraryActivity::class.java).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            if (opened.isFailure) return@launch unreadable(opened.exceptionOrNull())
            handled()
            return@launch
        }
        // A HomeTint backup instead: restored in Settings (with Undo there) once asked here, as it replaces everything.
        val backup = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)?.use(Backup::isBackup) }.getOrNull() == true }
        if (backup) {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar(resources.getString(R.string.is_backup), actionLabel = resources.getString(R.string.restore),
                withDismissAction = true, duration = SnackbarDuration.Long)
            handled()
            if (r == SnackbarResult.ActionPerformed) bestEffort { ctx.startActivity(SettingsActivity.restore(ctx, uri)) }
            return@launch
        }
        val opened = runCatching { ImportPreviewActivity.open(ctx, uri, name ?: resources.getString(R.string.libraries)) }
        if (opened.isFailure) return@launch unreadable(opened.exceptionOrNull())
        handled()
    }
    return { uri, handled -> preview(uri, handled) }
}

private fun displayName(ctx: Context, uri: Uri): String? = runCatching {
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()?.substringBeforeLast('.')
