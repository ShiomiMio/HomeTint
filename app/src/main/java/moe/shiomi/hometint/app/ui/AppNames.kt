// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.util.LruCache
import androidx.annotation.WorkerThread
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The names icons are shown under: those of the apps they are for, when these are on this device. A library made from a
 * whole icon pack has icons for thousands of apps that aren't, so which ones are here is read once for all of them.
 */
internal object AppNames {
    /** The packages on this device, as far as they can be seen; kept until the system says that some changed. */
    @Volatile
    var packages: Set<String>? = null
        private set

    /** Package-change sequence [packages] was read at. */
    private var sequence = -1

    /** Names read, by package and language. */
    private val names = LruCache<String, String>(1000)

    private fun key(pkg: String, languages: String) = "$pkg|$languages"

    @WorkerThread
    @Synchronized
    @SuppressLint("QueryPermissionsNeeded") // (Only the names of apps that can be seen are wanted.)
    fun here(ctx: Context): Set<String> {
        val pm = ctx.packageManager
        // (Asked each time: cheap, and null when nothing changed, as in Apps.load.)
        val changed = runCatching { pm.getChangedPackages(maxOf(sequence, 0)) }.getOrNull()
        if (changed != null) {
            sequence = changed.sequenceNumber
            packages = null
            // (An update may have renamed an app.)
            names.evictAll()
        }
        return packages ?: pm.getInstalledApplications(0).mapTo(HashSet()) { it.packageName }.also { packages = it }
    }

    /** App [pkg]'s name in [languages] if it was read before. */
    fun known(pkg: String, languages: String): String? = names[key(pkg, languages)]

    /** App [pkg]'s name (the app's, not one of its launcher entries'), or null when it isn't here or has none. */
    @WorkerThread
    fun read(ctx: Context, pkg: String, languages: String = ctx.resources.configuration.locales.toLanguageTags()): String? =
        known(pkg, languages) ?: runCatching { ctx.packageManager.let { pm -> pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() } }.getOrNull()
            ?.takeIf { it.isNotBlank() }?.also { names.put(key(pkg, languages), it) }
}

/** [AppNames.here] for the icons of a page; null while it is read (and outside [NamesIcons]). */
internal val LocalPackagesHere = compositionLocalOf<Set<String>?> { null }

/** A page [content] that names many icons after their apps ([iconLabel]). */
@Composable
internal fun NamesIcons(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    // (Again on every return to the page: apps may have been installed or removed meanwhile.)
    val here by produceState(AppNames.packages, LocalResumeCount.current) {
        value = withContext(Dispatchers.IO) { runCatching { AppNames.here(ctx) }.getOrNull() } ?: value
    }
    CompositionLocalProvider(LocalPackagesHere provides here, content = content)
}
