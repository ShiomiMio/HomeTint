// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.animateIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Convert
import moe.shiomi.hometint.app.data.HwtThemes

/** The Make page's failures (data/Failures.kt) and held messages (UiTasks). */
private const val MAKE = "make"

/**
 * What the icons here are made into: icon packs, Huawei / Honor themes (on those phones, or once a folder was chosen),
 * files converted from one to the other; and the key the packs are signed with.
 */
@Composable
internal fun MakeScreen(nav: Nav) {
    val ctx = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val held = heldKey(MAKE)
    HeldMessages(held, snackbar)
    PackInstalls(MAKE)
    val packs = rememberPackGroups(MAKE, held)
    val themes = if (HwtThemes.shown(ctx)) rememberThemeGroup(MAKE, held) else null
    val convert = rememberConverter(MAKE, held)
    val create = stringResource(R.string.create)
    val converting = Convert.running
    Page(
        title = stringResource(R.string.tab_make), onBack = nav.back, snackbar = snackbar, failures = MAKE, fabSpace = true,
        fab = {
            // (m3 FAB menu: two to six things one button makes.)
            var menu by rememberSaveable { mutableStateOf(false) }
            BackHandler(menu) { menu = false }
            FloatingActionButtonMenu(
                expanded = menu,
                // (It has a 16 dp margin of its own, besides the scaffold's: moved out by it, as in Compose's sample.)
                modifier = Modifier.offset(x = Spacing.Space200, y = Spacing.Space200),
                button = {
                    ToggleFloatingActionButton(
                        checked = menu, onCheckedChange = { menu = it }, modifier = Modifier.semantics { contentDescription = create },
                    ) {
                        Icon(
                            painterResource(if (checkedProgress > 0.5f) R.drawable.ic_close else R.drawable.ic_add),
                            contentDescription = null, modifier = Modifier.animateIcon({ checkedProgress }),
                        )
                    }
                },
            ) {
                val theme = stringResource(R.string.new_theme)
                val items = buildList<Triple<String, Int, () -> Unit>> {
                    add(Triple(stringResource(R.string.new_icon_pack), R.drawable.ic_grid_view) { PackEditActivity.open(ctx) })
                    themes?.fromLibrary?.let {
                        add(Triple(stringResource(R.string.labelled_choice, theme, stringResource(R.string.new_theme_library)), R.drawable.ic_collections, it))
                    }
                    themes?.fromFile?.let {
                        add(Triple(stringResource(R.string.labelled_choice, theme, stringResource(R.string.new_theme_pack)), R.drawable.ic_file_open, it))
                    }
                    add(Triple(stringResource(R.string.convert_files), R.drawable.ic_sync, convert))
                }
                items.forEach { (label, icon, run) ->
                    FloatingActionButtonMenuItem(
                        onClick = {
                            menu = false
                            run()
                        },
                        icon = { Icon(painterResource(icon), contentDescription = null) },
                        text = { Text(label) },
                    )
                }
            }
        },
    ) {
        if (converting != null) group(null, 1, id = "converting") { _, shapes ->
            SegmentedListItem(
                verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                leadingContent = { IconRes(R.drawable.ic_sync) },
                supportingContent = { MakingProgress(Convert.progress, 0, stringResource(R.string.converting)) },
            ) { Text(stringResource(R.string.convert_files)) }
        }
        packs.first()()
        themes?.let { it.content(this) }
        packs.drop(1).forEach { it() }
    }
}
