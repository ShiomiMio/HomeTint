// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.ColorMode
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.AppUpdates
import moe.shiomi.hometint.app.data.Config
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.core.Rules

/** The row a page opened from the settings' search scrolls to: its key in the page's list ([LazyListState] item key). */
internal object Jump {
    var row: String? = null
}

/** Brings the row asked for ([Jump]) into view once the page has it; one the page doesn't show leaves the page at its top. */
@Composable
internal fun JumpEffect(list: LazyListState) {
    var done by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(list) {
        val row = Jump.row
        Jump.row = null
        if (done || row == null) return@LaunchedEffect
        done = true
        for (i in 0..<list.layoutInfo.totalItemsCount) {
            if (list.layoutInfo.visibleItemsInfo.any { it.key == row }) {
                // (Already in full view: nothing moves.)
                val at = list.layoutInfo.visibleItemsInfo.first { it.key == row }
                if (at.offset + at.size > list.layoutInfo.viewportEndOffset) list.animateScrollToItem((at.index - 1).coerceAtLeast(0))
                return@LaunchedEffect
            }
            list.scrollToItem(i)
        }
        list.scrollToItem(0)
    }
}

/** A setting as the search lists it: its name, the page it is on ([place]), and that page. [row]: its row there; [about]: what its row says under the name. */
internal class SettingEntry(val title: String, val place: String, val icon: Int, val dest: Dest, val row: String? = null, val about: String = "") {
    fun has(word: String) = title.contains(word, ignoreCase = true) || place.contains(word, ignoreCase = true) || about.contains(word, ignoreCase = true)
}

