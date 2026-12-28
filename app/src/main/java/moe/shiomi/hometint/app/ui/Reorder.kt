// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ListItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.awaitCancellation
import moe.shiomi.hometint.R

/**
 * A short list whose rows are put in order by a handle, Ctrl + Up / Down or a screen reader's actions (m3 Lists › Reorder).
 * One for the page's whole life, brought up to date with [show]: a handle keeps the one it first saw. [save] gets the new
 * order once a row is let go. The rows may differ in height.
 */
@Stable
internal class Reorder<T>(items: List<T>, private val key: (T) -> Any, private val save: (List<T>) -> Unit) {
    val items = mutableStateListOf<T>().apply { addAll(items) }

    /** The row under the finger, by its key. */
    var held by mutableStateOf<Any?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    private val heights = HashMap<Any, Int>()

    /** The list as it is saved now. (Not under the finger: what is dragged is saved when it is let go.) */
    fun show(now: List<T>) {
        if (held != null || items.toList() == now) return
        items.clear()
        items.addAll(now)
    }

    fun keyOf(item: T): Any = key(item)

    fun measured(k: Any, height: Int) {
        heights[k] = height
    }

    /** Moves row [k] by [by] places and saves it; false where it would leave the list. */
    fun step(k: Any, by: Int): Boolean {
        if (!move(k, by)) return false
        save(items.toList())
        return true
    }

    fun start(k: Any) {
        held = k
        offset = 0f
    }

    /** The held row dragged by [dy]: past half of its neighbour ([gap] between them), they change places. */
    fun drag(dy: Float, gap: Float) {
        val k = held ?: return
        offset += dy
        val by = if (offset > 0) 1 else -1
        val next = items.getOrNull(items.indexOfFirst { key(it) == k } + by) ?: return
        val step = (heights[key(next)] ?: return) + gap
        if (offset * by > step / 2 && move(k, by)) offset -= step * by
    }

    fun end() {
        if (held == null) return
        held = null
        offset = 0f
        save(items.toList())
    }

    private fun move(k: Any, by: Int): Boolean {
        val i = items.indexOfFirst { key(it) == k }
        if (i < 0 || i + by !in items.indices) return false
        items.add(i + by, items.removeAt(i))
        return true
    }
}

/** The row's own dragged look while it is held: its colours, shape and elevation (m3 Lists › Reorder). */
@Composable
internal fun <T> Reorder<T>.interaction(k: Any): MutableInteractionSource {
    val source = remember { MutableInteractionSource() }
    val dragged = held == k
    LaunchedEffect(dragged) {
        if (!dragged) return@LaunchedEffect
        val start = DragInteraction.Start()
        try {
            source.emit(start)
            awaitCancellation()
        } finally {
            source.tryEmit(DragInteraction.Stop(start))
        }
    }
    return source
}

/** Row [k] of the list: follows the finger, and moves by keyboard and screen reader. */
@Composable
internal fun <T> Modifier.reordered(list: Reorder<T>, k: Any): Modifier {
    val moveUp = stringResource(R.string.move_up)
    val moveDown = stringResource(R.string.move_down)
    val dragged = list.held == k
    val i = list.items.indexOfFirst { list.keyOf(it) == k }
    return zIndex(if (dragged) 1f else 0f)
        .graphicsLayer { translationY = if (dragged) list.offset else 0f }
        .onSizeChanged { list.measured(k, it.height) }
        .onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown || !e.isCtrlPressed) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionUp -> list.step(k, -1)
                Key.DirectionDown -> list.step(k, 1)
                else -> return@onPreviewKeyEvent false
            }
            true
        }
        .semantics {
            customActions = listOfNotNull(
                if (i > 0) CustomAccessibilityAction(moveUp) { list.step(k, -1) } else null,
                if (i in 0 until list.items.lastIndex) CustomAccessibilityAction(moveDown) { list.step(k, 1) } else null,
            )
        }
}

/** Row [k]'s handle: held anywhere in a 48 dp target, m3's smallest; it reaches into the space around the icon. */
@Composable
internal fun <T> DragHandle(list: Reorder<T>, k: Any) {
    val gap = with(LocalDensity.current) { ListItemDefaults.SegmentedGap.toPx() }
    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.requiredSize(Spacing.Space600).pointerInput(list, k) {
                detectDragGestures(onDragStart = { list.start(k) }, onDragEnd = { list.end() }, onDragCancel = { list.end() }) { change, delta ->
                    change.consume()
                    list.drag(delta.y, gap)
                }
            },
            contentAlignment = Alignment.Center,
        ) { ListIcon(R.drawable.ic_drag_indicator) }
    }
}
