// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import moe.shiomi.hometint.app.data.PackShape
import moe.shiomi.hometint.app.data.ThemedScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.foundation.layout.size
import moe.shiomi.hometint.app.MoveSettings
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import moe.shiomi.hometint.app.Theming
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ButtonDefaults
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.AppUpdates
import moe.shiomi.hometint.app.ColorMode
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.data.IconPacks
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.app.LauncherControl
import moe.shiomi.hometint.app.LogExport
import moe.shiomi.hometint.app.NightMode
import moe.shiomi.hometint.app.SchemeStyle
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.data.Backup
import moe.shiomi.hometint.app.data.AutoBackup
import moe.shiomi.hometint.app.data.Config
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.HyperOsIcons
import moe.shiomi.hometint.app.data.SystemIcons
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.format.Safe

class SettingsActivity : ComposeActivity() {
    override val dest get() = Dest.Settings

    /**
     * A backup handed to the page, with when it arrived: each one is restored once, also one that arrives while the page
     * is open (the other edition moving its settings over again), not again after rotating.
     */
    private val handed = androidx.compose.runtime.mutableStateOf<Handed?>(null)

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        val savedUri = savedInstanceState?.let { androidx.core.os.BundleCompat.getParcelable(it, KEY_URI, Uri::class.java) }
        handed.value = if (savedUri != null) Handed(savedUri, savedInstanceState.getLong(KEY_AT), savedInstanceState.getBoolean(KEY_MOVED))
        else handedOf(intent, componentName.className)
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
        handedOf(intent, intent.component?.className)?.let { handed.value = it }
    }

    // (Moved over: opened through the way in only the other edition may use.)
    private fun handedOf(i: Intent?, component: String?): Handed? =
        i?.data?.let { Handed(it, android.os.SystemClock.elapsedRealtimeNanos(), component == MoveSettings.ENTRY) }

    @Composable
    override fun Content() = SettingsScreen(ActivityNav(this), handed.value)

    companion object {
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

/**
 * Replaces the whole configuration at once (restore, reset) and offers Undo instead of asking first (m3 snackbar:
 * "Undo"), in the message held for [held]. [block] runs on the store thread and returns the snapshot Undo brings back
 * and how much came back; [done] says it. Nothing of the page is kept: it may be made anew meanwhile.
 */
private fun replaceAll(
    held: String,
    done: (android.content.res.Resources, Int) -> String,
    undoAlso: () -> Unit = {},
    block: (report: (UiTasks.Progress) -> Unit) -> Pair<Store.Snapshot, Int>,
): Boolean = UiTasks.start(SETTINGS_JOB, { report -> Store.io.submit(java.util.concurrent.Callable { block(report) }).get() }) { r ->
    r.onSuccess { (before, count) ->
        UiTasks.say(held, UiTasks.Message({ done(it, count) }, action = R.string.undo, act = {
            // (Not saved, storage full or such: said in the log; the settings stay as they are.)
            Store.io.execute { runCatching { Store.restore(before) }.onFailure { android.util.Log.w("HomeTint", "settings: undo failed", it) } }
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
        UiTasks.say(held, UiTasks.Message({ it.getString(text) }, long = false))
    }
}

/** Restores backup [uri] ([moved]: the other edition's settings moving over); false while a restore or reset runs. */
private fun startRestore(app: Context, held: String, uri: Uri, moved: Boolean): Boolean {
    // (The theme and such come back with it; Undo puts them back as well.)
    val uiBefore = UiPrefs.toJson()
    return replaceAll(
        held,
        // (How much came back, custom apps and libraries, so a restore that brought nothing shows it.)
        done = { res, count -> if (count > 0) res.getQuantityString(R.plurals.restored_count, count, count) else res.getString(R.string.restored) },
        undoAlso = {
            UiPrefs.fromJson(app, uiBefore)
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

private enum class SettingsDialog { STYLE, LANGUAGE, PACK }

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

@Composable
internal fun SettingsScreen(nav: Nav, handed: Handed? = null) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val tick = Store.tick.intValue
    val c = remember(tick) { Store.config }
    var dialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }
    // Read again when the page comes back or the language changes (the system's App languages page can change it).
    val resumed = LocalResumeCount.current
    val locale = localeKey()
    var hidden by remember(resumed) { mutableStateOf(UiPrefs.iconHidden(ctx)) }
    var moveHint by remember(resumed) { mutableStateOf(UiPrefs.moveHint(ctx)) }
    var language by remember(resumed, locale) { mutableStateOf(UiPrefs.language(ctx)) }
    // Back on this page: root may have been granted in the meantime (nothing happens while there's nothing to do).
    LaunchedEffect(resumed) { Store.syncSystemIcons() }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun say(id: Int) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(resources.getString(id))
    }
    // A restore under way: how far its images are (-1: before they start); null when none runs. Its message and Undo
    // are held outside the page, as the job is (UiTasks).
    val held = heldKey("settings")
    HeldMessages(held, snackbar)
    val job = UiTasks.running[SETTINGS_JOB]
    val restoring = job?.takeIf { it.step == STEP_RESTORING }?.fraction

    fun io(ok: Int, fail: Int, block: () -> Unit) = scope.launch {
        val r = withContext(Dispatchers.IO) { runCatching(block).isSuccess }
        say(if (r) ok else fail)
    }

    // Automatic backup: the folder it keeps the backup in, chosen in the system's folder picker.
    var autoFolder by remember { mutableStateOf(AutoBackup.folder(ctx)) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            AutoBackup.enable(ctx, tree)
            autoFolder = tree
        }
    }
    val exportDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) io(R.string.backed_up, R.string.backup_failed) {
            ctx.contentResolver.openOutputStream(uri)?.use { Backup.export(it) } ?: error("no stream")
        }
    }
    val exportLog = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) io(R.string.log_exported, R.string.export_failed) {
            ctx.contentResolver.openOutputStream(uri)?.use { LogExport.write(ctx, it) } ?: error("no stream")
        }
    }
    val app = ctx.applicationContext
    val importDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) startRestore(app, held, uri, moved = false) }
    // A backup opened or shared from another app (the other edition moving its settings over): restored once per
    // arrival, with Undo; one that arrives while another restore runs waits for it.
    var restored by rememberSaveable { mutableLongStateOf(0L) }
    val busy = job != null
    LaunchedEffect(handed, busy) {
        if (handed != null && restored != handed.at && !busy && startRestore(app, held, handed.uri, handed.moved)) restored = handed.at
    }

    val languages = listOf("" to stringResource(R.string.follow_system)) + LANGUAGES
    val appearanceHeader = stringResource(R.string.section_appearance)
    // What "follow system" means now (NavTint's rule: an automatic choice says what it resolves to).
    val systemDark = isSystemInDarkTheme()
    val config = LocalConfiguration.current
    val systemSpec by produceState<ColorMode?>(null, config.uiMode, config.colorMode) {
        value = withContext(Dispatchers.Default) { runCatching { Theming.systemSpec(ctx) }.getOrNull() }
    }
    val generalHeader = stringResource(R.string.section_general)
    val backupHeader = stringResource(R.string.section_backup)
    val updatesHeader = stringResource(R.string.section_updates)
    val advancedHeader = stringResource(R.string.section_advanced)

    val iconsHeader = stringResource(R.string.section_icons)
    val oplus = remember { moe.shiomi.hometint.app.Launchers.isOplus(ctx) }
    val hyperOs = HyperOsIcons.supported
    val moduleActive = Edition.moduleActiveState()
    val otherInstalled = remember(resumed) { runCatching { ctx.packageManager.getPackageInfo(Edition.OTHER, 0) }.isSuccess }
    var moving by remember { mutableStateOf(false) }
    // An icon pack drawn by HomeTint on a launcher that reads none (the module's PackLayer), with every feature of the
    // format: the installed packs, HomeTint's own too. (One UI Home: hooked for icon packs alone, PackLaunchers.)
    val packRow = Edition.MODULE && remember {
        moe.shiomi.hometint.app.Launchers.current(ctx) in Keys.NO_ICON_PACKS ||
            moe.shiomi.hometint.app.Launchers.home(ctx) == Keys.SAMSUNG_LAUNCHER
    }
    // (HyperOS' own launcher: the pack is drawn into the theme, HyperOsPack, so it is offered while those icons are on.)
    val themePack = Edition.MODULE && hyperOs && !packRow && c.systemIcons
    // Colour icons kept as made: as drawn inside the shape's circle, or filling the shape (Launcher3Hooks.decorate).
    val fillRow = Edition.MODULE && remember { moe.shiomi.hometint.app.Launchers.current(ctx) in Keys.NO_ICON_PACKS }
    val packs by produceState(emptyList<IconPacks.Pack>(), resumed, packRow || themePack) {
        if (packRow || themePack) value = withContext(Dispatchers.IO) { runCatching { IconPacks.list(ctx, own = true) }.getOrDefault(emptyList()) }
    }
    Page(title = stringResource(R.string.settings), onBack = nav.back, snackbar = snackbar) {
        // A restore takes a while with many libraries (every image is decoded again): its progress first, as the
        // libraries page shows an import.
        restoring?.let { p ->
            group(null, 1, id = "restoring") { _, shapes ->
                val label = stringResource(R.string.restoring)
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    shapes = shapes,
                    colors = segmentedColors(),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    leadingContent = { IconRes(R.drawable.ic_settings_backup_restore) },
                    supportingContent = {
                        val bar = Modifier.fillMaxWidth().padding(top = Spacing.Space200).semantics { contentDescription = label }
                        if (p < 0f) LinearWavyProgressIndicator(bar) else LinearWavyProgressIndicator(progress = { p }, modifier = bar)
                    },
                ) { Text(label) }
            }
        }
        // Where Monet icons show: HomeTint's home screen only, or wherever the system's themed-icon switch says.
        // (ColorOS launcher only: others follow the system switch. System icons: ColorOS' icon files, HyperOS' theme.)
        // (Where Monet icons show is the module's choice; system icon files need root: neither in the no-root edition.)
        val iconRows = buildList {
            if (oplus && moduleActive) add("scope")
            if (packRow) add("pack")
            if (fillRow) add("fill")
            if ((oplus || hyperOs) && Edition.MODULE) add("system")
            if (themePack) add("pack")
            add("kind")
        }
        if (iconRows.isNotEmpty()) group(iconsHeader, iconRows.size, key = { iconRows[it] }, id = "scope") { i, shapes ->
            if (iconRows[i] == "kind") {
                // A library's icon for one phone's Contacts, Camera, Clock… also for this phone's app of that kind.
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { Store.update { it.copy(sameKind = !c.sameKind) } },
                    shapes = shapes,
                    colors = segmentedColors(),
                    modifier = Modifier.switchRow(c.sameKind),
                    leadingContent = { IconRes(R.drawable.ic_apps) },
                    supportingContent = { Text(stringResource(R.string.same_kind_summary)) },
                    trailingContent = { SettingSwitch(c.sameKind) },
                ) { Text(stringResource(R.string.same_kind)) }
            } else if (iconRows[i] == "fill") {
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { Store.update { it.copy(fillShape = !c.fillShape) } },
                    shapes = shapes,
                    colors = segmentedColors(),
                    modifier = Modifier.switchRow(c.fillShape),
                    leadingContent = { IconRes(R.drawable.ic_zoom_in) },
                    supportingContent = { Text(stringResource(R.string.fill_shape_summary)) },
                    trailingContent = { SettingSwitch(c.fillShape) },
                ) { Text(stringResource(R.string.fill_shape)) }
            } else if (iconRows[i] == "pack") {
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { dialog = SettingsDialog.PACK },
                    shapes = shapes,
                    colors = segmentedColors(),
                    leadingContent = { IconRes(R.drawable.ic_grid_view) },
                    supportingContent = {
                        Text(if (c.launcherPack.isEmpty()) stringResource(R.string.launcher_pack_none)
                            else packs.firstOrNull { it.pkg == c.launcherPack }?.label ?: c.launcherPack)
                    },
                ) { Text(stringResource(R.string.launcher_pack)) }
            } else if (iconRows[i] == "scope") {
                ChoiceRow(
                    stringResource(R.string.themed_scope), shapes,
                    listOf(ThemedScope.HOME to stringResource(R.string.scope_home), ThemedScope.SYSTEM to stringResource(R.string.scope_system)),
                    c.scope,
                ) { v -> Store.update { it.copy(scope = v) } }
            } else {
                // Colour icons outside the launcher (ColorOS' icon files, HyperOS' theme; root): what it does, or why
                // it doesn't. (HyperOS: turning it on asks LSPosed for the system framework, ThemeGuard's scope.)
                val problem = if (!c.systemIcons) null else if (hyperOs) when (HyperOsIcons.problem) {
                    null -> null
                    HyperOsIcons.Problem.NO_ROOT -> R.string.system_icons_no_root
                    HyperOsIcons.Problem.NO_SCOPE -> R.string.system_icons_no_scope
                    HyperOsIcons.Problem.THEME -> R.string.system_icons_replaced
                    HyperOsIcons.Problem.FAILED -> R.string.system_icons_failed
                } else when (SystemIcons.problem) {
                    null -> null
                    SystemIcons.Problem.NO_ROOT -> R.string.system_icons_no_root
                    SystemIcons.Problem.ART_PLUS_OFF -> R.string.system_icons_art_off
                    SystemIcons.Problem.THEME -> R.string.system_icons_theme
                    SystemIcons.Problem.STYLE -> R.string.system_icons_style
                    SystemIcons.Problem.FAILED -> R.string.system_icons_failed
                }
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = {
                        val on = !c.systemIcons
                        Store.update { it.copy(systemIcons = on) }
                        if (on && hyperOs && moduleActive) HyperOsIcons.requestScope()
                    },
                    shapes = shapes,
                    colors = segmentedColors(),
                    modifier = Modifier.switchRow(c.systemIcons),
                    leadingContent = { IconRes(R.drawable.ic_apps) },
                    // (HyperOS: not yet tried on a Xiaomi phone.)
                    overlineContent = if (hyperOs) ({ Text(stringResource(R.string.experimental)) }) else null,
                    supportingContent = {
                        Text(stringResource(problem ?: if (hyperOs) R.string.system_icons_summary_hyperos else R.string.system_icons_summary))
                    },
                    trailingContent = { SettingSwitch(c.systemIcons) },
                ) { Text(stringResource(R.string.system_icons)) }
            }
        }
        // The palette style only applies to generated colours; hidden while the system colours are used.
        val appearance = buildList {
            add("theme")
            add("spec")
            if (UiPrefs.colorMode != ColorMode.SYSTEM) add("style")
        }
        group(appearanceHeader, appearance.size, key = { appearance[it] }, id = "appearance") { i, shapes ->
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

        val general = buildList {
            if (UiPrefs.languageSupported) add("lang")
            add("community")
            add("themes")
            add("origin_shapes")
            add("conversion")
            // (Hidden, it opens from LSPosed's module list: offered while LSPosed is there, or to show it again.)
            if (moduleActive || hidden) add("hide")
            // (The start page's hint while no framework loads HomeTint: where "don't show again" is taken back.)
            if (Edition.MODULE && !moduleActive) add("hint")
        }
        group(generalHeader, general.size, key = { general[it] }) { i, shapes ->
            if (general[i] == "hint") {
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = {
                        UiPrefs.setMoveHint(ctx, !moveHint)
                        moveHint = !moveHint
                    },
                    shapes = shapes,
                    colors = segmentedColors(),
                    modifier = Modifier.switchRow(moveHint),
                    leadingContent = { IconRes(R.drawable.ic_info) },
                    supportingContent = { Text(stringResource(R.string.move_hint_summary)) },
                    trailingContent = { SettingSwitch(moveHint) },
                ) { Text(stringResource(R.string.move_hint)) }
            } else if (general[i] == "lang") {
                NavItem(R.drawable.ic_language, stringResource(R.string.language),
                    languages.firstOrNull { it.first == nearestLanguage(language) }?.second ?: language, shapes) { dialog = SettingsDialog.LANGUAGE }
            } else if (general[i] == "themes") {
                // The Huawei / Honor themes page and "Install as theme" (on by default where the system has the theme app).
                val on = moe.shiomi.hometint.app.data.HwtThemes.shown(ctx)
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { UiPrefs.setThemes(ctx, !on) },
                    shapes = shapes,
                    colors = segmentedColors(),
                    modifier = Modifier.switchRow(on),
                    leadingContent = { IconRes(R.drawable.ic_file_open) },
                    supportingContent = { Text(stringResource(R.string.themes_setting_summary)) },
                    trailingContent = { SettingSwitch(on) },
                ) { Text(stringResource(R.string.themes)) }
            } else if (general[i] == "conversion") {
                // What a library written as a theme or an icon pack holds: the library itself too, or only what works.
                ChoiceRow(
                    stringResource(R.string.conversion), shapes,
                    listOf(true to stringResource(R.string.conversion_full), false to stringResource(R.string.conversion_effective)),
                    UiPrefs.fullConversion,
                    supporting = stringResource(if (UiPrefs.fullConversion) R.string.conversion_full_summary else R.string.conversion_effective_summary),
                    leading = { IconRes(R.drawable.ic_sync) },
                ) { UiPrefs.setFullConversion(ctx, it) }
            } else if (general[i] == "origin_shapes") {
                // The OriginOS shape on the pack screen (on by default where the launcher cuts packs' icons to it).
                val on = PackShape.offered(ctx)
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { UiPrefs.setOriginShapes(ctx, !on) },
                    shapes = shapes,
                    colors = segmentedColors(),
                    modifier = Modifier.switchRow(on),
                    leadingContent = { IconRes(R.drawable.ic_grid_view) },
                    supportingContent = { Text(stringResource(R.string.origin_shapes_summary)) },
                    trailingContent = { SettingSwitch(on) },
                ) { Text(stringResource(R.string.origin_shapes)) }
            } else if (general[i] == "community") {
                // The community libraries, the network use one can switch off (About still loads the contributors).
                val on = UiPrefs.community
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { UiPrefs.setCommunity(ctx, !on) },
                    shapes = shapes,
                    colors = segmentedColors(),
                    modifier = Modifier.switchRow(on),
                    leadingContent = { IconRes(R.drawable.ic_cloud_download) },
                    supportingContent = { Text(stringResource(R.string.community_setting_summary)) },
                    trailingContent = { SettingSwitch(on) },
                ) { Text(stringResource(R.string.community)) }
            } else {
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = {
                        UiPrefs.setIconHidden(ctx, !hidden)
                        hidden = !hidden
                    },
                    shapes = shapes,
                    colors = segmentedColors(),
                    modifier = Modifier.switchRow(hidden),
                    leadingContent = { IconRes(R.drawable.ic_visibility_off) },
                    supportingContent = {
                        // Hidden, but Android puts an "App info" icon back: the one switch that stops it.
                        val synthetic = remember(hidden) { hidden && syntheticIconShown(ctx) }
                        if (synthetic) Text(stringResource(R.string.hide_icon_synthetic), color = MaterialTheme.colorScheme.error)
                        else Text(stringResource(R.string.hide_icon_summary))
                    },
                    trailingContent = { SettingSwitch(hidden) },
                ) { Text(stringResource(R.string.hide_icon)) }
            }
        }

        // Newer versions of HomeTint from its GitHub repository (not in a build a store updates).
        if (AppUpdates.available) {
            val updateRows = listOf("check", "auto", "channel")
            group(updatesHeader, updateRows.size, key = { updateRows[it] }) { i, shapes ->
                when (updateRows[i]) {
                    "check" -> {
                        val found = AppUpdates.found
                        val checking = AppUpdates.checking
                        val summary = when {
                            checking -> stringResource(R.string.status_checking)
                            found != null -> stringResource(R.string.app_update_found, found.version)
                            AppUpdates.last == AppUpdates.Result.FAILED -> stringResource(R.string.app_update_failed)
                            AppUpdates.last == AppUpdates.Result.UP_TO_DATE && AppUpdates.checked > 0 -> stringResource(R.string.app_update_latest) + "\n" +
                                stringResource(R.string.app_update_checked, android.text.format.DateUtils.formatDateTime(ctx, AppUpdates.checked,
                                    android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_TIME or
                                        android.text.format.DateUtils.FORMAT_ABBREV_MONTH))
                            else -> null
                        }
                        // (A newer version found: its page, with Update.)
                        NavItem(R.drawable.ic_refresh, stringResource(R.string.app_update_check), summary, shapes, enabled = !checking) {
                            if (found != null) UpdateActivity.open(ctx) else AppUpdates.checkNow(ctx)
                        }
                    }
                    "auto" -> {
                        val on = AppUpdates.auto
                        SegmentedListItem(
                            verticalAlignment = listItemAlignment(),
                            onClick = { AppUpdates.setAuto(ctx, !on) },
                            shapes = shapes,
                            colors = segmentedColors(),
                            modifier = Modifier.switchRow(on),
                            leadingContent = { IconRes(R.drawable.ic_sync) },
                            supportingContent = { Text(stringResource(R.string.app_update_auto_summary)) },
                            trailingContent = { SettingSwitch(on) },
                        ) { Text(stringResource(R.string.app_update_auto)) }
                    }
                    else -> ChoiceRow(
                        stringResource(R.string.app_update_channel), shapes,
                        listOf(false to stringResource(R.string.app_update_stable), true to stringResource(R.string.app_update_test)),
                        AppUpdates.test,
                        supporting = if (AppUpdates.test) stringResource(R.string.app_update_test_summary) else null,
                        leading = { IconRes(R.drawable.ic_tag) },
                    ) { AppUpdates.setTest(ctx, it) }
                }
            }
        }

        // (Reset only while the configuration differs from a new one: otherwise it would do nothing. Moving over while
        // the other edition is installed, either way.)
        val backupRows = buildList {
            add("export")
            add("auto")
            add("import")
            if (otherInstalled) add("move")
            if (c != Config()) add("reset")
        }
        group(backupHeader, backupRows.size, key = { backupRows[it] }) { i, shapes ->
            when (backupRows[i]) {
                "export" -> NavItem(R.drawable.ic_backup, stringResource(R.string.export_backup), null, shapes) {
                    exportDoc.launch("hometint-backup-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) + ".zip")
                }
                // On: the folder it backs up to (or that the last backup failed); turning it on asks for the folder.
                "auto" -> {
                    val on = autoFolder != null
                    SegmentedListItem(
                        verticalAlignment = listItemAlignment(),
                        onClick = {
                            if (on) {
                                AutoBackup.disable(ctx)
                                autoFolder = null
                            } else pickFolder.launch(null)
                        },
                        shapes = shapes,
                        colors = segmentedColors(),
                        modifier = Modifier.switchRow(on),
                        leadingContent = { IconRes(R.drawable.ic_settings_backup_restore) },
                        supportingContent = when {
                            on && AutoBackup.failed -> ({ Text(stringResource(R.string.auto_backup_failed), color = MaterialTheme.colorScheme.error) })
                            on -> AutoBackup.folderName?.let { name -> { Text(stringResource(R.string.auto_backup_to, name)) } }
                            else -> null
                        },
                        trailingContent = { SettingSwitch(on) },
                    ) { Text(stringResource(R.string.auto_backup)) }
                }
                "import" -> NavItem(R.drawable.ic_settings_backup_restore, stringResource(R.string.import_backup), null, shapes, enabled = job == null) {
                    importDoc.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                }
                // Settings over to the other edition, as a backup it restores with Undo (the start page's move, both ways).
                "move" -> SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = {
                        if (!moving) scope.launch {
                            moving = true
                            val intent = withContext(Dispatchers.IO) { runCatching { MoveSettings.intent(ctx) }.getOrNull() }
                            moving = false
                            if (intent == null || runCatching { ctx.startActivity(intent) }.isFailure) say(R.string.backup_failed)
                        }
                    },
                    shapes = shapes,
                    colors = segmentedColors(),
                    leadingContent = { IconRes(R.drawable.ic_backup) },
                    supportingContent = { Text(stringResource(R.string.move_summary)) },
                    // (Writing the backup takes a few seconds with many libraries.)
                    trailingContent = if (moving) ({ LoadingIndicator(Modifier.size(Spacing.Space600)) }) else null,
                ) { Text(stringResource(if (Edition.MODULE) R.string.move_to_noroot else R.string.move_to_lsposed)) }
                else -> NavItem(R.drawable.ic_reset_settings, stringResource(R.string.reset_all), null, shapes, enabled = job == null) {
                    replaceAll(held, done = { res, _ -> res.getString(R.string.reset_done) }) { Store.reset() to 0 }
                }
            }
        }

        // The launcher rows act through the module (restarting also through root, for the system icon files); the debug
        // log is the module's. The no-root edition keeps the log export.
        val advanced = buildList {
            if (moduleActive || Edition.MODULE && c.systemIcons) add("restart")
            if (moduleActive) add("refresh")
            if (Edition.MODULE) add("debug")
            add("log")
        }
        group(advancedHeader, advanced.size, key = { advanced[it] }) { i, shapes ->
            when (advanced[i]) {
                "restart" -> NavItem(R.drawable.ic_restart_alt, stringResource(R.string.restart_launcher), null, shapes) {
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { LauncherControl.restart(ctx) }
                        if (r == LauncherControl.Result.FAILED) {
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(resources.getString(R.string.restart_failed), withDismissAction = true, duration = SnackbarDuration.Long)
                        } else {
                            say(R.string.restarting)
                        }
                    }
                }
                "refresh" -> NavItem(R.drawable.ic_refresh, stringResource(R.string.refresh_icons), null, shapes) {
                    Store.refreshLauncher()
                    say(R.string.refreshed)
                }
                "debug" -> SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { Store.update { it.copy(debug = !c.debug) } },
                    shapes = shapes,
                    colors = segmentedColors(),
                    modifier = Modifier.switchRow(c.debug),
                    leadingContent = { IconRes(R.drawable.ic_bug_report) },
                    supportingContent = { Text(stringResource(R.string.debug_log_summary)) },
                    trailingContent = { SettingSwitch(c.debug) },
                ) { Text(stringResource(R.string.debug_log)) }
                else -> NavItem(R.drawable.ic_download, stringResource(R.string.export_log),
                    stringResource(if (Edition.MODULE) R.string.export_log_summary else R.string.export_log_summary_noroot), shapes) {
                    exportLog.launch(LogExport.fileName())
                }
            }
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
        SettingsDialog.PACK -> ChoiceDialog(
            title = stringResource(R.string.launcher_pack),
            options = listOf("" to stringResource(R.string.launcher_pack_none)) + packs.map { it.pkg to it.label },
            selected = c.launcherPack,
            confirm = stringResource(R.string.apply),
            onDismiss = { dialog = null },
        ) { v ->
            dialog = null
            Store.update { it.copy(launcherPack = v) }
        }
        null -> Unit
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
