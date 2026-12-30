// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// A page's frame: app bar with back button, scaffold, margins, scrollbar, drag and drop.
package moe.shiomi.hometint.app.ui

import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FabPosition
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.nonInteractiveScrollbar
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Failures

/**
 * Back: a filled icon button in neutral colours (Surface container highest under On surface variant, not the wallpaper's
 * accent, as in NavTint), round (IconButtonDefaults.shapes()). An app bar that doesn't fill on scroll
 * gives its icon buttons a container fill (app bar guidelines). Tooltip below the button, as for every element in an app
 * bar (m3 Tooltips › Placement).
 *
 * Its round container's edge is on the page's content edge, as the title and the list.
 * The app bar puts the button's 48 dp target 4 dp in (app bar specs), so the 40 dp container would start 8 dp from the
 * window edge, 8 dp outside the content on a phone (16 dp margin) and 16 dp on wider windows (24 dp): moved by that.
 */
@Composable
fun BackButton(onBack: () -> Unit, icon: Int = R.drawable.ic_arrow_back, description: String? = null) {
    val label = description ?: stringResource(R.string.navigate_up)
    val shift = (contentMargins().first - BACK_CONTAINER_INSET).coerceAtLeast(0.dp)
    val colors = MaterialTheme.colorScheme
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
        modifier = Modifier.padding(start = shift),
    ) {
        FilledIconButton(
            onClick = onBack,
            shapes = IconButtonDefaults.shapes(),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.surfaceContainerHighest, contentColor = colors.onSurfaceVariant),
        ) {
            Icon(painterResource(icon), contentDescription = label)
        }
    }
}

/**
 * How far the app bar's title moves to start on the page's content edge: the bar starts it 16 dp in (app bar specs), the
 * content starts at the window or pane margin (16 dp on phones, 24 dp from 600 dp, less beside another pane).
 */
@Composable
private fun titleShift(): Dp = contentMargins().first - BAR_TITLE_INSET

/** Where the app bar's title starts (app bar specs: 16 dp). */
private val BAR_TITLE_INSET = 16.dp

/**
 * Where a small icon button's container starts in an app bar: the bar's 4 dp leading padding plus half the difference
 * between the 48 dp target and the 40 dp container (app bar specs; SmallIconButtonTokens.ContainerHeight).
 */
private val BACK_CONTAINER_INSET = 8.dp

/**
 * Expressive icon button (shape morph on press, IconButtonDefaults.shapes()) with the tooltip the official samples
 * pair with every icon button; in an app bar the tooltip goes [below][TooltipAnchorPosition.Below] (m3 Tooltips ›
 * Placement).
 */
@Composable
fun TooltipIconButton(icon: Int, label: String, position: TooltipAnchorPosition = TooltipAnchorPosition.Above, enabled: Boolean = true, onClick: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(position),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick, shapes = IconButtonDefaults.shapes(), enabled = enabled) {
            Icon(painterResource(icon), contentDescription = label)
        }
    }
}

/**
 * A screen with a flexible top app bar (large on the first screen, medium elsewhere) over a lazy column with the
 * window margins.
 */
