// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndSelectAll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.ColorShape
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.using
import moe.shiomi.hometint.format.Safe

/** Renaming library [libId] (its current name [initial], selected): the field focused, Done confirms. */
@Composable
internal fun RenameLibraryDialog(libId: String, initial: String, onDone: () -> Unit) {
    val field = rememberTextFieldState()
    var filled by rememberSaveable(libId) { mutableStateOf(false) }
    LaunchedEffect(libId) {
        if (!filled) field.setTextAndSelectAll(initial)
        filled = true
    }
    // (Cut as it is when the settings are read again.)
    val name = Safe.text(field.text.toString(), LibraryRef.NAME_MAX).trim()
    fun confirm() {
        if (name.isEmpty()) return
        // (Left as it was: still the author's, new versions may name it anew.)
        if (name == initial.trim()) return onDone()
        // (A name the user gives wins over the author's translations of the old one.)
        Store.update { c ->
            c.copy(libraries = c.libraries.map {
                if (it.id != libId) it
                else it.copy(name = name, renamed = true, translations = it.translations.mapValues { (_, t) -> t.copy(name = null) }.filterValues { t -> t.description != null })
            })
        }
        onDone()
    }
    AlertDialog(
        onDismissRequest = { onDone() },
        title = { Text(stringResource(R.string.rename)) },
        text = {
            // The field is what the dialog is for: focused (keyboard up) when it opens; Done confirms.
            val focus = remember { FocusRequester() }
            OutlinedTextField(
                state = field,
                lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = { confirm() },
                isError = name.isEmpty(),
                supportingText = if (name.isEmpty()) ({ Text(stringResource(R.string.name_required)) }) else null,
                modifier = Modifier.focusRequester(focus),
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = {
            TextButton(shapes = ButtonDefaults.shapes(), enabled = name.isNotEmpty(), onClick = { confirm() }) {
                Text(stringResource(R.string.rename))
            }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { onDone() }) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/**
 * Turning library [lib] on: the colour icons' shape (when it has any) and, where apps were set one by one, whether
 * those keep their setting. Replacing them offers Undo in the page's message held for [held] (this dialog is gone by
 * then; the message outlasts a rotation).
 */
@Composable
internal fun ApplyLibraryDialog(lib: LibraryRef, tick: Int, held: String, onDone: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val (monoConflicts, colorConflicts) = remember(lib.id, tick) { conflictsOf(lib) }
    val conflicting = monoConflicts.map { it.substringBefore('/') }.toSet() + colorConflicts.map { it.substringBefore('/') }
    var shape by rememberSaveable { mutableStateOf(lib.shape) }
    var keep by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = { onDone() },
        title = { Text(stringResource(R.string.apply_library, lib.title(locale))) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                // (Not where every colour icon has one shape: the choice would change nothing.)
                if (lib.color > 0 && !Previews.oneShape()) {
                    ChoiceLabel(stringResource(R.string.color_shape))
                    RadioRow(stringResource(R.string.shape_keep), shape == ColorShape.KEEP) { shape = ColorShape.KEEP }
                    RadioRow(stringResource(R.string.shape_system), shape == ColorShape.SYSTEM) { shape = ColorShape.SYSTEM }
                }
                if (conflicting.isNotEmpty()) {
                    ChoiceLabel(pluralStringResource(R.plurals.set_apps, conflicting.size, conflicting.size))
                    RadioRow(stringResource(R.string.keep_app_settings), keep) { keep = true }
                    RadioRow(stringResource(R.string.use_library_for_all), !keep) { keep = false }
                }
            }
        },
        confirmButton = {
            TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                onDone()
                // Each kind is replaced only where this library has that kind of icon.
                val beforeMono = Store.config.rules.filterKeys { it in monoConflicts }
                val beforeColor = Store.config.colorRules.filterKeys { it in colorConflicts }
                val replacing = !keep && (beforeMono.isNotEmpty() || beforeColor.isNotEmpty())
                if (replacing) Store.keepFilesForUndo()
                Store.update { cfg ->
                    cfg.using(lib.id) { it.copy(shape = shape) }.copy(
                        rules = if (keep) cfg.rules else cfg.rules.filterKeys { it !in monoConflicts },
                        colorRules = if (keep) cfg.colorRules else cfg.colorRules.filterKeys { it !in colorConflicts },
                    )
                }
                // Settings replaced: Undo brings them back.
                if (replacing) UiTasks.say(held, UiTasks.Message({ it.getString(R.string.library_applied, lib.title(it.configuration.locales[0])) },
                    action = R.string.undo, act = {
                        Store.keepFilesForUndo()
                        Store.update { cfg ->
                            cfg.copy(
                                // (Unless switched off or drawn another way since.)
                                libraries = cfg.libraries.map { if (it.id == lib.id && it.enabled && it.shape == shape) it.copy(enabled = lib.enabled, shape = lib.shape) else it },
                                rules = cfg.rules + beforeMono, colorRules = cfg.colorRules + beforeColor,
                            )
                        }
                    }))
            }) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { onDone() }) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/**
 * Apps set one by one that a library covers: Monet rules where it has Monet icons, colour choices where it has colour
 * icons (an entry for a package covers its activities and the other way round).
 */
internal fun conflictsOf(lib: LibraryRef): Pair<List<String>, List<String>> {
    val c = Store.config
    val icons = Store.libraryIcons(lib.id)
    fun covered(keys: Set<String>, targets: Set<String>): List<String> {
        val pkgs = targets.mapTo(HashSet()) { it.substringBefore('/') }
        return keys.filter { it in targets || it.substringBefore('/') in targets || it in pkgs }
    }
    val mono = icons.filter { !it.color }.mapNotNullTo(HashSet()) { it.target }
    val color = icons.filter { it.color }.mapNotNullTo(HashSet()) { it.target }
    return covered(c.rules.keys, mono) to covered(c.colorRules.keys, color)
}
