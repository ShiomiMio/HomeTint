// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// What a new version of a library changes, shown as list sections: its info, icons added, changed (before and after),
// removed. Used by the import preview (an update before it is installed) and the changes page (after).
package moe.shiomi.hometint.app.ui

import android.util.LruCache
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Diff
import moe.shiomi.hometint.app.data.DiffIcon
import moe.shiomi.hometint.app.data.IconSrc
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.MetaChange
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.format.Safe

/** Cells per row and their size in a grid of icons filling the page's width (at least 64 dp each, 8 dp between). */
@Composable
internal fun iconGridCells(): Pair<Int, Dp> {
    val width = (windowWidthDp() - windowMargin() * 2).value.toInt()
    val columns = maxOf(4, (width + 8) / 72)
    return columns to ((width - 8 * (columns - 1)) / columns).coerceAtLeast(48).dp
}

/**
 * What an icon is called on screen: the name of the app it is for when that app is on this device (a library's file is
 * often named after its package), else its own name.
 */
@Composable
internal fun iconLabel(icon: DiffIcon): String {
    val ctx = LocalContext.current
    val pkg = icon.target?.substringBefore('/') ?: return shownName(icon.name)
    val key = pkg + "|" + LocalConfiguration.current.locales.toLanguageTags()
    // (Asking for it may open the app's APK: not while the list is drawn. It comes after the icon, once.)
    var label by remember(key, icon.name) { mutableStateOf(appLabels[key]) }
    LaunchedEffect(key, icon.name) {
        if (label == null) label = withContext(Dispatchers.IO) {
            runCatching { ctx.packageManager.let { pm -> pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } }.getOrNull()
                ?.takeIf { it.isNotBlank() }?.also { appLabels.put(key, it) } ?: shownName(icon.name)
        }
    }
    return label ?: ""
}

/** App names [iconLabel] has read, by package and language. */
private val appLabels = LruCache<String, String>(1000)

/** An icon's [name] as it is said: of one named after its file in an app's folder ("com.app/icon"), the app's part. */
internal fun shownName(name: String): String =
    if (Safe.PACKAGE.matches(name.substringBefore('/')) && '/' in name) name.replace(FILE_KIND, "") else name

private val FILE_KIND = Regex("[/_](icon|monochrome)$")

/** One icon of a comparison at [size]: a Monet icon drawn in the theme's colours, a colour icon as it is. */
@Composable
internal fun DiffImage(icon: DiffIcon, size: Dp, description: String? = iconLabel(icon)) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val px = with(LocalDensity.current) { size.roundToPx() }
    val key = when (val s = icon.src) {
        is IconSrc.Stored -> "diff:${s.file}:$px"
        is IconSrc.InZip -> "diffzip:${s.zip.name}:${s.path}:${icon.color}:$px"
    }
    PreviewImage(key, size, description = description) {
        when (val s = icon.src) {
            is IconSrc.Stored -> if (icon.color) Store.color(s.file)?.let { if (it.width == px) it else it.scale(px, px) }
            else Store.mask(s.file)?.let { Previews.themed(ctx, it.toDrawable(resources), px) }
            is IconSrc.InZip -> if (icon.color) Libraries.thumbnail(s.zip, s.path, px)
            else Libraries.thumbnail(s.zip, s.path, 432)?.let { Previews.themed(ctx, it.toDrawable(resources), px) }
        }
    }
}

/** [list] as rows of [columns] cells of [cell], under [header]. */
internal fun LazyListScope.iconGrid(header: String, list: List<DiffIcon>, columns: Int, cell: Dp, id: String) {
    if (list.isEmpty()) return
    item(contentType = "header", key = "h:$id") { GroupHeader(header) }
    items(list.chunked(columns).withIndex().toList(), contentType = { "row" }, key = { "r:$id:${it.index}" }) { (_, row) ->
        Row(Modifier.fillMaxWidth().padding(vertical = Spacing.Space50), horizontalArrangement = Arrangement.spacedBy(Spacing.Space100)) {
            row.forEach { DiffImage(it, cell) }
        }
    }
}

/**
 * Icons that changed: one row each, named after its app, with the icon before and after it (the before one first, in
 * reading order) at the list's image size. Screen readers hear the name only once.
 */
