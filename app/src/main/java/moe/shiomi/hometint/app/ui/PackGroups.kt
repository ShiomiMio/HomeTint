// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.graphics.drawable.toBitmap
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.data.Convert
import moe.shiomi.hometint.app.data.Exports
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.IconPackExport
import moe.shiomi.hometint.app.data.IconPackExport.Record
import moe.shiomi.hometint.app.data.IconPackExport.State
import moe.shiomi.hometint.app.data.IconPackProject
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.PackAdoption
import moe.shiomi.hometint.app.data.PackGuard
import moe.shiomi.hometint.app.data.PackKeys
import moe.shiomi.hometint.app.data.PendingKeyExport
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.said
import moe.shiomi.hometint.format.bestEffort

/**
 * One row: a pack this phone made (with its record), or one installed without a record here. [changed], [missing]: see
 * IconPackExport.Match. [libraryGone]: a pack of one library that was removed since (it can't be made again). [forHere]: the
 * installed one has icons drawn for this phone's apps (IconPackExport.forHere), so it is made again to be shared.
 */
private class PackRow(val pkg: String, val record: Record?, val installed: IconPackExport.Installed?, val changed: Boolean = false,
                      val missing: Int = record?.missing ?: 0, val libraryGone: Boolean = false, val forHere: Boolean = false) {
    /** Whether its APK can be shared: as installed, or made once more without those icons. */
    val shareable: Boolean get() = installed != null && (!forHere || record != null && !libraryGone && installed.ours)
}

/** How a pack leaves this phone: its APK shared or saved, or its Android project. */
private enum class PassOn { SHARE, SAVE, PROJECT }

/**
 * The icon packs made here (app/data/IconPackExport.kt, IconPackBuild.kt), as groups of the Make page: each an app of its
 * own that launchers using icon packs apply, without root. Made and installed from here, updated when the icons have
 * changed since, opened, removed; and the key they are signed with. [held]: the page's messages, [page] its failures.
 */
