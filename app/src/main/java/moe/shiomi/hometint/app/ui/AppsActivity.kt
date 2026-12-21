// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AppBarWithSearch
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.rememberContainedSearchBarState
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.data.AppEntry
import moe.shiomi.hometint.app.data.Apps
import moe.shiomi.hometint.app.data.LauncherPackGlyph
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Sources
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules

/** All launcher apps with their home-screen icon; also used to pick an app to borrow a layer from. */
class AppsActivity : ComposeActivity() {
    override val dest get() = if (intent.getBooleanExtra(EXTRA_PICK, false)) null else Dest.Apps

    @Composable
    override fun Content() {
        val pick = intent.getBooleanExtra(EXTRA_PICK, false)
        AppsScreen(ActivityNav(this), pick) { component ->
            setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_COMPONENT, component))
            finish()
        }
    }

    companion object {
        const val EXTRA_PICK = "pick"
        const val EXTRA_COMPONENT = "component"
    }
}

/** [pack]: its glyph is the launcher's icon pack's monochrome layer (LauncherPackGlyph), in place of [source]'s. */
private class AppItem(val entry: AppEntry, val source: Resolver.Source, val custom: Boolean, val scale: Float, val pack: Boolean = false)

private enum class AppFilter(val label: Int) {
    ALL(R.string.filter_all), CUSTOM(R.string.filter_custom), NATIVE(R.string.stage_native),
    LIBRARY(R.string.stage_library), SYSTEM(R.string.stage_system), GENERATED(R.string.stage_generated),
    ORIGINAL(R.string.source_art),
}

private class AppsData(val items: List<AppItem>, val rules: Rules, val revision: Long)

