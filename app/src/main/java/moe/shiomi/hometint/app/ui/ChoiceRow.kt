// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// A setting with a few choices as a connected button group (the same row as NavTint's).
package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ButtonGroupMenuState
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonSize
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import moe.shiomi.hometint.R

/**
 * A setting with one choice among a few: its title (and what it means, when that needs saying) in a list item, the
 * choices under it as a connected button group. The same row as NavTint's. [leading]: the list item's leading content
 * (what the choice makes, when it shows: a picture).
 */
// (leading is an optional picture beside the title, not the row's content; onSelect stays last as a trailing lambda.)
@Suppress("ComposableLambdaParameterNaming", "ComposableLambdaParameterPosition")
@Composable
fun <T> ChoiceRow(
    title: String,
    shapes: ListItemShapes,
    options: List<Pair<T, String>>,
    selected: T,
    supporting: String? = null,
    leading: (@Composable () -> Unit)? = null,
    onSelect: (T) -> Unit,
) {
    SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        shapes = shapes,
        colors = segmentedColors(),
        leadingContent = leading,
        supportingContent = {
            Column {
                if (supporting != null) Text(supporting)
                Spacer(Modifier.height(Spacing.Space100))
                ChoiceGroup(title, options, selected, onSelect = onSelect)
            }
        },
    ) { Text(title) }
}

/**
 * One single choice as a connected button group (toggle buttons with the connected shapes, the replacement of
 * segmented buttons), widths following the labels. Standard toggle buttons (selected = primary), unselected in Surface
 * container on the Surface bright list item. Small buttons, extra-small when the labels don't fit
 * ("consider using smaller buttons" in compact windows); when even those don't fit, the trailing options that aren't chosen collapse into
 * an overflow menu at the trailing end (m3 Button groups > Adaptive design: groups stay on one line, never wrap).
 * [containerColor]: the unselected ones' colour where they lie on the page itself, which is Surface container too.
 * Each button reads "Title: Option". Ported from NavTint's ChoiceGroup so both apps behave the same.
 */
@Composable
internal fun <T> ChoiceGroup(
    title: String, options: List<Pair<T, String>>, selected: T,
    containerColor: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified, onSelect: (T) -> Unit,
) {
    val toggleColors = ToggleButtonDefaults.colors(containerColor = containerColor)
    val labelledFormat = stringResource(R.string.labelled_choice)
    fun labelled(t: String, l: String) = String.format(labelledFormat, t, l)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelLarge
        val density = LocalDensity.current
        val dir = LocalLayoutDirection.current
        val names = options.map { it.second }
        val measured = remember(names, style, density) { names.map { measurer.measure(it, style, maxLines = 1).size } }
        val labels = measured.map { it.width.toFloat() }
        val gap = with(density) { ButtonGroupDefaults.ConnectedSpaceBetween.toPx() }
        fun padding(size: ToggleButtonSize): Float {
            val p: PaddingValues = ToggleButtonDefaults.contentPaddingFor(size)
            return with(density) { (p.calculateLeftPadding(dir) + p.calculateRightPadding(dir)).toPx() }
        }

        @Composable
        fun RowScope.Choice(i: Int, size: ToggleButtonSize, pad: Float, leading: Boolean, trailing: Boolean) {
            val (value, label) = options[i]
            ToggleButton(
                checked = value == selected,
                onCheckedChange = { onSelect(value) },
                modifier = Modifier.weight(labels[i] + pad).semantics {
                    role = Role.RadioButton
                    contentDescription = labelled(title, label)
                },
                buttonSize = size,
                colors = toggleColors,
                shapes = when {
                    leading -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    trailing -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
            ) { Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, onTextLayout = TextCuts.watch(label, "choice")) }
        }

        val fits = listOf(ToggleButtonSize.Small, ToggleButtonSize.ExtraSmall).firstOrNull { s ->
            labels.sum() + options.size * padding(s) + gap * (options.size - 1) <= constraints.maxWidth
        }
        if (fits != null) {
            val pad = padding(fits)
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                options.indices.forEach { Choice(it, fits, pad, leading = it == 0, trailing = it == options.lastIndex) }
            }
        } else {
            val xs = ToggleButtonSize.ExtraSmall
            val pad = padding(xs)
            val moreSize = IconButtonDefaults.extraSmallContainerSize()
            val more = with(density) { moreSize.width.toPx() }
            fun tooWide(which: List<Int>) = which.sumOf { labels[it].toDouble() } + which.size * (pad + gap) + more > constraints.maxWidth
            var visible = options.indices.toList().dropLast(1)
            while (visible.size > 1 && tooWide(visible)) visible = visible.dropLast(1)
            // The current choice is always in sight: one of the collapsed ones takes the last place (or more, when wider).
            val picked = options.indexOfFirst { it.first == selected }
            if (picked >= 0 && picked !in visible) {
                visible = visible.dropLast(1)
                while (visible.isNotEmpty() && tooWide(visible + picked)) visible = visible.dropLast(1)
                visible = visible + picked
            }
            val hidden = options.filterIndexed { i, _ -> i !in visible }
            val menu = remember { ButtonGroupMenuState() }
            // The indicator as tall as the buttons look: extra small's container height, or the label's line with the
            // button's vertical padding once that is taller (larger fonts). (Filling the row's height made it as tall
            // as the buttons' 48 dp touch targets, which aren't drawn: 48 dp beside 32 dp buttons.)
            val buttonHeight = with(density) {
                val p = ToggleButtonDefaults.contentPaddingFor(xs)
                maxOf(xs.height, measured.maxOf { it.height }.toDp() + p.calculateTopPadding() + p.calculateBottomPadding())
            }
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The overflow indicator ends the group, so no visible button takes the trailing shape.
                visible.forEachIndexed { place, i -> Choice(i, xs, pad, leading = place == 0, trailing = false) }
                Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
                    val shapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
                    val tc = toggleColors
                    val moreLabel = stringResource(R.string.more_choices)
                    // The tooltip the official samples pair with every icon button (above: not in an app bar), as
                    // NavTint's ChoiceGroup has it.
                    TooltipBox(
                        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                        tooltip = { PlainTooltip { Text(moreLabel) } },
                        state = rememberTooltipState(),
                    ) {
                        ButtonGroupDefaults.OverflowIndicator(
                            menuState = menu,
                            // Replaces the indicator's own "More options" so TalkBack reads one name, not two.
                            modifier = Modifier.size(moreSize.width, buttonHeight).clearAndSetSemantics {
                                role = Role.Button
                                contentDescription = labelled(title, moreLabel)
                                onClick {
                                    menu.show()
                                    true
                                }
                            },
                            shape = shapes.shape,
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = tc.containerColor,
                                contentColor = tc.contentColor,
                            ),
                        )
                    }
                    DropdownMenuPopup(expanded = menu.isShowing, onDismissRequest = { menu.dismiss() }) {
                        DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                            hidden.forEachIndexed { i, (value, label) ->
                                SelectableDropdownMenuItem(
                                    selected = value == selected,
                                    onClick = {
                                        menu.dismiss()
                                        onSelect(value)
                                    },
                                    text = { Text(label) },
                                    shapes = MenuDefaults.itemShape(i, hidden.size),
                                    selectedLeadingIcon = {
                                        Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(MenuDefaults.LeadingIconSize))
                                    },
                                    modifier = Modifier.semantics { role = Role.RadioButton },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
