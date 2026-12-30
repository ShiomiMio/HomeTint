// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.AppUpdates
import moe.shiomi.hometint.app.ColorMode
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.LauncherBridge
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.app.LogExport
import moe.shiomi.hometint.app.MoveSettings
import moe.shiomi.hometint.app.NightMode
import moe.shiomi.hometint.app.SchemeStyle
import moe.shiomi.hometint.app.Theming
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.data.AutoBackup
import moe.shiomi.hometint.app.data.Backup
import moe.shiomi.hometint.app.data.Config
import moe.shiomi.hometint.app.data.Exports
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.HwtThemes
import moe.shiomi.hometint.app.data.PackShape
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.WorkJob
import moe.shiomi.hometint.app.data.said
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.format.Safe

class SettingsActivity : ComposeActivity() {
    // (Its own pages are opened from it, over it: only the first page is one a list opens.)
    override val dest get() = if (section == null) Dest.Settings else null

    /** The page shown: one of the settings' own, or the first one. */
    private var section by mutableStateOf<SettingsSection?>(null)

    private fun sectionOf(i: Intent?): SettingsSection? =
        if (i?.data != null) SettingsSection.BACKUP else SettingsSection.entries.firstOrNull { it.name == i?.getStringExtra(EXTRA_PAGE) }

