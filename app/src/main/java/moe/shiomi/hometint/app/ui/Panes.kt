// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Pages the settings app opens, each its own activity (two of them side by side on large screens, see [Embedding]). */
sealed interface Dest {
    val key: String

    data object Apps : Dest { override val key = "apps" }
    data object Chain : Dest { override val key = "chain" }
    data object Libraries : Dest { override val key = "libraries" }
    data object IconPacks : Dest { override val key = "icon_packs" }
    data object Themes : Dest { override val key = "themes" }
    data object SystemThemes : Dest { override val key = "system_themes" }
    data object Community : Dest { override val key = "community" }
    data object Settings : Dest { override val key = "settings" }
    data object About : Dest { override val key = "about" }
    data class AppDetail(val component: String) : Dest { override val key = "app:$component" }
    data class License(val id: String) : Dest { override val key = "license:$id" }

    fun intent(ctx: Context): Intent = when (this) {
        Apps -> Intent(ctx, AppsActivity::class.java)
        Chain -> Intent(ctx, ChainActivity::class.java)
        Libraries -> Intent(ctx, LibraryActivity::class.java)
        IconPacks -> Intent(ctx, IconPacksActivity::class.java)
        Themes -> Intent(ctx, ThemesActivity::class.java)
        SystemThemes -> Intent(ctx, SystemThemesActivity::class.java)
        Community -> Intent(ctx, CommunityActivity::class.java)
        Settings -> Intent(ctx, SettingsActivity::class.java)
        About -> Intent(ctx, AboutActivity::class.java)
        is AppDetail -> Intent(ctx, AppDetailActivity::class.java).putExtra(AppsActivity.EXTRA_COMPONENT, component)
        is License -> Intent(ctx, LicenseActivity::class.java).putExtra(LicenseActivity.EXTRA_ID, id)
    }
}

/** How a page navigates. */
interface Nav {
    val back: (() -> Unit)?
    fun open(d: Dest)
}

/** A page that is its own activity. */
class ActivityNav(private val activity: Activity) : Nav {
    override val back: () -> Unit = { activity.finish() }
    override fun open(d: Dest) = activity.startActivity(d.intent(activity))
}

/** The pane the page's activity is in. */
internal val LocalPane = staticCompositionLocalOf { Embedding.Pane.ALONE }

/** The page's panes meet at a fold. */
internal val LocalPaneAtHinge = staticCompositionLocalOf { false }

/** The page's task (see [Embedding.open]). */
internal val LocalTaskId = staticCompositionLocalOf { -1 }

/** Beside this list (in its task), [d] is the open page: its row shows as selected. Null when not a list pane. */
@Composable
fun openBeside(d: Dest): Boolean? =
    if (LocalPane.current == Embedding.Pane.LIST) Embedding.isOpen(LocalTaskId.current, d.key) else null

/** The page is one a list opens (a [Dest] page), not one stacked over it (licence text, a picker). */
internal val LocalListOpened = staticCompositionLocalOf { false }

/** Beside the list it was opened from, a page has nothing to go back to: the list is there (as NavTint). */
@Composable
fun showsBack(): Boolean = !(LocalPane.current == Embedding.Pane.DETAIL && LocalListOpened.current)

/**
 * Horizontal content margins of a page: the window margin; beside another page, the window's 24 dp on the outer side
 * and half the 24 dp space between the panes on the inner one (nothing where the system's divider is that space).
 */
@Composable
fun contentMargins(): Pair<Dp, Dp> {
    val m = windowMargin()
    val outer = Embedding.MARGIN_DP.dp
    // (At a fold the panes meet at the hinge, with no divider space of ours: keep the half space.)
    val inner = if (Embedding.divider && !LocalPaneAtHinge.current) 0.dp else (Embedding.SPACER_DP / 2f).dp
    return when (LocalPane.current) {
        Embedding.Pane.ALONE -> m to m
        Embedding.Pane.LIST -> outer to inner
        Embedding.Pane.DETAIL -> inner to outer
    }
}
