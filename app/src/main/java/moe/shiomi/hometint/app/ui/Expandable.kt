// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// Expandable list groups (m3 Lists, expand & collapse) and text settings edited in a dialog.
package moe.shiomi.hometint.app.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import moe.shiomi.hometint.R

/**
 * m3 Lists, expand & collapse: a list item holding other list items, which it reveals and hides folder-like, the group
 * growing vertically with the motion scheme's spatial spring (fading with its effects spring). [count] held items
 * follow it in the same segmented group (2 dp gaps, the group's shapes); [child] gets an item's index and shapes. As a
 * headerless group, it has the 16 dp gap before it.
 */
fun LazyListScope.expandableGroup(
    id: String,
    @StringRes label: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    count: Int,
    child: @Composable (index: Int, shapes: ListItemShapes) -> Unit,
) {
    item(contentType = "gap", key = "$id:gap") { Spacer(Modifier.size(Spacing.Space200)) }
    item(contentType = "expandable", key = "$id:group") {
        val motion = MaterialTheme.motionScheme
        val visible = remember { MutableTransitionState(expanded) }
        visible.targetState = expanded
        // The first item's shape until the held items are gone (they shrink below it when it collapses).
        val open = visible.currentState || visible.targetState
        val total = 1 + count
        val state = stringResource(if (expanded) R.string.state_expanded else R.string.state_collapsed)
        Column {
            SegmentedListItem(
                onClick = onToggle,
                shapes = ListItemDefaults.segmentedShapes(index = 0, count = if (open) total else 1),
                colors = segmentedColors(),
                verticalAlignment = listItemAlignment(),
                modifier = Modifier.semantics { stateDescription = state },
                trailingContent = { ExpandIndicator(expanded) },
            ) { Text(stringResource(label)) }
            AnimatedVisibility(
                visibleState = visible,
                enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
                exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
            ) {
                Column {
                    for (i in 0 until count) {
                        Spacer(Modifier.height(ListItemDefaults.SegmentedGap))
                        child(i, ListItemDefaults.segmentedShapes(index = i + 1, count = total))
                    }
                }
            }
        }
    }
}

/**
 * The expand indicator of an expandable list item: the arrow in a round container (Compose's ExpandedListTokens: full
 * corner shape; surface when collapsed, surface container when expanded; on surface arrow), 32 × 40 dp as MDC's
 * catalog draws it, turning with the motion scheme's fast spatial spring.
 */
@Composable
private fun ExpandIndicator(expanded: Boolean) {
    val motion = MaterialTheme.motionScheme
    val colors = MaterialTheme.colorScheme
    val turn by animateFloatAsState(if (expanded) 180f else 0f, motion.fastSpatialSpec(), label = "expand")
    val container by animateColorAsState(if (expanded) colors.surfaceContainer else colors.surface, motion.fastEffectsSpec(), label = "expandContainer")
    Box(Modifier.size(width = 32.dp, height = 40.dp).background(container, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(20.dp).rotate(turn))
    }
}

/**
 * A text setting as a list item (its value, or "not set", as supporting text), edited in a dialog with a text field,
 * as system settings do. [valid] gates saving (an [error] shown under the field while the text isn't valid).
 */
@Composable
fun TextFieldRow(
    label: String,
    state: TextFieldState,
    shapes: ListItemShapes,
    keyboardType: KeyboardType = KeyboardType.Text,
    error: String? = null,
    check: (suspend (String) -> Boolean)? = null,
    refused: String? = error,
    valid: (String) -> Boolean = { true },
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val value = state.text.toString()
    SegmentedListItem(
        onClick = { editing = true },
        shapes = shapes,
        colors = segmentedColors(),
        verticalAlignment = listItemAlignment(),
        supportingContent = { Text(value.ifEmpty { stringResource(R.string.not_set) }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    ) { Text(label) }
    if (editing) {
        TextFieldDialog(label, value, keyboardType, error, refused, valid, check, onDismiss = { editing = false }) {
            state.setTextAndPlaceCursorAtEnd(it)
            editing = false
        }
    }
}

/**
 * m3 dialog with one text field: save (once the text is valid and changed) and cancel. [check]: a slower test of a
 * text [valid] accepts (one that asks the system), run off the main thread a moment after typing stops; [refused] is said
 * when it fails.
 */
@Composable
private fun TextFieldDialog(
    title: String,
    initial: String,
    keyboardType: KeyboardType,
    error: String?,
    refused: String?,
    valid: (String) -> Boolean,
    check: (suspend (String) -> Boolean)?,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val field = rememberTextFieldState(initial)
    val text = field.text.toString().trim()
    val formOk = valid(text)
    // (Null while checking: not an error yet, but not saved either.)
    val checked by produceState<Boolean?>(if (check == null) true else null, text, formOk) {
        if (check == null || !formOk) return@produceState
        value = null
        delay(250)
        value = check(text)
    }
    val ok = formOk && checked == true
    val wrong = !formOk || checked == false
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                state = field,
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
                // The keyboard's Done saves, as in the rename dialog (closes when nothing changed; stays while invalid).
                onKeyboardAction = {
                    if (ok) {
                        if (text != initial.trim()) onSave(text) else onDismiss()
                    }
                },
                isError = wrong,
                supportingText = (if (formOk) refused else error)?.takeIf { wrong }?.let { { Text(it) } },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(shapes = ButtonDefaults.shapes(), enabled = ok && text != initial.trim(), onClick = { onSave(text) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}
