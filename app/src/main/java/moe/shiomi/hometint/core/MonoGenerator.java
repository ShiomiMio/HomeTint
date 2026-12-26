// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Derives a monochrome glyph from a coloured icon. The result is a white glyph with alpha on the 108 dp adaptive
 * canvas, scaled and centred like a native monochrome layer, so it can be used wherever one is expected.
 */
public final class MonoGenerator {
    private MonoGenerator() {}

    /** Analysis resolution of the visible (72 dp) icon area. */
    private static final int SIZE = 192;
    /** Output canvas = 108 dp adaptive canvas; the visible 72 dp is its centre. */
    public static final int CANVAS = SIZE * 3 / 2;
    /**
     * Glyph size (its longer side) relative to the 108 dp canvas: 48 dp, the least an adaptive icon's logo may be
     * (developer.android.com, "Adaptive icons": at least 48 × 48 dp, at most the 66 dp safe zone).
     */
    private static final float GLYPH_MAX = 48f / 108f;

    /**
     * The working bitmaps and arrays of one generation (about 0.6 MB), reused: a full rebuild inside the launcher
     * generates a glyph for most apps, and allocating them each time made some 130 MB of garbage. At most
     * {@link #POOL} sets are kept (the settings app may generate on many threads at once).
     */
    static final class Scratch {
        final Bitmap argb = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(argb);
        final Bitmap src = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        /** An adaptive icon's layers before the mask (AdaptiveDraw). */
        final Bitmap layer = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        final int[] px = new int[SIZE * SIZE];
        final float[] value = new float[SIZE * SIZE];
        final Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
        final Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    }

    private static final int POOL = 4;
    private static final java.util.concurrent.ConcurrentLinkedQueue<Scratch> scratch = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static final java.util.concurrent.atomic.AtomicInteger pooled = new java.util.concurrent.atomic.AtomicInteger();

    private static Scratch borrow() {
        Scratch s = scratch.poll();
        if (s == null) return new Scratch();
        pooled.decrementAndGet();
        s.argb.eraseColor(0);
        java.util.Arrays.fill(s.value, 0f);
        return s;
    }

    private static void giveBack(Scratch s) {
        if (pooled.incrementAndGet() <= POOL) scratch.offer(s);
        else pooled.decrementAndGet();
    }

    /** Scratch sets in the pool now (tests). */
    static int pooled() {
        return pooled.get();
    }

    /**
     * Someone else's drawable is drawn onto the shared canvas: whatever it leaves on it (a save without its restore, a
     * matrix or clip, when it throws halfway) is undone, and a set whose draw failed isn't given back to the pool at
     * all (the next icon would start from its state).
     */
    @Nullable
    public static Bitmap fromDrawable(@Nullable Drawable icon, @NonNull GenMode mode) {
        if (icon == null) return null;
        Scratch s = borrow();
        boolean ok = false;
        try {
            int saved = s.canvas.save();
            try {
                AdaptiveDraw.draw(icon, s.canvas, SIZE, s.layer);
            } finally {
                s.canvas.restoreToCount(saved);
            }
            Bitmap out = fromPixels(s, mode, fitted(SIZE, SIZE));
            ok = true;
            return out;
        } finally {
            if (ok) giveBack(s);
        }
    }

    /** Any bitmap of an icon (visible area, any size); one that isn't square is centred with its proportions kept. */
    @Nullable
    public static Bitmap fromBitmap(@Nullable Bitmap icon, @NonNull GenMode mode) {
        if (icon == null) return null;
        Scratch s = borrow();
        boolean ok = false;
        try {
            Bitmap src = icon.getConfig() == Bitmap.Config.HARDWARE ? icon.copy(Bitmap.Config.ARGB_8888, false) : icon;
            int[] at = fitted(src.getWidth(), src.getHeight());
            s.canvas.drawBitmap(src, null, new Rect(at[0], at[1], at[2], at[3]), s.filter);
            Bitmap out = fromPixels(s, mode, at);
            ok = true;
            return out;
        } finally {
            if (ok) giveBack(s);
        }
    }