@Composable
internal fun rememberPackGroups(page: String, held: String, guided: Boolean = false, headed: Boolean = true): List<LazyListScope.() -> Unit> {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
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
            // (A pack this phone can sign is managed here, whatever became of its record.)
            if (!IconPackExport.recordsUnreadable) PackAdoption.adoptAll(app)
            val records = IconPackExport.records(ctx)
            records.map { r ->
                val inst = IconPackExport.installed(ctx, r.pkg)
                // (One that isn't installed is made again before it is: nothing to compare.)
                val m = if (inst == null) null else IconPackExport.match(ctx, r)
                PackRow(r.pkg, r, inst, m?.changed ?: false, m?.missing ?: r.missing, r.library != null && Store.config.libraries.none { it.id == r.library },
                    inst != null && IconPackExport.forHere(ctx, r.pkg))
            } +
                // A new pack still being installed (or installed, its record not there yet).
                IconPackExport.pending(ctx).filter { p -> records.none { it.pkg == p.pkg } }
                    .map { PackRow(it.pkg, it, IconPackExport.installed(ctx, it.pkg), forHere = IconPackExport.forHere(ctx, it.pkg)) }.let { pending ->
                    // (And one still being made, before it is pending.)
                    pending + drafts.filter { d -> records.none { it.pkg == d.pkg } && pending.none { it.pkg == d.pkg } }.map { PackRow(it.pkg, it, null) }
                } +
                IconPackExport.unmanaged(ctx).filter { p -> records.none { it.pkg == p } }.map { PackRow(it, null, IconPackExport.installed(ctx, it), forHere = IconPackExport.forHere(ctx, it)) }
        }.distinctBy { it.pkg }
    }
    val packsHeader = stringResource(R.string.icon_packs)
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    // Sharing or saving a pack's APK: first a word about applied libraries whose licence may not allow passing it on (the
    // author decides). Third: what is to be done with it.
    var licenceWarning by remember { mutableStateOf<Triple<String, List<String>, PassOn>?>(null) }
    // Uninstalling the pack ColorOS' icon style is set to (its package and name): change the style first?
    var uninstallChosen by remember { mutableStateOf<Pair<String, String>?>(null) }
    fun failed(tag: String, text: Int, e: Throwable?) = Failures.show(Failures.Failure(page, tag, { it.getString(text) }, e?.said()))
    // (Not in the page's scope: making it takes a while, and a page made anew meanwhile, the phone turned, would drop it.)
    fun shareNow(pkg: String) = UiTasks.scope.launch {
        // (Made once more when the one installed has icons drawn for this phone's apps.)
        val local = withContext(Dispatchers.IO) {
            if (IconPackExport.forHere(app, pkg)) (IconPackExport.records(app) + IconPackExport.pending(app)).firstOrNull { it.pkg == pkg } else null
        }
        val uri = if (local != null) suspendCoroutine { go -> IconPackExport.Task.share(app, local) { go.resume(it) } } ?: return@launch
        else withContext(Dispatchers.IO) { runCatching { IconPackExport.shareFile(ctx, pkg) } }.getOrElse {
            // (Not a pack as this HomeTint makes them, and why: as "Verify" says it.)
            when {
                it !is PackGuard.Refused -> failed("share", R.string.export_failed, it)
                it.template -> failed("share", R.string.pack_verify_template, null)
                else -> Failures.show(Failures.Failure(page, "share", { r -> r.getString(R.string.pack_verify_bad, it.why) }))
            }
            return@launch
        }
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
            .putExtra(android.content.Intent.EXTRA_STREAM, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        openOrSay(ctx, page, android.content.Intent.createChooser(send, null))
    }
    fun verify(pkg: String) = scope.launch {
        val v = withContext(Dispatchers.IO) {
            runCatching { moe.shiomi.hometint.app.data.PackGuard.verifyInstalled(ctx, pkg) }
                .getOrElse { moe.shiomi.hometint.app.data.PackGuard.Verdict.Bad(it.message ?: it.toString()) }
        }
        when (v) {
            moe.shiomi.hometint.app.data.PackGuard.Verdict.Clean -> UiTasks.say(held, UiTasks.Message({ it.getString(R.string.pack_verified) }, dismissible = true))
            moe.shiomi.hometint.app.data.PackGuard.Verdict.OtherTemplate ->
                UiTasks.say(held, UiTasks.Message({ it.getString(R.string.pack_verify_template) }, dismissible = true))
            is moe.shiomi.hometint.app.data.PackGuard.Verdict.Bad ->
                Failures.show(Failures.Failure(page, "verify", { it.getString(R.string.pack_verify_bad, v.why) }))
        }
    }
    fun share(pkg: String) = scope.launch {
        val record = rows?.firstOrNull { it.pkg == pkg }?.record
        val risky = withContext(Dispatchers.IO) { IconPackExport.licenceWarnings(record) }
        if (risky.isEmpty()) shareNow(pkg) else licenceWarning = Triple(pkg, risky, PassOn.SHARE)
    }
    // The record of the pack a file was picked for, read again: a page made anew while the file picker was open (the phone
    // turned, dark mode switched) is given the file before it has its rows.
    suspend fun pickedFor(pkg: String?): Record? = IconPackExport.Task.drafts[pkg] ?: withContext(Dispatchers.IO) {
        (IconPackExport.records(app) + IconPackExport.pending(app)).firstOrNull { it.pkg == pkg }
    }
    // A pack's APK saved where the user picks, without installing it: made from the icons as they are now, as its next
    // version (IconPackExport.Task.save), so the pack HomeTint makes after it can update it.
    var apkOf by rememberSaveable { mutableStateOf<String?>(null) }
    val saveApk = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) { uri ->
        val pkg = apkOf
        apkOf = null
        if (uri == null) return@rememberLauncherForActivityResult
        UiTasks.scope.launch {
            val r = pickedFor(pkg)
            if (r != null) return@launch IconPackExport.Task.save(app, r, uri)
            withContext(Dispatchers.IO) { Convert.deleteIfEmpty(app, uri) }
            failed("save", R.string.export_failed, null)
        }
    }
    fun saveNow(pkg: String) {
        val row = rows?.firstOrNull { it.pkg == pkg } ?: return
        val r = row.record ?: return
        apkOf = pkg
        val next = maxOf(r.versionCode, r.savedVersion, row.installed?.versionCode ?: 0) + 1
        openOrSay(page) { saveApk.launch(IconPackExport.apkName(r.name, r.versionName ?: next.toString())) }
    }
    fun save(pkg: String) = scope.launch {
        val record = rows?.firstOrNull { it.pkg == pkg }?.record
        val risky = withContext(Dispatchers.IO) { IconPackExport.licenceWarnings(record) }
        if (risky.isEmpty()) saveNow(pkg) else licenceWarning = Triple(pkg, risky, PassOn.SAVE)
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
        UiTasks.scope.launch {
            val r = pickedFor(pkg)
            if (r != null) {
                val installed = withContext(Dispatchers.IO) { IconPackExport.installed(app, r.pkg) }
                return@launch IconPackProject.start(app, r.copy(versionCode = maxOf(r.versionCode, r.savedVersion, installed?.versionCode ?: 0)), uri)
            }
            withContext(Dispatchers.IO) { Convert.deleteIfEmpty(app, uri) }
            failed("project", R.string.export_failed, null)
        }
    }
    fun exportNow(pkg: String) {
        val r = rows?.firstOrNull { it.pkg == pkg }?.record ?: return
        projectOf = pkg
        openOrSay(page) { saveProject.launch(pkg + "-" + (r.versionName ?: r.versionCode.toString()) + "-project.zip") }
    }
    fun exportProject(r: Record) = scope.launch {
        val risky = withContext(Dispatchers.IO) { IconPackExport.licenceWarnings(r) }
        if (risky.isEmpty()) exportNow(r.pkg) else licenceWarning = Triple(r.pkg, risky, PassOn.PROJECT)
    }
    // The author's signing key (PackKeys): made here, imported from or exported to a .p12 file, removed; each change
    // can be undone from its snackbar.
    val author by produceState<PackKeys.Author?>(null, keyTick) { value = withContext(Dispatchers.IO) { PackKeys.author(ctx) } }
    // (Also one that can't be read: it can still be removed.)
    val keyKept by produceState(false, keyTick) { value = withContext(Dispatchers.IO) { PackKeys.kept(ctx) } }
    // How many packs here are signed with it: without the key they can't be updated any more.
    val signed = author?.let { a -> rows.orEmpty().count { it.record?.signer == a.fingerprint } } ?: 0
    var keyMenu by remember { mutableStateOf(false) }
    var keyDialog by rememberSaveable { mutableStateOf<String?>(null) }
    // (The file picked to import, kept while its password is asked: also across a rotation.)
    var importUri by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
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
        if (ok) say(R.string.pack_apk_saved, null, false) else failed("save", R.string.export_failed, null)
    }
    val finished = IconPackProject.finished.value
    LaunchedEffect(finished) {
        val ok = finished ?: return@LaunchedEffect
        IconPackProject.finished.value = null
        if (ok) say(R.string.pack_project_exported, null, false) else failed("project", R.string.export_failed, null)
    }
    val pickKey = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importUri = uri
            keyDialog = if (signed > 0) "replace" else "import"
        }
    }
    // Exporting the key: the password waits outside the page while the picker is open (PendingKeyExport). A file
    // made without it (the app was closed meanwhile) is deleted again: an empty file must not pass for a backup. (An
    // earlier backup chosen to be written over stays then.)
    val saveKey = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-pkcs12")) { uri ->
        val password = PendingKeyExport.take()
        if (uri == null) {
            password?.fill('\u0000')
            return@rememberLauncherForActivityResult
        }
        UiTasks.scope.launch {
            val ok = withContext(Dispatchers.IO) {
                val written = try {
                    password != null && runCatching { Exports.document(app, uri, 0) { PackKeys.export(app, it, password) } }.isSuccess
                } finally {
                    password?.fill('\u0000')
                }
                if (!written) Convert.deleteIfEmpty(app, uri)
                written
            }
            if (ok) say(R.string.pack_key_exported, null, false) else failed("key", R.string.export_failed, null)
        }
    }
    fun removeKey() = UiTasks.scope.launch {
        val before = withContext(Dispatchers.IO) { PackKeys.remove(app) }
        say(R.string.pack_key_removed, before, true)
    }
    when (val dialog = keyDialog) {
        // Packs are signed with the key about to go: what that means for them, first.
        "remove", "replace" -> AlertDialog(
            onDismissRequest = { keyDialog = null; importUri = null },
            title = { Text(stringResource(if (dialog == "remove") R.string.pack_key_remove else R.string.pack_key_import)) },
            text = { Text(pluralStringResource(R.plurals.pack_key_in_use, signed, signed)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    if (dialog == "remove") {
                        keyDialog = null
                        removeKey()
                    } else keyDialog = "import"
                }) { Text(stringResource(if (dialog == "remove") R.string.pack_key_remove else R.string.pack_key_import)) }
            },
            dismissButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = { keyDialog = null; importUri = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
        "generate" -> KeyNameDialog(onDismiss = { keyDialog = null }) { name ->
            keyDialog = null
            UiTasks.scope.launch {
                val before = withContext(Dispatchers.IO) { PackKeys.stored(app) }
                withContext(Dispatchers.IO) { runCatching { PackKeys.generate(app, name) } }
                    .onSuccess { say(R.string.pack_key_generated, before, before != null) }
                    .onFailure { failed("key", R.string.export_failed, it) }
            }
        }
        "import" -> PasswordDialog(stringResource(R.string.pack_key_import), twice = false, onDismiss = { keyDialog = null; importUri = null }) { password ->
            keyDialog = null
            val uri = importUri
            importUri = null
            if (uri == null) {
                password.fill('\u0000')
                failed("key", R.string.pack_key_import_failed, null)
                return@PasswordDialog
            }
            UiTasks.scope.launch {
                val before = withContext(Dispatchers.IO) { PackKeys.stored(app) }
                val got = withContext(Dispatchers.IO) {
                    try {
                        runCatching { app.contentResolver.openInputStream(uri)?.use { PackKeys.import(app, it, password) } ?: error("no key") }
                    } finally {
                        password.fill('\u0000')
                    }
                }
                got.onSuccess { say(R.string.pack_key_imported, before, true) }.onFailure { failed("key", R.string.pack_key_import_failed, it) }
            }
        }
        "export" -> PasswordDialog(stringResource(R.string.pack_key_export), twice = true, onDismiss = { keyDialog = null }) { password ->
            keyDialog = null
            PendingKeyExport.put(password)
            // (No picker to open: nothing would ask for the password again.)
            runCatching { saveKey.launch("hometint-key.p12") }.onFailure {
                PendingKeyExport.take()?.fill('\u0000')
                failed("key", R.string.page_open_failed, it)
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
                    moe.shiomi.hometint.app.Launchers.packChooser(ctx, moe.shiomi.hometint.core.Keys.LAUNCHER)?.let { openOrSay(ctx, page, it) }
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

    licenceWarning?.let { (pkg, libs, what) ->
        AlertDialog(
            onDismissRequest = { licenceWarning = null },
            title = { Text(stringResource(R.string.pack_licence_title)) },
            // (Listed the way the language lists things: "A, B and C", "A、B和C".)
            text = { Text(stringResource(R.string.pack_licence_body, android.icu.text.ListFormatter.getInstance(resources.configuration.locales[0]).format(libs))) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    licenceWarning = null
                    when (what) {
                        PassOn.SHARE -> shareNow(pkg)
                        PassOn.SAVE -> saveNow(pkg)
                        PassOn.PROJECT -> exportNow(pkg)
                    }
                }) { Text(stringResource(if (what == PassOn.SHARE) R.string.pack_share_anyway else R.string.pack_save_anyway)) }
            },
            dismissButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = { licenceWarning = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
    // A home app that reads no icon packs (Launchers.readsPacks): said, since then a pack does nothing here.
    val home = remember(resumed) { Launchers.home(ctx) }
    // (Asked again on each return: Theme Park may have been installed, vivo's launcher updated.)
    // ([guided]: the page's next step says so already, with the way to one.)
    val unsupported = !guided && remember(resumed, home) { home?.let { !Launchers.readsPacks(ctx, it) } ?: false }
    val getLauncher = rememberLauncherGetter(page)
    // The launcher a pack is applied in from here (the home app, when it reads packs; the pack's own page lists them all).
    val applier by produceState<Launchers.PackLauncher?>(null, resumed) {
        value = withContext(Dispatchers.IO) { runCatching { Launchers.forPacks(ctx).firstOrNull() }.getOrNull() }
    }

    val packs: LazyListScope.() -> Unit = {
        val list = rows.orEmpty()
        // The records of the packs made here can't be read (IconPackExport): none is listed, and making, updating or
        // removing one fails until they can; said instead of "no packs yet", or above the packs installed.
        val unreadable = IconPackExport.recordsUnreadable
        // ([headed] false: the page's next step right above has this header.)
        item(contentType = "header", key = "h:packs") { if (headed) GroupHeader(packsHeader) else Spacer(Modifier.size(Spacing.Space200)) }
        // (A library installed to be made into a pack: its row comes once that is done.)
        val coming = Libraries.Task.running && Libraries.Task.owner == Libraries.Task.OWNER_PACKS
        if (coming) libraryJob()
        if (rows != null && list.isEmpty() && !coming) {
            item(contentType = "empty", key = "packs:empty") {
                if (unreadable) EmptyState(stringResource(R.string.packs_records_unreadable), R.drawable.ic_error, error = true)
                else EmptyState(
                    stringResource(R.string.packs_empty), R.drawable.ic_grid_view,
                    supporting = if (!unsupported) null else stringResource(
                        if (home == Launchers.SAMSUNG) R.string.packs_launcher_unsupported_samsung else R.string.packs_launcher_unsupported,
                    ),
                    action = if (!unsupported) null else ({
                        FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { getLauncher(home == Launchers.SAMSUNG) }) { Text(stringResource(R.string.get_launcher_title)) }
                    }),
                )
            }
        }
        if (unreadable && list.isNotEmpty()) {
            item(contentType = "notice", key = "packs:records") {
                Text(
                    stringResource(R.string.packs_records_unreadable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = Spacing.Space200, end = Spacing.Space200, bottom = Spacing.Space200),
                )
            }
        }
        if (unsupported && list.isNotEmpty()) {
            // (Right under the header, which has its own space below.)
            rows(1, id = "packs:unsupported") { _, shapes ->
                val button = @Composable {
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { getLauncher(home == Launchers.SAMSUNG) }) { Text(stringResource(R.string.get_launcher)) }
                }
                val text = stringResource(if (home == Launchers.SAMSUNG) R.string.packs_launcher_unsupported_samsung else R.string.packs_launcher_unsupported)
                val under = buttonUnder(stringResource(R.string.get_launcher), text)
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
                    leadingContent = { ListIcon(R.drawable.ic_info) },
                    supportingContent = textAndButton(null, button.takeIf { under }),
                    trailingContent = button.takeIf { !under },
                ) {
                    Text(text, style = MaterialTheme.typography.bodyMedium)
                }
            }
            item(contentType = "gap") { Spacer(Modifier.size(Spacing.Space200)) }
        }
        rows(list.size, key = { list[it].pkg }, id = "packs") { i, shapes ->
            val row = list[i]
            val r = row.record
            val inst = row.installed
            var menu by remember { mutableStateOf(false) }
            // (A failure from before no longer counts once that version is installed, by HomeTint or otherwise.)
            val state = states[row.pkg]?.takeUnless { it is State.Failed && inst != null &&
                (inst.versionCode >= it.version || r != null && (inst.versionCode > r.versionCode || r.neverInstalled)) }
            Box {
                SegmentedListItem(
                    onClick = { menu = true },
                    modifier = Modifier.secondaryClick { menu = true },
                    shapes = shapes,
                    colors = segmentedColors(),
                    verticalAlignment = listItemAlignment(),
                    // (Being made: given up here, the version installed stays.)
                    trailingContent = if (state == State.Building && running == row.pkg) ({
                        TooltipIconButton(R.drawable.ic_close, stringResource(android.R.string.cancel)) { IconPackExport.Task.cancel() }
                    }) else null,
                    leadingContent = {
                        val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
                        if (inst != null) PreviewImage("pack-app:${row.pkg}:${inst.versionCode}", Spacing.Space700) {
                            runCatching { ctx.packageManager.getApplicationIcon(row.pkg).toBitmap(px, px) }.getOrNull()
                        } else PictureIcon(R.drawable.ic_grid_view)
                    },
                    supportingContent = {
                        if (exporting == row.pkg) {
                            MakingProgress(exported, IconPackProject.total.intValue, stringResource(R.string.pack_project_exporting))
                            return@SegmentedListItem
                        }
                        if (state == State.Building && running == row.pkg) {
                            MakingProgress(IconPackExport.Task.progress, IconPackExport.Task.total, stringResource(R.string.creating))
                            return@SegmentedListItem
                        }
                        val parts = buildList {
                            when (state) {
                                State.Building -> add(stringResource(R.string.creating))
                                State.Installing, is State.Confirm -> add(stringResource(R.string.pack_installing))
                                is State.Failed -> add(failedText(state))
                                else -> {
                                    if (r != null) add(stringResource(R.string.value_detail, stringResource(R.string.pack_version, r.versionCode.toInt()),
                                        pluralStringResource(R.plurals.icon_count, r.icons, r.icons)))
                                    // (Apps here it has no icon for: theirs are still to find or make.)
                                    if (r != null && row.missing > 0) add(pluralStringResource(R.plurals.pack_missing_apps, row.missing, row.missing))
                                    when {
                                        inst == null -> add(stringResource(R.string.pack_not_installed))
                                        // (Made by the other edition of HomeTint on this phone, which updates it.)
                                        r == null && inst.installer == moe.shiomi.hometint.app.Edition.OTHER -> add(stringResource(
                                            R.string.pack_managed_by,
                                            stringResource(if (moe.shiomi.hometint.app.Edition.MODULE) R.string.edition_noroot else R.string.edition_lsposed),
                                        ))
                                        // (Signed with a key of this phone, but its record can't be made again: PackAdoption.)
                                        r == null -> add(stringResource(if (inst.ours) R.string.pack_library_removed else R.string.pack_unmanaged))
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
                        // (The last one says most: what there is to do, else its version.)
                        parts.lastOrNull()?.let { Text(it) }
                    },
                ) { Text(r?.name ?: inst?.label ?: row.pkg) }
                // (A pack set in ColorOS' icon style already has nothing to apply.)
                val apply = applier?.takeIf { inst != null && menu && !Launchers.chosenOnColorOs(ctx, row.pkg) }
                val actions = buildList<Triple<Int, Int, () -> Unit>> {
                    val busy = running != null
                    if (apply != null) add(Triple(R.string.guide_apply, R.drawable.ic_check) {
                        if (openOrSay(ctx, page, apply.open(row.pkg))) UiPrefs.setGuideDone(ctx)
                    })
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
                        if (row.shareable) add(Triple(R.string.pack_share_apk, R.drawable.ic_share) { share(row.pkg) })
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
                                text = { Text(if (label == R.string.guide_apply) stringResource(label, apply?.label.orEmpty()) else stringResource(label)) },
                                leadingIcon = { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(MenuDefaults.LeadingIconSize)) },
                                shape = MenuDefaults.itemShape(index, actions.size).shape,
                            )
                        }
                    }
                }
            }
        }

    }
    // What new packs are signed with, and the author's key's menu.
    val key: LazyListScope.() -> Unit = {
        group(null, 1, id = "key") { _, shapes ->
            Box {
                SegmentedListItem(
                    onClick = { keyMenu = true },
                    shapes = shapes,
                    colors = segmentedColors(),
                    verticalAlignment = listItemAlignment(),
                    modifier = Modifier.secondaryClick { keyMenu = true },
                    leadingContent = { ListIcon(R.drawable.ic_account_circle) },
                    supportingContent = {
                        Text(stringResource(when {
                            author != null -> R.string.pack_key_author_hint
                            keyKept -> R.string.pack_key_unreadable
                            else -> R.string.pack_key_device
                        }))
                    },
                ) { Text(author?.let { stringResource(R.string.pack_key_author, PackKeys.short(it.fingerprint)) } ?: stringResource(R.string.pack_key)) }
                val keyActions = buildList<Triple<Int, Int, () -> Unit>> {
                    if (author != null) add(Triple(R.string.pack_key_export, R.drawable.ic_download) { keyDialog = "export" })
                    if (author == null) add(Triple(R.string.pack_key_generate, R.drawable.ic_add) { keyDialog = "generate" })
                    add(Triple(R.string.pack_key_import, R.drawable.ic_file_open) {
                        openOrSay(page) { pickKey.launch(arrayOf("application/x-pkcs12", "application/octet-stream")) }
                    })
                    if (author != null || keyKept) add(Triple(R.string.pack_key_remove, R.drawable.ic_delete) {
                        if (signed > 0) keyDialog = "remove" else removeKey()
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
                                leadingIcon = { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(MenuDefaults.LeadingIconSize)) },
                                shape = MenuDefaults.itemShape(index, keyActions.size).shape,
                            )
                        }
                    }
                }
            }
        }
    }
    return listOf(packs, key)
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

