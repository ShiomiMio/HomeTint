// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.Theming
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.data.AppEntry
import moe.shiomi.hometint.app.data.Apps
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules

/**
 * Every app's icon at once, as HomeTint draws them now: its Monet icons (light or dark, as the launcher colours them
 * in each mode) or its colour icons (those of the applied libraries and the ones set app by app, else the app's own),
 * so a change can be judged together before it reaches the launcher. Filters find the apps without one and the ones set
 * by hand; apps without a Monet icon can all be given a generated one at once (Undo). Tapping an icon opens that app's
 * page to change it; the grid follows when coming back. One list item per row of icons, so only the rows on screen
 * are drawn. It is App icons' grid view (the page's other view is the list).
 */

/** The apps and what draws them (read off the main thread). */
private class PreviewData(
    val apps: List<AppEntry>,
    val rules: Rules,
    val colors: Map<String, String>,
    val revision: Long,
)

private enum class Filter { ALL, MISSING, CUSTOM }

/** App icons as a grid, under the page's bar ([padding]); [open] opens an app's page, [snackbar] is the page's. */
@Composable
fun IconGrid(padding: PaddingValues, snackbar: SnackbarHostState, open: (AppEntry) -> Unit) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val tick = Store.tick.intValue
    val resumed = LocalResumeCount.current
    val scope = rememberCoroutineScope()
    val data by produceState<PreviewData?>(null, tick, resumed) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val c = Store.config
                val apps = Apps.load(ctx)
                PreviewData(apps, Store.previewRules(c), Store.colorMap(c, null), Store.revision)
            }.getOrNull()
        }
    }
    var color by rememberSaveable { mutableStateOf(false) }
    val appDark = isDark()
    var dark by rememberSaveable { mutableStateOf(appDark) }
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    // The apps without a Monet icon (the launcher keeps their own): every app resolved once more, so only while that
    // filter is on.
    val wantNoMono = !color && filter == Filter.MISSING
    val noMono by produceState<Set<String>?>(null, data, wantNoMono) {
        val d = data
        value = if (d == null || !wantNoMono) null else {
            // (Once per configuration and app list: switching the filter again, or coming back, is instant.)
            val key = d.revision to d.apps.map { it.activityTarget }
            MissingMono.get(key) ?: withContext(Dispatchers.IO) {
                d.apps.filter { e -> runCatching { Resolver.resolve(ctx, e.component, e.info, d.rules, Store.localFiles).glyph == null }.getOrDefault(true) }
                    .mapTo(HashSet()) { it.activityTarget }
            }.also { MissingMono.put(key, it) }
        }
    }
    // (Colour icons look the same in both modes but for those with a picture for dark mode: the choice only then.)
    val hasDark = remember(data) { data?.colors?.values?.any { v -> v.count { it == ':' } >= 2 } == true }
    val themed = !color || hasDark
    val showDark = themed && dark
    val scheme = remember(showDark, UiPrefs.colorMode, UiPrefs.style) { Theming.scheme(ctx, showDark, UiPrefs.colorMode, UiPrefs.style) }
    val columns = maxOf(4, ((windowWidthDp() - windowMargin() * 2) / CELL).toInt())
    val listState = rememberLazyListState()
    LazyColumn(state = listState, contentPadding = listPadding(padding), modifier = Modifier.scrollbar(listState)) {
        // Monet or colour icons; in light or dark.
        group(null, if (themed) 2 else 1, id = "choices") { i, shapes ->
            if (i == 0) {
                ChoiceRow(
                    stringResource(R.string.pack_style), shapes,
                    listOf(false to stringResource(R.string.section_mono), true to stringResource(R.string.section_color)),
                    color,
                ) { color = it }
            } else {
                ChoiceRow(
                    stringResource(R.string.theme), shapes,
                    listOf(false to stringResource(R.string.theme_light), true to stringResource(R.string.theme_dark)),
                    dark,
                ) { dark = it }
            }
        }
        item(contentType = "chips", key = "filters") {
            val options = listOf(
                Filter.ALL to stringResource(R.string.filter_all),
                Filter.MISSING to stringResource(if (color) R.string.preview_no_color else R.string.preview_no_mono),
                Filter.CUSTOM to stringResource(R.string.filter_custom),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.Space100), modifier = Modifier.padding(top = Spacing.Space200)) {
                options.forEach { (f, label) ->
                    FilterChip(shapes = FilterChipDefaults.shapes(), selected = filter == f, onClick = { filter = f },
                        label = { ChipLabel(label) }, leadingIcon = filterCheck(filter == f))
                }
            }
        }
        val d = data
        val missing = noMono
        if (d == null || (wantNoMono && missing == null)) {
            item(contentType = "loading") {
                Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) { LoadingIndicator() }
            }
            return@LazyColumn
        }
        val c = Store.config
        val shown = d.apps.filter { e ->
            when (filter) {
                Filter.ALL -> true
                Filter.MISSING -> if (color) (d.colors[e.activityTarget] ?: d.colors[e.pkg]).let { it == null || it == "-" } else missing?.contains(e.activityTarget) == true
                Filter.CUSTOM -> if (color) e.activityTarget in c.colorRules || e.pkg in c.colorRules else e.activityTarget in c.rules || e.pkg in c.rules
            }
        }
        // Apps without a Monet icon: all given a generated one at once, as App icons' batch change does (Undo).
        if (!color && filter == Filter.MISSING && shown.isNotEmpty()) {
            item(contentType = "action", key = "generate") {
                FilledTonalButton(shapes = ButtonDefaults.shapes(), modifier = Modifier.padding(top = Spacing.Space200), onClick = {
                    val targets = shown.map { it.activityTarget }
                    scope.launch {
                        val before = withContext(Dispatchers.IO) { batchSet(ctx, targets, Rules.Kind.GENERATED) } ?: return@launch
                        snackbar.currentSnackbarData?.dismiss()
                        val r = snackbar.showSnackbar(resources.getQuantityString(R.plurals.changed_apps, before.size, before.size),
                            actionLabel = resources.getString(R.string.undo), duration = SnackbarDuration.Long)
                        if (r == SnackbarResult.ActionPerformed) {
                            Store.keepFilesForUndo()
                            Store.update { cfg -> cfg.copy(rules = LinkedHashMap(cfg.rules).apply { before.forEach { (k, v) -> if (v == null) remove(k) else put(k, v) } }) }
                        }
                    }
                }) { Text(stringResource(R.string.preview_generate) + " (" + shown.size + ")") }
            }
        }
        if (shown.isEmpty()) {
            item(contentType = "empty") { NoResults(stringResource(R.string.no_matching_apps)) }
            return@LazyColumn
        }
        // The icons on the list items' colour, in the scheme of the mode they are shown for: one rounded card made of
        // one item per row.
        val rows = shown.chunked(columns)
        items(rows.size, key = { "row:" + rows[it].first().activityTarget }, contentType = { "row" }) { r ->
            MaterialExpressiveTheme(colorScheme = scheme) {
                val corners = MaterialTheme.shapes.extraLarge
                val zero = CornerSize(0.dp)
                val shape = when {
                    rows.size == 1 -> corners
                    r == 0 -> corners.copy(bottomStart = zero, bottomEnd = zero)
                    r == rows.size - 1 -> corners.copy(topStart = zero, topEnd = zero)
                    else -> corners.copy(all = zero)
                }
                Row(
                    Modifier
                        .padding(top = if (r == 0) Spacing.Space200 else 0.dp)
                        .fillMaxWidth()
                        .clip(shape)
                        .background(MaterialTheme.colorScheme.surfaceBright)
                        .padding(top = if (r == 0) Spacing.Space200 else 0.dp, bottom = if (r == rows.size - 1) Spacing.Space200 else 0.dp),
                ) {
                    val cell = Modifier.weight(1f)
                    for (e in rows[r]) {
                        IconCell(e, d, color, showDark, cell) { open(e) }
                    }
                    // (A short last row keeps the cells' width.)
                    repeat(columns - rows[r].size) { Box(cell) }
                }
            }
        }
    }
}