    /**
     * A backup handed to the page, with when it arrived: each one is restored once, also one that arrives while the page
     * is open (the other edition moving its settings over again), not again after rotating.
     */
    private val handed = androidx.compose.runtime.mutableStateOf<Handed?>(null)

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        val savedUri = savedInstanceState?.let { androidx.core.os.BundleCompat.getParcelable(it, KEY_URI, Uri::class.java) }
        handed.value = if (savedUri != null) Handed(savedUri, savedInstanceState.getLong(KEY_AT), savedInstanceState.getBoolean(KEY_MOVED))
        else handedOf(intent, componentName.className)
        section = sectionOf(intent)
        super.onCreate(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: android.os.Bundle) {
        super.onSaveInstanceState(outState)
        handed.value?.let {
            outState.putParcelable(KEY_URI, it.uri)
            outState.putLong(KEY_AT, it.at)
            outState.putBoolean(KEY_MOVED, it.moved)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        section = sectionOf(intent)
        handedOf(intent, intent.component?.className)?.let { handed.value = it }
    }

    // (Moved over: opened through the way in only the other edition may use.)
    private fun handedOf(i: Intent?, component: String?): Handed? =
        i?.data?.let { Handed(it, android.os.SystemClock.elapsedRealtimeNanos(), component == MoveSettings.ENTRY) }

    @Composable
    override fun Content() {
        val nav = ActivityNav(this)
        when (val s = section) {
            null -> SettingsScreen(nav)
            else -> SettingsSectionScreen(nav, s, handed.value)
        }
    }

    companion object {
        /** Which of the settings' own pages ([SettingsSection]'s name). */
        const val EXTRA_PAGE = "page"
        private const val KEY_URI = "handed_uri"
        private const val KEY_AT = "handed_at"
        private const val KEY_MOVED = "handed_moved"

        /** Settings, restoring backup [uri] (opened or shared from another app; read permission passed on). */
        fun restore(ctx: Context, uri: Uri): Intent = Intent(ctx, SettingsActivity::class.java).setData(uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

/** A backup handed to Settings: [uri], when it arrived ([at]), and whether the other edition moved its settings over. */
data class Handed(val uri: Uri, val at: Long, val moved: Boolean)

/** The restore or reset running (UiTasks, one at a time): outside the page, so a rotation keeps its progress and Undo. */
private const val SETTINGS_JOB = "settings"
private const val STEP_RESTORING = 1

/** The pages' failures (data/Failures.kt). */
private const val BACKUP_PAGE = "backup"
private const val TROUBLE_PAGE = "trouble"

/**
 * Replaces the whole configuration at once (restore, reset) and offers Undo instead of asking first (m3 snackbar:
 * "Undo"), in the message held for [held]. [block] runs on the store thread and returns the snapshot Undo brings back
 * and how much came back; [done] says it. Nothing of the page is kept: it may be made anew meanwhile.
 */
private fun replaceAll(
    app: Context,
    held: String,
    done: (android.content.res.Resources, Int) -> String,
    undoAlso: () -> Unit = {},
    block: (report: (UiTasks.Progress) -> Unit) -> Pair<Store.Snapshot, Int>,
): Boolean = UiTasks.start(SETTINGS_JOB, { report -> WorkJob.during(app) { Store.io.submit(java.util.concurrent.Callable { block(report) }).get() } }) { r ->
    Failures.clear(BACKUP_PAGE, SETTINGS_JOB)
    r.onSuccess { (before, count) ->
        UiTasks.say(held, UiTasks.Message({ done(it, count) }, action = R.string.undo, act = {
            // (Not saved, storage full or such: the settings stay as they are.)
            Store.io.execute {
                runCatching { Store.restore(before) }.onFailure { e ->
                    android.util.Log.w("HomeTint", "settings: undo failed", e)
                    UiTasks.scope.launch { Failures.show(Failures.Failure(BACKUP_PAGE, "undo", { it.getString(R.string.undo_failed) }, e.said())) }
                }
            }
            undoAlso()
        }))
    }.onFailure { e ->
        val cause = (e as? java.util.concurrent.ExecutionException)?.cause ?: e
        val text = when (cause) {
            is Backup.NotABackupException -> R.string.not_a_backup
            is Backup.TooLargeException -> R.string.backup_too_large
            is Safe.UnsafeZipException -> R.string.unsafe_zip
            else -> R.string.restore_failed
        }
        Failures.show(Failures.Failure(BACKUP_PAGE, SETTINGS_JOB, { it.getString(text) }, cause.said()))
    }
}

/** Restores backup [uri] ([moved]: the other edition's settings moving over); false while a restore or reset runs. */
private fun startRestore(app: Context, held: String, uri: Uri, moved: Boolean): Boolean {
    // (The theme and such come back with it; Undo puts them back as well.)
    val uiBefore = UiPrefs.choices()
    return replaceAll(
        app, held,
        // (How much came back, custom apps and libraries, so a restore that brought nothing shows it.)
        done = { res, count -> if (count > 0) res.getQuantityString(R.plurals.restored_count, count, count) else res.getString(R.string.restored) },
        undoAlso = {
            UiPrefs.putBack(app, uiBefore)
            if (moved) UiPrefs.setMovedFrom(app, null)
        },
    ) { report ->
        val before = Store.snapshot()
        // (Shown at the top while it runs: decoding every image again takes long with many libraries.)
        report(UiTasks.Progress(STEP_RESTORING, -1f))
        var shown = -1f
        val count = app.contentResolver.openInputStream(uri)?.use { input ->
            Backup.import(input, { p ->
                if (p - shown >= 0.01f || p >= 1f) {
                    shown = p
                    report(UiTasks.Progress(STEP_RESTORING, p))
                }
            }, trusted = moved) { ui -> UiPrefs.fromJson(app, ui) }
        } ?: error("no stream")
        // (From the other edition: the start page then offers to uninstall it.)
        if (moved) UiPrefs.setMovedFrom(app, Edition.OTHER)
        before to count
    }
}

private enum class SettingsDialog { STYLE, LANGUAGE }

/** Colour spec choices, newest first (the order NavTint uses). */
private val SPEC_ORDER = listOf(ColorMode.SYSTEM, ColorMode.SPEC_2026, ColorMode.SPEC_2025, ColorMode.SPEC_2021)

/**
 * Languages offered in the app (system per-app language), in locales_config.xml's order (tools/strings_gen.py; a unit
 * test keeps them the same); the names are endonyms.
 */
internal val LANGUAGES = listOf(
    "en-US" to "English (US)", "en-GB" to "English (UK)",
    "zh-CN" to "简体中文", "zh-TW" to "繁體中文（台灣）", "zh-HK" to "繁體中文（香港）", "ja" to "日本語", "ko" to "한국어",
    "de" to "Deutsch", "es" to "Español", "fr" to "Français", "pt-BR" to "Português (Brasil)", "ru" to "Русский",
    "tr" to "Türkçe", "ar" to "العربية", "vi" to "Tiếng Việt", "in" to "Bahasa Indonesia",
)

/** The offered language closest to a per-app locale tag ("en" -> en-US, "zh-Hant-TW" -> zh-TW); "" if none. */
private fun nearestLanguage(tag: String): String {
    if (tag.isEmpty()) return ""
    val l = java.util.Locale.forLanguageTag(tag)
    val offered = LANGUAGES.map { it.first to java.util.Locale.forLanguageTag(it.first) }
    offered.firstOrNull { (_, o) -> o.language == l.language && o.country == l.country }?.let { return it.first }
    if (l.language == "zh") {
        val hant = l.script == "Hant" || l.country in setOf("TW", "HK", "MO")
        return when {
            !hant -> "zh-CN"
            l.country == "HK" || l.country == "MO" -> "zh-HK"
            else -> "zh-TW"
        }
    }
    return offered.firstOrNull { (_, o) -> o.language == l.language }?.first ?: tag
}

/** The settings' own pages, each a row of the first one. */
enum class SettingsSection(val title: Int, val icon: Int) {
    APPEARANCE(R.string.settings_appearance, R.drawable.ic_palette),
    MAKE(R.string.settings_make, R.drawable.ic_design_services),
    BACKUP(R.string.settings_backup, R.drawable.ic_backup),
    TROUBLE(R.string.settings_trouble, R.drawable.ic_troubleshoot),
    UPDATES(R.string.section_updates, R.drawable.ic_download),
}

/** Settings: a page for each kind, the community switch and About. */
@Composable
internal fun SettingsScreen(nav: Nav) {
    val ctx = LocalContext.current
    // (Read again when the page comes back: its pages change what these say.)
    val resumed = LocalResumeCount.current
    val backup = remember(resumed) { if (AutoBackup.folder(ctx) == null) null else if (AutoBackup.failed) "" else AutoBackup.folderName }
    // Only where the module in the launcher says its menu can take the entry; asked again when the page comes back. (A
    // Launcher3 that lets no app ask it: taken to, as all of them have made the menu the same way.)
    val moduleActive = Edition.moduleActiveState()
    val menuHeard by produceState(LauncherBridge.menu, resumed) {
        value = withContext(Dispatchers.IO) { LauncherBridge.query(ctx)?.let { LauncherBridge.menu } }
    }
    val menu = moduleActive && (menuHeard ?: remember(resumed) { Launchers.current(ctx) in setOf(Keys.PIXEL_LAUNCHER, Keys.AOSP_LAUNCHER) })
    val tick = Store.tick.intValue
    val launcherMenu = remember(tick) { Store.config.launcherMenu }
    // Hidden, HomeTint opens from LSPosed's module list: offered while LSPosed is there, or to show it again.
    var hidden by remember(resumed) { mutableStateOf(UiPrefs.iconHidden(ctx)) }
    val general = listOf("appearance", "make", "community")
    val home = buildList {
        if (menu) add("menu")
        if (moduleActive || hidden) add("hide")
    }
    val data = buildList {
        add("backup")
        add("trouble")
        // (Not in a build a store updates.)
        if (AppUpdates.available) add("updates")
        add("about")
    }
    @Composable
    fun Section(s: SettingsSection, summary: String?, shapes: ListItemShapes) =
        NavItem(s.icon, stringResource(s.title), summary, shapes) { nav.open(Dest.SettingsPage(s)) }
    val row = @Composable { r: String, shapes: ListItemShapes ->
        when (r) {
            "appearance" -> Section(SettingsSection.APPEARANCE, stringResource(when (UiPrefs.night) {
                NightMode.SYSTEM -> R.string.follow_system
                NightMode.LIGHT -> R.string.theme_light
                NightMode.DARK -> R.string.theme_dark
            }), shapes)
            // The community libraries: a server HomeTint connects to, only while this is on.
            "community" -> SettingItem(
                R.drawable.ic_groups, stringResource(R.string.community), stringResource(R.string.community_setting_summary),
                UiPrefs.community, shapes,
            ) { UiPrefs.setCommunity(ctx, it) }
            "make" -> Section(SettingsSection.MAKE, stringResource(if (UiPrefs.fullConversion) R.string.conversion_full else R.string.conversion_effective), shapes)
            "menu" -> SettingItem(
                R.drawable.ic_touch_app, stringResource(R.string.launcher_menu),
                stringResource(R.string.launcher_menu_summary, stringResource(R.string.change_icon)),
                launcherMenu, shapes, overline = stringResource(R.string.experimental),
            ) { on -> Store.update { it.copy(launcherMenu = on) } }
            "hide" -> {
                // Hidden, but Android puts an "App info" icon back: the one switch that stops it.
                val synthetic = remember(hidden) { hidden && syntheticIconShown(ctx) }
                SettingItem(
                    R.drawable.ic_visibility_off, stringResource(R.string.hide_icon),
                    stringResource(if (synthetic) R.string.hide_icon_synthetic else R.string.hide_icon_summary), hidden, shapes, error = synthetic,
                ) {
                    UiPrefs.setIconHidden(ctx, it)
                    hidden = it
                }
            }
            "backup" -> Section(SettingsSection.BACKUP, when (backup) {
                null -> null
                "" -> stringResource(R.string.auto_backup_failed)
                else -> stringResource(R.string.auto_backup_to, backup)
            }, shapes)
            "trouble" -> Section(SettingsSection.TROUBLE, null, shapes)
            "updates" -> Section(SettingsSection.UPDATES, AppUpdates.found?.let { stringResource(R.string.app_update_found, it.version) }
                ?: stringResource(if (AppUpdates.test) R.string.app_update_test else R.string.app_update_stable), shapes)
            else -> NavItem(R.drawable.ic_info, stringResource(R.string.about), null, shapes) { nav.open(Dest.About) }
        }
    }
    val entries = settingEntries(menu)
    val generalHeader = stringResource(R.string.section_general)
    val homeHeader = stringResource(R.string.section_home_screen)
    val dataHeader = stringResource(R.string.section_maintenance)
    SearchPage(
        title = stringResource(R.string.settings), hint = stringResource(R.string.search_settings), onBack = nav.back,
        results = { terms, close -> SettingResults(terms, entries, nav, close) },
    ) {
        group(generalHeader, general.size, key = { general[it] }) { i, shapes -> row(general[i], shapes) }
        if (home.isNotEmpty()) group(homeHeader, home.size, key = { home[it] }) { i, shapes -> row(home[i], shapes) }
        group(dataHeader, data.size, key = { data[it] }) { i, shapes -> row(data[i], shapes) }
    }
}

/** One of the settings' pages; [handed]: a backup to restore ([SettingsSection.BACKUP]). */
@Composable
internal fun SettingsSectionScreen(nav: Nav, section: SettingsSection, handed: Handed? = null) = when (section) {
    SettingsSection.APPEARANCE -> AppearanceScreen(nav)
    SettingsSection.MAKE -> MakeSettingsScreen(nav)
    SettingsSection.BACKUP -> BackupScreen(nav, handed)
    SettingsSection.TROUBLE -> TroubleScreen(nav)
    SettingsSection.UPDATES -> UpdatesScreen(nav)
}

@Composable
private fun AppearanceScreen(nav: Nav) {
    val ctx = LocalContext.current
    var dialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }
    // Read again when the page comes back or the language changes (the system's App languages page can change it).
    val resumed = LocalResumeCount.current
    val locale = localeKey()
    var language by remember(resumed, locale) { mutableStateOf(UiPrefs.language(ctx)) }
    val languages = listOf("" to stringResource(R.string.follow_system)) + LANGUAGES
    // What "follow system" means now (NavTint's rule: an automatic choice says what it resolves to).
    val systemDark = isSystemInDarkTheme()
    val config = LocalConfiguration.current
    val systemSpec by produceState<ColorMode?>(null, config.uiMode, config.colorMode) {
        value = withContext(Dispatchers.Default) { runCatching { Theming.systemSpec(ctx) }.getOrNull() }
    }
    Page(title = stringResource(SettingsSection.APPEARANCE.title), onBack = nav.back) {
        // The palette style only applies to generated colours; hidden while the system colours are used.
        val appearance = buildList {
            add("theme")
            add("spec")
            if (UiPrefs.colorMode != ColorMode.SYSTEM) add("style")
        }
        group(null, appearance.size, key = { appearance[it] }, id = "appearance") { i, shapes ->
            when (appearance[i]) {
                "theme" -> ChoiceRow(
                    stringResource(R.string.theme), shapes,
                    listOf(
                        NightMode.SYSTEM to stringResource(R.string.follow_system),
                        NightMode.LIGHT to stringResource(R.string.theme_light),
                        NightMode.DARK to stringResource(R.string.theme_dark),
                    ),
                    UiPrefs.night,
                    supporting = if (UiPrefs.night == NightMode.SYSTEM) {
                        stringResource(if (systemDark) R.string.system_theme_dark else R.string.system_theme_light)
                    } else null,
                ) { UiPrefs.setNight(ctx, it) }
                // Newest spec first, as in NavTint; the numbers are the Material colour spec versions.
                "spec" -> ChoiceRow(
                    stringResource(R.string.color_mode), shapes,
                    SPEC_ORDER.map { it to if (it == ColorMode.SYSTEM) stringResource(R.string.follow_system) else it.key },
                    UiPrefs.colorMode,
                    supporting = systemSpec?.takeIf { UiPrefs.colorMode == ColorMode.SYSTEM }
                        ?.let { stringResource(R.string.system_uses, it.key) } ?: stringResource(R.string.color_mode_summary),
                ) { UiPrefs.setColorMode(ctx, it) }
                else -> NavItem(null, stringResource(R.string.scheme_style), Labels.style(ctx, UiPrefs.style), shapes) { dialog = SettingsDialog.STYLE }
            }
        }
        if (UiPrefs.languageSupported) group(null, 1, id = "general") { _, shapes ->
            NavItem(
                R.drawable.ic_language, stringResource(R.string.language),
                languages.firstOrNull { it.first == nearestLanguage(language) }?.second ?: language, shapes,
            ) { dialog = SettingsDialog.LANGUAGE }
        }
    }
    when (dialog) {
        SettingsDialog.STYLE -> ChoiceDialog(
            title = stringResource(R.string.scheme_style),
            options = SchemeStyle.entries.map { it to Labels.style(ctx, it) },
            selected = UiPrefs.style,
            confirm = stringResource(R.string.apply),
            onDismiss = { dialog = null },
        ) { UiPrefs.setStyle(ctx, it); dialog = null }
        SettingsDialog.LANGUAGE -> ChoiceDialog(
            title = stringResource(R.string.language),
            options = languages,
            selected = languages.firstOrNull { it.first == nearestLanguage(language) }?.first ?: "",
            confirm = stringResource(R.string.apply),
            onDismiss = { dialog = null },
        ) {
            dialog = null
            language = it
            UiPrefs.setLanguage(ctx, it)
        }
        null -> Unit
    }
}

/** What the Make page offers, and what converted files hold. */
@Composable
private fun MakeSettingsScreen(nav: Nav) {
    val ctx = LocalContext.current
    Page(title = stringResource(SettingsSection.MAKE.title), onBack = nav.back) {
        group(null, 3) { i, shapes ->
            when (i) {
                // The Huawei / Honor themes and "Install as theme" (on by default where the system has the theme app).
                0 -> SettingItem(R.drawable.ic_file_open, stringResource(R.string.themes), stringResource(R.string.themes_setting_summary),
                    HwtThemes.shown(ctx), shapes) { UiPrefs.setThemes(ctx, it) }
                // The OriginOS shape on the pack screen (on by default where the launcher cuts packs' icons to it).
                1 -> SettingItem(R.drawable.ic_grid_view, stringResource(R.string.origin_shapes), stringResource(R.string.origin_shapes_summary),
                    PackShape.offered(ctx), shapes) { UiPrefs.setOriginShapes(ctx, it) }
                // What a library written as a theme or an icon pack holds: the library itself too, or only what works.
                else -> ChoiceRow(
                    stringResource(R.string.conversion), shapes,
                    listOf(true to stringResource(R.string.conversion_full), false to stringResource(R.string.conversion_effective)),
                    UiPrefs.fullConversion,
                    supporting = stringResource(if (UiPrefs.fullConversion) R.string.conversion_full_summary else R.string.conversion_effective_summary),
                    leading = { ListIcon(R.drawable.ic_sync) },
                ) { UiPrefs.setFullConversion(ctx, it) }
            }
        }
    }
}

@Composable
private fun BackupScreen(nav: Nav, handed: Handed?) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val tick = Store.tick.intValue
    val c = remember(tick) { Store.config }
    val resumed = LocalResumeCount.current
    val snackbar = remember { SnackbarHostState() }
    // A restore under way: how far its images are (-1: before they start); null when none runs. Its message and Undo
    // are held outside the page, as the job is (UiTasks).
    val held = heldKey("settings")
    HeldMessages(held, snackbar)
    val job = UiTasks.running[SETTINGS_JOB]
    val restoring = job?.takeIf { it.step == STEP_RESTORING }?.fraction

    // Automatic backup: the folder it keeps the backup in, chosen in the system's folder picker.
    var autoFolder by remember { mutableStateOf(AutoBackup.folder(ctx)) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            AutoBackup.enable(ctx, tree)
            autoFolder = tree
        }
    }
    val exportDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        Failures.clear(BACKUP_PAGE, "export")
        Exports.start(app, BACKUP_EXPORT, { c, progress -> Exports.document(c, uri, Backup.size()) { Backup.export(it, progress) } }) { r ->
            r.onSuccess { UiTasks.say(held, UiTasks.Message({ it.getString(R.string.backed_up) }, long = false)) }
                .onFailure { e -> Failures.show(Failures.Failure(BACKUP_PAGE, "export", { it.getString(R.string.backup_failed) }, e.said())) }
        }
    }
    val importDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) startRestore(app, held, uri, moved = false) }
    // A backup opened or shared from another app (the other edition moving its settings over): restored once per
    // arrival, with Undo; one that arrives while another restore runs waits for it.
    var restored by rememberSaveable { mutableLongStateOf(0L) }
    val busy = job != null
    LaunchedEffect(handed, busy) {
        if (handed != null && restored != handed.at && !busy && startRestore(app, held, handed.uri, handed.moved)) restored = handed.at
    }
    val otherInstalled = remember(resumed) { runCatching { ctx.packageManager.getPackageInfo(Edition.OTHER, 0) }.isSuccess }
    OpensOtherEdition()
    Page(title = stringResource(SettingsSection.BACKUP.title), onBack = nav.back, snackbar = snackbar, failures = BACKUP_PAGE) {
        // A backup being saved: how far it is, as for a restore.
        val saving = Exports.running().filter { it.second == BACKUP_EXPORT }
        group(null, saving.size, key = { saving[it].first }, id = "saving") { i, shapes ->
            val label = stringResource(R.string.backing_up)
            SegmentedListItem(
                verticalAlignment = listItemAlignment(),
                shapes = shapes,
                colors = segmentedColors(),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                leadingContent = { ListIcon(R.drawable.ic_backup) },
                supportingContent = { FractionProgress(saving[i].third, label) },
            ) { Text(label) }
        }
        // A restore takes a while with many libraries (every image is decoded again): its progress first.
        restoring?.let { p ->
            group(null, 1, id = "restoring") { _, shapes ->
                val label = stringResource(R.string.restoring)
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    shapes = shapes,
                    colors = segmentedColors(),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    leadingContent = { ListIcon(R.drawable.ic_settings_backup_restore) },
                    supportingContent = { FractionProgress(p, label) },
                ) { Text(label) }
            }
        }
        // (Reset only while the configuration differs from a new one: otherwise it would do nothing. Moving over while
        // the other edition is installed, either way.)
        val backupRows = buildList {
            add("export")
            add("auto")
            add("import")
            if (otherInstalled) add("move")
            // (Also while the settings can't be read, when what shows is the defaults: the start page says to reset them.)
            if (c != Config() || Store.configUnreadable) add("reset")
        }
        group(null, backupRows.size, key = { backupRows[it] }, id = "backup") { i, shapes ->
            when (backupRows[i]) {
                "export" -> NavItem(R.drawable.ic_backup, stringResource(R.string.export_backup), null, shapes) {
                    exportDoc.launch("hometint-backup-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) + ".zip")
                }
                // On: the folder it backs up to (or that the last backup failed, with the way to another folder); turning
                // it on asks for the folder.
                "auto" -> {
                    val on = autoFolder != null
                    val failed = on && AutoBackup.failed
                    SettingItem(
                        R.drawable.ic_schedule, stringResource(R.string.auto_backup),
                        if (!on) null else if (failed) stringResource(R.string.auto_backup_failed)
                        else AutoBackup.folderName?.let { stringResource(R.string.auto_backup_to, it) },
                        on, shapes, error = failed,
                        action = if (failed) ({
                            FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { pickFolder.launch(null) }) { Text(stringResource(R.string.auto_backup_choose)) }
                        }) else null,
                    ) {
                        if (on) {
                            AutoBackup.disable(ctx)
                            autoFolder = null
                        } else pickFolder.launch(null)
                    }
                }
                "import" -> NavItem(R.drawable.ic_settings_backup_restore, stringResource(R.string.import_backup), null, shapes, enabled = job == null) {
                    importDoc.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                }
                // Settings over to the other edition, as a backup it restores with Undo (the start page's move, both ways).
                "move" -> SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = {
                        if (!MoveOver.running) {
                            Failures.clear(BACKUP_PAGE, "move")
                            MoveOver.start(app) { e -> Failures.show(Failures.Failure(BACKUP_PAGE, "move", { it.getString(R.string.backup_failed) }, e.said())) }
                        }
                    },
                    shapes = shapes,
                    colors = segmentedColors(),
                    leadingContent = { ListIcon(R.drawable.ic_move_item) },
                    supportingContent = { Text(stringResource(R.string.move_summary)) },
                    // (Writing the backup takes a few seconds with many libraries.)
                    trailingContent = if (MoveOver.running) ({ LoadingIndicator(Modifier.size(Spacing.Space600)) }) else null,
                ) { Text(stringResource(if (Edition.MODULE) R.string.move_to_noroot else R.string.move_to_lsposed)) }
                else -> NavItem(R.drawable.ic_reset_settings, stringResource(R.string.reset_all), null, shapes, enabled = job == null) {
                    replaceAll(app, held, done = { res, _ -> res.getString(R.string.reset_done) }) { Store.reset() to 0 }
                }
            }
        }
    }
}