// (fab is an optional floating button; the page's content is the lazy list builder, last.)
@Suppress("ComposableLambdaParameterNaming", "ComposableLambdaParameterPosition")
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)?,
    large: Boolean = false,
    snackbar: SnackbarHostState? = null,
    listState: LazyListState = rememberLazyListState(),
    fab: @Composable () -> Unit = {},
    /** Space under the list for a floating button, so the last row can scroll clear of it. */
    fabSpace: Boolean = false,
    /** [fab] is a floating toolbar (m3: centred, 64 dp tall): a page with actions of its own, never one with tabs. */
    toolbar: Boolean = false,
    /** The app bar's own actions, at its end (m3 app bars: one or two). */
    actions: @Composable RowScope.() -> Unit = {},
    /** The page's failures (Failures) shown above everything else: the name they are kept under. */
    failures: String? = null,
    /** In the app bar's place while there is one: the contextual bar of a page whose items are being selected (m3 App bars). */
    contextBar: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    ActivityTitle(title)
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val page = pageColor()
    val barColors = TopAppBarDefaults.topAppBarColors(containerColor = page, scrolledContainerColor = page)
    val barInsets = TopAppBarDefaults.windowInsets
    snackbar?.let { UndoShortcutEffect(it) }
    suspend fun toTop() {
        scroll.state.contentOffset = 0f
        backToTop(listState, scroll.state.heightOffset) { scroll.state.heightOffset = it }
    }
    ReselectEffect(::toTop)
    JumpEffect(listState)
    // (A new failure is seen: the list goes to its top, where the card is.)
    val failed = failures?.let { p -> Failures.shown.firstOrNull { it.page == p } }
    var seen by remember { mutableStateOf(failed) }
    LaunchedEffect(failed) {
        if (failed != null && failed !== seen) toTop()
        seen = failed
    }
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = page,
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets,
        topBar = {
            if (contextBar != null) {
                contextBar()
                return@Scaffold
            }
            val back = showsBack()
            val titleShift = titleShift()
            val smallTitle = MaterialTheme.typography.titleLarge.fontSize
            val titleText = @Composable {
                // The flexible bar draws the title twice: large when expanded, in title large when collapsed. The
                // expanded one starts on the content edge (as the back button and the list); so does the collapsed
                // one when no back button is before it.
                val expanded = LocalTextStyle.current.fontSize != smallTitle
                val onEdge = expanded || !(onBack != null && back)
                val edge = when {
                    !onEdge || titleShift == 0.dp -> Modifier
                    titleShift > 0.dp -> Modifier.padding(start = titleShift)
                    else -> Modifier.offset(x = titleShift)
                }
                // (m3 App bars: a flexible bar's headline wraps to a second line rather than being cut.)
                Text(title, maxLines = if (expanded) 2 else 1, overflow = TextOverflow.Ellipsis, modifier = edge,
                    onTextLayout = TextCuts.watch(title, if (expanded) "title expanded" else "title collapsed"))
            }
            val nav = @Composable { if (onBack != null && back) BackButton(onBack) }
            if (large) {
                LargeFlexibleTopAppBar(title = titleText, navigationIcon = nav, actions = actions, windowInsets = barInsets, colors = barColors, scrollBehavior = scroll)
            } else {
                MediumFlexibleTopAppBar(title = titleText, navigationIcon = nav, actions = actions, windowInsets = barInsets, colors = barColors, scrollBehavior = scroll)
            }
        },
        floatingActionButton = fab,
        floatingActionButtonPosition = if (toolbar) FabPosition.Center else FabPosition.End,
        snackbarHost = { snackbar?.let { SnackbarHost(it) } },
    ) { padding ->
        val dir = LocalLayoutDirection.current
        // (A small FAB is 56 dp with a 16 dp margin, a floating toolbar 64 dp.)
        val pad = listPadding(padding).let { p ->
            if (!fabSpace && !toolbar) p else {
                PaddingValues(p.calculateStartPadding(dir), p.calculateTopPadding(), p.calculateEndPadding(dir),
                    p.calculateBottomPadding() + Spacing.Space700 + if (toolbar) Spacing.Space300 else Spacing.Space200)
            }
        }
        // (Below the app bar, not under it: a sticky header stays at the list's own top edge, whatever its content padding.)
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = pad.calculateStartPadding(dir), end = pad.calculateEndPadding(dir), bottom = pad.calculateBottomPadding()),
            modifier = Modifier.padding(top = pad.calculateTopPadding()).scrollbar(listState),
        ) {
            failures(failures)
            content()
        }
    }
}

/** Brings the item [key] on screen, wherever it is in the list. */
internal suspend fun LazyListState.revealItem(key: Any) {
    // (What was just unfolded is there from the next frame on.)
    repeat(2) { withFrameNanos {} }
    scrollToItem(0)
    while (true) {
        val seen = layoutInfo.visibleItemsInfo
        val at = seen.firstOrNull { it.key == key }
        if (at != null) return animateScrollToItem(at.index)
        val last = seen.lastOrNull()?.index ?: return
        if (last >= layoutInfo.totalItemsCount - 1 || last == firstVisibleItemIndex) return
        scrollToItem(last)
    }
}

