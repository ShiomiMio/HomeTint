// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).

// Converting an icon pack's APK file into a Huawei / Honor theme file, a theme into an icon pack's APK, and another
// system's theme into either (Convert), from the Libraries page: on every phone, whether the themes page is offered or not.
package moe.shiomi.hometint.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Convert
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.HwtThemes
import moe.shiomi.hometint.app.data.IconPackExport
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.said
import moe.shiomi.hometint.format.HwtTheme

/**
 * What starts a conversion: the file picker for an icon pack's APK or a theme, then the picker for where what it
 * becomes is saved (a theme, or an icon pack's APK); the file is read and the conversion runs outside the page. How it
 * went is said through the held messages [held], what failed on [page]. [library]: any file HomeTint reads may be picked;
 * a theme or an icon pack asks whether it becomes a library or is converted, anything else is handed to [library] as it is.
 */
@Composable
fun rememberConverter(page: String, held: String, library: ((Uri) -> Unit)? = null): () -> Unit {
    val app = LocalContext.current.applicationContext
    fun failed(text: Int, e: Throwable? = null) = Failures.show(Failures.Failure(page, "convert", { it.getString(text) }, e?.said()))
    fun say(text: Int) = UiTasks.say(held, UiTasks.Message({ it.getString(text) }, dismissible = true))
    // The picked file waiting for where its conversion goes: kept with the page (across rotation, and the app being
    // stopped while the file picker is open).
    var waiting by rememberSaveable { mutableStateOf<List<String>?>(null) }
    // What the waiting file becomes (chosen for another system's theme, which can become either).
    var target by rememberSaveable { mutableStateOf<Convert.Target?>(null) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    // The file picked, for [library].
    var from by rememberSaveable { mutableStateOf<Uri?>(null) }
    /** Where the waiting file's conversion goes ([uri]: the document just made; null: none chosen). */
    fun saved(uri: android.net.Uri?) {
        val s = Convert.Source.restore(app, waiting)
        val t = target ?: s?.target
        waiting = null
        target = null
        when {
            uri == null -> Convert.discard(s)
            s != null && t != null -> Convert.start(app, s, uri, t)
            // (Its copy is gone: nothing to write, and a document just made is removed again.)
            else -> {
                UiTasks.scope.launch { withContext(Dispatchers.IO) { Convert.deleteIfEmpty(app, uri) } }
                failed(R.string.export_failed)
            }
        }
    }
    val saveTheme = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { saved(it) }
    val savePack = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(Convert.APK_TYPE)) { saved(it) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            Failures.clear(page, "convert")
            from = uri
            Convert.pick(app, held, uri)
        }
    }
    /** Asks where [s]'s conversion into [t] goes. */
    fun saveAs(s: Convert.Source, t: Convert.Target) {
        target = t
        val date = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT).format(java.util.Date())
        val opened = runCatching {
            when (t) {
                Convert.Target.THEME -> saveTheme.launch(HwtTheme.fileName(s.name, date, HwtThemes.extension(app)))
                Convert.Target.PACK -> savePack.launch(IconPackExport.apkName(s.name, s.version.ifEmpty { "1.0" }))
            }
        }
        opened.onFailure {
            waiting = null
            target = null
            Convert.discard(s)
            failed(R.string.page_open_failed, it)
        }
    }
    if (choosing) {
        val s = Convert.Source.restore(app, waiting)
        if (s == null) {
            choosing = false
        } else {
            val add = library?.takeIf { from != null }
            val choices = listOfNotNull(if (add != null) null to stringResource(R.string.add_to_library) else null) +
                listOfNotNull(
                    if (s.target != Convert.Target.THEME) Convert.Target.PACK to stringResource(R.string.convert_into_pack) else null,
                    if (s.target != Convert.Target.PACK) Convert.Target.THEME to stringResource(R.string.convert_into_theme) else null,
                )
            ChoiceDialog(
                title = s.name,
                options = choices.mapIndexed { i, (_, label) -> i to label },
                selected = null,
                confirm = stringResource(R.string.select),
                onDismiss = {
                    choosing = false
                    waiting = null
                    Convert.discard(s)
                },
            ) { i ->
                choosing = false
                val t = choices[i].first
                if (t != null) return@ChoiceDialog saveAs(s, t)
                waiting = null
                Convert.discard(s)
                from?.let { add?.invoke(it) }
            }
        }
    }
    // A file read: where its conversion goes is asked next (and what it becomes, for another system's theme).
    val picked = Convert.picked[held]
    LaunchedEffect(picked) {
        val r = picked ?: return@LaunchedEffect
        Convert.picked.remove(held)
        val s = r.getOrElse { e ->
            val uri = from
            if (e is Convert.UnknownException && library != null && uri != null) {
                library(uri)
                return@LaunchedEffect
            }
            failed(when (e) {
                is Libraries.TooLargeException -> R.string.convert_too_large
                is Libraries.LockedThemeException -> R.string.theme_locked
                is Convert.UnknownException -> R.string.convert_unknown
                else -> R.string.file_unreadable
            }, e)
            return@LaunchedEffect
        }
        Convert.discard(Convert.Source.restore(app, waiting))
        waiting = s.save()
        val t = s.target
        if (t == null || library != null) choosing = true else saveAs(s, t)
    }
    // How a conversion went: handed to the held messages, which outlive this effect.
    val finished = Convert.finished
    LaunchedEffect(finished) {
        val f = finished ?: return@LaunchedEffect
        Convert.finished = null
        val e = f.result.exceptionOrNull()
        if (e == null && f.leftOut > 0) {
            val left = f.leftOut
            UiTasks.say(held, UiTasks.Message({ it.getQuantityString(R.plurals.theme_icons_left_out, left, left) }, dismissible = true))
            return@LaunchedEffect
        }
        if (e == null) {
            say(if (f.target == Convert.Target.THEME) R.string.theme_exported else R.string.pack_apk_saved)
            return@LaunchedEffect
        }
        failed(when {
            e is Libraries.NoIconsException -> R.string.convert_no_icons
            e is Libraries.LockedThemeException -> R.string.theme_locked
            e is Libraries.TooLargeException || e is HwtTheme.TooLargeException -> R.string.convert_too_large
            e is Convert.UnknownException -> R.string.convert_unknown
            else -> R.string.export_failed
        }, e)
    }
    return { runCatching { pick.launch(arrayOf(Convert.APK_TYPE, "application/octet-stream", "application/zip", "application/x-zip-compressed")) }.onFailure { failed(R.string.page_open_failed, it) } }
}

/** "Open file": every file HomeTint reads (a library, a theme, an icon pack, a backup), recognised by what is in it. */
@Composable
internal fun rememberFileOpener(page: String, held: String, snackbar: SnackbarHostState): () -> Unit {
    val open = rememberLibraryOpener(page, snackbar)
    return rememberConverter(page, held) { uri -> open(uri) { } }
}

/** The conversion running (Convert), how far it is. */
internal fun LazyListScope.converting() {
    if (Convert.running == null) return
    group(null, 1, id = "converting") { _, shapes ->
        SegmentedListItem(
            verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            leadingContent = { ListIcon(R.drawable.ic_sync) },
            supportingContent = { MakingProgress(Convert.progress.done, Convert.progress.all, stringResource(R.string.converting)) },
        ) { Text(stringResource(R.string.convert_files)) }
    }
}
