// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AppBarWithSearch
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberContainedSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.data.AppEntry
import moe.shiomi.hometint.app.data.AppRule
import moe.shiomi.hometint.app.data.Apps
import moe.shiomi.hometint.app.data.ColorRule
import moe.shiomi.hometint.app.data.LauncherPackGlyph
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Sources
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules

/** All launcher apps with their home-screen icon; also used to pick an app to borrow a layer from. */
class AppsActivity : ComposeActivity() {
    override val dest get() = if (intent.getBooleanExtra(EXTRA_PICK, false)) null else Dest.Apps

    @Composable
    override fun Content() {
        val pick = intent.getBooleanExtra(EXTRA_PICK, false)
        AppsScreen(ActivityNav(this), pick, intent.getBooleanExtra(EXTRA_ANY, false), intent.getBooleanExtra(EXTRA_MISSING, false)) { component ->
            setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_COMPONENT, component))
            finish()
        }
    }

    companion object {
        const val EXTRA_PICK = "pick"

        /** With [EXTRA_PICK]: every app, not only those with a monochrome layer of their own. */
        const val EXTRA_ANY = "any"

        /** Opens on the apps without a Monet icon. */
        const val EXTRA_MISSING = "missing"
        const val EXTRA_COMPONENT = "component"
    }
}

/**
 * [pack]: its glyph is the launcher's icon pack's monochrome layer (LauncherPackGlyph), in place of [source]'s. [color]:
 * where its colour icon is from (null: the system's), [customColor]: chosen for this app.
 */
private class AppItem(
    val entry: AppEntry, val source: Resolver.Source, val custom: Boolean, val scale: Float, val pack: Boolean = false,
    val color: String? = null, val customColor: Boolean = false,
)

/** From this width (Compact windows of a usual phone) the bar has room for its three buttons beside the search. */
private val ROOM_FOR_ALL = 400.dp

/** What is shown: of the Monet icons ([mono]) or the colour icons ([color]). */
private enum class AppFilter(val label: Int, val mono: Boolean = true, val color: Boolean = false, val colorLabel: Int = label) {
    ALL(R.string.filter_all, color = true), MISSING(R.string.preview_no_mono, color = true, colorLabel = R.string.preview_no_color),
    CUSTOM(R.string.filter_custom, color = true), NATIVE(R.string.stage_native), LIBRARY(R.string.stage_library, color = true),
    SYSTEM(R.string.stage_system), GENERATED(R.string.stage_generated),
}

/** [own]: an app is being picked for something else than its Monet icon: each shows as itself. [oplus]: on ColorOS (Labels.original). */
private class AppsData(val items: List<AppItem>, val preview: PreviewData, val own: Boolean = false, val oplus: Boolean = false) {
    val rules get() = preview.rules
    val revision get() = preview.revision
}

/**
 * Every app's icon, as a list (what each comes from) or as a grid (how they look together): Monet or colour, light or
 * dark, all or some of them; holding one starts choosing several to change at once. [missing]: opens on the apps without
 * a Monet icon. [pick]: choose an app with its own monochrome layer ([any]: any app) and hand its component to [onPick].
 */
