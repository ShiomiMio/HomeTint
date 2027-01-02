// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.UserManager;
import io.github.libxposed.api.XposedInterface;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import moe.shiomi.hometint.BuildConfig;
import moe.shiomi.hometint.core.IconRender;
import moe.shiomi.hometint.core.Keys;
import moe.shiomi.hometint.core.Rules;

/**
 * Answers the settings app's status queries inside the launcher: the app calls an exported provider of the launcher
 * ({@link Keys#bridgeAuthority}) with a {@link Keys#BRIDGE_PREFIX} method; everything else passes through.
 * Hooked at the binder entry (ContentProvider$Transport.call) so it doesn't depend on the provider class.
 */
final class Bridge {
    private Bridge() {}

    private static final String APP = BuildConfig.APPLICATION_ID;
    private static volatile float glyphScale;
    private static volatile int glyphScaleSize;

    // Hooks the launcher's provider transport (framework internal) to answer the settings app; that is the module's job.
    @SuppressLint("PrivateApi")
    static void install(XposedInterface x) {
        StatusReport.listen(Bridge::answer);
        try {
            Class<?> transport = Class.forName("android.content.ContentProvider$Transport");
            List<Method> calls = new ArrayList<>();
            for (Method m : transport.getDeclaredMethods()) {
                if (m.getName().equals("call") && m.getReturnType() == Bundle.class) calls.add(m);
            }
            for (Method m : calls) {
                // String parameters in order: authority, method, arg (an AttributionSource/package may precede them).
                List<Integer> strings = new ArrayList<>();
                Class<?>[] p = m.getParameterTypes();
                for (int i = 0; i < p.length; i++) if (p[i] == String.class) strings.add(i);
                if (strings.size() < 3) continue;
                int a = strings.get(strings.size() - 3), me = strings.get(strings.size() - 2), arg = strings.get(strings.size() - 1);
                x.hook(m).intercept(chain -> {
                    Object method = chain.getArg(me);
                    if (!(method instanceof String) || !((String) method).startsWith(Keys.BRIDGE_PREFIX)
                            || !Keys.bridgeAuthority(ModuleMain.launcher).equals(chain.getArg(a)) || !fromSettingsApp()) {
                        return chain.proceed();
                    }
                    return answer((String) method, (String) chain.getArg(arg));
                });
            }
            if (calls.isEmpty()) ModuleMain.log("status bridge unavailable: no provider call entry");
        } catch (Throwable t) {
            ModuleMain.log("status bridge unavailable: " + t);
        }
    }

    private static boolean fromSettingsApp() {
        Context ctx = StatusReport.application();
        if (ctx == null) return false;
        String[] pkgs = ctx.getPackageManager().getPackagesForUid(Binder.getCallingUid());
        if (pkgs == null) return false;
        for (String p : pkgs) if (APP.equals(p)) return true;
        return false;
    }

    private static Bundle answer(String method, String arg) {
        switch (method) {
            case Keys.BRIDGE_STATUS: return status(arg);
            case Keys.BRIDGE_ICON: return icon(arg);
            case Keys.BRIDGE_LOG: return log();
            case Keys.BRIDGE_RESTART: return restart();
            case Keys.BRIDGE_THEMED_ON: return themedOn();
            case Keys.BRIDGE_ARCHIVED: return archived();
            default: return null;
        }
    }

    /** Most archived apps told of: names of this many still fit in one answer. */
    private static final int MAX_ARCHIVED = 2_000;

    /** This user's archived apps; null when they can't be listed. */
    private static Bundle archived() {
        Context ctx = StatusReport.application();
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return null;
        try {
            ArrayList<String> pkgs = new ArrayList<>();
            for (LauncherActivityInfo lai : ctx.getSystemService(LauncherApps.class).getActivityList(null, Process.myUserHandle())) {
                if (lai.getApplicationInfo().isArchived && pkgs.size() < MAX_ARCHIVED) pkgs.add(lai.getApplicationInfo().packageName);
            }
            Bundle b = new Bundle();
            b.putStringArrayList(Keys.B_ARCHIVED, pkgs);
            return b;
        } catch (RuntimeException e) {
            ModuleMain.log("archived apps unknown: " + e);
            return null;
        }
    }

