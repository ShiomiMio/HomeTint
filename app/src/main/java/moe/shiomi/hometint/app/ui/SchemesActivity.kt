// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Config
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.Scheme
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.format.Safe

/** Icon presets: the present look saved under a name, and those saved, to switch to. */
class SchemesActivity : ComposeActivity() {
    override val dest get() = Dest.Schemes

    @Composable
    override fun Content() = SchemesScreen(ActivityNav(this))
}

@Composable
internal fun SchemesScreen(nav: Nav) {
    val tick = Store.tick.intValue
    val c = remember(tick) { Store.config }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    var naming by rememberSaveable { mutableStateOf<String?>(null) }
    val used = remember(c) { c.schemes.firstOrNull { it.isUsed(c) }?.id }

    // Done at once, with Undo (m3 snackbar): the configuration as it was before.
    fun change(message: String, undo: Boolean = true, f: (Config) -> Config) {
        val before = Store.config
        Store.keepFilesForUndo()
        Store.update(f)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar(message, actionLabel = if (undo) resources.getString(R.string.undo) else null,
                duration = if (undo) SnackbarDuration.Long else SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) Store.update { now -> before.copy(libraries = keepNew(before.libraries, now.libraries)) }
        }
    }

    Page(title = stringResource(R.string.schemes), onBack = nav.back, snackbar = snackbar) {
        if (used == null && c.schemes.size < Scheme.MAX) group(null, 1, id = "save") { _, shapes ->
            NavItem(R.drawable.ic_library_add, stringResource(R.string.scheme_save), stringResource(R.string.schemes_about).takeIf { c.schemes.isEmpty() }, shapes) { naming = "" }
        }
        group(null, c.schemes.size, key = { c.schemes[it].id }, id = "schemes") { i, shapes ->
            val s = c.schemes[i]
            val on = s.id == used
            SegmentedListItem(
                selected = on,
                onClick = { if (!on) change(resources.getString(R.string.scheme_applied, s.name)) { s.apply(it) } },
                shapes = shapes, colors = segmentedColors(), verticalAlignment = listItemAlignment(),
                leadingContent = { RadioButton(selected = on, onClick = null) },
                supportingContent = schemeFacts(s, c)?.let { { Text(it) } },
                trailingContent = {
                    ActionsMenu(buildList {
                        if (!on) add(Triple(R.string.scheme_update, R.drawable.ic_sync) {
                            change(resources.getString(R.string.scheme_saved, s.name)) { now ->
                                now.copy(schemes = now.schemes.map { if (it.id == s.id) Scheme.of(s.id, s.name, now) else it })
                            }
                        })
                        add(Triple(R.string.rename, R.drawable.ic_edit) { naming = s.id })
                        add(Triple(R.string.delete, R.drawable.ic_delete) {
                            change(resources.getString(R.string.scheme_deleted, s.name)) { now -> now.copy(schemes = now.schemes.filter { it.id != s.id }) }
                        })
                    })
                },
            ) { Text(s.name) }
        }
    }

    naming?.let { id ->
        val old = c.schemes.firstOrNull { it.id == id }
        TextInputDialog(
            title = stringResource(if (old == null) R.string.scheme_save else R.string.rename),
            initial = old?.name.orEmpty(), confirm = stringResource(R.string.save), message = stringResource(R.string.scheme_name), invalid = stringResource(R.string.err_too_long),
            check = { t -> Safe.text(t, Scheme.NAME_MAX + 1).trim().takeIf { it.length in 1..Scheme.NAME_MAX } },
            onDismiss = { naming = null },
        ) { name ->
            naming = null
            if (old != null) Store.update { now -> now.copy(schemes = now.schemes.map { if (it.id == id) it.copy(name = name) else it }) }
            else change(resources.getString(R.string.scheme_saved, name), undo = false) { now -> now.copy(schemes = now.schemes + Scheme.of(Libraries.newId(), name, now)) }
        }
    }
}

/** What a scheme uses: its libraries still here, in order; none: how many icons it changes. (In use: it is the selected one.) */
@Composable
private fun schemeFacts(s: Scheme, c: Config): String? {
    val locale = LocalConfiguration.current.locales[0]
    val here = c.libraries.associateBy { it.id }
    val names = s.libraries.filter { it.on }.mapNotNull { here[it.id]?.title(locale) }
    if (names.isNotEmpty()) return listPhrase(names)
    val rules = (s.look.rules.keys + s.look.colorRules.keys).size
    return if (rules == 0) null else pluralStringResource(R.plurals.custom_count, rules, rules)
}

/** An Undo's libraries: those [before], without any removed since and with any added since. */
private fun keepNew(before: List<LibraryRef>, now: List<LibraryRef>): List<LibraryRef> {
    val here = now.mapTo(HashSet()) { it.id }
    val old = before.mapTo(HashSet()) { it.id }
    return before.filter { it.id in here } + now.filter { it.id !in old }
}
