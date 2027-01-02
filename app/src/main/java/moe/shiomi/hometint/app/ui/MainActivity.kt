// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.net.toUri
import io.github.libxposed.service.HookedTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.BuildConfig
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.AppUpdates
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.LauncherBridge
import moe.shiomi.hometint.app.LauncherControl
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.app.LogExport
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.Xposed
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.HyperOsIcons
import moe.shiomi.hometint.app.data.IconPackExport
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.LibraryUpdates
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.said
import moe.shiomi.hometint.format.bestEffort

/**
 * The app's top-level pages ([Tab]): the start page, the libraries here, the community's, and what is made of them. On
 * large screens it is the list pane, with the page opened from it beside it (see [Embedding]).
 */
class MainActivity : ComposeActivity() {
    /** The tab another page or app asked for, taken once. */
    private val asked = mutableStateOf<Tab?>(null)

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        if (savedInstanceState == null) asked.value = tabOf(intent)
        super.onCreate(savedInstanceState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        tabOf(intent)?.let { asked.value = it }
    }

    /** (An exported icon pack's "Manage in HomeTint" asks for "icon_packs"; the extra only picks a page.) */
    private fun tabOf(i: Intent?): Tab? = when (val name = i?.getStringExtra(EXTRA_OPEN)) {
        null -> null
        "icon_packs" -> Tab.MAKE
        else -> Tab.entries.firstOrNull { it.name == name }
    }

    @Composable
    override fun Content() {
        var tab by rememberSaveable { mutableStateOf(asked.value ?: Tab.HOME) }
        val task = LocalTaskId.current
        val wanted = asked.value ?: requests[task]
        LaunchedEffect(wanted) {
            if (wanted != null) tab = wanted
            asked.value = null
            requests.remove(task)
        }
        // (The community libraries can be switched off, also while they show.)
        val tabs = Tab.entries.filter { it != Tab.COMMUNITY || CommunityFeature.enabled }
        val shown = tab.takeIf { it in tabs } ?: Tab.HOME
        val nav = remember {
            object : Nav {
                override val back = null
                override fun open(d: Dest) {
                    d.tab?.let { tab = it } ?: startActivity(d.intent(this@MainActivity))
                }
            }
        }
        // Back from another top-level page goes to the start page first (m3 navigation bar). Before the pages' own
        // handlers, which come first (an open menu or search).
        BackHandler(shown != Tab.HOME) { tab = Tab.HOME }
        val resumed = LocalResumeCount.current
        LaunchedEffect(resumed) { CommunityNews.check(applicationContext) }
        TabFrame(shown, tabs, { tab = it }, news = { it == Tab.COMMUNITY && it != shown && CommunityNews.unseen }) { t ->
            when (t) {
                Tab.HOME -> HomeScreen(nav)
                Tab.LIBRARIES -> LibraryScreen(nav)
                Tab.COMMUNITY -> CommunityScreen(nav)
                Tab.MAKE -> MakeScreen(nav)
            }
        }
    }

    companion object {
        const val EXTRA_OPEN = "moe.shiomi.hometint.extra.OPEN"

        /** The start page at [tab]: the one open in this task, else a new one. */
        fun tab(ctx: Context, tab: Tab): Intent = Intent(ctx, MainActivity::class.java).putExtra(EXTRA_OPEN, tab.name)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** Tabs asked for by the page beside the start page, by task: that page stays open. */
        internal val requests = mutableStateMapOf<Int, Tab>()
    }
}

/** HIDDEN: no card (the LSPosed edition without LSPosed, once its hint is dismissed). */
private enum class Tone { CHECKING, GOOD, WARN, BAD, HIDDEN }
private enum class StatusAction(val label: Int) {
    REARM(R.string.rearm), SCOPE(R.string.status_scope_action), RESTART(R.string.restart_launcher), ICON_STYLE(R.string.open),
    THEMED_ON(R.string.turn_on), EXPORT_LOG(R.string.export_log),
    SYSTEM_SCOPE(R.string.status_scope_action), RESTART_PHONE(R.string.restart_phone),
    SYSTEM_ON(R.string.turn_on), SYSTEM_APPLY(R.string.apply), MOVE(R.string.move_to_noroot), GET(R.string.get_noroot), NOT_AGAIN(R.string.dont_show_again),
}
/** [more]: a second, lesser action beside [action] (a text button). [launcher]: its name, where [title] has it. */
private class Status(
    val tone: Tone, val title: Int, val body: String?, val action: StatusAction?, val more: StatusAction? = null, val launcher: String? = null,
) {
    /** The module is in the launcher: whatever else it says, not that LSPosed or the launcher's tick in it is missing. */
    val loaded get() = tone != Tone.CHECKING && tone != Tone.HIDDEN && action != StatusAction.SCOPE && more != StatusAction.NOT_AGAIN

    /** The failures (their tags) of this card's buttons that are over: the module is loaded and asks for that no more. */
    val settled get() = if (!loaded) emptyList() else listOfNotNull(
        "scope".takeIf { action != StatusAction.SYSTEM_SCOPE },
        "rearm".takeIf { action != StatusAction.REARM },
        "themed".takeIf { action != StatusAction.THEMED_ON },
    )
}