internal fun LazyListScope.changedIcons(header: String, pairs: List<Pair<DiffIcon, DiffIcon>>, id: String) {
    group(header, pairs.size, key = { it }, id = id) { i, shapes ->
        val (before, after) = pairs[i]
        SegmentedListItem(
            shapes = shapes,
            colors = segmentedColors(),
            verticalAlignment = listItemAlignment(),
            leadingContent = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.Space100),
                    modifier = Modifier.clearAndSetSemantics {}) {
                    DiffImage(before, Spacing.Space700, null)
                    ListIcon(R.drawable.ic_arrow_forward)
                    DiffImage(after, Spacing.Space700, null)
                }
            },
        ) { Text(iconLabel(after)) }
    }
}

/**
 * What [diff] changes, as sections: the info that changed and how many icons were added, changed, removed or stayed
 * (one group), then the icons added, changed and removed. Null: still being worked out (a loading indicator). (Headers
 * come from [res]: the list is built outside composition.)
 */
internal fun LazyListScope.diffSections(diff: Diff?, columns: Int, cell: Dp, id: String, res: android.content.res.Resources) {
    if (diff == null) {
        val label = res.getString(R.string.diff_comparing)
        group(null, 1, id = "$id:loading") { _, shapes ->
            SegmentedListItem(
                shapes = shapes, colors = segmentedColors(), verticalAlignment = listItemAlignment(),
                leadingContent = { ListLoading(Modifier.semantics { contentDescription = label }) },
            ) { Text(label) }
        }
        return
    }
    val meta = diff.meta
    group(res.getString(R.string.library_changes), meta.size + 1, id = "$id:changes") { i, shapes ->
        if (i < meta.size) MetaRow(meta[i], shapes) else CountsRow(diff, shapes)
    }
    fun plural(id: Int, n: Int) = res.getQuantityString(id, n, n)
    iconGrid(plural(R.plurals.diff_added, diff.added.size), diff.added, columns, cell, "$id:added")
    changedIcons(plural(R.plurals.diff_changed, diff.changed.size), diff.changed, "$id:changed")
    iconGrid(plural(R.plurals.diff_removed, diff.removed.size), diff.removed, columns, cell, "$id:removed")
}

@Composable
private fun MetaRow(m: MetaChange, shapes: androidx.compose.material3.ListItemShapes) {
    val label = when (m.field) {
        MetaChange.Field.NAME -> R.string.library_name
        MetaChange.Field.VERSION -> R.string.library_version
        MetaChange.Field.AUTHOR -> R.string.library_author
        MetaChange.Field.LICENSE -> R.string.library_license
        MetaChange.Field.HOMEPAGE -> R.string.library_homepage
        MetaChange.Field.DESCRIPTION -> R.string.library_description
    }
    // (A description is long: the new one alone. The others: before and after; an empty side as a dash.)
    val text = if (m.field == MetaChange.Field.DESCRIPTION) m.new.ifEmpty { "—" }
    else stringResource(R.string.value_change, m.old.ifEmpty { "—" }, m.new.ifEmpty { "—" })
    SegmentedListItem(
        shapes = shapes, colors = segmentedColors(), verticalAlignment = listItemAlignment(),
        supportingContent = { Text(text) },
    ) { Text(stringResource(label)) }
}

@Composable
private fun CountsRow(diff: Diff, shapes: androidx.compose.material3.ListItemShapes) {
    val parts = buildList {
        if (diff.added.isNotEmpty()) add(pluralStringResource(R.plurals.diff_added, diff.added.size, diff.added.size))
        if (diff.changed.isNotEmpty()) add(pluralStringResource(R.plurals.diff_changed, diff.changed.size, diff.changed.size))
        if (diff.removed.isNotEmpty()) add(pluralStringResource(R.plurals.diff_removed, diff.removed.size, diff.removed.size))
    }
    SegmentedListItem(
        shapes = shapes, colors = segmentedColors(), verticalAlignment = listItemAlignment(),
        leadingContent = { ListIcon(R.drawable.ic_collections) },
        supportingContent = if (diff.unchanged > 0) ({ Text(pluralStringResource(R.plurals.diff_unchanged, diff.unchanged, diff.unchanged)) }) else null,
    ) { Text(if (parts.isEmpty()) stringResource(R.string.diff_no_icon_changes) else listPhrase(parts)) }
}