/** A key file's password: twice and at least PackKeys.PASSWORD_MIN characters when it is being set, else whatever the file has. */
@Composable
private fun PasswordDialog(title: String, twice: Boolean, onDismiss: () -> Unit, onDone: (CharArray) -> Unit) {
    val first = rememberTextFieldState()
    val second = rememberTextFieldState()
    val ok = if (twice) first.text.length >= PackKeys.PASSWORD_MIN && second.text.toString() == first.text.toString() else first.text.isNotEmpty()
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

/** The libraries and themes being written to a file or for sharing: which, and how far each is. */
internal fun LazyListScope.exports() {
    val running = Exports.running().filter { it.second != BACKUP_EXPORT }
    group(null, running.size, key = { running[it].first }, id = "exports") { i, shapes ->
        val (_, id, fraction) = running[i]
        val label = stringResource(R.string.exporting)
        SegmentedListItem(
            verticalAlignment = listItemAlignment(),
            shapes = shapes,
            colors = segmentedColors(),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            leadingContent = { ListIcon(R.drawable.ic_download) },
            overlineContent = { Text(label) },
            supportingContent = { FractionProgress(fraction, label) },
        ) { Text(Store.config.libraries.firstOrNull { it.id == id }?.title(LocalConfiguration.current.locales[0]) ?: label) }
    }
}

/** What a backup being saved is under [Exports.running]. */
internal const val BACKUP_EXPORT = "backup"

/** A share done, 0 to 1 (negative: not known), as a bar under a row's text; [label] says what it is of. */
@Composable
internal fun FractionProgress(fraction: Float, label: String) {
    val bar = Modifier.fillMaxWidth().padding(top = Spacing.Space200).semantics { contentDescription = label }
    if (fraction < 0f) LinearWavyProgressIndicator(bar) else LinearWavyProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, modifier = bar)
}

