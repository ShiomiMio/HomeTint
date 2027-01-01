// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// List building blocks: segmented groups and items, switch rows, the size slider, icon previews.
package moe.shiomi.hometint.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.core.Keys

/** Switch with the check / close handle icons the switch guidelines recommend to show on and off. */
@Composable
fun SettingSwitch(checked: Boolean, label: String? = null, onCheckedChange: ((Boolean) -> Unit)? = null) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        // A switch that is its own control (not the whole row) says what it switches.
        modifier = if (label != null) Modifier.semantics { contentDescription = label } else Modifier,
        thumbContent = {
            Icon(
                painterResource(if (checked) R.drawable.ic_check else R.drawable.ic_close),
                contentDescription = null,
                modifier = Modifier.size(SwitchDefaults.IconSize),
            )
        },
    )
}

/**
 * Vertical alignment of a list item's leading and trailing content, per the m3 lists spec: centred, and top-aligned
 * once the item is as tall as a three-line item (88 dp, padding included). The component's default switches halfway
 * between two and three lines (80 dp), so a two-line item with larger text could already jump to the top.
 */
@Composable
fun listItemAlignment(): Alignment.Vertical {
    val density = LocalDensity.current
    val padding = ListItemDefaults.ContentPadding
    return remember(density, padding) {
        val threshold = with(density) { (THREE_LINE_ITEM - padding.calculateTopPadding() - padding.calculateBottomPadding()).roundToPx() }
        Alignment.Vertical { size, space -> if (space < threshold) (space - size) / 2 else 0 }
    }
}

/** m3 lists: three-line item height (ListTokens.ItemThreeLineContainerHeight), padding included. */
private val THREE_LINE_ITEM = 88.dp

/** Segmented item colours: Surface bright on the Surface container page (lighter than the page in light and dark). */
@Composable
fun segmentedColors(): ListItemColors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceBright)

/**
 * A list group: optional header, then [count] segmented items separated by the segmented gap. [item] receives the
 * item's index and its position-based shapes. Item keys are "[id]:key": groups without a header on the same page
 * need their own [id] (LazyColumn throws on a repeated key).
 */
fun LazyListScope.group(
    header: String?,
    count: Int,
    key: (Int) -> Any = { it },
    id: String = header ?: "",
    row: @Composable (index: Int, shapes: ListItemShapes) -> Unit,
) {
    if (count == 0) return
    if (header != null) item(contentType = "header") { GroupHeader(header) } else item(contentType = "gap") { Spacer(Modifier.size(GROUP_GAP)) }
    rows(count, key, id, row)
}

/** A [group]'s items without anything above them (under a header of their own). */
fun LazyListScope.rows(count: Int, key: (Int) -> Any = { it }, id: String, row: @Composable (index: Int, shapes: ListItemShapes) -> Unit) {
    items(count, key = { "g:$id:${key(it)}" }) { i ->
        Box(Modifier.padding(bottom = if (i < count - 1) ListItemDefaults.SegmentedGap else 0.dp)) {
            row(i, ListItemDefaults.segmentedShapes(index = i, count = count))
        }
    }
}

/** Between list groups: space200 (the segmented gap separates items inside a group). */
private val GROUP_GAP = Spacing.Space200

@Composable
fun GroupHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        // Aligned with the item text (list item leading padding, space200); space300 above, space100 below (as NavTint).
        modifier = Modifier.padding(start = Spacing.Space200, end = Spacing.Space200, top = Spacing.Space300, bottom = Spacing.Space100)
            .semantics { heading() },
    )
}

/**
 * A list item that opens another page; [selected] marks the page shown in the other pane (two-pane layout). [slot]: how
 * wide the pictures of the items around it are (SlotIcon).
 */