    /** A large picture someone picked, as {@link #fromBitmap} takes an icon: halved first, so its thin lines stay whole. */
    @Nullable
    public static Bitmap fromPicture(@Nullable Bitmap picture, @NonNull GenMode mode) {
        return picture == null ? null : fromBitmap(halved(picture, SIZE), mode);
    }

    /** Where a picture [w] × [h] px goes in the analysis square: its longer side as wide as the square (left, top, right, bottom). */
    @NonNull
    static int[] fitted(int w, int h) {
        int big = Math.max(w, h);
        int dw = Math.max(1, Math.round((float) SIZE * w / big));
        int dh = Math.max(1, Math.round((float) SIZE * h / big));
        int left = (SIZE - dw) / 2;
        int top = (SIZE - dh) / 2;
        return new int[]{left, top, left + dw, top + dh};
    }

    /**
     * [b] halved until its longer side is at most twice [side], for a draw at [side]: a draw that makes a picture much
     * smaller at once skips most of its pixels, which breaks up thin lines.
     */
    @NonNull
    public static Bitmap halved(@NonNull Bitmap b, int side) {
        Bitmap out = b;
        while (Math.max(out.getWidth(), out.getHeight()) > 2 * side) {
            out = Bitmap.createScaledBitmap(out, (out.getWidth() + 1) / 2, (out.getHeight() + 1) / 2, true);
        }
        return out;
    }