/** How far making something is (m3 progress indicators: wavy, with a share once the total is known). */
@Composable
internal fun MakingProgress(done: Int, total: Int, text: String?) {
    Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space100)) {
        (if (total > 0) stringResource(R.string.progress_count, done, total) else text)?.let { Text(it) }
        val whole = Modifier.fillMaxWidth()
        if (total > 0) LinearWavyProgressIndicator(progress = { (done.toFloat() / total).coerceIn(0f, 1f) }, modifier = whole)
        else LinearWavyProgressIndicator(modifier = whole)
    }
}

/** The pack the pages' failure "pack" is about. */
private var failedPack by mutableStateOf<String?>(null)

/**
 * What the installs of packs need from the page in front, whichever shows (the start page, the Make page): the system's
 * confirmations (and its own screens about a refusal) started, installs left unfinished taken up again, and what went
 * wrong with a pack said on [page].
 */
@Composable
internal fun PackInstalls(page: String) {
    val ctx = LocalContext.current
    val resumed = LocalResumeCount.current
    val states = IconPackExport.Task.states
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
        states.entries.map { it.key to it.value }.forEach { (pkg, s) ->
            val explain = (s as? State.Failed)?.explain ?: return@forEach
            states[pkg] = s.copy(explain = null)
            bestEffort { ctx.startActivity(explain.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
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
    // A pack that couldn't be made or installed: the page says it, unless a row on it does.
    val failed = IconPackExport.Task.failed
    LaunchedEffect(failed) {
        val f = failed ?: return@LaunchedEffect
        IconPackExport.Task.failed = null
        if (f.row && page != Failures.START) return@LaunchedEffect
        failedPack = f.pkg
        // (Samsung's Auto Blocker: the page says where to turn it off.)
        Failures.show(Failures.Failure(page, "pack", {
            if (f.autoBlocker) it.getString(R.string.pack_auto_blocker) else it.getString(R.string.pack_failed, f.why.lineSequence().first())
        }, f.why))
    }
    // (Installed after all: no longer said.)
    val mended = failedPack?.let { states[it] } == State.Done
    LaunchedEffect(mended) {
        if (!mended) return@LaunchedEffect
        listOf(Failures.START, Failures.MAKE).forEach { Failures.clear(it, "pack") }
        failedPack = null
    }
}

/** The icon pack the home screen's icons are in (the no-root edition): the newest one made here that is installed. */
internal class CurrentPack(
    val record: Record, val icon: Long, val changed: Boolean, val missing: Int, val inUse: Boolean, val launcher: Launchers.PackLauncher?,
)

/** See [CurrentPack]; read again when a pack or the icons change, and on each return ([resumed]). */
@Composable
internal fun rememberCurrentPack(resumed: Int): CurrentPack? {
    val ctx = LocalContext.current
    val tick = Store.tick.intValue
    val made = IconPackExport.recordsTick.intValue
    val running = IconPackExport.Task.running
    val pack by produceState<CurrentPack?>(null, tick, made, running, resumed) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val (r, inst) = IconPackExport.records(ctx).sortedByDescending { it.at }
                    .firstNotNullOfOrNull { r -> IconPackExport.installed(ctx, r.pkg)?.let { r to it } } ?: return@runCatching null
                if (!Edition.MODULE) UiPrefs.setShowsColor(ctx, r.style == IconPackExport.Style.COLOR)
                val gone = r.library != null && Store.config.libraries.none { it.id == r.library }
                val m = IconPackExport.match(ctx, r)
                CurrentPack(r, inst.versionCode, inst.ours && !gone && m.changed, m.missing,
                    Launchers.chosenOnColorOs(ctx, r.pkg), Launchers.forPacks(ctx).firstOrNull())
            }.getOrNull()
        }
    }
    return pack
}