/** [pick]: choose an app with its own monochrome layer and hand its component to [onPick]. */
@Composable
internal fun AppsScreen(nav: Nav, pick: Boolean = false, onPick: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val tick = Store.tick.intValue
    // Again on every return to the page: apps may have been installed or removed meanwhile (cheap when not).
    val resumed = LocalResumeCount.current
    val data by produceState<AppsData?>(null, tick, localeKey(), resumed) {
        value = withContext(Dispatchers.IO) { runCatching { loadApps(ctx, pick) }.getOrNull() }
    }
    var filter by rememberSaveable { mutableStateOf(AppFilter.ALL) }
    // Several apps at once: a long press starts choosing (the bar then says how many and what can be done to them).
    var choosing by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf(listOf<String>()) }
    var editing by rememberSaveable { mutableStateOf(false) }
    // The list, or the icons as a grid as HomeTint draws them (what was the icon preview); the last one is kept.
    var grid by rememberSaveable { mutableStateOf(!pick && UiPrefs.appsGrid(ctx)) }
    val snackbar = remember { SnackbarHostState() }
    val held = heldKey(if (pick) "apps_pick" else "apps")
    HeldMessages(held, snackbar)
    BackHandler(choosing) {
        choosing = false
        chosen = emptyList()
    }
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
            if (chosen.isEmpty()) choosing = false
        },
    )
    val text = rememberTextFieldState()
    val searchState = rememberContainedSearchBarState()
    SearchShortcutEffect(searchState)
    UndoShortcutEffect(snackbar)
    val scope = rememberCoroutineScope()
    val scrollBehavior = SearchBarDefaults.enterAlwaysSearchBarScrollBehavior()
    val (colors, expandedColors) = searchBarColors(searchState)
    val hint = stringResource(if (pick) R.string.pick_app else R.string.search_apps)
    ActivityTitle(stringResource(if (pick) R.string.pick_app else R.string.apps))
    val loading = stringResource(R.string.loading)
    val open: (AppItem) -> Unit = { item ->
        if (pick) onPick(item.entry.component.flattenToString()) else nav.open(Dest.AppDetail(item.entry.component.flattenToString()))
    }
    val inputField = @Composable {
        SearchBarDefaults.InputField(
            textFieldState = text,
            searchBarState = searchState,
            colors = colors.searchBarColors.inputFieldColors,
            onSearch = { scope.launch { searchState.animateToCollapsed() } },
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
                val all = data?.items.orEmpty().filter { matches(it, filter) }.map { it.entry.activityTarget }
                TopAppBar(
                    title = { Text(pluralStringResource(R.plurals.selected_count, chosen.size, chosen.size)) },
                    navigationIcon = {
                        BackButton({
                            choosing = false
                            chosen = emptyList()
                        }, R.drawable.ic_close, stringResource(R.string.close))
                    },
                    actions = {
                        // (Each only while it would do something: Select all until the apps shown are the ones chosen.)
                        if (all.isNotEmpty() && chosen.toSet() != all.toSet()) {
                            TextButton(shapes = ButtonDefaults.shapes(), onClick = { chosen = all }) { Text(stringResource(R.string.select_all)) }
                        }
                        if (chosen.isNotEmpty()) {
                            TooltipIconButton(R.drawable.ic_edit, stringResource(R.string.batch_source), TooltipAnchorPosition.Below) { editing = true }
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
                    TooltipIconButton(
                        if (grid) R.drawable.ic_reorder else R.drawable.ic_grid_view,
                        stringResource(if (grid) R.string.view_list else R.string.view_grid),
                        TooltipAnchorPosition.Below,
                    ) {
                        grid = !grid
                        UiPrefs.setAppsGrid(ctx, grid)
                    }
                }),
            )
            ExpandedSearch(state = searchState, inputField = inputField, colors = expandedColors) {
                val q = text.text.toString().trim()
                val d = data
                val results = if (q.isEmpty() || d == null) emptyList() else d.items.filter {
                    it.entry.label.contains(q, true) || it.entry.pkg.contains(q, true)
                }
                if (q.isNotEmpty() && d != null && results.isEmpty()) NoResults(stringResource(R.string.no_matching_apps))
                else LazyColumn(contentPadding = PaddingValues(horizontal = windowMargin(), vertical = Spacing.Space100)) {
                    appGroup(results, d, pick, open, selection)
                }
            }
        },
    ) { padding ->
        // List and grid swap with a fade through (Material motion: the old view fades out, the new one fades in from
        // 92 % scale), on the theme's expressive springs.
        val motion = androidx.compose.material3.MaterialTheme.motionScheme
        androidx.compose.animation.AnimatedContent(
            targetState = grid,
            transitionSpec = {
                (androidx.compose.animation.fadeIn(motion.defaultEffectsSpec()) +
                    androidx.compose.animation.scaleIn(motion.defaultSpatialSpec(), initialScale = 0.92f)) togetherWith
                    androidx.compose.animation.fadeOut(motion.fastEffectsSpec())
            },
            label = "appsView",
        ) { showGrid ->
        if (showGrid) {
            IconGrid(padding, snackbar) { e -> nav.open(Dest.AppDetail(e.component.flattenToString())) }
            return@AnimatedContent
        }
        val d = data
        if (d == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                LoadingIndicator(Modifier.semantics { contentDescription = loading })
            }
            return@AnimatedContent
        }
        val shown = d.items.filter { matches(it, filter) }
        // Filters that would show nothing are left out.
        val filters = AppFilter.entries.filter { f -> f == AppFilter.ALL || f == filter || d.items.any { matches(it, f) } }
        val listState = rememberLazyListState()
        LazyColumn(state = listState, contentPadding = listPadding(padding), modifier = Modifier.scrollbar(listState)) {
            if (!pick) {
                item(contentType = "chips") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.Space100)) {
                        items(filters) { f ->
                            FilterChip(shapes = FilterChipDefaults.shapes(), selected = f == filter, onClick = { filter = f }, label = { ChipLabel(stringResource(f.label)) },
                                leadingIcon = filterCheck(f == filter))
                        }
                    }
                }
            }
            // (The filter chosen may show nothing once its apps were changed; picking, no app may have its own layer.)
            if (shown.isEmpty()) item(contentType = "empty") { NoResults(stringResource(R.string.no_matching_apps)) }
            else appGroup(shown, d, pick, open, selection)
        }
    }
    }
    StatusBarProtection()
    }
    if (editing) {
        ChoiceDialog(
            title = stringResource(R.string.batch_source),
            options = BATCH.map { it.first to stringResource(it.second) },
            selected = null,
            confirm = stringResource(R.string.apply),
            onDismiss = { editing = false },
        ) { kind ->
            editing = false
            val targets = chosen.toList()
            choosing = false
            chosen = emptyList()
            // (Outside the page, its message and Undo held for it: a rotation meanwhile loses neither.)
            val app = ctx.applicationContext
            UiTasks.scope.launch {
                val before = withContext(Dispatchers.IO) { batchSet(app, targets, kind) } ?: return@launch
                UiTasks.say(held, UiTasks.Message({ it.getQuantityString(R.plurals.changed_apps, before.size, before.size) }, action = R.string.undo, act = {
                    Store.keepFilesForUndo()
                    Store.update { c -> c.copy(rules = LinkedHashMap(c.rules).apply { before.forEach { (k, v) -> if (v == null) remove(k) else put(k, v) } }) }
                }))
            }
        }
    }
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

/**
 * Sets apps [targets] (activity targets) to source [kind], each keeping its size (and a generated icon its mode); what
 * their rules were, for Undo, or null if nothing changed.
 */