@Composable
private fun TroubleScreen(nav: Nav) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val tick = Store.tick.intValue
    val c = remember(tick) { Store.config }
    val resumed = LocalResumeCount.current
    val moduleActive = Edition.moduleActiveState()
    var moveHint by remember(resumed) { mutableStateOf(UiPrefs.moveHint(ctx)) }
    val snackbar = remember { SnackbarHostState() }
    val held = heldKey("trouble")
    HeldMessages(held, snackbar)
    val exportLog = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        Failures.clear(TROUBLE_PAGE, "log")
        UiTasks.scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { app.contentResolver.openOutputStream(uri, "wt")?.use { LogExport.write(app, it) } ?: error("no stream") } }
            r.onSuccess { UiTasks.say(held, UiTasks.Message({ it.getString(R.string.log_exported) }, long = false)) }
                .onFailure { e -> Failures.show(Failures.Failure(TROUBLE_PAGE, "log", { it.getString(R.string.export_failed) }, e.said())) }
        }
    }
    // The icons are drawn again through the module; the debug log is the module's. The no-root edition keeps the log
    // export.
    // One UI Home and vivo's launcher keep HomeTint's icons after it is gone: their own are put back while it is still
    // here. Asked about until they are (the launcher draws them one by one).
    var ownIcons by remember(tick, resumed) { mutableStateOf(Store.ownIcons) }
    val keepsIcons = moduleActive && remember(resumed) { Launchers.current(ctx) in Keys.PACK_LAUNCHERS }
    val ownBack by produceState(false, ownIcons, keepsIcons) {
        value = false
        while (ownIcons && keepsIcons && !value) {
            value = withContext(Dispatchers.IO) { LauncherBridge.query(ctx)?.ownIcons == true }
            if (!value) delay(1_000)
        }
    }
    val rows = buildList {
        if (moduleActive) add("refresh")
        if (keepsIcons || ownIcons) add("own")
        if (Edition.MODULE) add("debug")
        add("log")
        // (The start page's hint while no framework loads HomeTint: where "don't show again" is taken back.)
        if (Edition.MODULE && !moduleActive) add("hint")
    }
    Page(title = stringResource(SettingsSection.TROUBLE.title), onBack = nav.back, snackbar = snackbar, failures = TROUBLE_PAGE) {
        group(null, rows.size, key = { rows[it] }) { i, shapes ->
            when (rows[i]) {
                "refresh" -> NavItem(R.drawable.ic_refresh, stringResource(R.string.refresh_icons), null, shapes) {
                    Failures.clear(TROUBLE_PAGE, "refresh")
                    Store.refreshLauncher { problem ->
                        if (problem == null) UiTasks.say(held, UiTasks.Message({ it.getString(R.string.refreshed) }, long = false))
                        else Failures.show(Failures.Failure(TROUBLE_PAGE, "refresh", { it.getString(R.string.publish_failed) }, problem))
                    }
                }
                "own" -> SettingItem(R.drawable.ic_settings_backup_restore, stringResource(R.string.own_icons), stringResource(when {
                    !ownIcons -> R.string.own_icons_summary
                    ownBack -> R.string.own_icons_done
                    else -> R.string.own_icons_working
                }), ownIcons, shapes) { on ->
                    ownIcons = on
                    Store.setOwnIcons(on)
                }
                "debug" -> SettingItem(R.drawable.ic_bug_report, stringResource(R.string.debug_log), stringResource(R.string.debug_log_summary), c.debug, shapes) { on ->
                    Store.update { it.copy(debug = on) }
                }
                "hint" -> SettingItem(R.drawable.ic_info, stringResource(R.string.move_hint), stringResource(R.string.move_hint_summary), moveHint, shapes) {
                    UiPrefs.setMoveHint(ctx, it)
                    moveHint = it
                }
                else -> NavItem(R.drawable.ic_download, stringResource(R.string.export_log),
                    stringResource(if (Edition.MODULE) R.string.export_log_summary else R.string.export_log_summary_noroot), shapes) {
                    exportLog.launch(LogExport.fileName())
                }
            }
        }
    }
}