/** Why a pack wasn't made or installed. */
@Composable
private fun failedText(f: State.Failed): String = when {
    f.conflict -> stringResource(R.string.pack_conflict)
    f.autoBlocker -> stringResource(R.string.pack_auto_blocker)
    else -> stringResource(R.string.pack_failed, f.message.ifEmpty { "—" })
}

/**
 * [p]'s rows in the group of Home: the pack, then what else there is to do about it, a row each, where there is anything.
 * [applies]: the way to choosing it in the launcher is offered (no guide on the page does).
 */
internal fun packRows(p: CurrentPack, applies: Boolean): List<String> = listOfNotNull(
    "pack",
    "apply".takeIf { applies && !p.inUse && p.launcher != null },
    // (A pack of one library has gaps of its own, which App icons doesn't show. Once the icons changed, App icons shows
    // the gaps there are now, no longer this pack's.)
    "missing".takeIf { p.missing > 0 && !p.changed && p.record.library == null },
)

/** One of [packRows]. */
@Composable
internal fun PackRow(row: String, p: CurrentPack, shapes: ListItemShapes, onMissing: () -> Unit, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    when (row) {
        "apply" -> p.launcher?.let { l ->
            NavItem(R.drawable.ic_home, stringResource(R.string.guide_apply, l.appLabel), null, shapes, slot = Spacing.Space700) { openOrSay(ctx, Failures.START, l.open(p.record.pkg)) }
        }
        "missing" -> NavItem(R.drawable.ic_rule, pluralStringResource(R.plurals.pack_missing_apps, p.missing, p.missing), null, shapes, slot = Spacing.Space700, onClick = onMissing)
        else -> CurrentPackItem(p, shapes, onOpen)
    }
}

