// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2027 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import java.lang.reflect.Method;
import java.util.Arrays;
import moe.shiomi.hometint.core.IconRender;

/**
 * The icon shape of the Galaxy theme in use. One UI's framework draws an app's icon on the theme's tray, or cuts it to the
 * theme's mask, before the launcher gets it; one from here comes after that, and an adaptive one would be cut to One UI's
 * usual shape. So it is cut here, as the framework would have.
 */
final class OneUiShape {
    private OneUiShape() {}

    /** The package of the theme's icons; nothing when it has none (SemAppIconSolution.checkAppIconThemePackage). */
    private static final String THEME = "current_sec_appicon_theme_package";
    /** What an app asks the framework for, to have its icon on the tray. */
    private static final int ON_TRAY = 1;
    /** The framework draws larger pictures no larger than this. */
    private static final int ASKED = 216;
    /** (As cutTo tells it: no theme's tray has it.) */
    private static final int PROBE = 0xFFFF00FF;
    /** The launcher follows a theme itself, at once: then what it was not asked for. */
    private static final long SETTLED_MS = 1_500;
    /** A shape that covers less of its square says nothing of where a picture goes: a ring, a few dots. */
    private static final float LEAST = 0.4f;
    /** The shape is looked at this large to find the room in it. */
    private static final int LOOKED = 72;
    /** A glyph is in the middle 66 dp of an adaptive icon's 72 visible ones: as much of the circle around it is needed. */
    private static final float NEEDED = 66f / 72;

    /**
     * Theme [theme]'s outline as the framework draws it, the square around it in that picture, the room for a glyph in it (x, y
     * and half the size, of that square's) and what tells it from another (null, null, null, "": the theme has none).
     */
    record Outline(String theme, Bitmap mask, Rect square, float[] room, String mark) {}

    static volatile Outline known;
    private static ClassLoader classLoader;

    static void install(ClassLoader cl) {
        classLoader = cl;
    }

    /** Follows the theme, once the launcher is up. */
    static void watch(Context ctx) {
        Handler main = new Handler(Looper.getMainLooper());
        Runnable again = () -> {
            known = null;
            PackLaunchers.refresh();
        };
        ctx.getContentResolver().registerContentObserver(Settings.System.getUriFor(THEME), false, new ContentObserver(main) {
            @Override
            public void onChange(boolean self) {
                known = null;
                main.removeCallbacks(again);
                main.postDelayed(again, SETTLED_MS);
            }
        });
    }

    /**
     * What an icon's state adds under a theme with a shape: that shape; nothing otherwise. Read anew: the theme may have
     * been updated.
     */
    static String state(Context ctx) {
        known = null;
        Outline o = outline(ctx);
        return o == null ? "" : o.mark();
    }

    /**
     * [d], which the launcher would cut to One UI's shape, in the theme's: an adaptive icon, in the room the theme keeps
     * around icons. [d] itself without such a theme, and when it has a shape of its own.
     */
    static Drawable cut(Context ctx, Drawable d) {
        Outline o = d instanceof AdaptiveIconDrawable ? outline(ctx) : null;
        return o == null ? d : cut(ctx, (AdaptiveIconDrawable) d, o, Color.TRANSPARENT, new float[]{0.5f, 0.5f, 0.5f});
    }

    /** The same for a Monet icon on [color]: its glyph goes where the shape has the most room, and is no larger than that. */
    static Drawable cutGlyph(Context ctx, Drawable d, int color) {
        Outline o = d instanceof AdaptiveIconDrawable ? outline(ctx) : null;
        return o == null ? d : cut(ctx, (AdaptiveIconDrawable) d, o, color, o.room());
    }

