// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import moe.shiomi.hometint.BuildConfig
import moe.shiomi.hometint.R

/**
 * Which HomeTint this is. Both editions are called HomeTint; About says which one.
 *
 * - The LSPosed edition ([MODULE]) is also the module: icons drawn in the launcher, and the features that need the
 *   module or root (where Monet icons show, ColorOS' system icon files, other launchers' per-app icons, restarting the
 *   launcher). Without LSPosed it works as the no-root edition does, and says so on the start page.
 * - The no-root edition has none of that code (checks of [MODULE] are constant, so R8 drops it): icon packs carry
 *   HomeTint's icons to the launcher.
 */
object Edition {
    const val MODULE: Boolean = BuildConfig.MODULE

    /** The other edition's package (settings move over to it through a backup). */
    const val OTHER: String = BuildConfig.OTHER_EDITION

    /** The module is loaded by LSPosed now: what works through it (the launcher, LSPosed's own entry) applies. */
    val moduleActive: Boolean get() = MODULE && Xposed.service != null

    /**
     * [moduleActive], read so that a composable follows LSPosed connecting or going. While the service may still bind
     * (the first moments of the process, as when a page is restored), taken as active: rows don't vanish and come back.
     */
    @Composable
    fun moduleActiveState(): Boolean {
        if (!MODULE) return false
        Xposed.tick.intValue
        return Xposed.service != null || Xposed.waiting()
    }

    /** This edition's name, as About shows it after the version. */
    val label: Int get() = if (MODULE) R.string.edition_lsposed else R.string.edition_noroot

    /** Whether the other edition is installed. */
    fun otherInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(OTHER, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }
}