@Composable
private fun CurrentPackItem(p: CurrentPack, shapes: ListItemShapes, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val r = p.record
    val state = IconPackExport.Task.states[r.pkg]
    val making = state == State.Building && IconPackExport.Task.running == r.pkg
    val busy = making || state == State.Building || state == State.Installing || state is State.Confirm
    // (What there is to do first.)
    val said = when {
        busy -> stringResource(R.string.pack_installing)
        state is State.Failed && p.icon < state.version -> failedText(state)
        p.changed -> stringResource(R.string.pack_changed)
        p.inUse -> stringResource(R.string.in_use)
        else -> null
    }
    val update: (@Composable () -> Unit)? = if (!p.changed || busy) null else ({
        FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = {
            IconPackExport.Task.export(ctx, r.copy(versionCode = maxOf(r.versionCode, p.icon) + 1))
        }) { Text(stringResource(R.string.update)) }
    })
    val under = buttonUnder(stringResource(R.string.update), said)
    SegmentedListItem(
        onClick = onOpen,
        shapes = shapes,
        colors = segmentedColors(),
        verticalAlignment = listItemAlignment(),
        leadingContent = {
            val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
            PreviewImage("pack-app:${r.pkg}:${p.icon}", Spacing.Space700) {
                runCatching { ctx.packageManager.getApplicationIcon(r.pkg).toBitmap(px, px) }.getOrNull()
            }
        },
        trailingContent = if (making) ({
            TooltipIconButton(R.drawable.ic_close, stringResource(android.R.string.cancel)) { IconPackExport.Task.cancel() }
        }) else update.takeIf { !under },
        supportingContent = if (making) ({
            MakingProgress(IconPackExport.Task.progress, IconPackExport.Task.total, stringResource(R.string.creating))
        }) else textAndButton(said, update.takeIf { under }),
    ) { Text(r.name) }
}
