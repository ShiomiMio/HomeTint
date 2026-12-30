// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Context
import androidx.annotation.WorkerThread
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.Theming
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.data.AppEntry
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules

/** Cells a row of [iconGrid] has. */
@Composable
internal fun gridColumns(): Int = maxOf(4, (contentWidth() / CELL).toInt())

/**
 * [apps]' icons at once, as HomeTint draws them now: Monet icons as the launcher colours them in light or [dark], or
 * [color] icons, on the list items' colour of that mode, so a change can be judged together before it reaches the
 * launcher. One rounded card made of one item per row of [columns], so only the rows on screen are drawn. [chosen]: the
 * apps (activity targets) being chosen; null while a tap opens one.
 */
internal fun LazyListScope.iconGrid(
    apps: List<AppEntry>, d: PreviewData, color: Boolean, dark: Boolean, columns: Int, chosen: Set<String>?, onHold: (AppEntry) -> Unit, onTap: (AppEntry) -> Unit,
) {
    val rows = apps.chunked(columns)
    items(rows.size, key = { "row:" + rows[it].first().activityTarget }, contentType = { "row" }) { r ->
        val ctx = LocalContext.current
        val scheme = remember(dark, UiPrefs.colorMode, UiPrefs.style) { Theming.scheme(ctx, dark, UiPrefs.colorMode, UiPrefs.style) }
        MaterialExpressiveTheme(colorScheme = scheme) {
            val corners = MaterialTheme.shapes.large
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
                for (e in rows[r]) IconCell(e, d, color, dark, chosen?.let { e.activityTarget in it }, cell, { onHold(e) }) { onTap(e) }
                // (A short last row keeps the cells' width.)
                repeat(columns - rows[r].size) { Box(cell) }
            }
        }
    }
}

/**
 * One app: its icon and name, a single stop for screen readers ("Gmail", double-tap to edit). [chosen]: whether it is one
 * of those being chosen (in the selected list item's colour, with a check); null when none are.
 */
@Composable
private fun IconCell(
    e: AppEntry, d: PreviewData, color: Boolean, dark: Boolean, chosen: Boolean?, modifier: Modifier, onHold: () -> Unit, onTap: () -> Unit,
) {
    val ctx = LocalContext.current
    val size = LocalResources.current.getDimensionPixelSize(R.dimen.list_icon)
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .then(
                if (chosen != null) Modifier.background(if (chosen) scheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                    .toggleable(chosen, role = Role.Checkbox) { onTap() }
                else Modifier.combinedClickable(
                    onClickLabel = stringResource(R.string.edit), role = Role.Button,
                    onLongClickLabel = stringResource(R.string.select), onLongClick = onHold, onClick = onTap,
                ),
            )
            .padding(vertical = Spacing.Space100),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            if (color) {
                PreviewImage("color:${e.activityTarget}:${d.revision}:$dark", Spacing.Space700) { Previews.colorIcon(ctx, e, d.colors, size, dark) }
            } else {
                // Its Monet icon, else (no glyph: the launcher keeps it) its own icon.
                PreviewImage("app:${e.activityTarget}:${d.revision}:$dark", Spacing.Space700, { Previews.drawerIcon(ctx, e, size) }) {
                    Previews.forApp(ctx, e, d.rules, size, dark).bitmap
                }
            }
            if (chosen == true) Icon(
                painterResource(R.drawable.ic_check), contentDescription = null, tint = scheme.onPrimary,
                modifier = Modifier.align(Alignment.BottomEnd).clip(CircleShape).background(scheme.primary).padding(Spacing.Space25).size(Spacing.Space200),
            )
        }
        Text(
            e.label,
            style = MaterialTheme.typography.labelMedium,
            color = if (chosen == true) scheme.onSecondaryContainer else scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.Space50, start = Spacing.Space50, end = Spacing.Space50),
        )
    }
}

/**
 * Which of a library's icons are shown under it, colour or Monet ones: colour first, as apps have them. It stays at the
 * top while the icons scroll, so the other kind is one tap away however many there are, and choosing goes back to the
 * first ones. A library with one kind has its name there instead. [mono], [color]: whether it has any.
 */