@Composable
internal fun AppsScreen(nav: Nav, pick: Boolean = false, any: Boolean = false, missing: Boolean = false, onPick: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val tick = Store.tick.intValue
    // Again on every return to the page: apps may have been installed or removed meanwhile (cheap when not).
    val resumed = LocalResumeCount.current
    val data by produceState<AppsData?>(null, tick, localeKey(), resumed) {
        value = withContext(Dispatchers.IO) { runCatching { loadApps(ctx, pick, any) }.getOrNull() }
    }
    var picked by rememberSaveable { mutableStateOf(if (missing) AppFilter.MISSING else AppFilter.ALL) }
    // Monet or colour icons (at first the ones the home screen shows); in light or dark.
    var color by rememberSaveable { mutableStateOf(!pick && !missing && UiPrefs.showsColor(ctx)) }
    val appDark = isDark()
    var dark by rememberSaveable { mutableStateOf(appDark) }
    val filter = picked.takeIf { if (color) it.color else it.mono } ?: AppFilter.ALL
    // (Colour icons look the same in both modes but for those with a picture for dark mode: the choice only then.)
    val hasDark = remember(data) { data?.preview?.colors?.values?.any { v -> v.count { it == ':' } >= 2 } == true }
    val themed = !color || hasDark
    val showDark = if (themed) dark else appDark
    // The apps without a Monet icon (the launcher keeps their own): some are resolved once more for it, so only while asked for.
    val noMono by produceState<Set<String>?>(null, data, !color && filter == AppFilter.MISSING) {
        val d = data
        value = if (d == null || color || filter != AppFilter.MISSING) null else withContext(Dispatchers.IO) { MissingMono.of(ctx, d.preview, d.items.map { it.entry to it.source }) }
    }
    // Several apps at once: the button in the bar or a long press starts choosing (the bar then says how many and what can be done to them).
    var choosing by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf(listOf<String>()) }
    // The search it was started from: only the apps found are listed then, whatever the filter, until choosing ends.
    var within by rememberSaveable { mutableStateOf("") }
    fun endChoosing() {
        choosing = false
        chosen = emptyList()
        within = ""
    }
    // (No wish where no library takes any: the community's server may be without them.)
    val wishes by produceState(false, UiPrefs.community) { value = withContext(Dispatchers.IO) { CommunityFeature.takesWishes(ctx) } }
    var editing by rememberSaveable { mutableStateOf<BatchEdit?>(null) }
    // The list, or the icons as a grid as HomeTint draws them (what was the icon preview); the last one is kept.
    var grid by rememberSaveable { mutableStateOf(!pick && UiPrefs.appsGrid(ctx)) }
    val snackbar = remember { SnackbarHostState() }
    val held = heldKey(if (pick) "apps_pick" else "apps")
    HeldMessages(held, snackbar)
    BackHandler(choosing) { endChoosing() }
    val selection = if (pick) null else Selection(
        active = choosing,
        chosen = chosen.toSet(),
        start = { target ->
            choosing = true
            chosen = listOf(target)
        },
        toggle = { target ->
            chosen = if (target in chosen) chosen - target else chosen + target
            // The last one unticked ends choosing, as it began with the first (no bar for none, with nothing to do).
            if (chosen.isEmpty()) endChoosing()
        },
    )
    fun listed(i: AppItem) = if (within.isEmpty()) matches(i, filter, color, noMono) else found(i.entry.label, i.entry.pkg, within)
    val text = rememberTextFieldState()
    val searchState = rememberContainedSearchBarState()
    SearchShortcutEffect(searchState)
    UndoShortcutEffect(snackbar)
    val keyboard = LocalSoftwareKeyboardController.current
    val scrollBehavior = SearchBarDefaults.enterAlwaysSearchBarScrollBehavior()
    val (colors, expandedColors) = searchBarColors(searchState)
    val hint = stringResource(if (pick) R.string.pick_app else R.string.search_apps)
    ActivityTitle(stringResource(if (pick) R.string.pick_app else R.string.apps))
    val loading = stringResource(R.string.loading)
    val open: (AppItem) -> Unit = { item ->
        if (pick) onPick(item.entry.component.flattenToString()) else nav.open(Dest.AppDetail(item.entry.component.flattenToString(), color))
    }
    // Changes the apps [targets]; the message (and its Undo) is held outside the page, so a rotation meanwhile loses neither.
    fun change(targets: List<String>, change: BatchChange) {
        val app = ctx.applicationContext
        UiTasks.scope.launch {
            val before = withContext(Dispatchers.IO) { batchEdit(app, targets, change) } ?: return@launch
            UiTasks.say(held, UiTasks.Message({ it.getQuantityString(R.plurals.changed_apps, before.count, before.count) }, action = R.string.undo, act = { before.undo() }))
        }
    }
    // The same for the chosen ones, which ends choosing.
    fun apply(change: BatchChange) {
        val targets = chosen.toList()
        endChoosing()
        change(targets, change)
    }
    val inputField = @Composable {
        SearchBarDefaults.InputField(
            textFieldState = text,
            searchBarState = searchState,
            colors = colors.searchBarColors.inputFieldColors,
            // (What was found stays: the page under the search shows everything again.)
            onSearch = { keyboard?.hide() },
            placeholder = { Text(hint, modifier = Modifier.clearAndSetSemantics {}) },
            leadingIcon = { SearchLeading(searchState) },
            trailingIcon = searchTrailing(text),
        )
    }
    Box {
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = pageColor(),
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (choosing) {
                // (m3 app bars: a contextual bar while items are selected: how many, closing, and what to do.)
                val all = data?.items.orEmpty().filter(::listed).map { it.entry.activityTarget }
                TopAppBar(
                    // (Said when choosing starts and with each one chosen.)
                    title = {
                        Text(pluralStringResource(R.plurals.selected_count, chosen.size, chosen.size),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    },
                    navigationIcon = {
                        BackButton(::endChoosing, R.drawable.ic_close, stringResource(R.string.close))
                    },
                    actions = {
                        // (Each only while it would do something: Select all until the apps shown are the ones chosen.)
                        if (all.isNotEmpty() && chosen.toSet() != all.toSet()) {
                            TextButton(shapes = ButtonDefaults.shapes(), onClick = { chosen = all }) { Text(stringResource(R.string.select_all)) }
                        }
                        if (chosen.isNotEmpty()) {
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                TooltipIconButton(R.drawable.ic_edit, stringResource(R.string.edit), TooltipAnchorPosition.Below) { menu = true }
                                DropdownMenuPopup(expanded = menu, onDismissRequest = { menu = false }) {
                                    ActionItems(BatchEdit.entries.map { e ->
                                        Triple(e.label, e.icon) { if (e == BatchEdit.RESET) apply { _, _ -> null to null } else editing = e }
                                    } + listOfNotNull(Triple(R.string.wish_make, R.drawable.ic_wand_stars) {
                                        val packages = chosen.map { it.substringBefore('/') }.distinct()
                                        endChoosing()
                                        WishActivity.open(ctx, apps = packages)
                                    }.takeIf { wishes })) { menu = false }
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = pageColor(), scrolledContainerColor = pageColor()),
                )
                return@Scaffold
            }
            AppBarWithSearch(
                state = searchState,
                inputField = inputField,
                colors = colors,
                windowInsets = SearchBarDefaults.windowInsets,
                scrollBehavior = scrollBehavior,
                navigationIcon = nav.back?.takeIf { showsBack() }?.let { back -> { BackButton(back) } },
                actions = if (pick) null else ({
                    // (Beside a search bar on a narrow window there is room for the first and a menu.)
                    val view = Triple(if (grid) R.string.view_list else R.string.view_grid, if (grid) R.drawable.ic_reorder else R.drawable.ic_grid_view) {
                        grid = !grid
                        UiPrefs.setAppsGrid(ctx, grid)
                    }
                    val mode = Triple(if (dark) R.string.show_light else R.string.show_dark, if (dark) R.drawable.ic_light_mode else R.drawable.ic_dark_mode) { dark = !dark }
                    val more = listOfNotNull(mode.takeIf { themed }, view)
                    TooltipIconButton(R.drawable.ic_checklist, stringResource(R.string.select), TooltipAnchorPosition.Below) { choosing = true }
                    if (LocalWindowInfo.current.containerDpSize.width < ROOM_FOR_ALL && more.size > 1) ActionsMenu(more)
                    else more.forEach { (label, icon, run) -> TooltipIconButton(icon, stringResource(label), TooltipAnchorPosition.Below, onClick = run) }
                }),
            )
            ExpandedSearch(state = searchState, inputField = inputField, colors = expandedColors) {
                val q = text.text.toString().trim()
                val d = data
                val results = if (q.isEmpty() || d == null) emptyList() else d.items.filter { found(it.entry.label, it.entry.pkg, q) }
                // (Held here: the page goes on with what was found.)
                val holding = selection?.let { s ->
                    Selection(s.active, s.chosen, start = { target ->
                        within = q
                        s.start(target)
                    }, s.toggle)
                }
                if (q.isNotEmpty() && d != null && results.isEmpty()) NoResults(stringResource(R.string.no_matching_apps))
                else LazyColumn(contentPadding = PaddingValues(horizontal = windowMargin(), vertical = Spacing.Space100)) {
                    appGroup(results, d, pick, color, showDark, open, holding)
                }
            }
        },
    ) { padding ->
        // List and grid swap with a fade through (Material motion: the old view fades out, then the new one fades in from
        // 92 % scale): what AnimatedContent does by itself.
        androidx.compose.animation.AnimatedContent(targetState = grid, label = "appsView") { showGrid ->
        // (What a search found starts at its top; the whole list is where it was afterwards.)
        val wholeState = rememberLazyListState()
        val foundState = key(within) { rememberLazyListState() }
        val listState = if (within.isEmpty()) wholeState else foundState
        val columns = gridColumns()
        LazyColumn(state = listState, contentPadding = listPadding(padding), modifier = Modifier.scrollbar(listState)) {
            if (!pick) {
                group(null, 1, id = "choices") { _, shapes ->
                    ChoiceRow(
                        stringResource(R.string.pack_style), shapes,
                        listOf(false to stringResource(R.string.section_mono), true to stringResource(R.string.section_color)),
                        color,
                    ) { color = it }
                }
            }
            val d = data
            if (d == null || (within.isEmpty() && !color && filter == AppFilter.MISSING && noMono == null)) {
                item(contentType = "loading", key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
                        LoadingIndicator(Modifier.semantics { contentDescription = loading })
                    }
                }
                return@LazyColumn
            }
            val shown = d.items.filter(::listed)
            if (!pick && within.isEmpty()) {
                // Filters that would show nothing are left out. (Whether an app has no Monet icon takes longer: always there.)
                val filters = AppFilter.entries.filter { f ->
                    (if (color) f.color else f.mono) && (f == AppFilter.ALL || f == filter || f == AppFilter.MISSING || d.items.any { matches(it, f, color, noMono) })
                }
                item(contentType = "chips", key = "chips") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.Space100), modifier = Modifier.padding(vertical = Spacing.Space100)) {
                        items(filters) { f ->
                            FilterChip(shapes = FilterChipDefaults.shapes(), selected = f == filter, onClick = { picked = f },
                                label = { ChipLabel(stringResource(if (color) f.colorLabel else f.label)) }, leadingIcon = filterCheck(f == filter))
                        }
                    }
                }
            }
            // Apps without a Monet icon: a library that may have them, or a generated one for each at once (Undo).
            if (!pick && !color && !choosing && filter == AppFilter.MISSING && shown.isNotEmpty()) item(contentType = "action", key = "generate") {
                FlowRow(horizontalArrangement = ButtonGroupDefaults.HorizontalArrangement) {
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = {
                        change(shown.map { it.entry.activityTarget }, batchSource(Rules.Kind.GENERATED))
                    }) { Text(stringResource(R.string.preview_generate)) }
                    TextButton(shapes = ButtonDefaults.shapes(), onClick = { nav.open(Dest.AddLibrary) }) { Text(stringResource(R.string.library_actions)) }
                }
            }
            when {
                // (The filter chosen may show nothing once its apps were changed; picking, no app may have its own layer.)
                shown.isEmpty() -> item(contentType = "empty", key = "empty") { NoResults(stringResource(R.string.no_matching_apps)) }
                showGrid -> iconGrid(shown.map { it.entry }, d.preview, color, showDark, columns,
                    chosen = if (choosing) selection?.chosen else null, onHold = { selection?.start?.invoke(it.activityTarget) }) { e ->
                    if (choosing) selection?.toggle?.invoke(e.activityTarget) else nav.open(Dest.AppDetail(e.component.flattenToString(), color))
                }
                else -> appGroup(shown, d, pick, color, showDark, open, selection)
            }
        }
    }
    }
    StatusBarProtection()
    }
    when (editing) {
        BatchEdit.SOURCE -> ChoiceDialog(
            title = stringResource(R.string.batch_source),
            options = BATCH.map { (kind, label) -> kind to stringResource(if (kind == Rules.Kind.NONE) Labels.original(data?.oplus == true) else label) },
            selected = null,
            confirm = stringResource(R.string.apply),
            onDismiss = { editing = null },
        ) { kind ->
            editing = null
            apply(batchSource(kind))
        }
        BatchEdit.COLOR -> ChoiceDialog(
            title = stringResource(R.string.batch_color),
            options = listOf(false to stringResource(R.string.opt_auto), true to stringResource(R.string.color_icon_system)),
            selected = null,
            confirm = stringResource(R.string.apply),
            onDismiss = { editing = null },
        ) { system ->
            editing = null
            apply { rule, _ -> rule to if (system) ColorRule(null) else null }
        }
        BatchEdit.SCALE -> ScaleDialog(onDismiss = { editing = null }) { v ->
            editing = null
            apply { rule, colorRule -> (rule?.copy(scale = v) ?: AppRule(Rules.Kind.AUTO, scale = v)) to colorRule }
        }
        BatchEdit.RESET, null -> Unit
    }
}