/** The official non-interactive scrollbar: shown while scrolling (mouse wheel and trackpad included), then fades. */
@Composable
fun Modifier.scrollbar(state: ScrollableState): Modifier =
    state.scrollIndicatorState?.let { this.nonInteractiveScrollbar(it, Orientation.Vertical) } ?: this

/** Secondary click (mouse right button, trackpad two-finger tap) on this element. */
@Composable
fun Modifier.secondaryClick(onClick: () -> Unit): Modifier {
    val action by rememberUpdatedState(onClick)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) {
                    e.changes.forEach { it.consume() }
                    action()
                }
            }
        }
    }
}

/**
 * Drag and drop: content (files) dragged from another app or window onto [content]; the first item whose MIME
 * type passes [accept] is handed to [onDrop], with read access granted for it.
 */
@Composable
fun DropTarget(accept: (String) -> Boolean, onDrop: (Uri) -> Unit, content: @Composable () -> Unit) {
    // (No activity, as in a preview: nothing to drop onto.)
    val activity = LocalActivity.current ?: return content()
    val drop by rememberUpdatedState(onDrop)
    val target = remember(activity) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val e = event.toAndroidDragEvent()
                val clip = e.clipData ?: return false
                val uri = (0 until clip.itemCount).firstNotNullOfOrNull { clip.getItemAt(it).uri } ?: return false
                activity.requestDragAndDropPermissions(e)
                drop(uri)
                return true
            }
        }
    }
    Box(Modifier.fillMaxSize().dragAndDropTarget(shouldStartDragAndDrop = { ev -> ev.mimeTypes().any(accept) }, target = target)) {
        content()
    }
}

/** Content padding of a page's list: the scaffold padding plus the window or pane margins. */
@Composable
fun listPadding(padding: PaddingValues): PaddingValues {
    val dir = LocalLayoutDirection.current
    val (start, end) = contentMargins()
    return PaddingValues(
        start = padding.calculateStartPadding(dir) + start,
        end = padding.calculateEndPadding(dir) + end,
        top = padding.calculateTopPadding(),
        bottom = padding.calculateBottomPadding() + windowMargin(),
    )
}

/**
 * Status bar protection (edge-to-edge guidance) for pages whose app bar scrolls away entirely: the page colour behind
 * the status bar, so content doesn't scroll under the status icons. Place it after the page's Scaffold in a Box.
 */
@Composable
fun StatusBarProtection() {
    Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(pageColor()))
}

/**
 * Single-line text drawn shorter than it is (page titles, chip and button labels): with debug logging on, each logs
 * "text cut (<where>, <locale>): <text>" once, which tools/ui_langs.sh collects for every language.
 */
internal object TextCuts {
    private val seen = java.util.Collections.synchronizedSet(HashSet<String>())

    /** For a Text's onTextLayout. */
    fun watch(text: String, where: String): (TextLayoutResult) -> Unit = {
        if (it.hasVisualOverflow && moe.shiomi.hometint.app.data.Store.config.debug && seen.add("$where|$text")) {
            android.util.Log.w("HomeTintUi", "text cut ($where, ${java.util.Locale.getDefault().toLanguageTag()}): $text")
        }
    }
}

/**
 * The page's activity takes the page's title: screen readers announce it when the page opens (not the app's name on
 * every page), and recents and the window list show it.
 */
@Composable
fun ActivityTitle(title: String) {
    val activity = LocalActivity.current
    SideEffect { if (activity != null && activity.title?.toString() != title) activity.title = title }
}

/** A chip's label: one line, an ellipsis when it can't fit (reported, see TextCuts). */
@Composable
fun ChipLabel(text: String) = Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, onTextLayout = TextCuts.watch(text, "chip"))
