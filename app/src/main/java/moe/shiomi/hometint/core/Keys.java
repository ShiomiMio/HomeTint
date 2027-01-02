// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Contract between the settings app and the launcher hook. The app writes these into the LSPosed remote
 * preferences group {@link #GROUP} (and icon masks as remote files {@code i<hex>}); the launcher only reads them.
 */
public final class Keys {
    private Keys() {}

    /** ColorOS / OxygenOS launcher (OplusLauncher): the full feature set. */
    public static final String LAUNCHER = "com.android.launcher";
    /** Pixel Launcher and AOSP-based launchers (Launcher3): Monet and colour icons through the icon provider. */
    public static final String PIXEL_LAUNCHER = "com.google.android.apps.nexuslauncher";
    public static final String AOSP_LAUNCHER = "com.android.launcher3";
    /** vivo OriginOS launcher: applies the icon pack chosen in its settings (Secure third_icon_pack_package) in part. */
    public static final String VIVO_LAUNCHER = "com.bbk.launcher2";

    /**
     * The icon pack vivo's setting third_icon_pack_package ([value]) names; null when none is chosen: "empty" is written
     * once a pack was dropped again or another icon style chosen.
     */
    public static @Nullable String vivoPack(@Nullable String value) {
        return value == null || value.isBlank() || "empty".equals(value.trim()) ? null : value.trim();
    }

    /** Samsung One UI Home: reads no icon packs. */
    public static final String SAMSUNG_LAUNCHER = "com.sec.android.app.launcher";
    /**
     * Launchers the module hooks for icon packs and colour icons alone (PackLaunchers; also in its static scope): One UI's
     * gets the pack chosen in HomeTint's settings, vivo's what its framework leaves out of the pack it applies.
     */
    public static final java.util.List<String> PACK_LAUNCHERS = java.util.List.of(SAMSUNG_LAUNCHER, VIVO_LAUNCHER);

    /** Every launcher the module hooks (also its static scope, META-INF/xposed/scope.list). */
    public static final java.util.List<String> LAUNCHERS = java.util.List.of(LAUNCHER, PIXEL_LAUNCHER, AOSP_LAUNCHER);
    /**
     * The ones among them that read no icon packs (Launcher3, tested); ColorOS' applies them in its theme editor. (Other
     * phone makers' launchers are left out: some apply icon packs one way or another, such as Samsung's through Good
     * Lock's Theme Park, and none of them was tested.)
     */
    public static final java.util.List<String> NO_ICON_PACKS = java.util.List.of(PIXEL_LAUNCHER, AOSP_LAUNCHER);
    /** ColorOS' theme editor (Wallpapers & themes › edit): its Home screen › Icons is where an icon pack is applied. */
    public static final String COLOROS_THEME_EDIT = "com.oplus.wallpapers.action.THEME_EDIT";
    public static final String GROUP = "hometint";

    /** long; changes on every applied edit (the launcher reloads when it changes). */
    public static final String STAMP = "stamp";
    /**
     * long; raised only by a forced republish (Settings › Refresh launcher icons): part of every app's icon-cache state
     * (IconStamps), so every icon is drawn again, which an edit only does for the apps it touches.
     */
    public static final String REBUILD = "rebuild";
    /** Stage order, comma separated names of {@link Rules.Stage}; disabled stages are left out. */
    public static final String CHAIN = "chain";
    /** Per-app rules, one "target = source [scale]" per line (see {@link Rules}). */
    public static final String RULES = "rules";
    /** Icon-library matches for the LIBRARY stage, one "target=fileId" per line. */
    public static final String LIBRARY = "library";
    /** float; global glyph scale, multiplied with per-app scales. */
    public static final String SCALE = "scale";
    /** {@link GenMode} name used by the GENERATED stage. */
    public static final String GEN_MODE = "gen_mode";
    /** "home": Monet icons on the home screen only; "system": where the system's themed-icon switch puts them. */
    public static final String SCOPE = "themed_scope";
    /**
     * Colour icons: lines "target=file:shape" ("keep" or "system"), then ":dark", the picture for dark mode (none:
     * empty), and for launchers that move an icon's layers ":foreground:background"; the files are remote files named
     * "c" + hex.
     */
    public static final String COLORS = "colors";
    /**
     * Libraries' live icons for the apps whose icon is a library's, one per line: "target=K|hour,minute,second|role:file;…"
     * a colour clock (colour files), "k|…" a Monet clock (masks), "D|file;…" a colour calendar's 31 days, "d|…" a
     * Monet calendar's (roles as LibraryZip.ClockRole ids). In dark mode: "target=N|file;…" the files of its colour
     * clock's layers, one for each in their order (a layer that is the same then: its own), "E|file;…" its colour
     * calendar's 31 days.
     */
    public static final String LIVE = "live";
    /** The icon pack HomeTint draws on a launcher that reads none (package name, "" none). */
    public static final String ICON_PACK = "icon_pack";
    /** boolean; One UI Home, vivo's launcher: Monet icons while no icon pack is chosen (hook/MonetPictures). */
    public static final String MONET = "monet_pictures";
    /** Colour icons kept as made fill the launcher's icon shape when they are drawn on a plate of their own (Pixel). */
    public static final String FILL_SHAPE = "fill_shape";
    /**
     * The shape and size of every colour icon (ColorLook.text): "size|path data", the path empty for icons in their
     * libraries' shapes; "" for none of both.
     */
    public static final String COLOR_LOOK = "color_look";
    /**
     * One UI Home and vivo's launcher keep the pictures of icons themselves: with this, HomeTint gives them none, so that
     * their own come back (before HomeTint is switched off or removed). B_OWN_ICONS tells when they have.
     */
    public static final String OWN_ICONS = "own_icons";
    /** "Change icon" in the menu of an app touched and held on the home screen (hook/LauncherMenu). */
    public static final String LAUNCHER_MENU = "launcher_menu";
    /** What that entry opens: the settings app's activity, its action and the app in Intent.EXTRA_COMPONENT_NAME. */
    public static final String ACTION_CHANGE_ICON = "moe.shiomi.hometint.action.CHANGE_ICON";
    public static final String CHANGE_ICON_ACTIVITY = "moe.shiomi.hometint.app.ui.ChangeIconActivity";
    public static final String DEBUG = "debug";
    /** long; a value newer than the launcher's crash-guard state re-arms a module the guard switched off. */
    public static final String GUARD_RESET = "guard_reset";
    /** long; a new value makes the launcher restart (the system relaunches it). Its icon cache is left alone. */
    public static final String RESTART = "restart";

    /** The settings app's own provider (adb self-test only). */
    public static final String STATUS_AUTHORITY = "moe.shiomi.hometint.status";
    /**
     * Method of that provider, the only one it answers a hooked launcher: an app was installed, so HomeTint publishes
     * again, with the icons it has for it.
     */
    public static final String ASK_PUBLISH = "ask_publish";
    /**
     * Of that provider: told as changed where the system refuses to start HomeTint for the launcher (ColorOS may), and by
     * the module in the system where it isn't in the launcher (HyperOS). A job waits for it (PackRefreshJob), and the
     * system starts that itself.
     */
    public static final String NEW_APPS_URI = "content://" + STATUS_AUTHORITY + "/new_apps";

    // ---- settings app → launcher bridge -----------------------------------------------------------------------------
    // Settings app → launcher queries. The app calls an exported provider of the launcher; the hook answers
    // methods starting with {@link #BRIDGE_PREFIX} for the settings app only. (The other direction can't work on
    // ColorOS: the launcher may not start the app's process.)

    /**
     * The launcher provider the bridge answers on. ColorOS: its settings provider ("<launcher package>.settings").
     * Launcher3 guards that one with ACCESS_LAUNCHER_DATA, which apps can't hold, so there the grid provider
     * ("<launcher package>.grid_control", exported without a permission; it checks callers in its own code, which the
     * bridge answers before) is used. One UI Home and vivo's launcher guard theirs too: One UI Home has a grid provider
     * as well, vivo's one for a settings tile.
     */
    @NonNull
    public static String bridgeAuthority(@NonNull String launcher) {
        return launcher + switch (launcher) {
            case PIXEL_LAUNCHER, AOSP_LAUNCHER, SAMSUNG_LAUNCHER -> ".grid_control";
            case VIVO_LAUNCHER -> ".settings.LauncherTaskBarPreference.tile";
            default -> ".settings";
        };
    }
    public static final String BRIDGE_PREFIX = "hometint:";
    /** arg: icon size in px for the plate. Answer: the B_* fields. */
    public static final String BRIDGE_STATUS = "hometint:status";
    public static final String B_VERSION = "version";
    public static final String B_INSTALLED = "installed";
    public static final String B_GUARD_DISABLED = "guard_disabled";
    public static final String B_ERROR = "error";
    public static final String B_LAUNCHER_VERSION = "launcher_version";
    /**
     * Launcher3 only: whether the launcher themes icons (Pixel: Wallpaper & style › Icons › Minimal; earlier, Themed
     * icons), which the Monet icons need there. Left out where it can't be told.
     */
    public static final String B_THEMED = "themed";
    /** Whether the launcher's touch-and-hold menu can take HomeTint's entry (LAUNCHER_MENU). */
    public static final String B_MENU = "menu";
    /** Whether Monet icons can be on the home screen alone (SCOPE): not in a One UI Home, or vivo's launcher, without the parts for it. */
    public static final String B_HOME_ALONE = "home_alone";
    /** The launcher's ART+ plate (white PNG) and glyph scale, so previews match (the app can't render ART+). */
    public static final String B_PLATE = "plate";
    public static final String B_GLYPH_SCALE = "glyph_scale";
    /** One UI under a theme with a shape: where in it a Monet glyph goes (x, y and half the size, of the plate's side). Left out elsewhere. */
    public static final String B_ROOM = "room";
    /** arg: "package/full.ActivityClass". Answer: B_ICON, the drawer icon (PNG) from the launcher's own icon cache. */
    public static final String BRIDGE_ICON = "hometint:icon";
    public static final String B_ICON = "icon";
    /** Answer: B_LOG, the module's state inside the launcher and its recent log lines, as text. */
    public static final String BRIDGE_LOG = "hometint:log";
    /**
     * Restarts the launcher (it exits after answering). Works while LSPosed holds preferences back from a launcher
     * still running an older HomeTint, and without root.
     */
    public static final String BRIDGE_RESTART = "hometint:restart";
    /**
     * Launcher3 only: turns the launcher's own themed icons on (for systems that offer no switch for them, such as
     * some AOSP-based ones), then restarts it. Answer: an empty bundle once done.
     */
    public static final String BRIDGE_THEMED_ON = "hometint:themed_on";
    public static final String B_LOG = "log";
    /**
     * Answer: B_ARCHIVED, the packages of the archived apps on the home screen's list (Android 15 and later), which the
     * settings app itself can't see for long: Android shows it apps by their launcher entry, and these have none left.
     */
    public static final String BRIDGE_ARCHIVED = "hometint:archived";
    public static final String B_ARCHIVED = "archived";
    /** Status: whether the launcher's own icons are back (OWN_ICONS). */
    public static final String B_OWN_ICONS = "own_icons";

    public static final String DEFAULT_CHAIN = "native,system,generated";
    public static final float MIN_SCALE = 0.3f;
    /**
     * Largest side of a stored mask, in pixels. The launcher draws masks at its icon size on the 108 dp canvas
     * (about 250 px on a 560 dpi phone), so this leaves headroom while keeping a decoded mask small.
     */
    public static final int MASK_MAX = 432;
    public static final float MAX_SCALE = 1.5f;

    /** Remote file names: "i" + lowercase hex; libxposed forbids separators and dots. */
    public static boolean isFileId(@Nullable String s) {
        if (s == null || s.length() < 2 || s.length() > 64 || s.charAt(0) != 'i') return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'f')) return false;
        }
        return true;
    }
}