/** What can be changed for several apps at once. */
private enum class BatchEdit(val label: Int, val icon: Int) {
    SOURCE(R.string.batch_source, R.drawable.ic_palette), SCALE(R.string.batch_scale, R.drawable.ic_zoom_in),
    COLOR(R.string.batch_color, R.drawable.ic_collections), RESET(R.string.reset_app, R.drawable.ic_reset_settings),
}

/** One size for every chosen app: taken only when it is confirmed. */
@Composable
private fun ScaleDialog(onDismiss: () -> Unit, onDone: (Float) -> Unit) {
    var scale by rememberSaveable { mutableFloatStateOf(1f) }
    val state = remember { SliderState(scale * 100f, 0, Keys.MIN_SCALE * 100f..Keys.MAX_SCALE * 100f) }
    val label = stringResource(R.string.scale)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.batch_scale)) },
        text = {
            Column {
                Text(Labels.percent(scale), modifier = Modifier.clearAndSetSemantics {})
                Slider(
                    state = state,
                    onValueChange = {
                        state.value = Math.round(it).toFloat()
                        scale = state.value / 100f
                    },
                    modifier = Modifier.semantics {
                        contentDescription = label
                        stateDescription = Labels.percent(scale)
                    },
                )
            }
        },
        confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { onDone(scale) }) { Text(stringResource(R.string.apply)) } },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** What a long press on the list started: whether apps are being chosen, which (activity targets), and how to change that. */