internal fun batchSet(ctx: Context, targets: List<String>, kind: Rules.Kind): Map<String, moe.shiomi.hometint.app.data.AppRule?>? {
    val apps = Apps.load(ctx).associateBy { it.activityTarget }
    val c = Store.config
    val next = LinkedHashMap<String, moe.shiomi.hometint.app.data.AppRule?>()
    for (t in targets) {
        val e = apps[t] ?: continue
        val key = Apps.targetOf(e)
        val old = c.rules[e.activityTarget] ?: c.rules[e.pkg]
        val s = old?.scale ?: 1f
        val rule = when (kind) {
            Rules.Kind.GENERATED -> moe.shiomi.hometint.app.data.AppRule(kind, mode = old?.takeIf { it.kind == Rules.Kind.GENERATED }?.mode, scale = s)
            else -> moe.shiomi.hometint.app.data.AppRule(kind, scale = s)
        }
        next[key] = rule.takeUnless { it.isNoop }
    }
    if (next.isEmpty()) return null
    val before = next.keys.associateWith { c.rules[it] }
    Store.keepFilesForUndo()
    Store.update { cfg -> cfg.copy(rules = LinkedHashMap(cfg.rules).apply { next.forEach { (k, v) -> if (v == null) remove(k) else put(k, v) } }) }
    return before
}

private fun LazyListScope.appGroup(list: List<AppItem>, d: AppsData?, pick: Boolean, open: (AppItem) -> Unit, selection: Selection? = null) {
    if (d == null) return
    group(null, list.size, key = { list[it].entry.activityTarget }) { i, shapes ->
        val item = list[i]
        val target = item.entry.activityTarget
        val ctx = LocalContext.current
        val resources = LocalResources.current
        val selected = !pick && openBeside(Dest.AppDetail(item.entry.component.flattenToString())) == true
        // Where its icon comes from (its size after it, when not the usual one), then whether it has settings of its own.
        val from = (if (item.pack) stringResource(R.string.launcher_pack) else Labels.source(ctx, item.source)).let { s ->
            if (item.scale != 1f && item.source != Resolver.Source.ORIGINAL) stringResource(R.string.value_detail, s, Labels.percent(item.scale)) else s
        }
        val parts = lines(from, if (item.custom) stringResource(R.string.filter_custom) else null)
        val leading: @Composable () -> Unit = {
            val size = resources.getDimensionPixelSize(R.dimen.list_icon)
            // (Keys as every page draws them: the app's own layer and its Monet icon apart, each in the system's light
            // or dark colours, as the launcher shows them; the grid and the create page share the "app:" ones.)
            val dark = androidx.compose.foundation.isSystemInDarkTheme()
            if (pick) {
                PreviewImage("native:${item.entry.activityTarget}:$dark", Spacing.Space700, { Previews.drawerIcon(ctx, item.entry, size) }) {
                    Previews.themed(ctx, Resolver.nativeMono(ctx.packageManager, item.entry.info), size, dark)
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
                trailingContent = { Checkbox(checked = on, onCheckedChange = null) },
            ) { Text(item.entry.label) }
            return@group
        }
        SegmentedListItem(
            selected = selected,
            verticalAlignment = listItemAlignment(),
            onClick = { open(item) },
            onLongClick = selection?.let { s -> { s.start(target) } },
            shapes = shapes,
            colors = segmentedColors(),
            leadingContent = leading,
            supportingContent = { Text(if (pick) item.entry.pkg else parts) },
        ) { Text(item.entry.label) }
    }
}

private fun matches(i: AppItem, f: AppFilter) = when (f) {
    AppFilter.ALL -> true
    AppFilter.CUSTOM -> i.custom
    AppFilter.NATIVE -> i.source == Resolver.Source.NATIVE
    AppFilter.LIBRARY -> i.source == Resolver.Source.LIBRARY
    AppFilter.SYSTEM -> i.source == Resolver.Source.SYSTEM
    AppFilter.GENERATED -> i.source == Resolver.Source.GENERATED && !i.pack
    AppFilter.ORIGINAL -> i.source == Resolver.Source.ORIGINAL && !i.pack
}

private fun loadApps(ctx: Context, pick: Boolean): AppsData {
    val t0 = android.os.SystemClock.elapsedRealtime()
    val rules = Store.previewRules()
    val revision = Store.revision
    val c = Store.config
    val items = Apps.load(ctx).mapNotNull { e ->
        if (pick) {
            if (!Sources.hasNative(ctx, e)) null else AppItem(e, Resolver.Source.NATIVE, false, 1f)
        } else {
            val rule = Apps.ruleFor(c, e).second
            val source = Sources.of(ctx, e, rules)
            AppItem(e, source, rule != null, rules.scale * (rule?.scale ?: 1f), LauncherPackGlyph.applies(ctx, e, rules, source))
        }
    }
    // (Timing for the log export, which carries the app's logcat on purpose.)
    @Suppress("LogConditional")
    android.util.Log.i("HomeTint", "apps list: ${items.size} apps in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
    return AppsData(items, rules, revision)
}
