// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.app.LocaleManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import moe.shiomi.hometint.app.data.AutoBackup
import moe.shiomi.hometint.app.ui.Embedding
import moe.shiomi.hometint.mcu.dynamiccolor.Variant
import org.json.JSONObject

enum class ColorMode(val key: String) { SYSTEM("system"), SPEC_2021("2021"), SPEC_2025("2025"), SPEC_2026("2026") }

/** Scheme style for generated colours; AUTO follows the system's theme style. */
enum class SchemeStyle(val key: String, val variant: Variant?) {
    AUTO("auto", null),
    TONAL_SPOT("tonal_spot", Variant.TONAL_SPOT),
    NEUTRAL("neutral", Variant.NEUTRAL),
    VIBRANT("vibrant", Variant.VIBRANT),
    EXPRESSIVE("expressive", Variant.EXPRESSIVE),
    FIDELITY("fidelity", Variant.FIDELITY),
    CONTENT("content", Variant.CONTENT),
    RAINBOW("rainbow", Variant.RAINBOW),
    FRUIT_SALAD("fruit_salad", Variant.FRUIT_SALAD),
    MONOCHROME("monochrome", Variant.MONOCHROME),
}

enum class NightMode { SYSTEM, LIGHT, DARK }

/** Settings of this app itself (not part of the module configuration; backups carry [Choices]); observable by Compose. */
object UiPrefs {
    var night by mutableStateOf(NightMode.SYSTEM)
        private set
    var colorMode by mutableStateOf(ColorMode.SYSTEM)
        private set
    var style by mutableStateOf(SchemeStyle.AUTO)
        private set

    /** The community libraries (browsing, uploading, update checks): on unless switched off. */
    var community by mutableStateOf(true)
        private set

    /** Whether the Huawei / Honor themes page is offered; null: where the phone's system has their theme app (HwtThemes.shown). */
    var themes by mutableStateOf<Boolean?>(null)
        private set

    /** Whether the pack screen offers the OriginOS shape; null: where the launcher cuts packs' icons to it (PackShape.offered). */
    var originShapes by mutableStateOf<Boolean?>(null)
        private set

    /**
     * Whether a library written as a theme or an icon pack also holds the library as it is (data only HomeTint reads),
     * so one made of it again is the same; off, only what the system uses.
     */
    var fullConversion by mutableStateOf(true)
        private set

    /** The start page's way to a first library was used or closed. */
    var guideLibraryDone by mutableStateOf(false)
        private set