private class Selection(val active: Boolean, val chosen: Set<String>, val start: (String) -> Unit, val toggle: (String) -> Unit)

/** The Monet icon sources several apps can be set to at once (the ones that need nothing chosen per app). */
private val BATCH = listOf(
    Rules.Kind.AUTO to R.string.opt_auto,
    Rules.Kind.NATIVE to R.string.stage_native,
    Rules.Kind.GENERATED to R.string.stage_generated,
    Rules.Kind.NONE to R.string.source_art,
)

/** An app's settings (its Monet icon's and its colour icon's; null: none) made into others. */
internal typealias BatchChange = (AppRule?, ColorRule?) -> Pair<AppRule?, ColorRule?>

/** Source [kind] for each app, which keeps its size (and a generated icon its mode). */
internal fun batchSource(kind: Rules.Kind): BatchChange = { old, color ->
    AppRule(kind, mode = old?.takeIf { it.kind == kind && kind == Rules.Kind.GENERATED }?.mode, scale = old?.scale ?: 1f) to color
}

/** The settings of the [count] apps changed at once, as they were. */
internal class BatchBefore(val count: Int, private val rules: Map<String, AppRule?>, private val colors: Map<String, ColorRule?>) {
    fun undo() {
        Store.keepFilesForUndo()
        Store.update { c ->
            c.copy(
                rules = LinkedHashMap(c.rules).apply { rules.forEach { (k, v) -> if (v == null) remove(k) else put(k, v) } },
                colorRules = LinkedHashMap(c.colorRules).apply { colors.forEach { (k, v) -> if (v == null) remove(k) else put(k, v) } },
            )
        }
    }
}