@Composable
fun NavItem(
    icon: Int?, title: String, summary: String?, shapes: ListItemShapes, selected: Boolean? = null, enabled: Boolean = true, trailing: String? = null,
    slot: Dp? = null, onClick: () -> Unit,
) {
    val leading: (@Composable () -> Unit)? = icon?.let { { if (slot != null) SlotIcon(it, slot) else ListIcon(it) } }
    val supporting: (@Composable () -> Unit)? = summary?.takeIf { it.isNotEmpty() }?.let { { Text(it) } }
    if (selected != null) {
        SegmentedListItem(
            verticalAlignment = listItemAlignment(),
            selected = selected,
            onClick = onClick,
            enabled = enabled,
            shapes = shapes,
            colors = segmentedColors(),
            leadingContent = leading,
            trailingContent = trailing(trailing),
            supportingContent = supporting,
        ) { Text(title) }
    } else {
        SegmentedListItem(
            verticalAlignment = listItemAlignment(),
            onClick = onClick,
            enabled = enabled,
            shapes = shapes,
            colors = segmentedColors(),
            leadingContent = leading,
            trailingContent = trailing(trailing),
            supportingContent = supporting,
        ) { Text(title) }
    }
}

/**
 * Behind a row being swiped away: its action as a stock filled button at the end (m3 Lists › Swipe: "list items can
 * reveal buttons on swipe … The primary action must be the final end-aligned option. A full swipe triggers this
 * action"). Draw it only while swiping: pressed segmented items take a rounder shape and would show it at the corners.
 */
@Composable
fun SwipeAction(icon: Int, label: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(horizontal = Spacing.Space200), contentAlignment = Alignment.CenterEnd) {
        Button(onClick = onClick, shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MinHeight)) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.MinHeight)))
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
            Text(label)
        }
    }
}

/** A list item's leading or trailing icon: 20 dp, the expressive list's size (ListTokens; Compose leaves it to the caller). */
@Composable
fun ListIcon(id: Int, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    Icon(painterResource(id), contentDescription = null, tint = tint, modifier = modifier.size(LIST_ICON))

/** A [ListIcon] in a group whose other items have pictures [width] wide: in the middle of as much room, so their titles line up. */
@Composable
fun SlotIcon(id: Int, width: Dp = Spacing.Space700, tint: Color = LocalContentColor.current) =
    Box(Modifier.width(width), contentAlignment = Alignment.Center) { ListIcon(id, tint = tint) }

/** In a picture's place, where there is none: as large as the pictures of the items around it. */
@Composable
fun PictureIcon(id: Int, size: Dp = Spacing.Space700) = Box(Modifier.size(size), contentAlignment = Alignment.Center) { ListIcon(id) }

/** The loading indicator in a [ListIcon]'s place: its smallest official size (24 dp), on the icon's 20 dp so the text stays put. */
@Composable
fun ListLoading(modifier: Modifier = Modifier) {
    Box(modifier.size(LIST_ICON), contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.requiredSize(Spacing.Space300)) }
}

private val LIST_ICON = 20.dp

@Composable
fun IconRes(id: Int, modifier: Modifier = Modifier) = Icon(painterResource(id), contentDescription = null, modifier = modifier)

/**
 * A row whose trailing switch mirrors a setting: the row is the single tap target, announced as a switch. (The
 * checked/selectable list item overloads are for selection lists; they'd highlight every enabled row.)
 */
fun Modifier.switchRow(on: Boolean): Modifier = semantics(mergeDescendants = true) {
    role = Role.Switch
    toggleableState = androidx.compose.ui.state.ToggleableState(on)
}

/**
 * A setting that is on or off: the whole row switches it. [summary]: what it does, in the error colour when it says what
 * keeps it from working ([error]); [overline]: a word above the title ("Experimental"); [action]: a button under the
 * summary that mends it ([onAction]).
 */
@Composable
fun SettingItem(
    icon: Int?, title: String, summary: String?, on: Boolean, shapes: ListItemShapes, error: Boolean = false, overline: String? = null,
    enabled: Boolean = true, action: Int? = null, onAction: () -> Unit = {}, onChange: (Boolean) -> Unit,
) {
    SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        onClick = { onChange(!on) },
        enabled = enabled,
        shapes = shapes,
        colors = segmentedColors(),
        modifier = Modifier.switchRow(on),
        leadingContent = icon?.let { { ListIcon(it) } },
        overlineContent = overline?.let { { Text(it) } },
        supportingContent = summary?.let {
            {
                val text = @Composable { if (error) Text(it, color = MaterialTheme.colorScheme.error) else Text(it) }
                if (action == null) text() else Column {
                    text()
                    Spacer(Modifier.height(Spacing.Space100))
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = onAction) { Text(stringResource(action)) }
                }
            }
        },
        trailingContent = { SettingSwitch(on) },
    ) { Text(title) }
}

