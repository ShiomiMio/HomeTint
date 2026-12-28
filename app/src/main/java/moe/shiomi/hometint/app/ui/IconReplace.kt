// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// Replacing one icon of a library by a picture: on the library's page and in its search.
package moe.shiomi.hometint.app.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.LibIcon
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.PictureIcon
import moe.shiomi.hometint.app.data.PictureImport
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.said

/** How a picture becomes the icon. */
internal enum class ReplaceHow(val label: Int, val kind: PictureIcon.Kind) {
    GENERATE(R.string.opt_image, PictureIcon.Kind.GENERATE),
    MONO(R.string.opt_mono, PictureIcon.Kind.MONO),
    COLOR(R.string.replace_with_image, PictureIcon.Kind.COLOR),
}

/** A picture ([name]: its file's) that can't be made an icon: which, why, and what can, on [page]. */
internal fun pictureFailed(page: String, name: String?, e: Throwable?) = Failures.show(Failures.Failure(page, "picture", {
    // (Which formats can be used says nothing about a file that couldn't be read at all, or that is too large.)
    val why = when (e) {
        is SecurityException, is java.io.IOException -> null
        is Libraries.TooLargeException -> it.getString(R.string.convert_too_large)
        else -> it.getString(R.string.picture_formats)
    }
    listOfNotNull(if (name.isNullOrEmpty()) it.getString(R.string.image_unusable) else it.getString(R.string.picture_failed, name), why).joinToString("\n")
}, e?.said()))

/**
 * Replaces an icon of a library (its id) by a picture picked for it, through the crop page; the outcome with its Undo is
 * said through the held messages [held], a picture that can't be used on [page].
 */
@Composable
internal fun rememberIconReplacer(page: String, held: String): (String, LibIcon, ReplaceHow) -> Unit {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    // The icon being replaced while the picker is open: library, icon (name, file, app, colour), how, and the picture's
    // name; kept across rotation.
    var pending by rememberSaveable { mutableStateOf<List<String?>?>(null) }
    val crop = rememberLauncherForActivityResult(CropActivity.Pick()) { picture ->
        val p = pending
        pending = null
        if (picture == null) return@rememberLauncherForActivityResult
        val lib = p?.getOrNull(0)
        val name = p?.getOrNull(1)
        val file = p?.getOrNull(2)
        val how = ReplaceHow.entries.firstOrNull { it.name == p?.getOrNull(5) }
        if (p == null || lib == null || name == null || file == null || how == null) {
            Failures.show(Failures.Failure(page, "picture", { it.getString(R.string.import_failed) }))
            return@rememberLauncherForActivityResult
        }
        val icon = LibIcon(name, file, p[3], color = p[4] == "1")
        UiTasks.scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { replaceIcon(lib, icon, picture.picture, how, picture.fit, picture.place) } }
            val before = r.getOrNull()
            if (before == null) {
                android.util.Log.w("HomeTint", "replacing an icon failed", r.exceptionOrNull())
                pictureFailed(page, p.getOrNull(6), r.exceptionOrNull())
                return@launch
            }
            UiTasks.say(held, UiTasks.Message({ it.getString(R.string.icon_replaced) }, action = R.string.undo, act = {
                withContext(Dispatchers.IO) {
                    Store.writeLibrary(lib, before)
                    Store.touched()
                }
            }))
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            pending = null
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val (picture, name) = withContext(Dispatchers.IO) { PictureImport.read(app, uri) to PictureImport.name(app, uri) }
            val p = pending
            val kind = ReplaceHow.entries.firstOrNull { it.name == p?.getOrNull(5) }?.kind ?: PictureIcon.Kind.GENERATE
            picture.onSuccess {
                pending = p?.take(6)?.plus(name)?.let { l -> ArrayList(l) }
                crop.launch(CropActivity.Request(it, kind, Store.config.genMode, Store.previewRules().scale))
            }.onFailure {
                pending = null
                pictureFailed(page, name, it)
            }
        }
    }
    return { lib, icon, how ->
        Failures.clear(page, "picture")
        pending = arrayListOf(lib, icon.name, icon.file, icon.target, if (icon.color) "1" else "0", how.name)
        runCatching { pick.launch(PictureImport.TYPES) }.onFailure { e ->
            pending = null
            Failures.show(Failures.Failure(page, "open", { it.getString(R.string.page_open_failed) }, e.said()))
        }
    }
}

/** What can be done to a library's [icon], on a tap (m3 menus: actions on the item). */
@Composable
internal fun ReplaceMenu(icon: LibIcon, expanded: Boolean, onDismiss: () -> Unit, onTell: (() -> Unit)? = null, onReplace: (ReplaceHow) -> Unit) {
    DropdownMenuPopup(expanded = expanded, onDismissRequest = onDismiss) {
        val options = if (icon.color) listOf(ReplaceHow.COLOR) else listOf(ReplaceHow.GENERATE, ReplaceHow.MONO)
        ActionItems(options.map { how -> Triple(how.label, R.drawable.ic_file_open) { onReplace(how) } } + listOfNotNull(onTell?.let { Triple(R.string.feedback_icon, R.drawable.ic_feedback, it) }), onDismiss)
    }
}

/**
 * Replaces [icon] in library [lib] by [picture] (cropped, drawn again: a colour icon, a Monet icon generated from it, or
 * a monochrome picture taken as one); the library's icons before, for Undo, or null if the picture couldn't be used.
 */
private fun replaceIcon(lib: String, icon: LibIcon, picture: Bitmap, how: ReplaceHow, fit: PictureIcon.Fit, place: PictureIcon.Place): List<LibIcon>? {
    val id = when (how) {
        ReplaceHow.COLOR -> Libraries.normalizeColor(picture)?.let(Store::saveColor)
        else -> PictureIcon.mask(picture, how.kind, Store.config.genMode, fit, place)?.let { Store.saveMask(it) }
    } ?: return null
    Store.keepFilesForUndo()
    val before = Store.editLibrary(lib) { icons ->
        val i = icons.indexOfFirst { it.file == icon.file && it.name == icon.name && it.target == icon.target && it.color == icon.color }
        // (The stored entry, with everything it holds: [icon] may only name it, as kept across a rotation. The picture is
        // the user's own now: changes of the library the icon was made from no longer concern it.)
        if (i < 0) null else icons.toMutableList().also { it[i] = icons[i].copy(file = id, from = null, edited = true) }
    } ?: return null
    Store.touched()
    return before
}
