// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.OutlinedSecureTextField
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.app.data.IconPackExport
import moe.shiomi.hometint.app.data.IconPackProject
import moe.shiomi.hometint.app.data.PackKeys
import moe.shiomi.hometint.app.data.PendingKeyExport
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.IconPackExport.Record
import moe.shiomi.hometint.app.data.IconPackExport.State
import moe.shiomi.hometint.app.data.IconPackExport.Style
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.format.bestEffort

/**
 * Icon packs made from HomeTint's icons (app/data/IconPackExport.kt, IconPackBuild.kt): each one an app of its own that launchers using
 * icon packs apply, without root. Made and installed from here, updated when the icons have changed since, opened
 * (its own screen hides its launcher entry), removed.
 */
class IconPacksActivity : ComposeActivity() {
    override val dest get() = Dest.IconPacks

    @Composable
    override fun Content() = IconPacksScreen(ActivityNav(this))
}

/**
 * One row: a pack this phone made (with its record), or one installed without a record here. [libraryGone]: a pack of
 * one library that was removed since (it can't be made again).
 */
private class PackRow(val pkg: String, val record: Record?, val installed: IconPackExport.Installed?, val changed: Boolean,
                      val libraryGone: Boolean = false)

@Composable
internal fun IconPacksScreen(nav: Nav) {
    val ctx = LocalContext.current
    val tick = Store.tick.intValue
    val resumed = LocalResumeCount.current
    val running = IconPackExport.Task.running
    val states = IconPackExport.Task.states
    var reload by remember { mutableIntStateOf(0) }
    // What is installed and whether each pack still matches HomeTint's icons, read off the main thread (again after
    // returning from the installer, or when a make-and-install ends).
    val recordsTick = IconPackExport.recordsTick.intValue
    // (Read again when the author's key changes too: whether a pack is ours depends on it.)
    val keyTick = PackKeys.tick.intValue
    val drafts = IconPackExport.Task.drafts.values.toList()
    val rows by produceState<List<PackRow>?>(null, tick, resumed, running, reload, recordsTick, keyTick, states.values.toList(), drafts) {
        value = withContext(Dispatchers.IO) {
            val records = IconPackExport.records(ctx)
            val stamps = HashMap<Triple<Style, String?, moe.shiomi.hometint.app.data.PackShape>, String>()
            records.map { r ->
                PackRow(r.pkg, r, IconPackExport.installed(ctx, r.pkg),
                    stamps.getOrPut(Triple(r.style, r.library, r.shape)) { IconPackExport.stamp(ctx, r.style, r.library, r.shape) } != r.stamp,
                    r.library != null && Store.config.libraries.none { it.id == r.library })
            } +
                // A new pack still being installed.
                IconPackExport.pending(ctx).filter { p -> records.none { it.pkg == p.pkg } }.map { PackRow(it.pkg, it, null, false) }.let { pending ->
                    // (And one still being made, before it is pending.)
                    pending + drafts.filter { d -> records.none { it.pkg == d.pkg } && pending.none { it.pkg == d.pkg } }.map { PackRow(it.pkg, it, null, false) }
                } +
                IconPackExport.unmanaged(ctx).filter { p -> records.none { it.pkg == p } }.map { PackRow(it, null, IconPackExport.installed(ctx, it), false) }
        }
    }
    // The system's confirmation of a first install, started here when the page is in front: an app in the background
    // may not start it (the system drops it without a word), so it waits for the page's next resume.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(resumed, states.values.toList()) {
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@LaunchedEffect
        states.entries.filter { it.value is State.Confirm }.map { it.key to it.value as State.Confirm }.forEach { (pkg, s) ->
            states[pkg] = State.Installing
            runCatching { ctx.startActivity(s.intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { states[pkg] = State.Failed(it.message ?: it.toString(), false) }
        }
    }
    // A new pack whose install an earlier run of HomeTint left unfinished (killed in the background before the system's
    // confirmation was shown): made and installed again, now that the page is in front.
    LaunchedEffect(resumed) {
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@LaunchedEffect
        val orphans = withContext(Dispatchers.IO) { runCatching { IconPackExport.Task.orphans(ctx) }.getOrDefault(emptyList()) }
        orphans.filter { states[it.pkg] == null && it.pkg !in IconPackExport.Task.drafts && IconPackExport.Task.running != it.pkg }
            .forEach { IconPackExport.Task.export(ctx, it) }
    }
    val newText = stringResource(R.string.new_icon_pack)
    val keyHeader = stringResource(R.string.pack_key)
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    // A new pack that couldn't be made or installed: it has no row to say so, so the page says it.
    val failed = IconPackExport.Task.failed
    LaunchedEffect(failed) {
        val f = failed ?: return@LaunchedEffect
        // (Shown in the page's scope: clearing [failed] ends this effect.)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            // (Samsung's Auto Blocker stops it without a word of its own: the page says where to turn it off.)
            val text = if (f.installer && moe.shiomi.hometint.app.Launchers.samsungAutoBlocker(ctx)) resources.getString(R.string.pack_auto_blocker)
                else resources.getString(R.string.pack_failed, f.why)
            snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Indefinite)
        }
        IconPackExport.Task.failed = null
    }
    // Sharing or saving a pack's APK: first a word about applied libraries whose licence may not allow passing it on (the
    // author decides). Third: true when it is to be saved.
    var licenceWarning by remember { mutableStateOf<Triple<String, List<String>, Boolean>?>(null) }
    // Uninstalling the pack ColorOS' icon style is set to (its package and name): change the style first?
    var uninstallChosen by remember { mutableStateOf<Pair<String, String>?>(null) }
    fun shareNow(pkg: String) = scope.launch {
        val uri = withContext(Dispatchers.IO) { runCatching { IconPackExport.shareFile(ctx, pkg) }.getOrNull() }
        if (uri == null) {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(resources.getString(R.string.export_failed), withDismissAction = true, duration = SnackbarDuration.Long)
            return@launch
        }
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
            .putExtra(android.content.Intent.EXTRA_STREAM, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        bestEffort { ctx.startActivity(android.content.Intent.createChooser(send, null)) }
    }
    fun verify(pkg: String) = scope.launch {
        val v = withContext(Dispatchers.IO) {
            runCatching { moe.shiomi.hometint.app.data.PackGuard.verifyInstalled(ctx, pkg) }
                .getOrElse { moe.shiomi.hometint.app.data.PackGuard.Verdict.Bad(it.message ?: it.toString()) }
        }
        val text = when (v) {
            moe.shiomi.hometint.app.data.PackGuard.Verdict.Clean -> resources.getString(R.string.pack_verified)
            moe.shiomi.hometint.app.data.PackGuard.Verdict.OtherTemplate -> resources.getString(R.string.pack_verify_template)
            is moe.shiomi.hometint.app.data.PackGuard.Verdict.Bad -> resources.getString(R.string.pack_verify_bad, v.why)
        }
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Long)
    }
    fun share(pkg: String) = scope.launch {
        val record = rows?.firstOrNull { it.pkg == pkg }?.record
        val risky = withContext(Dispatchers.IO) { IconPackExport.licenceWarnings(record) }
        if (risky.isEmpty()) shareNow(pkg) else licenceWarning = Triple(pkg, risky, false)
    }
    // A pack's APK saved where the user picks, without installing it: made from the icons as they are now, as its next
    // version (IconPackExport.Task.save), so the pack HomeTint makes after it can update it.
    var apkOf by rememberSaveable { mutableStateOf<String?>(null) }
    val saveApk = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) { uri ->
        val pkg = apkOf
        apkOf = null
        if (uri == null) return@rememberLauncherForActivityResult
        val r = rows?.firstOrNull { it.pkg == pkg }?.record
        if (r == null) IconPackProject.discard(ctx, uri) else IconPackExport.Task.save(ctx, r, uri)
    }
    fun saveNow(pkg: String) {
        val row = rows?.firstOrNull { it.pkg == pkg } ?: return
        val r = row.record ?: return
        apkOf = pkg
        val next = maxOf(r.versionCode, r.savedVersion, row.installed?.versionCode ?: 0) + 1
        saveApk.launch(IconPackExport.apkName(r.name, r.versionName ?: next.toString()))
    }
    fun save(pkg: String) = scope.launch {
        val record = rows?.firstOrNull { it.pkg == pkg }?.record
        val risky = withContext(Dispatchers.IO) { IconPackExport.licenceWarnings(record) }
        if (risky.isEmpty()) saveNow(pkg) else licenceWarning = Triple(pkg, risky, true)
    }
    // A pack as an Android project (for app bundles): made from the icons as they are now, saved where the user picks;
    // the export runs on its own (IconPackProject), so turning the phone or leaving the page doesn't stop or repeat it.
    var projectOf by rememberSaveable { mutableStateOf<String?>(null) }
    val exporting = IconPackProject.running.value
    val exported = IconPackProject.progress.intValue
    val saveProject = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val pkg = projectOf
        projectOf = null
        if (uri == null) return@rememberLauncherForActivityResult
        val row = rows?.firstOrNull { it.pkg == pkg }
        val r = row?.record
        if (r == null) IconPackProject.discard(ctx, uri)
        else IconPackProject.start(ctx, r.copy(versionCode = maxOf(r.versionCode, row.installed?.versionCode ?: 0)), uri)
    }
    fun exportProject(r: Record) {
        projectOf = r.pkg
        saveProject.launch(r.pkg + "-" + (r.versionName ?: r.versionCode.toString()) + "-project.zip")
    }
    // The author's signing key (PackKeys): made here, imported from or exported to a .p12 file, removed; each change
    // can be undone from its snackbar.
    val author by produceState<PackKeys.Author?>(null, keyTick) { value = withContext(Dispatchers.IO) { PackKeys.author(ctx) } }
    var keyMenu by remember { mutableStateOf(false) }
    var keyDialog by rememberSaveable { mutableStateOf<String?>(null) }
    // (The file picked to import, kept while its password is asked: also across a rotation.)
    var importUri by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    // Messages about the key: held outside the page (UiTasks), so a rotation keeps them and their Undo.
    val held = heldKey("icon_packs")
    HeldMessages(held, snackbar)
    val app = ctx.applicationContext
    fun say(text: Int, before: ByteArray?, undo: Boolean) = UiTasks.say(held, UiTasks.Message(
        text = { it.getString(text) },
        action = if (undo) R.string.undo else null,
        act = if (undo) ({ withContext(Dispatchers.IO) { PackKeys.restore(app, before) } }) else null,
    ))
    // How a saved APK or an exported project turned out: handed to the held messages, which outlive this effect (cleared
    // here, the outcome changes this effect's key and cancels it; a snackbar shown from it went with it).
    val savedApk = IconPackExport.Task.saved
    LaunchedEffect(savedApk) {
        val ok = savedApk ?: return@LaunchedEffect
        IconPackExport.Task.saved = null
        say(if (ok) R.string.pack_apk_saved else R.string.export_failed, null, false)
    }
    val finished = IconPackProject.finished.value
    LaunchedEffect(finished) {
        val ok = finished ?: return@LaunchedEffect
        IconPackProject.finished.value = null
        say(if (ok) R.string.pack_project_exported else R.string.export_failed, null, false)
    }
    val pickKey = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importUri = uri
            keyDialog = "import"
        }
    }
    // Exporting the key: the password waits outside the page while the picker is open (PendingKeyExport). A file
    // made without it (the app was closed meanwhile) is deleted again: an empty file must not pass for a backup.
    val saveKey = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-pkcs12")) { uri ->
        val password = PendingKeyExport.take()
        if (uri == null) {
            password?.fill('\u0000')
            return@rememberLauncherForActivityResult
        }
        UiTasks.scope.launch {
            val ok = withContext(Dispatchers.IO) {
                val written = try {
                    password != null && runCatching {
                        app.contentResolver.openOutputStream(uri)?.use { PackKeys.export(app, it, password) } ?: error("no stream")
                    }.isSuccess
                } finally {
                    password?.fill('\u0000')
                }
                if (!written) bestEffort { android.provider.DocumentsContract.deleteDocument(app.contentResolver, uri) }
                written
            }
            say(if (ok) R.string.pack_key_exported else R.string.export_failed, null, false)
        }
    }
    when (keyDialog) {
        "generate" -> KeyNameDialog(onDismiss = { keyDialog = null }) { name ->
            keyDialog = null
            UiTasks.scope.launch {
                val before = withContext(Dispatchers.IO) { PackKeys.stored(app) }
                val ok = withContext(Dispatchers.IO) { runCatching { PackKeys.generate(app, name) }.isSuccess }
                say(if (ok) R.string.pack_key_generated else R.string.export_failed, before, ok && before != null)
            }
        }
        "import" -> PasswordDialog(stringResource(R.string.pack_key_import), twice = false, onDismiss = { keyDialog = null; importUri = null }) { password ->
            keyDialog = null
            val uri = importUri
            importUri = null
            if (uri == null) {
                password.fill('\u0000')
                say(R.string.pack_key_import_failed, null, false)
                return@PasswordDialog
            }
            UiTasks.scope.launch {
                val before = withContext(Dispatchers.IO) { PackKeys.stored(app) }
                val got = withContext(Dispatchers.IO) {
                    try {
                        runCatching { app.contentResolver.openInputStream(uri)?.use { PackKeys.import(app, it, password) } }.getOrNull()
                    } finally {
                        password.fill('\u0000')
                    }
                }
                if (got == null) say(R.string.pack_key_import_failed, null, false)
                else say(R.string.pack_key_imported, before, true)
            }
        }
        "export" -> PasswordDialog(stringResource(R.string.pack_key_export), twice = true, onDismiss = { keyDialog = null }) { password ->
            keyDialog = null
            PendingKeyExport.put(password)
            // (No picker to open: nothing would ask for the password again.)
            if (runCatching { saveKey.launch("hometint-key.p12") }.isFailure) {
                PendingKeyExport.take()?.fill('\u0000')
                say(R.string.export_failed, null, false)
            }
        }
    }

    uninstallChosen?.let { (pkg, name) ->
        AlertDialog(
            onDismissRequest = { uninstallChosen = null },
            title = { Text(stringResource(R.string.pack_uninstall_chosen, name)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    uninstallChosen = null
                    moe.shiomi.hometint.app.Launchers.packChooser(ctx, moe.shiomi.hometint.core.Keys.LAUNCHER)?.let { val _ = runCatching { ctx.startActivity(it) } }
                }) { Text(stringResource(R.string.pack_change_style)) }
            },
            dismissButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    uninstallChosen = null
                    IconPackExport.Installer.uninstall(ctx, pkg)
                }) { Text(stringResource(R.string.pack_uninstall_anyway)) }
            },
        )
    }

    licenceWarning?.let { (pkg, libs, saving) ->
        AlertDialog(
            onDismissRequest = { licenceWarning = null },
            title = { Text(stringResource(R.string.pack_licence_title)) },
            // (Listed the way the language lists things: "A, B and C", "A、B和C".)
            text = { Text(stringResource(R.string.pack_licence_body, android.icu.text.ListFormatter.getInstance(resources.configuration.locales[0]).format(libs))) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    licenceWarning = null
                    if (saving) saveNow(pkg) else shareNow(pkg)
                }) { Text(stringResource(if (saving) R.string.pack_save_anyway else R.string.pack_share_anyway)) }
            },
            dismissButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = { licenceWarning = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
    // A home app that reads no icon packs (Launchers.readsPacks): said, since then a pack does nothing here.
    val home = remember(resumed) { Launchers.home(ctx) }
    // (Asked again on each return: Theme Park may have been installed, vivo's launcher updated.)
    val unsupported = remember(resumed, home) { home?.let { !Launchers.readsPacks(ctx, it) } ?: false }

    Page(
        title = stringResource(R.string.icon_packs),
        onBack = nav.back,
        snackbar = snackbar,
        fabSpace = true,
        fab = {
            if (running == null) SmallExtendedFloatingActionButton(
                text = { Text(newText) },
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = newText) },
                onClick = { PackEditActivity.open(ctx) },
            )
        },
    ) {
        val list = rows.orEmpty()
        // The records of the packs made here can't be read (IconPackExport): none is listed, and making, updating or
        // removing one fails until they can; said instead of "no packs yet", or above the packs installed.
        val unreadable = IconPackExport.recordsUnreadable
        if (rows != null && list.isEmpty()) {
            item(contentType = "empty") {
                if (unreadable) EmptyState(stringResource(R.string.packs_records_unreadable), R.drawable.ic_error, error = true,
                    modifier = Modifier.fillParentMaxHeight())
                else EmptyState(
                    stringResource(R.string.packs_empty), R.drawable.ic_grid_view,
                    supporting = if (!unsupported) null else stringResource(
                        if (home == Launchers.SAMSUNG) R.string.packs_launcher_unsupported_samsung else R.string.packs_launcher_unsupported,
                    ),
                    modifier = Modifier.fillParentMaxHeight(),
                )
            }
        }
        if (unreadable && list.isNotEmpty()) {
            item(contentType = "notice", key = "records") {
                Text(
                    stringResource(R.string.packs_records_unreadable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = Spacing.Space200),
                )
            }
        }
        if (unsupported && list.isNotEmpty()) {
            item(contentType = "notice", key = "unsupported") {
                Text(
                    stringResource(if (home == Launchers.SAMSUNG) R.string.packs_launcher_unsupported_samsung else R.string.packs_launcher_unsupported),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = Spacing.Space200),
                )
            }
        }
        group(null, list.size, key = { list[it].pkg }, id = "packs") { i, shapes ->
            val row = list[i]
            val r = row.record
            val inst = row.installed
            var menu by remember { mutableStateOf(false) }
            // (A failure from before no longer counts once that version is installed, by HomeTint or otherwise.)
            val state = states[row.pkg]?.takeUnless { it is State.Failed && r != null && inst != null && inst.versionCode >= r.versionCode }
            Box {
                SegmentedListItem(
                    onClick = { menu = true },
                    modifier = Modifier.secondaryClick { menu = true },
                    shapes = shapes,
                    colors = segmentedColors(),
                    verticalAlignment = listItemAlignment(),
                    leadingContent = {
                        val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
                        if (inst != null) PreviewImage("pack-app:${row.pkg}:${inst.versionCode}", Spacing.Space700) {
                            runCatching { ctx.packageManager.getApplicationIcon(row.pkg).toBitmap(px, px) }.getOrNull()
                        } else IconRes(R.drawable.ic_grid_view)
                    },
                    supportingContent = {
                        val parts = buildList {
                            if (exporting == row.pkg) add(if (exported > 0) pluralStringResource(R.plurals.icon_count, exported, exported) else stringResource(R.string.pack_project_exporting))
                            else when (state) {
                                State.Building -> add(if (running == row.pkg && IconPackExport.Task.progress > 0) pluralStringResource(R.plurals.icon_count, IconPackExport.Task.progress, IconPackExport.Task.progress) else stringResource(R.string.creating))
                                State.Installing, is State.Confirm -> add(stringResource(R.string.pack_installing))
                                is State.Failed -> add(when {
                                    state.conflict -> stringResource(R.string.pack_conflict)
                                    state.autoBlocker -> stringResource(R.string.pack_auto_blocker)
                                    else -> stringResource(R.string.pack_failed, state.message.ifEmpty { "—" })
                                })
                                else -> {
                                    if (r != null) add(stringResource(R.string.value_detail, stringResource(R.string.pack_version, r.versionCode.toInt()),
                                        pluralStringResource(R.plurals.icon_count, r.icons, r.icons)))
                                    // (Apps here it had no icon for when it was made: theirs are still to find or make.)
                                    if (r != null && r.missing > 0) add(pluralStringResource(R.plurals.pack_missing_apps, r.missing, r.missing))
                                    when {
                                        inst == null -> add(stringResource(R.string.pack_not_installed))
                                        // (Made by the other edition of HomeTint on this phone, which updates it.)
                                        r == null && inst.installer == moe.shiomi.hometint.app.Edition.OTHER -> add(stringResource(
                                            R.string.pack_managed_by,
                                            stringResource(if (moe.shiomi.hometint.app.Edition.MODULE) R.string.edition_noroot else R.string.edition_lsposed),
                                        ))
                                        r == null -> add(stringResource(R.string.pack_unmanaged))
                                        // (Made here with the author's key, which is gone: say how to get it back.)
                                        !inst.ours && r.signer != null -> add(stringResource(R.string.pack_key_missing))
                                        !inst.ours -> add(stringResource(R.string.pack_conflict))
                                        inst.versionCode < r.versionCode -> add(stringResource(R.string.pack_not_installed))
                                        row.libraryGone -> add(stringResource(R.string.pack_library_removed))
                                        row.changed -> add(stringResource(R.string.pack_changed))
                                    }
                                }
                            }
                        }
                        Text(lines(parts))
                    },
                ) { Text(r?.name ?: inst?.label ?: row.pkg) }
                val actions = buildList<Triple<Int, Int, () -> Unit>> {
                    val busy = running != null
                    if (r != null && !busy && !row.libraryGone && (inst == null || inst.ours)) {
                        // Made again from the icons as they are now, as its next version.
                        add(Triple(if (inst == null) R.string.install else R.string.update, R.drawable.ic_refresh) {
                            IconPackExport.Task.export(ctx, r.copy(versionCode = maxOf(r.versionCode, inst?.versionCode ?: 0) + 1))
                        })
                        add(Triple(R.string.edit, R.drawable.ic_edit) { PackEditActivity.open(ctx, r.pkg) })
                    }
                    if (inst != null) {
                        add(Triple(R.string.open, R.drawable.ic_grid_view) { IconPackExport.Installer.open(ctx, row.pkg) })
                        // Its APK, for others to install (checked again before it goes).
                        add(Triple(R.string.pack_share_apk, R.drawable.ic_share) { share(row.pkg) })
                    }
                    if (r != null && !busy && !row.libraryGone) add(Triple(R.string.pack_save_apk, R.drawable.ic_download) { save(row.pkg) })
                    // Its Android project, for stores that take app bundles only (Google Play).
                    if (r != null && !busy && !row.libraryGone && exporting == null) add(Triple(R.string.pack_export_project, R.drawable.ic_code) { exportProject(r) })
                    if (inst != null) {
                        // Whether it is a HomeTint pack as HomeTint makes them (a pack someone shared, too).
                        add(Triple(R.string.pack_verify, R.drawable.ic_check_circle) { verify(row.pkg) })
                        add(Triple(R.string.uninstall, R.drawable.ic_delete) {
                            // (ColorOS keeps its icon style set to a pack that is gone: it is changed first, if the user wants.)
                            if (moe.shiomi.hometint.app.Launchers.chosenOnColorOs(ctx, row.pkg)) uninstallChosen = row.pkg to (r?.name ?: inst.label)
                            else IconPackExport.Installer.uninstall(ctx, row.pkg)
                        })
                    } else if (r != null && !busy) {
                        add(Triple(R.string.delete, R.drawable.ic_delete) {
                            IconPackExport.forget(ctx, row.pkg)
                            states.remove(row.pkg)
                            reload++
                        })
                    }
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

        // What new packs are signed with, and the author's key's menu.
        group(keyHeader, 1, id = "key") { _, shapes ->
            Box {
                SegmentedListItem(
                    onClick = { keyMenu = true },
                    shapes = shapes,
                    colors = segmentedColors(),
                    verticalAlignment = listItemAlignment(),
                    modifier = Modifier.secondaryClick { keyMenu = true },
                    leadingContent = { IconRes(R.drawable.ic_account_circle) },
                    supportingContent = {
                        Text(author?.let { stringResource(R.string.pack_key_author_hint) } ?: stringResource(R.string.pack_key_device))
                    },
                ) { Text(author?.let { stringResource(R.string.pack_key_author, PackKeys.short(it.fingerprint)) } ?: stringResource(R.string.pack_key)) }
                val keyActions = buildList<Triple<Int, Int, () -> Unit>> {
                    if (author != null) add(Triple(R.string.pack_key_export, R.drawable.ic_download) { keyDialog = "export" })
                    if (author == null) add(Triple(R.string.pack_key_generate, R.drawable.ic_add) { keyDialog = "generate" })
                    add(Triple(R.string.pack_key_import, R.drawable.ic_file_open) {
                        pickKey.launch(arrayOf("application/x-pkcs12", "application/octet-stream"))
                    })
                    if (author != null) add(Triple(R.string.pack_key_remove, R.drawable.ic_delete) {
                        UiTasks.scope.launch {
                            val before = withContext(Dispatchers.IO) { PackKeys.remove(app) }
                            say(R.string.pack_key_removed, before, true)
                        }
                    })
                }
                DropdownMenuPopup(expanded = keyMenu, onDismissRequest = { keyMenu = false }) {
                    DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                        keyActions.forEachIndexed { index, (label, icon, run) ->
                            DropdownMenuItem(
                                onClick = {
                                    keyMenu = false
                                    run()
                                },
                                text = { Text(stringResource(label)) },
                                leadingIcon = { Icon(painterResource(icon), contentDescription = null) },
                                shape = MenuDefaults.itemShape(index, keyActions.size).shape,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The name written into a new key's certificate (the author's name, as packs show it). */
@Composable
private fun KeyNameDialog(onDismiss: () -> Unit, onDone: (String) -> Unit) {
    val ctx = LocalContext.current
    val name = rememberTextFieldState(remember { ctx.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE).getString("author", "").orEmpty() })
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pack_key_generate)) },
        text = {
            OutlinedTextField(
                state = name,
                label = { Text(stringResource(R.string.pack_key_name)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(shapes = ButtonDefaults.shapes(), onClick = { onDone(name.text.toString()) }) { Text(stringResource(R.string.pack_key_generate)) }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** A key file's password (twice when it is being set), at least PackKeys.PASSWORD_MIN characters. */
@Composable
private fun PasswordDialog(title: String, twice: Boolean, onDismiss: () -> Unit, onDone: (CharArray) -> Unit) {
    val first = rememberTextFieldState()
    val second = rememberTextFieldState()
    val ok = first.text.length >= PackKeys.PASSWORD_MIN && (!twice || second.text.toString() == first.text.toString())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space100)) {
                OutlinedSecureTextField(
                    state = first,
                    label = { Text(stringResource(R.string.pack_key_password)) },
                    supportingText = if (twice) ({ Text(stringResource(R.string.pack_key_password_rule)) }) else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (twice) OutlinedSecureTextField(
                    state = second,
                    label = { Text(stringResource(R.string.pack_key_password_again)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(shapes = ButtonDefaults.shapes(), enabled = ok, onClick = { onDone(first.text.toString().toCharArray()) }) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}