    private static Drawable cut(Context ctx, AdaptiveIconDrawable d, Outline o, int color, float[] room) {
        Bitmap out = Bitmap.createBitmap(o.mask().getWidth(), o.mask().getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(color);
        int side = o.square().width();
        float x = o.square().left + room[0] * side, y = o.square().top + room[1] * side;
        float half = side * 2 * room[2] * (0.5f + AdaptiveIconDrawable.getExtraInsetFraction());
        for (Drawable l : new Drawable[]{d.getBackground(), d.getForeground()}) {
            if (l == null) continue;
            l.setBounds(Math.round(x - half), Math.round(y - half), Math.round(x + half), Math.round(y + half));
            l.draw(c);
        }
        Paint in = new Paint();
        in.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        IconRender.drawAt(c, o.mask(), 0, 0, in);
        return new BitmapDrawable(ctx.getResources(), out);
    }

    /** The theme's shape in white, as large as [size] lets it be; null without one. */
    static Bitmap plate(Context ctx, int size) {
        Outline o = outline(ctx);
        if (o == null) return null;
        Rect square = o.square();
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.scale(size / (float) square.width(), size / (float) square.height());
        c.translate(-square.left, -square.top);
        c.drawBitmap(o.mask(), 0, 0, new Paint(Paint.FILTER_BITMAP_FLAG));
        return out.extractAlpha();
    }

    /** Where a Monet glyph goes in [plate] (x, y and half the size, of its side); null without one. */
    static float[] glyphRoom(Context ctx) {
        Outline o = outline(ctx);
        return o == null ? null : o.room();
    }

    /** The square a picture fills [at] with. */
    private static Rect square(Rect at) {
        int side = Math.max(at.width(), at.height());
        int left = at.centerX() - side / 2, top = at.centerY() - side / 2;
        return new Rect(left, top, left + side, top + side);
    }

    /**
     * Where an adaptive icon goes for its glyph to be in the largest circle in [shape], [n] pixels a side: its middle and half
     * its size, of the side. Of several circles, the one nearest to the middle; the whole square where that has the room.
     */
    static float[] room(int[] shape, int n) {
        int[] edge = new int[shape.length];
        int edges = 0;
        for (int i = 0; i < shape.length; i++) {
            int x = i % n, y = i / n;
            if (shape[i] < 128 && (at(shape, n, x - 1, y) || at(shape, n, x + 1, y) || at(shape, n, x, y - 1) || at(shape, n, x, y + 1))) edge[edges++] = i;
        }
        float middle = (n - 1) / 2f, bestX = middle, bestY = middle, best = 0, most = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < shape.length; i++) {
            if (shape[i] < 128) continue;
            int x = i % n, y = i / n;
            float free = Math.min(Math.min(x, n - 1 - x), Math.min(y, n - 1 - y)) + 1;
            for (int e = 0; e < edges; e++) free = Math.min(free, (float) Math.hypot(edge[e] % n - x, edge[e] / n - y));
            float worth = free - 0.1f * (float) Math.hypot(x - middle, y - middle);
            if (worth <= most) continue;
            most = worth;
            best = free;
            bestX = x;
            bestY = y;
        }
        float half = best / n / NEEDED;
        return half >= 0.5f ? new float[]{0.5f, 0.5f, 0.5f} : new float[]{(bestX + 0.5f) / n, (bestY + 0.5f) / n, half};
    }

    private static boolean at(int[] shape, int n, int x, int y) {
        return x >= 0 && y >= 0 && x < n && y < n && shape[y * n + x] >= 128;
    }

    /** The shape of the theme in use; null when it has none of its own, or none that can be told. */
    private static Outline outline(Context ctx) {
        String theme = Settings.System.getString(ctx.getContentResolver(), THEME);
        if (theme == null || theme.isEmpty()) return null;
        Outline o = known;
        if (o == null || !o.theme().equals(theme)) {
            try {
                o = ask(ctx, theme);
            } catch (ReflectiveOperationException | RuntimeException e) {
                ModuleMain.log("the theme's icon shape can't be told: " + e);
                o = null;
            }
            if (o == null) o = new Outline(theme, null, null, null, "");
            known = o;
        }
        return o.mask() == null ? null : o;
    }

