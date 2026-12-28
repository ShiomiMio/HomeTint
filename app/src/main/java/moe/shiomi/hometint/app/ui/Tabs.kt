// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// The app's top-level pages under a navigation bar, or beside a rail on wide windows.
package moe.shiomi.hometint.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.NavigationItemIconPosition
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.WideNavigationRail
import androidx.compose.material3.WideNavigationRailItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import moe.shiomi.hometint.R

/** A top-level page. */
enum class Tab(val label: Int, val icon: Int, val selectedIcon: Int) {
    HOME(R.string.tab_home, R.drawable.ic_home, R.drawable.ic_home_fill),
    LIBRARIES(R.string.tab_libraries, R.drawable.ic_collections, R.drawable.ic_collections_fill),
    COMMUNITY(R.string.tab_community, R.drawable.ic_groups, R.drawable.ic_groups_fill),
    MAKE(R.string.tab_make, R.drawable.ic_design_services, R.drawable.ic_design_services_fill),
}

/** The active destination tapped again: its page goes back to the top (m3 navigation bar › Behavior). */
internal val LocalTabReselected = staticCompositionLocalOf<SharedFlow<Unit>?> { null }

/** Runs [toTop] when the page's own tab is tapped again. */
@Composable
internal fun ReselectEffect(toTop: suspend () -> Unit) {
    val taps = LocalTabReselected.current ?: return
    LaunchedEffect(taps) { taps.collect { toTop() } }
}

/**
 * [list] back at its top with the bar above it whole again: [offset] is how far that is scrolled away, [set] moves it (a
 * list scrolled by the app doesn't tell its bar).
 */
internal suspend fun backToTop(list: LazyListState, offset: Float, set: (Float) -> Unit) = coroutineScope {
    if (offset != 0f) launch { animate(offset, 0f) { v, _ -> set(v) } }
    list.animateScrollToItem(0)
}

/** Whether the tabs are on the rail here (m3 rail: from expanded windows on, in the list pane too; the bar below that). */
@Composable
internal fun showsRail(): Boolean = LocalPane.current == Embedding.Pane.LIST || windowWidthDp() >= EXPANDED_WIDTH

/** Whether a dialog takes a bottom sheet's place (m3 Bottom sheets: modal ones are for phones): in an expanded window, its panes too. */
@Composable
internal fun dialogForSheet(): Boolean = LocalPane.current != Embedding.Pane.ALONE || windowWidthDp() >= EXPANDED_WIDTH

/**
 * [content] of the selected [tab] over the navigation bar; beside the rail in the list pane and in wide windows. Each
 * tab keeps its state (scroll position, open menus) while another one shows.
 */
@Composable
fun TabFrame(tab: Tab, tabs: List<Tab>, onTab: (Tab) -> Unit, news: (Tab) -> Boolean = { false }, content: @Composable (Tab) -> Unit) {
    val width = windowWidthDp()
    val rail = showsRail()
    val reselected = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }
    val holder = rememberSaveableStateHolder()
    fun tap(t: Tab) {
        if (t == tab) reselected.tryEmit(Unit) else onTab(t)
    }

    // (The page ends above the bar, which has taken the bottom inset: also the part of the keyboard behind it.)
    var bar by remember { mutableIntStateOf(0) }
    Row(Modifier.fillMaxSize()) {
        // (m3 Navigation rail: in the middle on tablets, where hands hold them; the rail shows on nothing smaller.)
        if (rail) WideNavigationRail(arrangement = Arrangement.Center) {
            tabs.forEach { t ->
                WideNavigationRailItem(
                    selected = t == tab,
                    onClick = { tap(t) },
                    icon = { TabIcon(t, t == tab, news(t)) },
                    label = { TabLabel(t) },
                    railExpanded = false,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            // (In one place for the bar and the rail: what the pages keep is found again by where they stand, and would be
            // lost on unfolding.)
            // (Top-level pages have no place in relation to each other: the old one fades out, then the new one in (m3
            // Transitions, Top level), in the times of AnimatedContent's own fade through. Springs can't wait for each other.)
            AnimatedContent(
                tab,
                Modifier.weight(1f).consumeWindowInsets(if (rail) WindowInsets.safeDrawing.only(WindowInsetsSides.Start) else WindowInsets(bottom = bar)),
                transitionSpec = { fadeIn(tween(220, delayMillis = 90)) togetherWith fadeOut(tween(90)) },
                label = "tab",
            ) { t ->
                holder.SaveableStateProvider(t) {
                    CompositionLocalProvider(LocalTabReselected provides if (t == tab) reselected else null) { content(t) }
                }
            }
            if (!rail) Box(Modifier.onSizeChanged { bar = it.height }) {
                ShortNavigationBar {
                    tabs.forEach { t ->
                        ShortNavigationBarItem(
                            selected = t == tab,
                            onClick = { tap(t) },
                            icon = { TabIcon(t, t == tab, news(t)) },
                            label = { TabLabel(t) },
                            // m3 navigation bar: icon and label side by side from medium windows on.
                            iconPosition = if (width >= MEDIUM_WIDTH) NavigationItemIconPosition.Start else NavigationItemIconPosition.Top,
                        )
                    }
                }
            }
        }
    }
}

/** A tab's icon; with [news], the small dot that says so (m3 Badges). */
@Composable
private fun TabIcon(t: Tab, selected: Boolean, news: Boolean) {
    val said = stringResource(R.string.has_news)
    BadgedBox(badge = { if (news) Badge(Modifier.semantics { contentDescription = said }) }) {
        Icon(painterResource(if (selected) t.selectedIcon else t.icon), contentDescription = null)
    }
}

/** A tab's name, whole (m3 navigation bar: never cut short): one too wide at a large font size breaks where the language allows, with a hyphen. */
@Composable
private fun TabLabel(t: Tab) = Text(stringResource(t.label), style = LocalTextStyle.current.copy(hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph), textAlign = TextAlign.Center)