/** Changes apps [targets] (activity targets) by [change]; what their settings were, or null if there was nothing to change. */
internal fun batchEdit(ctx: Context, targets: List<String>, change: BatchChange): BatchBefore? {
    val apps = Apps.load(ctx).associateBy { it.activityTarget }
    val c = Store.config
    val rules = LinkedHashMap(c.rules)
    val colors = LinkedHashMap(c.colorRules)
    val touched = LinkedHashSet<String>()
    var count = 0
    for (t in targets) {
        val e = apps[t] ?: continue
        val key = Apps.targetOf(e)
        val (rule, color) = change(c.rules[e.activityTarget] ?: c.rules[e.pkg], c.colorRules[e.activityTarget] ?: c.colorRules[e.pkg])
        // (An app without settings of its own has none under either name.)
        val r = rule?.takeUnless { it.isNoop }
        if (r == null) rules -= setOf(e.activityTarget, e.pkg) else rules[key] = r
        if (color == null) colors -= setOf(e.activityTarget, e.pkg) else colors[key] = color
        touched += listOf(e.activityTarget, e.pkg, key)
        count++
    }
    if (count == 0) return null
    Store.keepFilesForUndo()
    Store.update { it.copy(rules = rules, colorRules = colors) }
    return BatchBefore(count, touched.associateWith { c.rules[it] }, touched.associateWith { c.colorRules[it] })
}