/**
 * How HomeTint is doing and what needs doing, then this phone's icons and how they look; beside a page (large screens),
 * that page's row shows as selected.
 */
@Composable
internal fun HomeScreen(nav: Nav) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val tick = Store.tick.intValue
    val xTick = if (Edition.MODULE) Xposed.tick.intValue else 0
    val resumed = LocalResumeCount.current
    // Until the service answers: the last active state (cached), else "checking"; never a red "inactive" first.
    val cached = remember { UiPrefs.lastActive(ctx)?.let { Status(Tone.GOOD, R.string.status_active, it, null) } }
    var hintTick by remember { mutableIntStateOf(0) }
    OpensOtherEdition()
    var askRestart by rememberSaveable { mutableStateOf(false) }
    // (HyperOS: the icons are written after the page shows, which takes seconds; how that went changes the card.)
    val systemProblem = HyperOsIcons.problem
    val status by produceState(cached, tick, xTick, resumed, localeKey(), hintTick, systemProblem) {
        val now = withContext(Dispatchers.IO) { status(ctx) } ?: return@produceState
        value = now
        // (What a button of the card couldn't do is done meanwhile, in LSPosed or the system's settings: no longer said.)
        now.settled.forEach { Failures.clear(Failures.START, it) }
        forgetFailedRestart(Failures.START)
    }
    val snackbar = remember { SnackbarHostState() }
    // Messages with an Undo, held outside the page so a rotation keeps them (UiTasks); the hint's Undo is the page's.
    val held = heldKey("start")
    HeldMessages(held, snackbar) { m ->
        if (m.tag == TAG_HINT) {
            UiPrefs.setMoveHint(ctx, true)
            hintTick++
        }
    }
    val scope = rememberCoroutineScope()
    val c = Store.config
    val requestedText = stringResource(R.string.scope_requested)
    val loggedText = stringResource(R.string.log_exported)
    val exportFailedText = stringResource(R.string.export_failed)
    // (The logs from the card when HomeTint itself failed in the launcher: what the developer needs.)
    val exportLog = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")?.use { LogExport.write(ctx, it) } ?: error("no stream") }.isSuccess
            }
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(if (ok) loggedText else exportFailedText)
        }
    }

    fun act(a: StatusAction) {
        when (a) {
            StatusAction.REARM -> {
                Failures.clear(Failures.START, "rearm")
                Store.rearmGuard { problem ->
                    if (problem != null) Failures.show(Failures.Failure(Failures.START, "rearm", { it.getString(R.string.rearm_failed) }, problem, R.string.retry) { act(a) })
                }
                // The launcher re-arms and installs the hooks live; ask again once it has.
                askAgain(1500)
            }
            StatusAction.SCOPE, StatusAction.SYSTEM_SCOPE -> {
                // Requested: LSPosed asks the user (a notification); a failure says why and where to tick it.
                Failures.clear(Failures.START, "scope")
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(requestedText)
                }
                val done = { failure: String? ->
                    Xposed.changed()
                    scope.launch { snackbar.currentSnackbarData?.dismiss() }
                    val launcher = Launchers.label(ctx)
                    if (failure != null) Failures.show(Failures.Failure(Failures.START, "scope", {
                        if (a == StatusAction.SYSTEM_SCOPE) it.getString(R.string.system_icons_no_scope)
                        else it.getString(R.string.scope_failed, failure.ifBlank { "—" }, launcher)
                    }, failure, R.string.retry) { act(a) })
                }
                if (a == StatusAction.SCOPE) Xposed.requestScope(done = done) else HyperOsIcons.requestScope(done)
            }
            StatusAction.SYSTEM_ON -> {
                Store.update { it.copy(systemIcons = true) }
                if (!HyperOsIcons.scoped()) act(StatusAction.SYSTEM_SCOPE)
            }
            StatusAction.SYSTEM_APPLY -> HyperOsIcons.replaceTheme(ctx)
            StatusAction.RESTART_PHONE -> askRestart = true
            StatusAction.ICON_STYLE -> Launchers.stylePicker(ctx)?.let { openOrSay(ctx, Failures.START, it) }
            StatusAction.EXPORT_LOG -> openOrSay(Failures.START) { exportLog.launch(LogExport.fileName()) }
            StatusAction.THEMED_ON -> themedOn(ctx.applicationContext)
            // Settings move over to the no-root edition as a backup it restores (with Undo there).
            // (The button is a loading indicator while the backup is written, as an update's is.)
            StatusAction.MOVE -> if (!MoveOver.running) {
                snackbar.currentSnackbarData?.dismiss()
                moveSettings(ctx.applicationContext)
            }
            StatusAction.GET -> openOrSay(ctx, Failures.START, Intent(Intent.ACTION_VIEW, (BuildConfig.REPO_URL + "/releases").toUri()))
            StatusAction.NOT_AGAIN -> {
                UiPrefs.setMoveHint(ctx, false)
                hintTick++
                UiTasks.say(held, UiTasks.Message({ it.getString(R.string.hint_hidden) }, action = R.string.undo, tag = TAG_HINT, long = false))
            }
            StatusAction.RESTART -> restartLauncher(ctx, Failures.START, held)
        }
    }

    val oplus = remember { moe.shiomi.hometint.app.Launchers.isOplus(ctx) }
    val stageNames = c.chain.filter { it.enabled && (oplus || it.stage != moe.shiomi.hometint.core.Rules.Stage.SYSTEM) }.map { Labels.stage(ctx, it.stage) }
    val iconsHeader = stringResource(R.string.section_icons)
    val rulesSummary = if (c.rules.isEmpty()) null else pluralStringResource(R.plurals.custom_count, c.rules.size, c.rules.size)
    // Settings moved here from the other edition, still installed: offered to uninstall, with what that means for the
    // packs it made (they stay its own: signed with its key, only it can update them).
    var movedTick by remember { mutableIntStateOf(0) }
    val movedFrom by produceState<Int?>(null, resumed, movedTick) {
        value = withContext(Dispatchers.IO) {
            val from = UiPrefs.movedFrom(ctx) ?: return@withContext null
            if (from != Edition.OTHER || runCatching { ctx.packageManager.getPackageInfo(from, 0) }.isFailure) {
                UiPrefs.setMovedFrom(ctx, null)
                return@withContext null
            }
            moe.shiomi.hometint.app.data.IconPackExport.unmanaged(ctx)
                .count { moe.shiomi.hometint.app.data.IconPackExport.installed(ctx, it)?.installer == from }
        }
    }
    val guide = rememberGuide(nav, Failures.START, xTick)

    // Library updates (new versions, changes in libraries a library made here took icons from, updates installed by
    // themselves): shown here and on the libraries page, never as notifications.
    val notices = rememberLibraryNotices(Libraries.Task.OWNER_START, held)
    val done = Libraries.Task.finished?.takeIf { it.owner == Libraries.Task.OWNER_START }
    LaunchedEffect(done) {
        if (done == null) return@LaunchedEffect
        val name = Store.config.libraries.firstOrNull { it.id == done.replace }?.title(resources.configuration.locales[0])
        done.result.onSuccess { ref ->
            val title = ref.title(resources.configuration.locales[0])
            val before = Libraries.Task.freshUndo()
            val text = if (ref.version.isNotEmpty()) resources.getString(R.string.library_updated_to, title, ref.version)
            else resources.getString(R.string.library_updated, title)
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar(text, actionLabel = if (before != null) resources.getString(R.string.undo) else null, duration = SnackbarDuration.Long)
            if (before == null || Libraries.Task.undo === before) Libraries.Task.undo = null
            if (r == SnackbarResult.ActionPerformed && before != null) undoUpdate(held, before)
        }.onFailure { e ->
            snackbar.showSnackbar(if (e is Libraries.TooLargeException) resources.getString(R.string.import_too_large)
                else resources.getString(R.string.library_update_failed, name.orEmpty()), withDismissAction = true, duration = SnackbarDuration.Long)
        }
        if (Libraries.Task.finished === done) Libraries.Task.finished = null
    }
    val listing = LocalPane.current == Embedding.Pane.LIST
    val task = LocalTaskId.current
    fun sel(d: Dest): Boolean? = if (listing) Embedding.isOpen(task, d.key) else null

    // What is wrong with the saved settings (Store), as one notice, the most serious first. Settings that couldn't be
    // read are restored from a backup (Settings restores it, with Undo).
    val problem = Store.problem
    val saveFailed = Store.saveFailed
    val unreadable = remember(tick, resumed) {
        Store.unreadableLibraries.mapNotNull { id -> Store.config.libraries.firstOrNull { it.id == id }?.title(resources.configuration.locales[0]) }
    }
    val restorePick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) openOrSay(ctx, Failures.START, SettingsActivity.restore(ctx, uri))
    }
    val trouble = when {
        problem == Store.Problem.UNREADABLE -> Trouble(R.string.settings_unreadable_title, stringResource(R.string.settings_unreadable_body), true) {
            openOrSay(Failures.START) { restorePick.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
        }
        saveFailed -> Trouble(R.string.settings_save_failed_title, stringResource(R.string.settings_save_failed_body), true)
        unreadable.isNotEmpty() -> Trouble(R.string.libraries_unreadable_title, stringResource(R.string.libraries_unreadable_body,
            android.icu.text.ListFormatter.getInstance(resources.configuration.locales[0]).format(unreadable)), true)
        problem == Store.Problem.FROM_PREVIOUS -> Trouble(R.string.settings_previous_title, stringResource(R.string.settings_previous_body), false,
            dismiss = { Store.dismissProblem() })
        else -> null
    }

    // Asks GitHub for a newer version once a day, when the start page shows (switched off in Settings).
    LaunchedEffect(resumed) { AppUpdates.checkIfDue(ctx) }
    // What failed in the background since HomeTint was last open: said until it is closed, or works.
    val failTick = Failures.tick.intValue
    val kept by produceState(emptyList<Failures.Kept>(), failTick, resumed) { value = withContext(Dispatchers.IO) { Failures.kept(ctx) } }
    // The no-root edition's icons are in its packs: the newest one, whether it is behind, and where it is applied.
    PackInstalls(Failures.START)
    val pack = if (Edition.MODULE) null else rememberCurrentPack(resumed)
    // (The module alone, with nothing to use yet: the way to icons made by people. Shown until used or closed; on HyperOS
    // beside the switch that puts them on the phone.)
    val firstUse = Edition.MODULE && c.libraries.isEmpty() && (status?.tone == Tone.GOOD || status?.action == StatusAction.SYSTEM_ON) && !UiPrefs.guideLibraryDone
    LaunchedEffect(c.libraries.isEmpty()) { if (c.libraries.isNotEmpty() && !UiPrefs.guideLibraryDone) UiPrefs.setGuideLibraryDone(ctx) }
    val guideTitle = stringResource(R.string.guide_header)
    val packHeader = stringResource(R.string.icon_packs)
    val previews by rememberPreviewData()
    val familiar = rememberFamiliar(previews)
    val dark = isDark()
    if (askRestart) RestartPhoneDialog(Failures.START) { askRestart = false }
    Page(
        title = stringResource(R.string.app_name), onBack = null, large = true, snackbar = snackbar, failures = Failures.START,
        actions = {
            // (Restarting the launcher: here while nothing asks for it, else on the card, with why.)
            val s = status
            val asked = s != null && (s.action == StatusAction.RESTART || s.more == StatusAction.RESTART)
            if (Edition.MODULE && LauncherControl.offered(s?.loaded == true, asked, hyperOnly(ctx), c.systemIcons)) RestartButton(Failures.START, held)
            TooltipIconButton(R.drawable.ic_settings, stringResource(R.string.settings), TooltipAnchorPosition.Below) { nav.open(Dest.Settings) }
        },
    ) {
        kept.forEach { k ->
            group(null, 1, id = "kept:" + k.tag) { _, shapes ->
                val action = when (k.job) {
                    // (What a file or the create page was needed for can't be tried again from here.)
                    Failures.Job.CUT_OFF -> null
                    // (Tried again by itself; mended on its page, where another folder is chosen.)
                    Failures.Job.BACKUP -> R.string.open
                    else -> R.string.retry
                }
                FailureItem(stringResource(k.job.text, k.name), k.detail, action, shapes, onAction = {
                    if (k.job == Failures.Job.BACKUP) nav.open(Dest.SettingsPage(SettingsSection.BACKUP)) else {
                        Failures.solved(ctx, k.job, k.id)
                        retry(ctx.applicationContext, k)
                    }
                }) { Failures.solved(ctx, k.job, k.id) }
            }
        }
        trouble?.let { t -> group(null, 1, id = "trouble") { _, shapes -> TroubleItem(t, shapes) } }
        Store.publishProblem?.let { p ->
            group(null, 1, id = "publish") { _, shapes ->
                FailureItem(stringResource(R.string.publish_failed), p, R.string.retry, shapes, onAction = { Store.retryPublish() }) { Store.dismissPublishProblem() }
            }
        }
        // Until the first answer: a checking row in the list colours (as NavTint), so the menu doesn't jump. (The no-root
        // edition has no module to report on.)
        if (Edition.MODULE && status?.tone != Tone.HIDDEN) {
            group(null, 1) { _, shapes ->
                StatusItem(status ?: Status(Tone.CHECKING, R.string.status_checking, null, null), shapes,
                    busy = if (MoveOver.running) StatusAction.MOVE else if (launcherRestarting) StatusAction.RESTART else null) { act(it) }
            }
        }
        movedFrom?.let { packs ->
            group(null, 1, id = "moved") { _, shapes ->
                MovedItem(packs, shapes, onUninstall = {
                    openOrSay(ctx, Failures.START, Intent(Intent.ACTION_DELETE, "package:${Edition.OTHER}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) {
                    UiPrefs.setMovedFrom(ctx, null)
                    movedTick++
                }
            }
        }
        // A newer version of HomeTint (found by the daily check or in Settings): its page, with what changed.
        AppUpdates.found?.let { r ->
            group(null, 1, id = "app_update") { _, shapes ->
                val button = @Composable {
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { UpdateActivity.open(ctx) }) { Text(stringResource(R.string.update)) }
                }
                val under = buttonUnder(stringResource(R.string.update), stringResource(R.string.app_update_found, r.version))
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    shapes = shapes,
                    colors = segmentedColors(),
                    leadingContent = { ListIcon(R.drawable.ic_download) },
                    supportingContent = textAndButton(if (r.test) stringResource(R.string.app_update_test_version) else null, button.takeIf { under }),
                    trailingContent = button.takeIf { !under },
                ) { Text(stringResource(R.string.app_update_found, r.version)) }
            }
        }
        guide.show(this)
        if (firstUse) group(guideTitle.takeIf { guide.next == null || guide.next is Guide.Repick }, 1, id = "first") { _, shapes ->
            FirstUseItem(shapes, onAdd = { nav.open(Dest.AddLibrary) }, onBrowse = if (CommunityFeature.enabled) ({ nav.open(Dest.Community) }) else null) {
                UiPrefs.setGuideLibraryDone(ctx)
            }
        }
        pack?.let { p ->
            val about = packRows(p, applies = guide.next == null)
            // (To be chosen again: that step has this header, right above.)
            group(packHeader.takeIf { guide.next !is Guide.Repick }, about.size, key = { about[it] }, id = "pack") { i, shapes ->
                PackRow(about[i], p, shapes, onMissing = { nav.open(Dest.Missing(p.record.style == IconPackExport.Style.COLOR)) }, onOpen = { nav.open(Dest.IconPacks) })
            }
        }
        libraryNotices(notices, resources)
        // What the icons are now, then what can be changed: another library, one app's icon, how they all look.
        val rows = listOfNotNull(if (c.libraries.isEmpty()) null else "library", "apps", "look",
            // (Once there is a look of one's own to save.)
            "schemes".takeIf { c.schemes.isNotEmpty() || c.libraries.isNotEmpty() || c.rules.isNotEmpty() || c.colorRules.isNotEmpty() })
        // (Under a library's cover the other rows' titles line up with its name.)
        val slot = Spacing.Space700.takeIf { c.libraries.any { it.enabled } }
        group(iconsHeader, rows.size, key = { rows[it] }) { i, shapes ->
            if (rows[i] == "library") LibrariesInUse(c.libraries, shapes) { nav.open(Dest.Libraries) }
            else if (rows[i] == "apps") {
                val label = stringResource(R.string.apps)
                val content = @Composable { Text(label) }
                val under = @Composable {
                    // (Space100 above the icons too: under the title when there is no summary.)
                    Column {
                        rulesSummary?.let { Text(it) }
                        Spacer(Modifier.height(Spacing.Space100))
                        IconStrip(previews, familiar, dark, Spacing.Space500)
                    }
                }
                val leading = @Composable { if (slot != null) SlotIcon(R.drawable.ic_apps, slot) else ListIcon(R.drawable.ic_apps) }
                val selected = sel(Dest.Apps)
                val open = { nav.open(Dest.Apps) }
                if (selected != null) SegmentedListItem(selected = selected, onClick = open, shapes = shapes, colors = segmentedColors(),
                    verticalAlignment = listItemAlignment(), leadingContent = leading, supportingContent = under, content = content)
                else SegmentedListItem(onClick = open, shapes = shapes, colors = segmentedColors(),
                    verticalAlignment = listItemAlignment(), leadingContent = leading, supportingContent = under, content = content)
            } else if (rows[i] == "schemes") NavItem(R.drawable.ic_style, stringResource(R.string.schemes), c.schemes.firstOrNull { it.isUsed(c) }?.name, shapes, sel(Dest.Schemes), slot = slot) { nav.open(Dest.Schemes) }
            else NavItem(R.drawable.ic_palette, stringResource(R.string.icon_effects), stageNames.joinToString(" › "), shapes, sel(Dest.Chain), slot = slot) { nav.open(Dest.Chain) }
        }
    }
}

/** The library in use (the first one, with the others under it), which opens the list to choose another. */
@Composable
private fun LibrariesInUse(libraries: List<moe.shiomi.hometint.app.data.LibraryRef>, shapes: ListItemShapes, onOpen: () -> Unit) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val used = libraries.filter { it.enabled }
    val first = used.firstOrNull()
    if (first == null) return NavItem(R.drawable.ic_collections, stringResource(R.string.libraries), stringResource(R.string.not_in_use), shapes, onClick = onOpen)
    val others = used.drop(1).map { it.title(locale) }
    SegmentedListItem(
        onClick = onOpen, shapes = shapes, colors = segmentedColors(), verticalAlignment = listItemAlignment(),
        leadingContent = { LibraryCover(first) },
        overlineContent = { Text(stringResource(R.string.in_use)) },
        supportingContent = if (others.isEmpty()) null else ({
            Text(android.icu.text.ListFormatter.getInstance(locale).format(others), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }),
    ) { Text(first.title(locale)) }
}

// What the status card's buttons start, outside the page: another tab or a phone turned meanwhile doesn't end it, and a
// failure's "Retry" still works on a page made anew.

/** Asks the module how it is doing once more, [ms] from now. */
private fun askAgain(ms: Long) {
    UiTasks.scope.launch {
        kotlinx.coroutines.delay(ms)
        Xposed.changed()
    }
}

/** Turns the launcher's own themed icons on. */
private fun themedOn(app: Context) {
    Failures.clear(Failures.START, "themed")
    UiTasks.start("themed", { LauncherBridge.themedOn(app) }) { r ->
        // The launcher restarts with them on; the card follows once it is back.
        if (r.getOrDefault(false)) askAgain(2500)
        else Failures.show(Failures.Failure(Failures.START, "themed", { it.getString(R.string.restart_failed) }, null, R.string.retry) { themedOn(app) })
    }
}


/** Settings move over to the no-root edition ([MoveOver]); a failure is said here, with Retry. */
private fun moveSettings(app: Context) {
    Failures.clear(Failures.START, "move")
    MoveOver.start(app) { e ->
        Failures.show(Failures.Failure(Failures.START, "move", { it.getString(R.string.backup_failed) }, e.said(), R.string.retry) { moveSettings(app) })
    }
}

/** Once, before any library is here: what one is for, and the ways to one. */
@Composable
private fun FirstUseItem(shapes: ListItemShapes, onAdd: () -> Unit, onBrowse: (() -> Unit)?, onClose: () -> Unit) {
    SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        shapes = shapes,
        colors = segmentedColors(),
        leadingContent = { ListIcon(R.drawable.ic_library_add) },
        trailingContent = { TooltipIconButton(R.drawable.ic_close, stringResource(R.string.close), onClick = onClose) },
        // (Buttons under the text, as on the status card.)
        supportingContent = {
            Column {
                Text(stringResource(R.string.guide_library_summary))
                Spacer(Modifier.height(Spacing.Space100))
                FlowRow(horizontalArrangement = ButtonGroupDefaults.HorizontalArrangement) {
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = onAdd) { Text(stringResource(R.string.add)) }
                    if (onBrowse != null) TextButton(shapes = ButtonDefaults.shapes(), onClick = onBrowse) { Text(stringResource(R.string.browse_community)) }
                }
            }
        },
    ) { Text(stringResource(R.string.guide_library)) }
}

