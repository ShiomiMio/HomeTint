// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).

// Converting an icon pack's APK file into a Huawei / Honor theme file, or a theme into an icon pack's APK (Convert),
// from the Libraries page: always there, whether the themes page is offered or not.
package moe.shiomi.hometint.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Convert
import moe.shiomi.hometint.app.data.IconPackExport
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.format.HwtTheme

/**
 * What starts a conversion: the file picker for an icon pack's APK or a theme, then the picker for where what it
 * becomes is saved (a theme, or an icon pack's APK); the conversion runs outside the page. How it went is said through
 * the held messages [held].
 */
@Composable
fun rememberConverter(held: String): () -> Unit {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    fun say(text: Int) = UiTasks.say(held, UiTasks.Message({ it.getString(text) }, dismissible = true))
    /** Where the picked file's conversion goes ([uri]: the document just made; null: none chosen). */
    fun saved(uri: android.net.Uri?) {
        val s = Convert.pending
        if (uri != null && s != null) Convert.start(app, s, uri)
        else {
            Convert.discard(s)
            if (uri != null) runCatching { android.provider.DocumentsContract.deleteDocument(app.contentResolver, uri) }
        }
    }
    val saveTheme = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { saved(it) }
    val savePack = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(Convert.APK_TYPE)) { saved(it) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Convert.inspect(app, uri) } }
            val s = r.getOrElse { e ->
                say(if (e is Libraries.TooLargeException) R.string.convert_too_large else R.string.convert_unknown)
                return@launch
            }
            Convert.discard(Convert.pending)
            Convert.pending = s
            val date = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT).format(java.util.Date())
            val opened = runCatching {
                when (s.kind) {
                    Convert.Kind.PACK -> saveTheme.launch(HwtTheme.fileName(s.name, date))
                    Convert.Kind.THEME -> savePack.launch(IconPackExport.apkName(s.name, s.version.ifEmpty { "1.0" }))
                }
            }
            if (opened.isFailure) {
                Convert.discard(s)
                say(R.string.export_failed)
            }
        }
    }
    // How a conversion went: handed to the held messages, which outlive this effect.
    val finished = Convert.finished
    LaunchedEffect(finished) {
        val f = finished ?: return@LaunchedEffect
        Convert.finished = null
        val e = f.result.exceptionOrNull()
        say(when {
            e == null -> if (f.kind == Convert.Kind.PACK) R.string.theme_exported else R.string.pack_apk_saved
            e is Libraries.NoIconsException -> R.string.convert_no_icons
            e is Libraries.TooLargeException || e is HwtTheme.TooLargeException -> R.string.convert_too_large
            e is Convert.UnknownException -> R.string.convert_unknown
            else -> R.string.export_failed
        })
    }
    return { if (runCatching { pick.launch(arrayOf(Convert.APK_TYPE, "application/octet-stream", "application/zip", "application/x-zip-compressed")) }.isFailure) say(R.string.export_failed) }
}