/** Newer versions of HomeTint from its GitHub repository (not in a build a store updates). */
@Composable
private fun UpdatesScreen(nav: Nav) {
    val ctx = LocalContext.current
    Page(title = stringResource(SettingsSection.UPDATES.title), onBack = nav.back) {
        group(null, 3) { i, shapes ->
            when (i) {
                0 -> {
                    val found = AppUpdates.found
                    val checking = AppUpdates.checking
                    val summary = when {
                        checking -> stringResource(R.string.status_checking)
                        found != null -> stringResource(R.string.app_update_found, found.version)
                        AppUpdates.last == AppUpdates.Result.FAILED -> stringResource(R.string.app_update_failed)
                        AppUpdates.last == AppUpdates.Result.UP_TO_DATE && AppUpdates.checked > 0 -> stringResource(R.string.value_detail,
                            stringResource(R.string.app_update_latest),
                            stringResource(R.string.app_update_checked, android.text.format.DateUtils.formatDateTime(ctx, AppUpdates.checked,
                                android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_TIME or
                                    android.text.format.DateUtils.FORMAT_ABBREV_MONTH)),
                        )
                        else -> null
                    }
                    // (A newer version found: its page, with Update. Asked again all the same, as this is the only way
                    // to an even newer one, or to one of the other channel, while the automatic check is off.)
                    NavItem(R.drawable.ic_refresh, stringResource(R.string.app_update_check), summary, shapes, enabled = !checking) {
                        if (AppUpdates.progress == null) AppUpdates.checkNow(ctx)
                        if (found != null) UpdateActivity.open(ctx)
                    }
                }
                1 -> SettingItem(R.drawable.ic_sync, stringResource(R.string.app_update_auto), stringResource(R.string.app_update_auto_summary),
                    AppUpdates.auto, shapes) { AppUpdates.setAuto(ctx, it) }
                else -> ChoiceRow(
                    stringResource(R.string.app_update_channel), shapes,
                    listOf(false to stringResource(R.string.app_update_stable), true to stringResource(R.string.app_update_test)),
                    AppUpdates.test,
                    supporting = if (AppUpdates.test) stringResource(R.string.app_update_test_summary) else null,
                    leading = { ListIcon(R.drawable.ic_tag) },
                ) { AppUpdates.setTest(ctx, it) }
            }
        }
    }
}