/** Tries once more what failed in the background. */
private fun retry(app: Context, k: Failures.Kept) {
    Thread({
        when (k.job) {
            Failures.Job.LIBRARY -> bestEffort { LibraryUpdates.check(app, fetch = true, asked = k.id) }
            Failures.Job.PACK, Failures.Job.PACKS -> bestEffort { IconPackExport.updateStale(app) }
            Failures.Job.BACKUP, Failures.Job.CUT_OFF -> {}
        }
    }, "HomeTintRetry").start()
}

/** A phone where the module does its work in the system framework alone (HyperOS' own launcher isn't hooked). */
private fun hyperOnly(ctx: Context): Boolean = HyperOsIcons.supported && Launchers.home(ctx) !in moe.shiomi.hometint.core.Keys.LAUNCHERS

/**
 * Something wrong with the saved settings: [title] and [body], in the error colours when [bad] (else the warning ones,
 * as the status card); [restore]: offer to restore a backup; [dismiss]: the notice can be put away.
 */
private class Trouble(val title: Int, val body: String, val bad: Boolean, val dismiss: (() -> Unit)? = null, val restore: (() -> Unit)? = null)

@Composable
private fun TroubleItem(t: Trouble, shapes: ListItemShapes) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg) = if (t.bad) scheme.errorContainer to scheme.onErrorContainer else scheme.tertiaryContainer to scheme.onTertiaryContainer
    SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        shapes = shapes,
        colors = ListItemDefaults.segmentedColors(
            containerColor = bg,
            contentColor = fg,
            leadingContentColor = fg,
            trailingContentColor = fg,
            supportingContentColor = fg,
        ),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        leadingContent = { ListIcon(R.drawable.ic_error) },
        // (Buttons under the text, as on the status card.)
        supportingContent = {
            Column {
                Text(t.body)
                if (t.restore != null || t.dismiss != null) {
                    Spacer(Modifier.height(Spacing.Space100))
                    FlowRow(horizontalArrangement = ButtonGroupDefaults.HorizontalArrangement) {
                        t.restore?.let { FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = it) { Text(stringResource(R.string.import_backup)) } }
                        // (Alone it is the filled one: a text button's own padding would set it in from the text above.)
                        t.dismiss?.let {
                            if (t.restore != null) TextButton(shapes = ButtonDefaults.shapes(), onClick = it) { Text(stringResource(android.R.string.ok)) }
                            else FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = it) { Text(stringResource(android.R.string.ok)) }
                        }
                    }
                }
            }
        },
    ) { Text(stringResource(t.title)) }
}