/** Every setting there is on this phone in this edition, those of the icon effects page too. ([menu]: see SettingsScreen.) */
@Composable
internal fun settingEntries(menu: Boolean): List<SettingEntry> {
    val ctx = LocalContext.current
    val settings = stringResource(R.string.settings)
    val module = Edition.moduleActiveState()
    val tick = Store.tick.intValue
    val chain = remember(tick) { Store.config.chain.filter { it.enabled }.map { it.stage } }
    val effects = effectRows()
    val other = remember { runCatching { ctx.packageManager.getPackageInfo(Edition.OTHER, 0) }.isSuccess }
    val s = @Composable { id: Int -> stringResource(id) }
    return buildList {
        val look = s(SettingsSection.APPEARANCE.title)
        val looks = Dest.SettingsPage(SettingsSection.APPEARANCE)
        add(SettingEntry(s(R.string.theme), look, R.drawable.ic_palette, looks))
        add(SettingEntry(s(R.string.color_mode), look, R.drawable.ic_palette, looks))
        if (UiPrefs.colorMode != ColorMode.SYSTEM) add(SettingEntry(s(R.string.scheme_style), look, R.drawable.ic_palette, looks))
        if (UiPrefs.languageSupported) add(SettingEntry(s(R.string.language), look, R.drawable.ic_language, looks))

        val page = s(R.string.icon_effects)
        add(SettingEntry(s(R.string.section_order), page, R.drawable.ic_rule, Dest.Chain))
        if (Rules.Stage.GENERATED in chain) add(SettingEntry(s(R.string.section_gen_mode), page, R.drawable.ic_wand_stars, Dest.Chain, "g:gen_mode:0"))
        if (Rules.Stage.LIBRARY in chain) add(SettingEntry(s(R.string.same_kind), page, R.drawable.ic_collections, Dest.Chain, "g:kind:0", s(R.string.same_kind_summary)))
        add(SettingEntry(s(R.string.schemes), s(R.string.tab_home), R.drawable.ic_style, Dest.Schemes))
        add(SettingEntry(s(R.string.scale), s(R.string.section_mono), R.drawable.ic_zoom_in, Dest.Chain, "g:size:0"))
        if ("color_shape" in effects) add(SettingEntry(s(R.string.pack_shape), s(R.string.section_color), R.drawable.ic_zoom_in, Dest.Chain, "g:color:color_shape", s(R.string.fill_shape_summary)))
        if ("color_size" in effects) add(SettingEntry(s(R.string.scale), s(R.string.section_color), R.drawable.ic_zoom_in, Dest.Chain, "g:color:color_size"))
        effects.filter { !it.startsWith("color_") }.forEach { r ->
            val (title, icon, about) = when (r) {
                "scope" -> Triple(R.string.themed_scope, R.drawable.ic_home, null)
                "monet" -> Triple(R.string.section_mono, R.drawable.ic_palette, null)
                "pack" -> Triple(R.string.launcher_pack, R.drawable.ic_grid_view, null)
                else -> Triple(R.string.system_icons, R.drawable.ic_apps, R.string.system_icons_summary)
            }
            add(SettingEntry(s(title), page, icon, Dest.Chain, "g:scope:$r", about?.let { s(it) }.orEmpty()))
        }

        val make = s(SettingsSection.MAKE.title)
        val makes = Dest.SettingsPage(SettingsSection.MAKE)
        add(SettingEntry(s(R.string.themes), make, R.drawable.ic_file_open, makes, about = s(R.string.themes_setting_summary)))
        add(SettingEntry(s(R.string.origin_shapes), make, R.drawable.ic_grid_view, makes, about = s(R.string.origin_shapes_summary)))
        add(SettingEntry(s(R.string.conversion), make, R.drawable.ic_sync, makes))

        add(SettingEntry(s(R.string.community), settings, R.drawable.ic_groups, Dest.Settings, about = s(R.string.community_setting_summary)))
        if (menu) add(SettingEntry(s(R.string.launcher_menu), settings, R.drawable.ic_touch_app, Dest.Settings, about = stringResource(R.string.launcher_menu_summary, s(R.string.change_icon))))
        if (module || UiPrefs.iconHidden(ctx)) add(SettingEntry(s(R.string.hide_icon), settings, R.drawable.ic_visibility_off, Dest.Settings, about = s(R.string.hide_icon_summary)))

        val backup = s(SettingsSection.BACKUP.title)
        val backups = Dest.SettingsPage(SettingsSection.BACKUP)
        add(SettingEntry(s(R.string.export_backup), backup, R.drawable.ic_backup, backups))
        add(SettingEntry(s(R.string.auto_backup), backup, R.drawable.ic_schedule, backups))
        add(SettingEntry(s(R.string.import_backup), backup, R.drawable.ic_settings_backup_restore, backups))

        if (other) add(SettingEntry(s(if (Edition.MODULE) R.string.move_to_noroot else R.string.move_to_lsposed), backup, R.drawable.ic_move_item, backups,
            about = s(R.string.move_summary)))
        if (Store.config != Config() || Store.configUnreadable) add(SettingEntry(s(R.string.reset_all), backup, R.drawable.ic_reset_settings, backups))

        val trouble = s(SettingsSection.TROUBLE.title)
        val troubles = Dest.SettingsPage(SettingsSection.TROUBLE)
        if (module) add(SettingEntry(s(R.string.refresh_icons), trouble, R.drawable.ic_refresh, troubles))
        if (Store.ownIcons || (module && Launchers.current(ctx) in Keys.PACK_LAUNCHERS)) {
            add(SettingEntry(s(R.string.own_icons), trouble, R.drawable.ic_settings_backup_restore, troubles, about = s(R.string.own_icons_summary)))
        }
        if (Edition.MODULE && !module) add(SettingEntry(s(R.string.move_hint), trouble, R.drawable.ic_info, troubles, about = s(R.string.move_hint_summary)))
        if (Edition.MODULE) add(SettingEntry(s(R.string.debug_log), trouble, R.drawable.ic_bug_report, troubles, about = s(R.string.debug_log_summary)))
        add(SettingEntry(s(R.string.export_log), trouble, R.drawable.ic_download, troubles, about = s(if (Edition.MODULE) R.string.export_log_summary else R.string.export_log_summary_noroot)))

        if (AppUpdates.available) {
            val updates = s(SettingsSection.UPDATES.title)
            val dest = Dest.SettingsPage(SettingsSection.UPDATES)
            add(SettingEntry(s(R.string.app_update_check), updates, R.drawable.ic_refresh, dest))
            add(SettingEntry(s(R.string.app_update_auto), updates, R.drawable.ic_sync, dest, about = s(R.string.app_update_auto_summary)))
            add(SettingEntry(s(R.string.app_update_channel), updates, R.drawable.ic_download, dest))
        }
    }
}

/** The settings found for [terms]: in their names (or those in pinyin), what is said under them, or their page's name (all words, in any order; names first). [close]: back to the page under it. */
@Composable
internal fun SettingResults(terms: List<String>, entries: List<SettingEntry>, nav: Nav, close: () -> Unit) {
    val keys = rememberSearchKeys(entries.map { it.title })
    val found = entries.filter { e -> terms.all { e.has(it) || keys?.get(e.title)?.has(it) == true } }
        .sortedByDescending { e -> terms.all { t -> e.title.contains(t, ignoreCase = true) } }
    if (found.isEmpty()) {
        if (keys != null) NoResults(stringResource(R.string.no_matching_settings))
        return
    }
    LazyColumn(contentPadding = PaddingValues(horizontal = windowMargin(), vertical = Spacing.Space100)) {
        rows(found.size, id = "found") { i, shapes ->
            val e = found[i]
            NavItem(e.icon, e.title, e.place, shapes) {
                if (e.dest == Dest.Settings) close() else {
                    Jump.row = e.row
                    nav.open(e.dest)
                }
            }
        }
    }
}