/**
 * Glyph size: the value as the item's headline with the slider under it (the value-above-slider layout of the
 * official slider sample, in a list item), a reset button once it differs from 100 %. [onChange] gets the new
 * scale when a drag or tap ends; [largest]: how far it goes. [overline]: [label] is shown too, where no header says it.
 * [icon]: off in a group whose other items have none, so their titles line up.
 */
@Composable
fun ScaleItem(
    scale: Float, label: String, shapes: ListItemShapes, largest: Float = Keys.MAX_SCALE, overline: Boolean = false, icon: Boolean = true, onChange: (Float) -> Unit,
) {
    // Whole percents only: the slider's own steps would draw a tick for each.
    val state = remember(scale, largest) { SliderState(scale * 100f, 0, Keys.MIN_SCALE * 100f..largest * 100f) }
    SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        shapes = shapes,
        colors = segmentedColors(),
        overlineContent = if (overline) ({ Text(label, modifier = Modifier.clearAndSetSemantics {}) }) else null,
        leadingContent = if (icon) ({ ListIcon(R.drawable.ic_zoom_in) }) else null,
        trailingContent = if (scale != 1f) ({ TooltipIconButton(R.drawable.ic_reset_settings, stringResource(R.string.reset)) { onChange(1f) } }) else null,
        supportingContent = {
            Slider(
                state = state,
                onValueChange = { state.value = Math.round(it).toFloat() },
                onValueChangeFinished = { onChange(state.value / 100f) },
                modifier = Modifier.semantics {
                    contentDescription = label
                    stateDescription = Labels.percent(state.value / 100f)
                },
            )
        },
    ) {
        // The slider announces the value itself.
        Text(Labels.percent(state.value / 100f), modifier = Modifier.clearAndSetSemantics {})
    }
}

/**
 * A preview bitmap rendered off the main thread and cached by [key], else (nothing to draw) the [fallback]'s. Decorative
 * by default: the row it sits in names it. Kept apart for light and dark: a Monet icon is drawn in the mode the app shows
 * itself in (Previews.shownDark), and a page still open behind the settings has to follow a change there. [current]:
 * whether what [key] stands for still holds, once drawn (Previews.load).
 */
@Composable
fun PreviewImage(
    key: String, size: Dp, fallback: (() -> Bitmap?)? = null, description: String? = null, current: () -> Boolean = { true }, task: () -> Bitmap?,
) {
    val shown = if (isDark()) "$key:shown-dark" else key
    // (The fallback's picture has a key of its own: there at once too when the row scrolls back into view.)
    val own = "$shown:own"
    val image by produceState<ImageBitmap?>((Previews.cached(shown) ?: Previews.cached(own))?.asImageBitmap(), shown) {
        suspend fun picture() = withContext(Dispatchers.IO) {
            (Previews.load(shown, current, task) ?: fallback?.let { Previews.load(own, current, it) })?.asImageBitmap()
        }
        fun settlesIn() = maxOf(Previews.settlesIn(shown), Previews.settlesIn(own))
        value = picture()
        // The launcher's own picture right after a change is the one from before: once more when it has drawn it again.
        var wait = settlesIn()
        while (wait > 0) {
            delay(wait)
            value = picture()
            // (Another app changed meanwhile: that is later now. 1: that time is over, and nothing newer came.)
            wait = settlesIn().takeIf { it > 1 } ?: 0
        }
    }
    val img = image
    if (img != null) Image(img, contentDescription = description, modifier = Modifier.size(size)) else Spacer(Modifier.size(size))
}

/** A list to choose from over the page: a bottom sheet, or a dialog where the window has no room for one ([dialogForSheet]). */
@Composable
internal fun ListSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    if (dialogForSheet()) AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { content() } },
        confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    ) else ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = Spacing.Space200).padding(bottom = Spacing.Space300).navigationBarsPadding()) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = Spacing.Space200, bottom = Spacing.Space200),
            )
            Column(Modifier.verticalScroll(rememberScrollState())) { content() }
        }
    }
}