/**
 * The other edition, still installed after settings moved here from it: uninstall it, or keep it (the row goes). Its
 * [packs] stay its own: they can't be updated once it is gone.
 */
@Composable
private fun MovedItem(packs: Int, shapes: ListItemShapes, onUninstall: () -> Unit, onKeep: () -> Unit) {
    val other = stringResource(if (Edition.MODULE) R.string.edition_noroot else R.string.edition_lsposed)
    SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        shapes = shapes,
        colors = segmentedColors(),
        leadingContent = { ListIcon(R.drawable.ic_info) },
        // (Buttons under the text, as on the status card.)
        supportingContent = {
            Column {
                Text(if (packs > 0) pluralStringResource(R.plurals.moved_other_packs, packs, packs) else stringResource(R.string.moved_other_summary))
                Spacer(Modifier.height(Spacing.Space100))
                FlowRow(horizontalArrangement = ButtonGroupDefaults.HorizontalArrangement) {
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = onUninstall) { Text(stringResource(R.string.uninstall)) }
                    TextButton(shapes = ButtonDefaults.shapes(), onClick = onKeep) { Text(stringResource(R.string.keep)) }
                }
            }
        },
    ) { Text(stringResource(R.string.moved_other_installed, other)) }
}
@Composable
private fun StatusItem(s: Status, shapes: ListItemShapes, busy: StatusAction? = null, onAction: (StatusAction) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg) = when (s.tone) {
        Tone.CHECKING -> scheme.surfaceBright to scheme.onSurface
        Tone.GOOD -> scheme.primaryContainer to scheme.onPrimaryContainer
        Tone.WARN -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        Tone.BAD -> scheme.errorContainer to scheme.onErrorContainer
        Tone.HIDDEN -> return
    }
    SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        shapes = shapes,
        colors = ListItemDefaults.segmentedColors(
            containerColor = bg,
            contentColor = fg,
            leadingContentColor = fg,
            trailingContentColor = fg,
            supportingContentColor = fg,
        ),
        // Status changes (re-armed, restarted, scope granted) are announced.
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        // (Waiting for the framework: M3E's loading indicator, as at every short wait; the title says what for.)
        leadingContent = {
            if (s.tone == Tone.CHECKING) ListLoading()
            else ListIcon(if (s.tone == Tone.GOOD) R.drawable.ic_check_circle else R.drawable.ic_error)
        },
        // The button under the text, as ChoiceRow puts its choices (space100 above): as trailing content its label took
        // the row's width from the text, which broke into a word or two per line at larger font sizes.
        supportingContent = if (s.body == null && s.action == null) null else ({
            Column {
                s.body?.let { Text(it) }
                if (s.action != null || s.more != null) {
                    Spacer(Modifier.height(Spacing.Space100))
                    // (Side by side while they fit, else one under the other: labels stay whole at large font sizes.)
                    FlowRow(horizontalArrangement = ButtonGroupDefaults.HorizontalArrangement) {
                        s.action?.let { a ->
                            if (a == busy) {
                                val label = stringResource(if (a == StatusAction.MOVE) R.string.backing_up else R.string.restarting)
                                LoadingIndicator(Modifier.size(Spacing.Space600).semantics { contentDescription = label })
                            } else FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { onAction(a) }) { Text(stringResource(a.label)) }
                        }
                        s.more?.let { a ->
                            TextButton(shapes = ButtonDefaults.shapes(), onClick = { onAction(a) }) { Text(stringResource(a.label)) }
                        }
                    }
                }
            }
        }),
    ) { Text(if (s.launcher == null) stringResource(s.title) else stringResource(s.title, s.launcher)) }
}