/**
 * Single choice in a dialog: a selectable segmented list with radio buttons, as in the official samples. [supporting]:
 * a line under an option that says what it means.
 */
@Composable
fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T?,
    confirm: String,
    onDismiss: () -> Unit,
    supporting: (T) -> String? = { null },
    onSelect: (T) -> Unit,
) {
    // m3 dialogs: with two actions one confirms and one dismisses; the confirming one waits for a different choice.
    var choice by rememberSaveable { mutableStateOf(selected) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            // Plain 56 dp rows, the radio button leading (Compose's single-choice dialog sample; the dialog spec doesn't
            // style its list rows, and cards inside the dialog's card are a pattern it never shows).
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                options.forEach { (value, label) ->
                    val line = supporting(value)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Spacing.Space700)
                            .selectable(selected = value == choice, role = Role.RadioButton, onClick = { choice = value })
                            // (Two lines: 10 dp above and below, as an expressive list item.)
                            .padding(vertical = if (line != null) 10.dp else 0.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == choice, onClick = null)
                        Column(Modifier.padding(start = Spacing.Space150)) {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                            if (line != null) Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            val c = choice
            TextButton(shapes = ButtonDefaults.shapes(), enabled = c != null && c != selected, onClick = { if (c != null) onSelect(c) }) { Text(confirm) }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/**
 * Whether Android shows a stand-in "App info" icon for a hidden launcher entry: it does for apps that request a
 * permission (HomeTint asks for network access and to install packages) unless show_hidden_icon_apps_enabled is 0, which LSPosed's
 * manager can set. (A setting that cannot be read counts as on.)
 */
private fun syntheticIconShown(ctx: android.content.Context): Boolean {
    val requested = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions
    }.getOrNull()
    if (requested.isNullOrEmpty()) return false
    return runCatching { android.provider.Settings.Global.getInt(ctx.contentResolver, "show_hidden_icon_apps_enabled", 1) }.getOrDefault(1) != 0
}
