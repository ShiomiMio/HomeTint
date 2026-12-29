// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).

// The slow turn of the shapes that only decorate a page.
package moe.shiomi.hometint.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay

/** One turn (m3 gives no speed for decorative motion: slow enough to sit behind the text). */
private const val TURN_MS = 20_000f

/** Between two pictures: at this speed the edge moves less than a dp in it, and the screen can stay at a low rate. */
private const val STEP_MS = 25L

/** It turns this long at full speed, then slows down to rest: a page left open draws nothing more. */
internal const val TURNING_MS = 60_000f
internal const val SLOWING_MS = 5_000f

/** The angle after [ms] of turning, in degrees: even at first, then slowing down evenly until it rests. */
internal fun turned(ms: Float): Float {
    val slow = (ms - TURNING_MS).coerceIn(0f, SLOWING_MS)
    return (ms.coerceIn(0f, TURNING_MS) + slow - slow * slow / (2 * SLOWING_MS)) * 360f / TURN_MS
}

/** Turns slowly from the first frame on; still with animations off, and while the page isn't on screen. */
@Composable
internal fun Modifier.slowTurn(): Modifier {
    val angle = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        if (currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var ms = 0f
        var before = withFrameNanos { it }
        while (ms < TURNING_MS + SLOWING_MS) {
            delay(STEP_MS)
            withFrameNanos { now ->
                // (After a time off screen it goes on from where it was.)
                ms += ((now - before) / 1e6f).coerceAtMost(4f * STEP_MS)
                before = now
                angle.floatValue = turned(ms)
            }
        }
    }
    return graphicsLayer { rotationZ = angle.floatValue }
}