private fun LazyListScope.appGroup(
    list: List<AppItem>, d: AppsData?, pick: Boolean, color: Boolean, dark: Boolean, open: (AppItem) -> Unit, selection: Selection? = null,
) {
    if (d == null) return
    group(null, list.size, key = { list[it].entry.activityTarget }) { i, shapes ->
        val item = list[i]
        val target = item.entry.activityTarget
        val ctx = LocalContext.current
        val resources = LocalResources.current
        val selected = if (pick) null else openBeside(Dest.AppDetail(item.entry.component.flattenToString()))
        // Where its icon comes from (its size after it, when not the usual one); one with settings of its own says so at the end.
        val from = (if (item.pack) stringResource(R.string.launcher_pack) else Labels.source(ctx, item.source, d.oplus)).let { s ->
            if (item.scale != 1f && item.source != Resolver.Source.ORIGINAL) stringResource(R.string.value_detail, s, Labels.percent(item.scale)) else s
        }
        val parts = if (color) item.color ?: stringResource(R.string.color_icon_system) else from
        // (Not where the source is that setting: a picture or an app chosen for it.)
        val set = if (color) item.customColor else item.custom && item.source !in CHOSEN
        val own = if (pick || !set) null else stringResource(R.string.filter_custom)
        val leading: @Composable () -> Unit = {
            val size = resources.getDimensionPixelSize(R.dimen.list_icon)
            // (Keys as every page draws them: the app's own layer and its Monet icon apart, each in light or dark
            // colours; the grid and the create page share the "app:" ones.)
            if (pick && d.own) {
                PreviewImage("drawer:${item.entry.activityTarget}", Spacing.Space700) { Previews.drawerIcon(ctx, item.entry, size) }
            } else if (pick) {
                PreviewImage("native:${item.entry.activityTarget}:$dark", Spacing.Space700, { Previews.drawerIcon(ctx, item.entry, size) }) {
                    Previews.themed(ctx, Resolver.nativeMono(ctx.packageManager, item.entry.info), size, dark)
                }
            } else if (color) {
                PreviewImage("color:${item.entry.activityTarget}:${d.revision}:$dark", Spacing.Space700) {
                    Previews.colorIcon(ctx, item.entry, d.preview.colors, size, dark)
                }
            } else {
                PreviewImage("app:${item.entry.activityTarget}:${d.revision}:$dark", Spacing.Space700, { Previews.drawerIcon(ctx, item.entry, size) }) {
                    Previews.forApp(ctx, item.entry, d.rules, size, dark).bitmap
                }
            }
        }
        if (selection?.active == true) {
            val on = target in selection.chosen
            SegmentedListItem(
                checked = on,
                onCheckedChange = { selection.toggle(target) },
                verticalAlignment = listItemAlignment(),
                shapes = shapes,
                colors = segmentedColors(),
                leadingContent = leading,
                supportingContent = { Text(parts) },
                trailingContent = trailing(own) { Checkbox(checked = on, onCheckedChange = null) },
            ) { Text(item.entry.label) }
            return@group
        }
        val choose = selection?.let { s -> { s.start(target) } }
        val chooseText = stringResource(R.string.select)
        val under = @Composable { Text(if (pick) item.entry.pkg else parts) }
        // (Selected or not only where a page is beside the list: elsewhere each row would be read out as a choice.)
        if (selected != null) SegmentedListItem(
            selected = selected, verticalAlignment = listItemAlignment(), onClick = { open(item) }, onLongClick = choose, onLongClickLabel = chooseText,
            shapes = shapes, colors = segmentedColors(), leadingContent = leading, supportingContent = under, trailingContent = trailing(own),
        ) { Text(item.entry.label) }
        else SegmentedListItem(
            verticalAlignment = listItemAlignment(), onClick = { open(item) }, onLongClick = choose, onLongClickLabel = chooseText,
            shapes = shapes, colors = segmentedColors(), leadingContent = leading, supportingContent = under, trailingContent = trailing(own),
        ) { Text(item.entry.label) }
    }
}

