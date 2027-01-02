// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Process;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import moe.shiomi.hometint.core.Keys;
import moe.shiomi.hometint.core.Resolver;
import moe.shiomi.hometint.core.Rules;

/**
 * Monet icons on One UI Home and vivo's launcher (Keys.MONET), which show icons as pictures: the glyph in its colours on
 * a plain background, as an adaptive icon, which both cut to their shape. Each has one picture of an app for all its
 * screens: that they show on the home screen alone (Keys.SCOPE) is made by OneUiHome and VivoIcons.
 */
final class MonetPictures {
    private MonetPictures() {}

    /**
     * Whether icons here are Monet ones, where an app has one. On One UI in front of an icon pack's; vivo's framework
     * draws a pack's icons itself, so there not while one is chosen.
     */
    static boolean on() {
        return LiveConfig.monet() && PackLaunchers.active() && (samsung() || !PackLayer.packChosen());
    }

    private static boolean samsung() {
        return Keys.SAMSUNG_LAUNCHER.equals(ModuleMain.launcher);
    }

    /** Background and glyph now, as the app shows them (Apps.colors). (Asked of the resources: a change of dark mode may not have been told yet.) */
    private static int[] colors(Context ctx) {
        return LiveConfig.isNight(ctx.getResources().getConfiguration())
                ? new int[]{ctx.getColor(android.R.color.system_neutral1_800), ctx.getColor(android.R.color.system_accent1_100)}
                : new int[]{ctx.getColor(android.R.color.system_accent1_100), ctx.getColor(android.R.color.system_neutral2_700)};
    }

    /**
     * What an app's icon state adds: the colours. One UI keeps its pictures for light and dark mode apart, so there the
     * colours of both count, and a change of mode alone draws nothing again; vivo's keeps one.
     */
    static String state(Context ctx) {
        int[] c = samsung()
                ? new int[]{ctx.getColor(android.R.color.system_accent1_100), ctx.getColor(android.R.color.system_neutral2_700),
                        ctx.getColor(android.R.color.system_neutral1_800)}
                : colors(ctx);
        StringBuilder b = new StringBuilder("-M");
        for (int color : c) b.append(Integer.toHexString(color));
        return b.toString();
    }

    /** Whether the rules let [cn] have a Monet icon. */
    static boolean wanted(ComponentName cn) {
        Rules.Rule rule = LiveConfig.rules().find(cn.getPackageName(), cn.getClassName());
        return rule == null || rule.kind != Rules.Kind.NONE;
    }

    /** Whether apps with a live icon of the launcher's own have a Monet icon to show in its place, by component; and their main activities. */
    private static volatile Map<String, Boolean> found = Map.of();
    private static volatile Map<String, String> mains = Map.of();

    /** Looks at packages [pkgs] for [has]: off the main thread, where the launcher asks. */
    static void look(Context ctx, Collection<String> pkgs) {
        LauncherApps apps = ctx.getSystemService(LauncherApps.class);
        if (apps == null) return;
        Map<String, Boolean> has = new HashMap<>();
        Map<String, String> main = new HashMap<>();
        for (String pkg : pkgs) {
            for (LauncherActivityInfo lai : apps.getActivityList(pkg, Process.myUserHandle())) {
                ComponentName cn = lai.getComponentName();
                main.putIfAbsent(pkg, cn.getClassName());
                boolean glyph = false;
                try {
                    glyph = on() && wanted(cn) && glyph(ctx, lai).glyph != null;
                } catch (RuntimeException e) {
                    ModuleMain.log("live icon of " + pkg + " stays the launcher's: " + e);
                }
                has.put(cn.flattenToString(), glyph);
            }
        }
        mains = main;
        found = has;
    }

    /** The main activity of [pkg], one of those looked at; null before that. */
    static String mainOf(String pkg) {
        return mains.get(pkg);
    }

    /** Whether [cn], an app with a live icon of the launcher's own, has a Monet icon to show in its place. (Not looked at yet: as most have.) */
    static boolean has(ComponentName cn) {
        Boolean k = found.get(cn.flattenToString());
        return k != null ? k : wanted(cn);
    }

    private static Resolver.Result glyph(Context ctx, LauncherActivityInfo lai) {
        return Resolver.resolve(ctx, lai.getComponentName(), lai.getActivityInfo(), LiveConfig.rules(), LiveConfig.FILES);
    }

    /** Whether [lai] has a Monet icon (on vivo's launcher, where they are on). */
    static boolean gives(Context ctx, LauncherActivityInfo lai) {
        Resolver.Result r = glyph(ctx, lai);
        return r.glyph != null && (fromLibrary(r) || Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM || !lai.getActivityInfo().isArchived);
    }

    /** Whether [r] is a library's icon (a clock's layers go with it). */
    private static boolean fromLibrary(Resolver.Result r) {
        return r.source == Resolver.Source.LIBRARY || r.source == Resolver.Source.RULE_FILE;
    }

    /** Whether [lai] shows a library's Monet clock. */
    static boolean clock(Context ctx, LauncherActivityInfo lai) {
        if (!LibraryLive.hasMonetClock(lai.getComponentName())) return false;
        Resolver.Result r = glyph(ctx, lai);
        return r.glyph != null && fromLibrary(r);
    }

    /** The Monet icon of [lai], on One UI in the theme's shape; null when the app has none. Of an [archived] app, only a library's or the icon pack's. */
    static Drawable picture(Context ctx, LauncherActivityInfo lai, boolean archived) {
        Resolver.Result r = glyph(ctx, lai);
        Drawable mono = archived && !fromLibrary(r) ? null : r.glyph;
        // (The icon pack's own monochrome layer before a generated glyph, as on ColorOS. Not of a clock of the pack: its
        // hands would stand still.)
        if (MonoLayer.packFirst(r)) {
            PackSource p = PackLayer.active(ctx);
            Drawable pack = p == null || p.clockFor(ctx, lai.getComponentName()) != null ? null : PackLayer.mono(ctx, lai.getComponentName());
            if (pack != null) mono = Resolver.scaled(pack, r.scale);
        }
        if (mono == null) return null;
        int[] c = colors(ctx);
        if (fromLibrary(r)) {
            Drawable clock = LibraryLive.monetClock(ctx, lai.getComponentName(), c[0], c[1], r.scale);
            if (clock != null) return samsung() ? OneUiShape.cutGlyph(ctx, clock, c[0]) : clock;
        }
        int side = Math.round(108 * ctx.getResources().getDisplayMetrics().density);
        Drawable d = new AdaptiveIconDrawable(new ColorDrawable(c[0]), new BitmapDrawable(ctx.getResources(), tinted(mono, side, c[1])));
        return samsung() ? OneUiShape.cutGlyph(ctx, d, c[0]) : d;
    }

    /** Glyph [mono] over a 108 dp layer of [side] pixels, all of it in [color]. (One UI's icon factory reads the layers' pixels.) */
    private static Bitmap tinted(Drawable mono, int side, int color) {
        Bitmap b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        mono.setBounds(0, 0, side, side);
        mono.draw(c);
        c.drawColor(color, BlendMode.SRC_IN);
        return b;
    }
}