/**
 * The card says what is wrong and what to do (the button does it); the framework and launcher details only show
 * once everything works.
 */
private fun status(ctx: Context): Status? {
    if (!Edition.MODULE) return null
    // (Before asking the framework: neither its scope nor a restart helps a launcher the module doesn't know.)
    if (!Launchers.supported(ctx)) {
        UiPrefs.setLastActive(ctx, null)
        return Status(Tone.WARN, R.string.status_unsupported, null, null)
    }
    // (Null while the service may still bind: the page keeps what it shows.)
    val s = Xposed.status() ?: return if (Xposed.waiting()) null else {
        UiPrefs.setLastActive(ctx, null)
        // Not loaded: how to turn it on, or (no LSPosed here) the no-root edition, which the user can say no to for good.
        if (!UiPrefs.moveHint(ctx)) Status(Tone.HIDDEN, 0, null, null)
        else Status(
            Tone.WARN, R.string.status_inactive,
            // (HyperOS: its launcher isn't in the scope, the module works in the system framework there.)
            (if (hyperOnly(ctx)) ctx.getString(R.string.system_icons_no_scope) else ctx.getString(R.string.status_inactive_body, Launchers.label(ctx))) +
                "\n" + ctx.getString(R.string.status_inactive_noroot),
            when {
                Edition.otherInstalled(ctx) -> StatusAction.MOVE
                BuildConfig.REPO_URL.isNotEmpty() -> StatusAction.GET
                else -> null
            },
            StatusAction.NOT_AGAIN,
        )
    }
    // ("Don't show again" was about never having had it loaded: when it stops loading one day, that is said again.)
    if (!UiPrefs.moveHint(ctx)) UiPrefs.setMoveHint(ctx, true)
    if (hyperOnly(ctx)) return hyperStatus(ctx, s)
    return liveStatus(ctx, s).also { UiPrefs.setLastActive(ctx, if (it.tone == Tone.GOOD) it.body else null) }
}