    /**
     * The shape as the framework has it: of a picture that fills its square when it cuts those to the theme's mask, else of
     * the tray alone, which a large picture could hide.
     */
    private static Outline ask(Context ctx, String theme) throws ReflectiveOperationException {
        Bitmap full = onTray(ctx, PROBE);
        // (No tray, or a theme that leaves apps' icons alone: a drawable of the framework's, in One UI's shape.)
        if (full == null) return null;
        Bitmap shown = full;
        if (!cutTo(pixels(full))) {
            Bitmap tray = onTray(ctx, Color.TRANSPARENT);
            if (tray != null) shown = tray;
        }
        int w = shown.getWidth(), h = shown.getHeight();
        int[] shape = solid(alpha(shown));
        if (shape == null) return null;
        int[] px = new int[shape.length];
        for (int i = 0; i < px.length; i++) px[i] = shape[i] << 24 | 0xFFFFFF;
        Bitmap mask = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        // (Drawn pixel for pixel.)
        mask.setDensity(Bitmap.DENSITY_NONE);
        Rect at = IconRender.alphaBounds(mask, 128);
        int painted = 0;
        for (int a : shape) if (a >= 128) painted++;
        Rect square = square(at);
        if (painted < LEAST * square.width() * square.height()) return null;
        Bitmap small = Bitmap.createBitmap(LOOKED, LOOKED, Bitmap.Config.ARGB_8888);
        new Canvas(small).drawBitmap(mask, square, new Rect(0, 0, LOOKED, LOOKED), new Paint(Paint.FILTER_BITMAP_FLAG));
        return new Outline(theme, mask, square, room(alpha(small), LOOKED), "-T" + Integer.toHexString(31 * w + Arrays.hashCode(shape)));
    }

    /** A picture all in [color] as the framework has it under the theme; null when it doesn't draw it on a tray or cut it. */
    private static Bitmap onTray(Context ctx, int color) throws ReflectiveOperationException {
        Bitmap b = Bitmap.createBitmap(ASKED, ASKED, Bitmap.Config.ARGB_8888);
        b.eraseColor(color);
        Drawable picture = new BitmapDrawable(ctx.getResources(), b);
        Class<?> wrapper = Ref.find("com.honeyspace.common.wrapper.PackageManagerWrapper", classLoader);
        Method launcher = Ref.method(wrapper, "getDrawableForIconTray", Context.class, Drawable.class, int.class);
        java.lang.reflect.Field one = wrapper == null ? null : Ref.field(wrapper, "INSTANCE");
        Object done;
        if (launcher != null && one != null) {
            done = launcher.invoke(one.get(null), ctx, picture, ON_TRAY);
        } else {
            Method framework = Ref.method(ctx.getPackageManager().getClass(), "semGetDrawableForIconTray", Drawable.class, int.class);
            done = framework == null ? null : framework.invoke(ctx.getPackageManager(), picture, ON_TRAY);
        }
        return done != picture && done instanceof BitmapDrawable d ? d.getBitmap() : null;
    }

    /** Whether the picture given in PROBE was cut to a shape in [px]: all of it is the picture's, and not the whole square. */
    static boolean cutTo(int[] px) {
        boolean clear = false;
        for (int c : px) {
            int a = c >>> 24;
            if (a < 128) clear = true;
            else if ((c >> 16 & 255) < 240 || (c >> 8 & 255) > 15 || (c & 255) < 240) return false;
        }
        return clear;
    }

    /** [alpha] as a shape: a see-through tray counts as a whole one, its soft shadow not as a part of it; null when nothing is there. */
    static int[] solid(int[] alpha) {
        int most = 0;
        for (int a : alpha) most = Math.max(most, a);
        if (most < 32) return null;
        int[] out = new int[alpha.length];
        for (int i = 0; i < out.length; i++) out[i] = Math.min(255, Math.max(0, (alpha[i] * 255 / most - 64) * 2));
        return out;
    }

    private static int[] pixels(Bitmap b) {
        // (The theme's own picture may be one that can't be read.)
        Bitmap soft = b.getConfig() == Bitmap.Config.HARDWARE ? b.copy(Bitmap.Config.ARGB_8888, false) : b;
        int[] px = new int[soft.getWidth() * soft.getHeight()];
        soft.getPixels(px, 0, soft.getWidth(), 0, 0, soft.getWidth(), soft.getHeight());
        return px;
    }

    private static int[] alpha(Bitmap b) {
        int[] px = pixels(b);
        for (int i = 0; i < px.length; i++) px[i] >>>= 24;
        return px;
    }
}
