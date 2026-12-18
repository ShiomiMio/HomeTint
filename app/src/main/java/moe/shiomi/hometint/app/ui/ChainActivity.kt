// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Config
import moe.shiomi.hometint.app.data.StageEntry
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.Rules

/** Default source order for apps without a rule, global glyph size and generation method. */
class ChainActivity : ComposeActivity() {
    override val dest get() = Dest.Chain

    @Composable
    override fun Content() = ChainScreen(ActivityNav(this))
}

@Composable
internal fun ChainScreen(nav: Nav) {
    val ctx = LocalContext.current
    val tick = Store.tick.intValue
    val c = remember(tick) { Store.config }
    // System icon files are ColorOS' own: on other launchers that stage finds nothing, so it isn't listed there (it
    // stays in the saved order).
    val oplus = remember { moe.shiomi.hometint.app.Launchers.isOplus(ctx) }
    val hidden = remember(tick) { if (oplus) emptyList() else c.chain.filter { it.stage == Rules.Stage.SYSTEM } }
    val stages = remember(tick) { mutableStateListOf<StageEntry>().apply { addAll(c.chain - hidden.toSet()) } }
    var dragging by remember { mutableIntStateOf(-1) }
    var offset by remember { mutableFloatStateOf(0f) }
    var itemHeight by remember { mutableIntStateOf(0) }
    val gapPx = with(LocalDensity.current) { ListItemDefaults.SegmentedGap.toPx() }
    val moveUp = stringResource(R.string.move_up)
    val moveDown = stringResource(R.string.move_down)
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val undoText = stringResource(R.string.undo)
    val resetText = stringResource(R.string.chain_reset_done)

    fun save() = Store.update { it.copy(chain = stages.toList() + hidden) }
    fun move(from: Int, to: Int) {
        if (to !in stages.indices || from == to) return
        stages.add(to, stages.removeAt(from))
    }

    val globalScaleHeader = stringResource(R.string.section_global_scale)
    val scaleLabel = stringResource(R.string.scale)
    Page(title = stringResource(R.string.chain), onBack = nav.back, snackbar = snackbar) {
        item(contentType = "header") { GroupHeader(stringResource(R.string.section_order)) }
        item(contentType = "order") {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                stages.forEachIndexed { i, s ->
                    val stage = s.stage
                    val isDragged = i == dragging
                    key(stage) {
                    SegmentedListItem(
                        verticalAlignment = listItemAlignment(),
                        onClick = {
                            stages[i] = s.copy(enabled = !s.enabled)
                            save()
                        },
                        shapes = ListItemDefaults.segmentedShapes(index = i, count = stages.size),
                        colors = segmentedColors(),
                        modifier = Modifier
                            .switchRow(s.enabled)
                            .zIndex(if (isDragged) 1f else 0f)
                            .graphicsLayer { translationY = if (isDragged) offset else 0f }
                            .onSizeChanged { itemHeight = it.height }
                            // Keyboard: Ctrl + Up / Down moves the focused stage (drag and the a11y actions do the same).
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown || !e.isCtrlPressed) return@onPreviewKeyEvent false
                                val to = when (e.key) {
                                    Key.DirectionUp -> i - 1
                                    Key.DirectionDown -> i + 1
                                    else -> return@onPreviewKeyEvent false
                                }
                                if (to !in stages.indices) return@onPreviewKeyEvent true
                                move(i, to)
                                save()
                                true
                            }
                            .semantics {
                                customActions = listOfNotNull(
                                    if (i > 0) CustomAccessibilityAction(moveUp) { move(i, i - 1); save(); true } else null,
                                    if (i < stages.lastIndex) CustomAccessibilityAction(moveDown) { move(i, i + 1); save(); true } else null,
                                )
                            },
                        leadingContent = {
                            IconRes(
                                R.drawable.ic_drag_indicator,
                                Modifier.pointerInput(stage) {
                                    detectDragGestures(
                                        onDragStart = { dragging = stages.indexOfFirst { it.stage == stage }; offset = 0f },
                                        onDragEnd = { dragging = -1; offset = 0f; save() },
                                        onDragCancel = { dragging = -1; offset = 0f; save() },
                                    ) { change, delta ->
                                        change.consume()
                                        offset += delta.y
                                        val step = itemHeight + gapPx
                                        if (dragging >= 0 && step > 0) {
                                            if (offset > step / 2 && dragging < stages.lastIndex) {
                                                move(dragging, dragging + 1); dragging++; offset -= step
                                            } else if (offset < -step / 2 && dragging > 0) {
                                                move(dragging, dragging - 1); dragging--; offset += step
                                            }
                                        }
                                    }
                                },
                            )
                        },
                        trailingContent = { SettingSwitch(s.enabled) },
                    ) { Text(Labels.stage(ctx, s.stage)) }
                    }
                }
            }
        }

        group(globalScaleHeader, 1) { _, shapes ->
            ScaleItem(c.scale, scaleLabel, shapes) { s -> Store.update { it.copy(scale = Rules.clampScale(s)) } }
        }

        group(null, 1, id = "gen_mode") { _, shapes ->
            ChoiceRow(stringResource(R.string.section_gen_mode), shapes, GenMode.entries.map { it to Labels.genMode(ctx, it) }, c.genMode) { m ->
                Store.update { it.copy(genMode = m) }
            }
        }

        // (Only while something shown differs from the defaults: otherwise it would do nothing. A stage not listed here
        // is left out of the comparison: saving puts it last, where it changes nothing.)
        val atDefaults = c.chain.filter { it !in hidden } == Config.DEFAULT_CHAIN.filter { d -> hidden.none { it.stage == d.stage } } &&
            c.scale == 1f && c.genMode == GenMode.AUTO
        if (!atDefaults) group(null, 1) { _, shapes ->
            NavItem(R.drawable.ic_reset_settings, stringResource(R.string.reset_chain), null, shapes) {
                // At once, with Undo (m3 snackbar), instead of asking first.
                val before = Store.config
                Store.update { it.copy(chain = Config.DEFAULT_CHAIN, scale = 1f, genMode = GenMode.AUTO) }
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val r = snackbar.showSnackbar(resetText, actionLabel = undoText, duration = SnackbarDuration.Long)
                    if (r == SnackbarResult.ActionPerformed) {
                        Store.update { it.copy(chain = before.chain, scale = before.scale, genMode = before.genMode) }
                    }
                }
            }
        }
    }
}