    /**
     * The drawer icon exactly as this launcher shows it (ART+ included): the PNG from its own icon cache. The settings
     * app can't render ART+ itself.
     */
    private static Bundle icon(String component) {
        Context ctx = StatusReport.application();
        if (ctx == null || component == null || component.length() > 512 || component.indexOf('/') <= 0) return null;
        File db = ctx.createDeviceProtectedStorageContext().getDatabasePath("app_icons.db");
        if (!db.isFile()) db = ctx.getDatabasePath("app_icons.db");
        if (!db.isFile()) return null;
        long user = ctx.getSystemService(UserManager.class).getSerialNumberForUser(Process.myUserHandle());
        try (SQLiteDatabase d = SQLiteDatabase.openDatabase(db.getPath(), null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
             Cursor c = d.rawQuery("SELECT icon FROM icons WHERE componentName = ? AND profileId = ?",
                     new String[]{component, Long.toString(user)})) {
            if (!c.moveToFirst() || c.isNull(0)) return null;
            Bundle b = new Bundle();
            b.putByteArray(Keys.B_ICON, c.getBlob(0));
            return b;
        } catch (Throwable t) {
            ModuleMain.debug("cached icon unavailable for " + component + ": " + t);
            return null;
        }
    }

    /**
     * Launcher3: whether it themes icons, from the launcher's own preferences (its grid provider, which the system's
     * style picker asks, needs BIND_WALLPAPER even from inside the launcher). Android 17 Pixel keeps the icon style as
     * "icon_theme_id" ("mono-icons:…" for Minimal, empty for Default); earlier versions a "themed_icons" switch. Neither is
     * there until the user first chooses: off, Android 13 and later. Null when it can't be known.
     */
    private static Boolean themedIcons(Context ctx) {
        try {
            SharedPreferences p = ctx.getSharedPreferences("com.android.launcher3.prefs", Context.MODE_PRIVATE);
            if (p.contains("icon_theme_id")) {
                String id = p.getString("icon_theme_id", "");
                return id != null && id.startsWith("mono-icons");
            }
            if (p.contains("themed_icons")) return p.getBoolean("themed_icons", false);
            // (Nothing in the file at all: it couldn't be read, or isn't where this launcher keeps them.)
            if (Build.VERSION.SDK_INT >= 33 && !p.getAll().isEmpty()) return Boolean.FALSE;
        } catch (Throwable t) {
            ModuleMain.debug("themed icons unknown: " + t);
        }
        return null;
    }

    /**
     * Launcher3: its own themed icons on, written where it keeps them (see {@link #themedIcons}; Android 17's Minimal
     * style, the themed-icons switch before), then a restart so every part of it reads them again. For systems
     * without a style picker; the launcher's own path, HomeTint only supplies the glyphs.
     */
    private static Bundle themedOn() {
        Context ctx = StatusReport.application();
        if (ctx == null || !(Keys.PIXEL_LAUNCHER.equals(ModuleMain.launcher) || Keys.AOSP_LAUNCHER.equals(ModuleMain.launcher))) return null;
        try {
            SharedPreferences p = ctx.getSharedPreferences("com.android.launcher3.prefs", Context.MODE_PRIVATE);
            SharedPreferences.Editor e = p.edit();
            if (p.contains("icon_theme_id") || Build.VERSION.SDK_INT >= 37) e.putString("icon_theme_id", "mono-icons:with-theme");
            else e.putBoolean("themed_icons", true);
            if (!e.commit()) return null;
        } catch (Throwable t) {
            ModuleMain.log("themed icons not turned on: " + t);
            return null;
        }
        ModuleMain.log("themed icons turned on, restarting");
        LiveConfig.restartSoon();
        return new Bundle();
    }

    /** Answers, then exits shortly after; the system starts the launcher again. */
    private static Bundle restart() {
        LiveConfig.restartSoon();
        return new Bundle();
    }

    /** The module's state and recent log lines, as text for the log export. */
    private static Bundle log() {
        StringBuilder b = new StringBuilder();
        ModuleMain m = ModuleMain.self;
        Context ctx = StatusReport.application();
        b.append("module ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(')');
        if (m != null) {
            b.append(", ").append(m.getFrameworkName()).append(' ').append(m.getFrameworkVersion())
                    .append(" (").append(m.getFrameworkVersionCode()).append("), API ").append(m.getApiVersion());
        }
        b.append("\nprocess ").append(Process.myPid()).append(", up ")
                .append((android.os.SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()) / 1000).append(" s\n");
        if (m != null) {
            b.append("hooks: ").append(m.isInstalled() ? "installed" : "not installed")
                    .append(m.isGuardDisabled() ? ", crash guard off" : "")
                    .append(m.installError() != null ? ", error: " + m.installError() : "").append('\n');
        }
        Rules r = LiveConfig.rules();
        b.append("config: stamp ").append(r.stamp).append(", chain ").append(r.chain).append(", scale ").append(r.scale)
                .append(", generation ").append(r.genMode.id).append(", debug ").append(r.debug)
                .append(", rules ").append(r.rules.size()).append(", library ").append(r.library.size()).append('\n');
        b.append("renderer: ").append(IconRender.renderer()).append(", ").append(IconRender.replay()).append('\n');
        b.append(String.format(java.util.Locale.ROOT, "module start-up cost: %.1f ms%n", ModuleMain.startupMs));
        b.append("mono layers: ").append(MonoLayer.stats()).append('\n');
        if (ctx != null) b.append(CrashGuard.report(ctx));
        b.append("log:\n").append(LogBuffer.dump());
        Bundle out = new Bundle();
        out.putString(Keys.B_LOG, b.toString());
        return out;
    }

    /** Whether Monet icons can be on this launcher's home screen alone. */
    private static boolean homeAlone() {
        if (Keys.SAMSUNG_LAUNCHER.equals(ModuleMain.launcher)) return OneUiHome.ready();
        return !Keys.VIVO_LAUNCHER.equals(ModuleMain.launcher) || VivoIcons.ready();
    }

    private static Bundle status(String arg) {
        Bundle b = new Bundle();
        ModuleMain m = ModuleMain.self;
        b.putLong(Keys.B_VERSION, BuildConfig.VERSION_CODE);
        b.putBoolean(Keys.B_INSTALLED, m != null && m.isInstalled());
        b.putBoolean(Keys.B_GUARD_DISABLED, m != null && m.isGuardDisabled());
        b.putBoolean(Keys.B_MENU, LauncherMenu.available());
        b.putBoolean(Keys.B_OWN_ICONS, PackLaunchers.ownIconsBack());
        b.putBoolean(Keys.B_HOME_ALONE, homeAlone());
        if (m != null && m.installError() != null) b.putString(Keys.B_ERROR, m.installError());
        Context ctx = StatusReport.application();
        if (ctx != null) {
            try {
                b.putString(Keys.B_LAUNCHER_VERSION, ctx.getPackageManager().getPackageInfo(ModuleMain.launcher, 0).versionName);
            } catch (Throwable ignored) {
            }
        }
        if (ctx != null && (Keys.PIXEL_LAUNCHER.equals(ModuleMain.launcher) || Keys.AOSP_LAUNCHER.equals(ModuleMain.launcher))) {
            Boolean themed = themedIcons(ctx);
            if (themed != null) b.putBoolean(Keys.B_THEMED, themed);
        }
        // Rendering goes through the framework builder: only while the hooks run (the crash guard may be off).
        if (ctx != null && m != null && m.isInstalled()) {
            try {
                int size = arg == null ? 192 : Math.max(48, Math.min(512, Integer.parseInt(arg)));
                Bitmap plate = ColorLayer.iconShape(ctx, size);
                if (plate != null) b.putByteArray(Keys.B_PLATE, whitePng(plate));
                if (glyphScaleSize != size) {
                    glyphScale = IconRender.measureGlyphScale(ctx, size);
                    glyphScaleSize = size;
                }
                b.putFloat(Keys.B_GLYPH_SCALE, glyphScale);
                float[] room = PackLaunchers.glyphRoom();
                if (room != null) b.putFloatArray(Keys.B_ROOM, room);
            } catch (Throwable t) {
                ModuleMain.log("status bridge: plate unavailable: " + t);
            }
        }
        return b;
    }

    private static byte[] whitePng(Bitmap alpha) {
        Bitmap argb = Bitmap.createBitmap(alpha.getWidth(), alpha.getHeight(), Bitmap.Config.ARGB_8888);
        Paint p = new Paint();
        p.setColor(0xFFFFFFFF);
        IconRender.drawAt(new Canvas(argb), alpha, 0, 0, p);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        argb.compress(Bitmap.CompressFormat.PNG, 100, out);
        return out.toByteArray();
    }
}
