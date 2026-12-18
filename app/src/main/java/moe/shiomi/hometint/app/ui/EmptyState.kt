// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// A page with nothing in it (or nothing it could show): an expressive shape, the page's symbol and one line.
package moe.shiomi.hometint.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** The shape's size: the large FAB's container (m3 FAB specs, 96 dp), with its 36 dp icon. */
private val SHAPE_SIZE = 96.dp

/** One turn of the shape (m3 gives no speed for decorative motion: slow enough to sit behind the text). */
private const val TURN_MS = 20_000

/**
 * A page with nothing to show: a Material shape holding the page's [icon], then [text] (title medium, the message),
 * an optional [supporting] line (body medium, what to know about it) and an optional [action] (a button that fills the
 * page), one centred block. Given the list's height ([modifier] = fillParentMaxHeight) when nothing else is on the
 * page, it sits in the middle of it. m3 Shape: abstract shapes belong on decorative, non-interactive UI; this one is
 * decorative (screen readers read the line). The shape turns slowly while the symbol stays upright: m3's "shape can
 * be 2.5D: apply motion and shape differently on each layer", rotation being a spatial motion; shapes carry no fixed
 * meaning ("versatile, not semantic"), and the symbol standing still keeps it from reading as a loading indicator.
 * It is there and turning from the first frame (no entrance to wait for), and still with animations off.
 * [error]: something went wrong rather than nothing being there (error container colours).
 */
// (action is an optional button under the text, not the state's content.)
@Suppress("ComposableLambdaParameterNaming")
@Composable
fun EmptyState(
    text: String,
    icon: Int,
    modifier: Modifier = Modifier,
    error: Boolean = false,
    supporting: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val container = if (error) colors.errorContainer else colors.primaryContainer
    val onContainer = if (error) colors.onErrorContainer else colors.onPrimaryContainer
    Column(
        modifier.fillMaxWidth().padding(vertical = Spacing.Space700, horizontal = Spacing.Space200),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val turn by rememberInfiniteTransition(label = "emptyState")
            .animateFloat(0f, 360f, infiniteRepeatable(tween(TURN_MS, easing = LinearEasing)), label = "turn")
        val shape = MaterialShapes.Cookie9Sided.toShape()
        Box(Modifier.size(SHAPE_SIZE), contentAlignment = Alignment.Center) {
            Box(Modifier.matchParentSize().graphicsLayer { rotationZ = turn }.background(container, shape))
            Icon(painterResource(icon), contentDescription = null, tint = onContainer, modifier = Modifier.size(FloatingActionButtonDefaults.LargeIconSize))
        }
        Text(
            text, style = MaterialTheme.typography.titleMedium, color = colors.onSurface, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.Space300).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (supporting != null) {
            Text(
                supporting, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Spacing.Space100),
            )
        }
        if (action != null) Box(Modifier.padding(top = Spacing.Space300)) { action() }
    }
}