    /** [at]: the part of the square the icon is drawn in ({@link #fitted}). */
    private static Bitmap fromPixels(Scratch s, GenMode mode, int[] at) {
        int[] px = s.px;
        s.argb.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE);
        float[] value = s.value;
        switch (mode) {
            case SILHOUETTE: silhouette(px, value); break;
            case LUMA: luma(px, value, false); break;
            case LUMA_INVERSE: luma(px, value, true); break;
            default: auto(px, at, value); break;
        }
        // px isn't needed once value[] is known: it becomes the mask (fewer temporary arrays per icon, which matters
        // inside the launcher during a full rebuild).
        int[] mask = px;
        int minX = SIZE, minY = SIZE, maxX = -1, maxY = -1;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                int a = Math.round(value[y * SIZE + x] * 255);
                if (a <= 0) {
                    mask[y * SIZE + x] = 0;
                    continue;
                }
                mask[y * SIZE + x] = (a << 24) | 0xFFFFFF;
                if (a > 64) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        if (maxX < minX) return null;
        Bitmap src = s.src;
        src.setPixels(mask, 0, SIZE, 0, 0, SIZE, SIZE);
        int w = maxX - minX + 1;
        int h = maxY - minY + 1;
        float scale = GLYPH_MAX * CANVAS / Math.max(w, h);
        int dw = Math.round(w * scale);
        int dh = Math.round(h * scale);
        int left = (CANVAS - dw) / 2;
        int top = (CANVAS - dh) / 2;
        Bitmap glyph = Bitmap.createBitmap(CANVAS, CANVAS, Bitmap.Config.ARGB_8888);
        new Canvas(glyph).drawBitmap(src, new Rect(minX, minY, maxX + 1, maxY + 1),
                new Rect(left, top, left + dw, top + dh), s.smooth);
        return glyph;
    }

    static void auto(int[] px, int[] at, float[] out) {
        int plate = plateColor(px, at);
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int alpha = c >>> 24;
            if (alpha < 8) continue;
            out[i] = plate == 0 ? alpha / 255f : smoothstep(0.08f, 0.24f, distance(c, plate)) * (alpha / 255f);
        }
    }

    private static void silhouette(int[] px, float[] out) {
        for (int i = 0; i < px.length; i++) out[i] = (px[i] >>> 24) / 255f;
    }

    /** Luminance stretched over the icon's own range, so low-contrast icons still separate. */
    private static void luma(int[] px, float[] out, boolean light) {
        float lo = 1f, hi = 0f;
        for (int c : px) {
            if ((c >>> 24) < 128) continue;
            float l = lum(c);
            lo = Math.min(lo, l);
            hi = Math.max(hi, l);
        }
        float range = Math.max(hi - lo, 1e-3f);
        for (int i = 0; i < px.length; i++) {
            int alpha = px[i] >>> 24;
            if (alpha < 8) continue;
            float l = alpha >= 128 ? lum(px[i]) : 0f;
            float n = (l - lo) / range;
            out[i] = smoothstep(0.35f, 0.65f, light ? n : 1f - n) * (alpha / 255f);
        }
    }

    private static float lum(int c) {
        return (0.2126f * ((c >> 16) & 0xFF) + 0.7152f * ((c >> 8) & 0xFF) + 0.0722f * (c & 0xFF)) / 255f;
    }

    /**
     * Median colour of the opaque band just inside the edge of the icon (at [at]), i.e. the plate; 0 when the icon has
     * no plate there (logo on a transparent background).
     */
    private static int plateColor(int[] px, int[] at) {
        int[] hr = new int[256], hg = new int[256], hb = new int[256];
        int n = 0;
        int w = at[2] - at[0], h = at[3] - at[1];
        int innerX = w * 12 / 100, innerY = h * 12 / 100;
        int outerX = w * 20 / 100, outerY = h * 20 / 100;
        for (int y = at[1] + innerY; y < at[3] - innerY; y++) {
            for (int x = at[0] + innerX; x < at[2] - innerX; x++) {
                boolean band = x < at[0] + outerX || y < at[1] + outerY || x >= at[2] - outerX || y >= at[3] - outerY;
                if (!band) continue;
                int c = px[y * SIZE + x];
                if ((c >>> 24) < 230) continue;
                hr[(c >> 16) & 0xFF]++;
                hg[(c >> 8) & 0xFF]++;
                hb[c & 0xFF]++;
                n++;
            }
        }
        int bandSize = (w - 2 * innerX) * (h - 2 * innerY) - (w - 2 * outerX) * (h - 2 * outerY);
        if (n == 0 || n < bandSize / 2) return 0;
        return 0xFF000000 | median(hr, n) << 16 | median(hg, n) << 8 | median(hb, n);
    }

    private static int median(int[] hist, int n) {
        int acc = 0;
        for (int i = 0; i < 256; i++) {
            acc += hist[i];
            if (acc * 2 >= n) return i;
        }
        return 255;
    }

    /** Perceptually weighted RGB distance in [0, 1]. */
    private static float distance(int a, int b) {
        float dr = ((a >> 16) & 0xFF) - ((b >> 16) & 0xFF);
        float dg = ((a >> 8) & 0xFF) - ((b >> 8) & 0xFF);
        float db = (a & 0xFF) - (b & 0xFF);
        return (float) Math.sqrt(0.30f * dr * dr + 0.59f * dg * dg + 0.11f * db * db) / 255f;
    }

    private static float smoothstep(float e0, float e1, float x) {
        float t = Math.max(0f, Math.min(1f, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    /**
     * An opaque grey picture of a whole icon as a glyph, on the same canvas as the picture. ColorOS downloads such
     * pictures as some apps' redraws (Kindle's: a dark reader on a grey sky); the glyph is the tone that covers less of
     * the picture, split from the other at Otsu's threshold, with a soft edge.
     */
    @Nullable
    public static Bitmap fromOpaquePicture(@Nullable Bitmap img) {
        if (img == null) return null;
        int big = Math.max(img.getWidth(), img.getHeight());
        int size = Math.min(big, Keys.MASK_MAX);
        Bitmap src = img.getConfig() != Bitmap.Config.ARGB_8888 || img.getWidth() != size || img.getHeight() != size
                ? scaledCopy(img, size) : img;
        int[] px = new int[size * size];
        src.getPixels(px, 0, size, 0, 0, size, size);
        int[] alpha = pictureAlpha(px);
        for (int i = 0; i < px.length; i++) px[i] = (alpha[i] << 24) | 0xFFFFFF;
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, size, 0, 0, size, size);
        return out;
    }

    private static Bitmap scaledCopy(Bitmap img, int size) {
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Bitmap src = img.getConfig() == Bitmap.Config.HARDWARE ? img.copy(Bitmap.Config.ARGB_8888, false) : img;
        new Canvas(out).drawBitmap(src, null, new Rect(0, 0, size, size), new Paint(Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    /** Glyph alpha (0–255) of each pixel of an opaque picture: see {@link #fromOpaquePicture}. */
    @NonNull
    static int[] pictureAlpha(@NonNull int[] px) {
        int[] hist = new int[256];
        int[] lum = new int[px.length];
        long total = 0;
        for (int i = 0; i < px.length; i++) {
            lum[i] = Math.round(lum(px[i]) * 255f);
            // (Transparent parts, such as a rounded picture's corners, are no tone of it.)
            if ((px[i] >>> 24) < 128) continue;
            hist[lum[i]]++;
            total++;
        }
        // Otsu: the threshold that best separates the two tones
        long sumAll = 0;
        for (int v = 0; v < 256; v++) sumAll += (long) v * hist[v];
        long below = 0, sumBelow = 0;
        double best = -1, middle = 127.5;
        int threshold = 128;
        for (int v = 0; v < 256; v++) {
            below += hist[v];
            sumBelow += (long) v * hist[v];
            long above = total - below;
            if (below == 0 || above == 0) continue;
            double mb = sumBelow / (double) below, ma = (sumAll - sumBelow) / (double) above;
            double between = (double) below * above * (mb - ma) * (mb - ma);
            if (between > best) {
                best = between;
                threshold = v;
                middle = (mb + ma) / 2;
            }
        }
        long dark = 0;
        for (int v = 0; v <= threshold; v++) dark += hist[v];
        boolean inkDark = dark <= total - dark;
        // the edge halfway between the two tones' means, not at the split (which sits against one of them)
        float t = (float) (middle / 255.0);
        int[] out = new int[px.length];
        for (int i = 0; i < px.length; i++) {
            float s = smoothstep(t - 0.05f, t + 0.05f, lum[i] / 255f);
            out[i] = Math.round((px[i] >>> 24) * (inkDark ? 1f - s : s));
        }
        return out;
    }

    /**
     * A user-supplied monochrome icon: kept as is when it has transparency (the usual white-on-transparent
     * monochrome.png layout on the 108 dp canvas), otherwise treated as a coloured icon.
     */
    @Nullable
    public static Bitmap fromImportedMono(@Nullable Bitmap img) {
        if (img == null) return null;
        Bitmap src = img.getConfig() == Bitmap.Config.HARDWARE ? img.copy(Bitmap.Config.ARGB_8888, false) : img;
        if (!hasTransparency(src)) return fromBitmap(src, GenMode.AUTO);
        // Square canvas, at most Keys.MASK_MAX: a full-size photo would otherwise be decoded inside the launcher.
        int big = Math.max(src.getWidth(), src.getHeight());
        int size = Math.min(big, Keys.MASK_MAX);
        float k = size / (float) big;
        float w = src.getWidth() * k, h = src.getHeight() * k;
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        // white glyph, alpha kept
        p.setColorFilter(new android.graphics.PorterDuffColorFilter(0xFFFFFFFF, android.graphics.PorterDuff.Mode.SRC_IN));
        float l = (size - w) / 2f, t = (size - h) / 2f;
        new Canvas(out).drawBitmap(src, null, new android.graphics.RectF(l, t, l + w, t + h), p);
        return out;
    }

    /** The format's rule (LibraryZip.hasTransparency), which the library tool's checks go by too. */
    public static boolean hasTransparency(@NonNull Bitmap b) {
        if (!b.hasAlpha()) return false;
        return moe.shiomi.hometint.format.LibraryZip.INSTANCE.hasTransparency(b.getWidth(), b.getHeight(), (x, y) -> b.getPixel(x, y) >>> 24);
    }
}
