// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// Search bar pieces shared by the searchable pages, and their empty and filter states.
package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AppBarWithSearch
import androidx.compose.material3.AppBarWithSearchColors
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExpandedDockedSearchBarWithGap
import androidx.compose.material3.ExpandedFullScreenContainedSearchBar
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SearchBarColors
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberContainedSearchBarState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import moe.shiomi.hometint.R
import moe.shiomi.hometint.format.Search

/**
 * The expanded search view: full screen on compact windows, docked under the bar (with a gap) from medium up, as
 * the search bar docs recommend.
 */
@Composable
fun ExpandedSearch(state: SearchBarState, inputField: @Composable () -> Unit, colors: SearchBarColors, content: @Composable () -> Unit) {
    if (windowWidthDp() >= MEDIUM_WIDTH) {
        ExpandedDockedSearchBarWithGap(state = state, inputField = inputField, colors = colors) { content() }
    } else {
        ExpandedFullScreenContainedSearchBar(state = state, inputField = inputField, colors = colors) { content() }
    }
}

/**
 * Search app bar colours on the Surface container page: the collapsed search bar uses Surface bright like the list
 * items, and the bar keeps the page colour on scroll like the other app bars.
 */
@Composable
fun searchBarColors(state: SearchBarState): Pair<AppBarWithSearchColors, SearchBarColors> {
    val page = pageColor()
    val contained = SearchBarDefaults.containedColors(state = state)
    val collapsed = SearchBarDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright)
    val bar = SearchBarDefaults.appBarWithSearchColors(
        searchBarColors = if (state.currentValue == SearchBarValue.Expanded) contained else collapsed,
        appBarContainerColor = page,
        scrolledAppBarContainerColor = page,
    )
    return bar to contained
}

/**
 * An icon button inside the search field (Back, Clear): named on hover and long press like every icon-only button,
 * the tooltip below it as at the top of the window (m3 Tooltips › Placement).
 */
@Composable
private fun SearchFieldButton(icon: Int, label: String, onClick: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick, shapes = IconButtonDefaults.shapes()) { Icon(painterResource(icon), contentDescription = label) }
    }
}

/** The search field's leading element: the search symbol, Back while the search view is open (m3 Search view). */
@Composable
fun SearchLeading(state: SearchBarState) {
    if (state.currentValue == SearchBarValue.Expanded) {
        val scope = rememberCoroutineScope()
        SearchFieldButton(R.drawable.ic_arrow_back, stringResource(R.string.back)) { scope.launch { state.animateToCollapsed() } }
    } else {
        IconRes(R.drawable.ic_search)
    }
}

/** The search field's trailing Clear button, while there is text. */
@Composable
fun searchTrailing(text: TextFieldState): (@Composable () -> Unit)? =
    if (text.text.isEmpty()) null else ({ SearchFieldButton(R.drawable.ic_close, stringResource(R.string.clear)) { text.clearText() } })

/** A search that found nothing: the search-off symbol (48 dp, space600) and one line saying so, as NavTint does. */
@Composable
fun NoResults(text: String, icon: Int = R.drawable.ic_search_off) {
    Column(
        Modifier.fillMaxWidth().padding(top = Spacing.Space700, start = Spacing.Space200, end = Spacing.Space200),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painterResource(icon), contentDescription = null,
            modifier = Modifier.size(Spacing.Space600), tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.Space200).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** Filter chip content per m3 Chips: a selected filter chip gets a leading check mark. */
@Composable
fun filterCheck(selected: Boolean): (@Composable () -> Unit)? = if (selected) {
    { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
} else null

/** How a list is ordered: the choice made now, on a chip that opens the others (m3 Chips: a filter chip can open a menu). */
@Composable
internal fun SortChip(options: List<Pair<String, Int>>, selected: String, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val now = stringResource(options.first { it.first == selected }.second)
    val what = stringResource(R.string.labelled_choice, stringResource(R.string.sort_by), now)
    Box {
        FilterChip(
            shapes = FilterChipDefaults.shapes(), selected = false, onClick = { open = true },
            label = { ChipLabel(now) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_sort), contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) },
            trailingIcon = { Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) },
            modifier = Modifier.semantics { contentDescription = what },
        )
        DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                options.forEachIndexed { i, (key, label) ->
                    SelectableDropdownMenuItem(
                        selected = key == selected,
                        onClick = {
                            open = false
                            onSelect(key)
                        },
                        text = { Text(stringResource(label)) },
                        shapes = MenuDefaults.itemShape(i, options.size),
                        selectedLeadingIcon = { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(MenuDefaults.LeadingIconSize)) },
                    )
                }
            }
        }
    }
}

/**
 * A page whose top bar is a search bar (m3 Search: app bar with search; the search view opens over the page), the
 * page's list under it, as App icons. [results] fills the search view for the words typed, only while there are some:
 * Search.terms (plain text, at most Search.MAX_QUERY characters looked at; the field takes no more). [tabs] go under
 * the search bar and stay when it scrolls away; each [listKey] (the tab shown) keeps its own scroll position.
 */
@Composable
fun SearchPage(
    title: String,
    hint: String,
    onBack: (() -> Unit)?,
    snackbar: SnackbarHostState? = null,
    results: @Composable (terms: List<String>, close: () -> Unit) -> Unit,
    tabs: (@Composable () -> Unit)? = null,
    listKey: Any? = null,
    content: LazyListScope.() -> Unit,
) {
    ActivityTitle(title)
    val text = rememberTextFieldState()
    val searchState = rememberContainedSearchBarState()
    val scope = rememberCoroutineScope()
    SearchShortcutEffect(searchState)
    snackbar?.let { UndoShortcutEffect(it) }
    val keyboard = LocalSoftwareKeyboardController.current
    val scrollBehavior = SearchBarDefaults.enterAlwaysSearchBarScrollBehavior()
    val (colors, expandedColors) = searchBarColors(searchState)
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
            inputTransformation = InputTransformation.maxLengthReject(Search.MAX_QUERY),
        )
    }
    Box {
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = pageColor(),
            contentWindowInsets = ScaffoldDefaults.contentWindowInsets,
            snackbarHost = { snackbar?.let { SnackbarHost(it) } },
            topBar = {
                Column {
                    AppBarWithSearch(
                        state = searchState,
                        inputField = inputField,
                        colors = colors,
                        windowInsets = SearchBarDefaults.windowInsets,
                        scrollBehavior = scrollBehavior,
                        navigationIcon = onBack?.takeIf { showsBack() }?.let { back -> { BackButton(back) } },
                    )
                    tabs?.invoke()
                }
                ExpandedSearch(state = searchState, inputField = inputField, colors = expandedColors) {
                    val typed = text.text.toString()
                    val terms = remember(typed) { Search.terms(typed) }
                    if (terms.isNotEmpty()) results(terms) { scope.launch { searchState.animateToCollapsed() } }
                }
            },
        ) { padding ->
            // (Kept with the page: also while another top-level page shows, and over a rotation.)
            rememberSaveableStateHolder().SaveableStateProvider(listKey ?: "") {
                val listState = rememberLazyListState()
                ReselectEffect {
                    val bar = scrollBehavior.scrollState
                    bar.contentOffset = 0f
                    backToTop(listState, bar.scrollOffset) { bar.scrollOffset = it }
                }
                LazyColumn(state = listState, contentPadding = listPadding(padding), modifier = Modifier.scrollbar(listState), content = content)
            }
        }
        StatusBarProtection()
    }
}