/** HyperOS: what the module does there, icons in the system's theme, needs the system framework and a phone restart. */
private fun hyperStatus(ctx: Context, s: Xposed.Status): Status {
    val problem = when (HyperOsIcons.problem) {
        HyperOsIcons.Problem.NO_ROOT -> R.string.system_icons_no_root
        HyperOsIcons.Problem.THEME -> R.string.system_icons_other_theme
        HyperOsIcons.Problem.FAILED -> R.string.system_icons_failed
        HyperOsIcons.Problem.NO_SCOPE, null -> null
    }
    return when {
        // (All the module does there: without it nothing changes on the phone.)
        !Store.config.systemIcons ->
            Status(Tone.WARN, R.string.system_icons, ctx.getString(R.string.system_icons_summary_hyperos), StatusAction.SYSTEM_ON)
        !HyperOsIcons.scoped() ->
            Status(Tone.WARN, R.string.system_icons, ctx.getString(R.string.system_icons_no_scope), StatusAction.SYSTEM_SCOPE)
        !HyperOsIcons.guardRunning() -> Status(Tone.WARN, R.string.status_restart_phone, null, StatusAction.RESTART_PHONE)
        problem != null -> Status(Tone.WARN, R.string.system_icons, ctx.getString(problem),
            StatusAction.SYSTEM_APPLY.takeIf { problem == R.string.system_icons_other_theme })
        else -> Status(Tone.GOOD, R.string.status_active,
            ctx.getString(R.string.value_detail, ctx.getString(R.string.status_framework, s.framework), "API ${s.api}"), null)
    }
}

