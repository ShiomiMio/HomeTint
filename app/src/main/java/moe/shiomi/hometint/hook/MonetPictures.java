// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import moe.shiomi.hometint.core.Keys;
import moe.shiomi.hometint.core.Resolver;
import moe.shiomi.hometint.core.Rules;

/**
 * Monet icons on One UI Home and vivo's launcher (Keys.MONET), which show icons as pictures: the glyph in its colours on
 * a plain background, as an adaptive icon, which both cut to their shape. Each has one picture of an app for all its
 * screens, so they show in the app list as well.
 */
final class MonetPictures {
    private MonetPictures() {}

    /** Whether icons here are Monet ones: switched on, and no icon pack chosen (its icons stay the pack's). */
    static boolean on() {
        return LiveConfig.monet() && PackLaunchers.active() && !PackLayer.packChosen();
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
        int[] c = Keys.SAMSUNG_LAUNCHER.equals(ModuleMain.launcher)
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

    private static Resolver.Result glyph(Context ctx, LauncherActivityInfo lai) {
        return Resolver.resolve(ctx, lai.getComponentName(), lai.getActivityInfo(), LiveConfig.rules(), LiveConfig.FILES);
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

    /** The Monet icon of [lai]; null when the app has none. */
    static Drawable picture(Context ctx, LauncherActivityInfo lai) {
        Resolver.Result r = glyph(ctx, lai);
        if (r.glyph == null) return null;
        int[] c = colors(ctx);
        if (fromLibrary(r)) {
            Drawable clock = LibraryLive.monetClock(ctx, lai.getComponentName(), c[0], c[1], r.scale);
            if (clock != null) return clock;
        }
        int side = Math.round(108 * ctx.getResources().getDisplayMetrics().density);
        return new AdaptiveIconDrawable(new ColorDrawable(c[0]), new BitmapDrawable(ctx.getResources(), tinted(r.glyph, side, c[1])));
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