/** Sources only a setting for the app itself gives. */
private val CHOSEN = setOf(Resolver.Source.RULE_FILE, Resolver.Source.RULE_PKG, Resolver.Source.RULE_REDRAW)

/** Whether a search for [query] finds app [pkg], called [label]. */
internal fun found(label: String, pkg: String, query: String) = label.contains(query, true) || pkg.contains(query, true)

private fun matches(i: AppItem, f: AppFilter, color: Boolean, noMono: Set<String>?) = when (f) {
    AppFilter.ALL -> true
    AppFilter.CUSTOM -> if (color) i.customColor else i.custom
    AppFilter.MISSING -> if (color) i.color == null else noMono?.contains(i.entry.activityTarget) == true
    AppFilter.NATIVE -> i.source == Resolver.Source.NATIVE
    AppFilter.LIBRARY -> if (color) i.color != null && !i.customColor else i.source == Resolver.Source.LIBRARY
    AppFilter.SYSTEM -> i.source == Resolver.Source.SYSTEM
    AppFilter.GENERATED -> i.source == Resolver.Source.GENERATED && !i.pack
}

private fun loadApps(ctx: Context, pick: Boolean, any: Boolean): AppsData {
    val t0 = android.os.SystemClock.elapsedRealtime()
    val rules = Store.previewRules()
    val revision = Store.revision
    val c = Store.config
    val apps = Apps.load(ctx)
    val colors = if (pick) emptyMap() else Store.colorMap(c, null)
    val items = apps.mapNotNull { e ->
        if (pick) {
            if (!any && !Sources.hasNative(ctx, e)) null else AppItem(e, Resolver.Source.NATIVE, false, 1f)
        } else {
            val rule = Apps.ruleFor(c, e).second
            val source = Sources.of(ctx, e, rules)
            val own = c.colorRules[e.activityTarget] ?: c.colorRules[e.pkg]
            val from = (colors[e.activityTarget] ?: colors[e.pkg])?.takeIf { it != "-" }?.let {
                own?.let { r ->
                    ctx.getString(when (r.from) {
                        "library" -> R.string.stage_library
                        "pack" -> R.string.opt_pack
                        else -> R.string.color_image
                    })
                } ?: ctx.getString(R.string.stage_library)
            }
            AppItem(e, source, rule != null, rules.scale * (rule?.scale ?: 1f), LauncherPackGlyph.applies(ctx, e, rules, source), from, own != null)
        }
    }
    // (Timing for the log export, which carries the app's logcat on purpose.)
    @Suppress("LogConditional")
    android.util.Log.i("HomeTint", "apps list: ${items.size} apps in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
    return AppsData(items, PreviewData(apps, rules, colors, revision), own = any, oplus = Launchers.isOplus(ctx))
}
