// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// Buttons that stay whole with long labels and large text: a page's floating button, a card's own button.
package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp

/**
 * A page's floating button: the small extended one, its label on one line (m3 Extended FAB). Where the label doesn't
 * fit beside the icon (a long word, large text, a narrow pane) only the icon shows, which reads [label]: squeezed in,
 * the label wrapped and pushed the icon out of the window.
 */
@Composable
internal fun PageButton(label: String, icon: Int, onClick: () -> Unit) {
    BoxWithConstraints {
        val measurer = rememberTextMeasurer()
        // (The label style of this size, and the button's own parts beside it.)
        val style = MaterialTheme.typography.titleMedium
        val width = remember(label, style, measurer) { measurer.measure(label, style, maxLines = 1, softWrap = false).size.width }
        val rest = with(LocalDensity.current) { BESIDE_LABEL.toPx() }
        SmallExtendedFloatingActionButton(
            text = { Text(label, maxLines = 1, softWrap = false) },
            icon = { Icon(painterResource(icon), contentDescription = label) },
            onClick = onClick,
            expanded = width + rest <= constraints.maxWidth,
        )
    }
}

/** Small extended FAB: space200 on each side, a 24 dp icon and space100 after it; and the window margin on both sides. */
private val BESIDE_LABEL = Spacing.Space200 * 4 + Spacing.Space300 + Spacing.Space100

/**
 * Whether a card's button [label] goes under its [text] instead of beside it: where it would leave the text too little of
 * the row (a long label, a long text, large text sizes), which then ran down the card a word or two a line.
 */
@Composable
internal fun buttonUnder(label: String, text: String? = null): Boolean {
    val density = LocalDensity.current
    if (largeText()) return true
    val measurer = rememberTextMeasurer()
    val type = MaterialTheme.typography
    // (A pane is no narrower than a phone; a wide window says nothing of the card's width.)
    val width = minOf(windowWidthDp(), PHONE_WIDTH)
    return remember(label, text, width, density, type, measurer) {
        with(density) {
            val button = measurer.measure(label, type.labelLarge, maxLines = 1, softWrap = false).size.width.toDp() + Spacing.Space200 * 2
            // (Window margins and the item's own padding, a picture and the gaps on both sides of the text.)
            val beside = width - Spacing.Space200 * 4 - Spacing.Space700 - Spacing.Space150 * 2 - button
            button > width / 4 || text != null && measurer.measure(text, type.bodyMedium, maxLines = 1, softWrap = false).size.width.toDp() > beside * 3
        }
    }
}

/** Whether text is so large that an item has no width to spare for anything beside it. */
@Composable
internal fun largeText(): Boolean = LocalDensity.current.fontScale >= LARGE_TEXT

/** The largest of Android's classic text sizes; newer versions go on to 2. */
private const val LARGE_TEXT = 1.3f

/** A usual phone's width, for a card in a window of any. */
private val PHONE_WIDTH = 411.dp

/** A list item's supporting content: [text], and [button] under it, when there is either. */
internal fun textAndButton(text: String?, button: (@Composable () -> Unit)?): (@Composable () -> Unit)? =
    if (text == null && button == null) null else ({
        Column {
            text?.let { Text(it) }
            button?.let {
                Spacer(Modifier.height(Spacing.Space100))
                it()
            }
        }
    })