internal fun LazyListScope.iconKinds(state: LazyListState, mono: Boolean, color: Boolean, shown: Boolean, onSelect: (Boolean) -> Unit) {
    if (!mono && !color) return
    if (mono != color) {
        item(contentType = "header", key = KINDS) { GroupHeader(stringResource(if (color) R.string.section_color else R.string.section_mono)) }
        return
    }
    stickyHeader(key = KINDS, contentType = "kinds") {
        Box(Modifier.fillMaxWidth().background(pageColor()).padding(top = Spacing.Space200, bottom = Spacing.Space100)) {
            ChoiceGroup(
                stringResource(R.string.pack_style),
                listOf(true to stringResource(R.string.section_color), false to stringResource(R.string.section_mono)), shown,
                onSelect = { v ->
                    // (Scrolled into the icons: the other kind from its start.)
                    state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == KINDS }?.index
                        ?.takeIf { v != shown && it <= state.firstVisibleItemIndex }?.let { state.requestScrollToItem(it) }
                    onSelect(v)
                },
                containerColor = MaterialTheme.colorScheme.surfaceBright,
            )
        }
    }
}

private const val KINDS = "kinds"

/** A launcher cell's width. */
private val CELL = 80.dp

/** The apps without a Monet icon (activity targets), kept for the configuration revision and app list they were found in. */
internal object MissingMono {
    @Volatile
    private var entry: Pair<Any, Set<String>>? = null

    /** The app versions a glyph could be generated for, by mode: the slow part, which no other setting changes. */
    private val generated = ConcurrentHashMap.newKeySet<String>()

    /** A few apps are resolved at once: each has its icon decoded. */
    private val few = Dispatchers.IO.limitedParallelism(4)

    /** [apps] with where each one's icon comes from (Sources.of): that tells for most of them, the others are resolved. */
    suspend fun of(ctx: Context, d: PreviewData, apps: List<Pair<AppEntry, Resolver.Source>>): Set<String> {
        val key = d.revision to apps.map { (e, source) -> version(e) to source }
        entry?.takeIf { it.first == key }?.let { return it.second }
        val missing = coroutineScope {
            apps.map { (e, source) ->
                val act = e.component.className
                val told = told(source, d.rules.find(e.pkg, act)?.kind) { Store.hasMask(d.rules.libraryFile(e.pkg, act)) }
                if (told != null) CompletableDeferred(told) else async(few) { resolved(ctx, e, d.rules) }
            }.awaitAll()
        }
        return apps.indices.filter { missing[it] }.mapTo(HashSet()) { apps[it].first.activityTarget }.also { entry = key to it }
    }

    /**
     * Whether an app has no Monet icon, as its [source] and its rule's kind tell; null: only resolving it does. (A
     * generated glyph may not come out; a picture or another app's icon chosen for it, or a library's file ([hasMask]),
     * may be gone.)
     */
    internal fun told(source: Resolver.Source, rule: Rules.Kind?, hasMask: () -> Boolean): Boolean? = when {
        rule == Rules.Kind.PKG || rule == Rules.Kind.REDRAW || rule == Rules.Kind.FILE -> null
        source == Resolver.Source.ORIGINAL -> true
        source == Resolver.Source.NATIVE || source == Resolver.Source.SYSTEM -> false
        source == Resolver.Source.LIBRARY && hasMask() -> false
        else -> null
    }

    @WorkerThread
    private fun resolved(ctx: Context, e: AppEntry, rules: Rules): Boolean {
        val key = version(e) + ":" + (rules.find(e.pkg, e.component.className)?.mode ?: rules.genMode).id
        if (key in generated) return false
        val r = runCatching { Resolver.resolve(ctx, e.component, e.info, rules, Store.localFiles) }.getOrNull()
        if (r?.glyph == null) return true
        if (r.source == Resolver.Source.GENERATED) generated += key
        return false
    }

    /** App [e] as it is installed: an update may bring an icon of its own. */
    private fun version(e: AppEntry) = e.activityTarget + "@" + e.info.applicationInfo.sourceDir
}