    private fun p(ctx: Context) = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val p = p(ctx)
        night = NightMode.entries.getOrNull(p.getInt("night_mode", 0)) ?: NightMode.SYSTEM
        colorMode = ColorMode.entries.firstOrNull { it.key == p.getString("color_mode", null) } ?: ColorMode.SYSTEM
        style = SchemeStyle.entries.firstOrNull { it.key == p.getString("scheme_style", null) } ?: SchemeStyle.AUTO
        community = p.getBoolean("community", true)
        themes = if (p.contains("themes")) p.getBoolean("themes", false) else null
        originShapes = if (p.contains("origin_shapes")) p.getBoolean("origin_shapes", false) else null
        fullConversion = p.getBoolean("full_conversion", true)
        guideLibraryDone = p.getBoolean("guide_library_done", false)
    }

    fun setGuideLibraryDone(ctx: Context) {
        guideLibraryDone = true
        p(ctx).edit { putBoolean("guide_library_done", true) }
    }

    /** Saves a choice that backups carry ([Choices]): the automatic backup follows it, as it does the configuration. */
    private fun save(ctx: Context, change: SharedPreferences.Editor.() -> Unit) {
        p(ctx).edit { change() }
        AutoBackup.schedule()
    }

    fun setFullConversion(ctx: Context, on: Boolean) {
        fullConversion = on
        save(ctx) { putBoolean("full_conversion", on) }
    }

    /** [on] null: by the phone's system again ([themes]). */
    fun setThemes(ctx: Context, on: Boolean?) {
        themes = on
        save(ctx) { if (on == null) remove("themes") else putBoolean("themes", on) }
    }

    /** [on] null: by the launcher again ([originShapes]). */
    fun setOriginShapes(ctx: Context, on: Boolean?) {
        originShapes = on
        save(ctx) { if (on == null) remove("origin_shapes") else putBoolean("origin_shapes", on) }
    }

    fun setCommunity(ctx: Context, on: Boolean) {
        community = on
        save(ctx) { putBoolean("community", on) }
    }

    /**
     * The settings app's own choices for a backup: theme, colour spec, style, the community switch and what the Make
     * page is set to (not the hidden launcher entry: a restore must never take away the way back in).
     */
    fun toJson(): JSONObject = choices().toJson()

    internal fun choices() = Choices(night, colorMode, style, community, themes, originShapes, fullConversion)

    /** Undo of a restore: [before] as it was, also what was left to the phone (null). On the main thread. */
    internal fun putBack(ctx: Context, before: Choices) {
        val app = ctx.applicationContext
        fromJson(app, before.toJson())
        Handler(Looper.getMainLooper()).post {
            if (before.themes == null) setThemes(app, null)
            if (before.originShapes == null) setOriginShapes(app, null)
        }
    }

    /** Applies [o] from a backup, each value only if it is one this version knows; on the main thread. */
    fun fromJson(ctx: Context, o: JSONObject) {
        val app = ctx.applicationContext
        val c = Choices.from(o)
        Handler(Looper.getMainLooper()).post {
            c.night?.let { setNight(app, it) }
            c.colorMode?.let { setColorMode(app, it) }
            c.style?.let { setStyle(app, it) }
            c.community?.let { setCommunity(app, it) }
            c.themes?.let { setThemes(app, it) }
            c.originShapes?.let { setOriginShapes(app, it) }
            c.fullConversion?.let { setFullConversion(app, it) }
        }
    }

    /**
     * The choices a backup carries; null: not in it (never chosen, for [themes] and [originShapes]), or a value this
     * version doesn't know (left as it is).
     */
    internal data class Choices(
        val night: NightMode? = null,
        val colorMode: ColorMode? = null,
        val style: SchemeStyle? = null,
        val community: Boolean? = null,
        val themes: Boolean? = null,
        val originShapes: Boolean? = null,
        val fullConversion: Boolean? = null,
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            night?.let { put("night_mode", it.name) }
            colorMode?.let { put("color_mode", it.key) }
            style?.let { put("scheme_style", it.key) }
            community?.let { put("community", it) }
            themes?.let { put("themes", it) }
            originShapes?.let { put("origin_shapes", it) }
            fullConversion?.let { put("full_conversion", it) }
        }

        companion object {
            fun from(o: JSONObject) = Choices(
                NightMode.entries.firstOrNull { it.name == o.opt("night_mode") },
                ColorMode.entries.firstOrNull { it.key == o.opt("color_mode") },
                SchemeStyle.entries.firstOrNull { it.key == o.opt("scheme_style") },
                // (Only a real true/false: optBoolean would read "yes" or 1 as its default and turn the community on.)
                o.opt("community") as? Boolean,
                o.opt("themes") as? Boolean,
                o.opt("origin_shapes") as? Boolean,
                o.opt("full_conversion") as? Boolean,
            )
        }
    }

    fun setNight(ctx: Context, m: NightMode) {
        night = m
        save(ctx) { putInt("night_mode", m.ordinal) }
        Embedding.themeChanged(ctx)
    }

    fun setColorMode(ctx: Context, m: ColorMode) {
        colorMode = m
        save(ctx) { putString("color_mode", m.key) }
        Embedding.themeChanged(ctx)
    }

    fun setStyle(ctx: Context, s: SchemeStyle) {
        style = s
        save(ctx) { putString("scheme_style", s.key) }
        Embedding.themeChanged(ctx)
    }

    /** Per-app language through the system (Android 13+); the option is hidden below that. */
    val languageSupported get() = Build.VERSION.SDK_INT >= 33

    fun language(ctx: Context): String =
        if (languageSupported) ctx.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags() else ""

    fun setLanguage(ctx: Context, tags: String) {
        if (languageSupported) ctx.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tags)
    }

    private fun launcherEntry(ctx: Context) = ComponentName(ctx, moe.shiomi.hometint.app.ui.Embedding.LAUNCHER_ENTRY)

    /**
     * The status line from the last time the module was active, shown at once on the next start until the service
     * answers (then replaced, or cleared if it isn't active any more).
     */
    fun lastActive(ctx: Context): String? = p(ctx).getString("last_active", null)

    /**
     * Whether the home screen shows colour icons (themed icons off in the launcher; without root, a colour pack made last),
     * as last seen: the kind the icon pages open on. Monet icons until known.
     */
    fun showsColor(ctx: Context): Boolean = p(ctx).getBoolean("shows_color", false)

    fun setShowsColor(ctx: Context, on: Boolean) {
        if (showsColor(ctx) != on) p(ctx).edit { putBoolean("shows_color", on) }
    }

    /** Whether App icons shows its grid (the icons as HomeTint draws them) rather than the list. */
    fun appsGrid(ctx: Context): Boolean = p(ctx).getBoolean("apps_grid", false)

    fun setAppsGrid(ctx: Context, on: Boolean) = p(ctx).edit { putBoolean("apps_grid", on) }

    /** Whether the start page suggests the no-root edition while LSPosed hasn't loaded HomeTint (until "don't show again"). */
    fun moveHint(ctx: Context): Boolean = p(ctx).getBoolean("move_hint", true)

    /** The edition settings were moved here from (the start page offers to uninstall it while it is installed). */
    fun movedFrom(ctx: Context): String? = p(ctx).getString("moved_from", null)

    fun setMovedFrom(ctx: Context, pkg: String?) = p(ctx).edit { if (pkg == null) remove("moved_from") else putString("moved_from", pkg) }

    /** The start page's "Get started" was followed to its end (the pack applied in a launcher). */
    fun guideDone(ctx: Context): Boolean = p(ctx).getBoolean("guide_done", false)

    fun setGuideDone(ctx: Context) = p(ctx).edit { putBoolean("guide_done", true) }

    /** Its last step, making the launcher that applies the pack the home app, was opened. */
    fun guideHomeDone(ctx: Context): Boolean = p(ctx).getBoolean("guide_home_done", false)

    fun setGuideHomeDone(ctx: Context) = p(ctx).edit { putBoolean("guide_home_done", true) }

    /**
     * A pack HomeTint updated while the home app shows the update only once the pack is chosen again (vivo's, ColorOS';
     * Launchers.keepsOldPack); null once the screen where it is chosen was opened from the start page.
     */
    fun repick(ctx: Context): String? = p(ctx).getString("repick", null)

    fun setRepick(ctx: Context, pkg: String?) = p(ctx).edit { if (pkg == null) remove("repick") else putString("repick", pkg) }

    fun setMoveHint(ctx: Context, on: Boolean) = p(ctx).edit { putBoolean("move_hint", on) }

    fun setLastActive(ctx: Context, line: String?) {
        if (lastActive(ctx) != line) p(ctx).edit { if (line == null) remove("last_active") else putString("last_active", line) }
    }

    fun iconHidden(ctx: Context): Boolean =
        ctx.packageManager.getComponentEnabledSetting(launcherEntry(ctx)) ==
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED

    fun setIconHidden(ctx: Context, hidden: Boolean) {
        ctx.packageManager.setComponentEnabledSetting(
            launcherEntry(ctx),
            if (hidden) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            PackageManager.DONT_KILL_APP,
        )
    }
}
