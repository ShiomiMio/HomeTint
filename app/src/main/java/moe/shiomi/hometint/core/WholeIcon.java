// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Icons drawn from layers with nothing behind them in places. Android draws an adaptive icon's layers over black and cuts
 * them to the icon shape, so such an icon (a star on a clear background, a round dial) shows black where it is clear. It
 * has an outline of its own: it is a whole picture, as an icon without layers is.
 */
public final class WholeIcon {
    /** The share of an adaptive icon's layers that shows: 72 of 108 dp. */
    private static final float SHOWN = 2f / 3f;
    /** Pixels less opaque than this show what is behind them (a glassy plate, half clear all over, is still a plate). */
    private static final int SEEN_THROUGH = 64;
    private static final int OPAQUE = 250;
    /** Pixels less opaque than this are clear, and colour channels below it black. */
    private static final int CLEAR = 8;
    /** One pixel in so many may be see-through (a scaled picture's edge) in an icon that covers its square. */
    private static final int FEW = 100;
    /** The side icons are looked at (px). */
    public static final int SIDE = 96;

    private WholeIcon() {}

    /** Whether an icon of [argb] pixels (its visible square) has nothing in places, so that what is behind it shows. */
    public static boolean seeThrough(@NonNull int[] argb) {
        int n = 0;
        for (int p : argb) if ((p >>> 24) < SEEN_THROUGH) n++;
        return n > argb.length / FEW;
    }

    /** Whether [drawn], a picture of the icon [layers] shows, has black where the layers are clear (same size, both). */
    public static boolean blackBehind(@NonNull int[] drawn, @NonNull int[] layers) {
        int n = 0;
        for (int i = 0; i < drawn.length && i < layers.length; i++) {
            int p = drawn[i];
            if ((layers[i] >>> 24) < CLEAR && (p >>> 24) >= OPAQUE
                    && ((p >> 16) & 0xFF) < CLEAR && ((p >> 8) & 0xFF) < CLEAR && (p & 0xFF) < CLEAR) n++;
        }
        return n > drawn.length / FEW;
    }

    /**
     * [pictures] on one another in a square of [size]: an icon's pictures as they are, or with [adaptive] the visible part
     * of an adaptive icon's layers.
     */
    @NonNull
    public static Bitmap stack(@NonNull java.util.List<Bitmap> pictures, int size, boolean adaptive) {
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        int past = adaptive ? Math.round((size / SHOWN - size) / 2) : 0;
        Rect at = new Rect(-past, -past, size + past, size + past);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
        for (Bitmap b : pictures) c.drawBitmap(b, null, at, p);
        return out;
    }

    /** [b]'s pixels. */
    @NonNull
    public static int[] pixels(@NonNull Bitmap b) {
        int[] px = new int[b.getWidth() * b.getHeight()];
        b.getPixels(px, 0, b.getWidth(), 0, 0, b.getWidth(), b.getHeight());
        return px;
    }

    /** Adaptive icon [d] as a whole picture of [size], when its layers let what is behind them through; else null. */
    @Nullable
    public static Bitmap of(@NonNull Drawable d, int size) {
        if (!(d instanceof AdaptiveIconDrawable)) return null;
        AdaptiveIconDrawable a = (AdaptiveIconDrawable) d;
        // (Its own bounds lay its layers out: their visible part in the square.)
        a.setBounds(0, 0, size, size);
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        if (a.getBackground() != null) a.getBackground().draw(c);
        if (a.getForeground() != null) a.getForeground().draw(c);
        if (seeThrough(pixels(b))) return b;
        b.recycle();
        return null;
    }

    /**
     * The colour to put behind a clock whose [face] (its pictures but the hands) is see-through, as launchers cut a moving
     * clock to the icon shape: the dial's edge colour; without a dial, white or near black, whichever its marks stand out on.
     */
    public static int behind(@NonNull Bitmap face, @NonNull Bitmap whole) {
        if (IconRender.isPlate(face)) return IconRender.edgeColor(face, IconRender.alphaBounds(face, 200));
        return onDark(pixels(whole)) ? 0xFF1F1F1F : 0xFFFFFFFF;
    }

    /** Whether what [argb] draws is light on the whole, so that it stands out on a dark colour. */
    static boolean onDark(@NonNull int[] argb) {
        long light = 0, n = 0;
        for (int p : argb) {
            int a = p >>> 24;
            light += (long) a * (299L * ((p >> 16) & 0xFF) + 587L * ((p >> 8) & 0xFF) + 114L * (p & 0xFF)) / 1000;
            n += a;
        }
        return n > 0 && light / n > 160;
    }
}