private fun liveStatus(ctx: Context, s: Xposed.Status): Status {
    // Live answer from the module inside the launcher (null if it isn't loaded there, or predates the bridge).
    val live = LauncherBridge.query(ctx)
    if (live != null) UiPrefs.setShowsColor(ctx, live.themed == false)
    val target = s.target
    return when {
        !s.scoped -> Status(Tone.WARN, R.string.status_no_scope, ctx.getString(R.string.status_no_scope_body), StatusAction.SCOPE, launcher = Launchers.label(ctx))
        // (Before what the module there says: after an update that is the previous version's word, which the new one may
        // have mended, and LSPosed passes nothing on to it, so "Turn back on" wouldn't reach it either.)
        target?.state == HookedTarget.State.STALE || (live != null && live.version < BuildConfig.VERSION_CODE) ->
            Status(Tone.WARN, R.string.status_restart, ctx.getString(R.string.status_stale_body), StatusAction.RESTART)
        live?.guardDisabled == true -> Status(Tone.BAD, R.string.status_guard, ctx.getString(R.string.status_guard_body), StatusAction.REARM)
        // The launcher lacks something the hooks need (Hooks.require: "launcher has no …"): this launcher version.
        live?.error != null && live.error.startsWith("launcher has no ") -> Status(Tone.BAD, R.string.status_incompatible,
            ctx.getString(R.string.status_incompatible_body, live.launcherVersion ?: "?", live.error), null)
        // Anything else is HomeTint's own failure there: said so, with the logs the developer needs.
        live?.error != null -> Status(Tone.BAD, R.string.status_broken, ctx.getString(R.string.status_broken_body, live.error), StatusAction.EXPORT_LOG)
        target?.state == HookedTarget.State.FAILED ->
            Status(Tone.BAD, R.string.status_failed, ctx.getString(R.string.status_failed_body), StatusAction.RESTART)
        target?.state == HookedTarget.State.STALE || (live != null && live.version < BuildConfig.VERSION_CODE) ->
            Status(Tone.WARN, R.string.status_restart, ctx.getString(R.string.status_stale_body), StatusAction.RESTART)
        // (A launcher that didn't answer: LSPosed's word that the current build is loaded there is enough.)
        live == null && target?.state != HookedTarget.State.UP_TO_DATE ->
            Status(Tone.WARN, R.string.status_restart, ctx.getString(R.string.status_waiting_body), StatusAction.RESTART)
        // Launcher3-based launchers show the Monet icons only with their own themed icons on (the native path); the
        // module there tells.
        live?.themed == false -> Status(Tone.WARN, R.string.status_themed_off,
            ctx.getString(if (Launchers.stylePicker(ctx) == null) R.string.status_themed_off_body_older
                else if (android.os.Build.VERSION.SDK_INT >= 37) R.string.status_themed_off_body else R.string.status_themed_off_body_older),
            // The system's own picker where there is one; otherwise (some AOSP-based systems have none) HomeTint
            // turns the launcher's setting on itself.
            if (Launchers.stylePicker(ctx) != null) StatusAction.ICON_STYLE else StatusAction.THEMED_ON)
        else -> Status(Tone.GOOD, R.string.status_active,
            listPhrase(ctx.resources.configuration.locales[0], listOfNotNull(
                ctx.getString(R.string.value_detail, ctx.getString(R.string.status_framework, s.framework), "API ${s.api}"),
                live?.launcherVersion?.let { ctx.getString(R.string.launcher_version, it) })), null)
    }
}

/** The start page's held message for the hidden move hint (its Undo shows the hint again). */
private const val TAG_HINT = "hint"