/** One app: its icon and name, a single stop for screen readers ("Gmail", double-tap to edit) that opens its page. */
@Composable
private fun IconCell(e: AppEntry, d: PreviewData, color: Boolean, dark: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val size = LocalResources.current.getDimensionPixelSize(R.dimen.list_icon)
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = stringResource(R.string.edit), role = Role.Button, onClick = onClick)
            .padding(vertical = Spacing.Space100),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (color) {
            PreviewImage("color:${e.activityTarget}:${d.revision}:$dark", Spacing.Space700) { Previews.colorIcon(ctx, e, d.colors, size, dark) }
        } else {
            // Its Monet icon, else (no glyph: the launcher keeps it) its own icon.
            PreviewImage("app:${e.activityTarget}:${d.revision}:$dark", Spacing.Space700, { Previews.drawerIcon(ctx, e, size) }) {
                Previews.forApp(ctx, e, d.rules, size, dark).bitmap
            }
        }
        Text(
            e.label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.Space50, start = Spacing.Space50, end = Spacing.Space50),
        )
    }
}

/** A launcher cell's width. */
private val CELL = 80.dp

/** The apps without a Monet icon, for the configuration revision and app list it was worked out for. */
private object MissingMono {
    @Volatile
    private var entry: Pair<Any, Set<String>>? = null

    fun get(key: Any): Set<String>? = entry?.takeIf { it.first == key }?.second

    fun put(key: Any, apps: Set<String>) {
        entry = key to apps
    }
}
