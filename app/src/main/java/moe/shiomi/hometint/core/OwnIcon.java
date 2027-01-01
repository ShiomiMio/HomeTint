// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LightingColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * An app's own icon as an icon pack draws an app it has no icon for, where the pack means the icon to fill its shape: its
 * mask leaves a square in the middle clear, and its scale is that square's (ADW's iconback, iconmask, iconupon, scale).
 * Drawn the plain way, over the back plate at that scale, an icon of another shape than the mask's leaves the plate around
 * it, which shows as a white edge. Here an icon that covers its square, or has a plate of its own, fills the pack's shape;
 * a logo without one stands on the pack's plate. A pack that means its icons smaller than that (a frame) isn't touched.
 */
public final class OwnIcon {
    private OwnIcon() {}

    /**
     * How the names of drawables begin that are apps' own icons drawn into a pack made here, for launchers that would leave
     * the plate around them (fallsShort): they are no icons of the pack's, and go by its look for apps without one.
     */
    public static final String DRAWABLE = "ht_o_";

    /** How much larger than the pack's shape launchers are told to draw an icon: past the shape on every side, however each rounds. */
    private static final float OVER = 1.06f;
    /** From this much on no launcher's rounding leaves the plate around an icon. */
    private static final float ENOUGH = 1.04f;
    /** A scale this near to the shape's fills it ({@link #OVER} included). */
    private static final float LEAST = 0.98f, MOST = 1.1f;
    /** A logo on the pack's plate: its longer side, and how far it reaches from the middle, as shares of the shape's. */
    private static final float LOGO = 0.68f, LOGO_REACH = 0.92f;
    /** From this on in every channel a colour is near white. */
    private static final int WHITE = 0xE8;
    /** A plate inside a white edge is at least this share of the icon's side, its middle at most so far from the icon's. */
    private static final float INNER = 0.78f, OFF_CENTRE = 0.04f;
    /** One point in so many along an icon's border may be another colour than white in a white edge. */
    private static final int EDGE_MISSES = 33;
    /** Points of 216 that isPlate looks at which may be see-through in an app's own icon (one pixel's gap in a ring). */
    private static final int PLATE_MISSES = 4;
    /** One point in so many of the pack's shape may be left uncovered by an icon that covers it. */
    private static final int BARE = 200;
    /** From this alpha on a point is the plate's own (as IconRender.isPlate has it). */
    private static final int SOLID = 200;
    /** One point in so many may be less than opaque in a picture that covers its square to the corners. */
    private static final int SOFT = 1000;
    /** What a pale logo's near-white plate is darkened to. */
    private static final int DARK = 0xFF26272A;

    /**
     * The side of the square mask [mask] ([w] × [h], ARGB: what is opaque is cut away) leaves clear, as a share of the
     * picture's; 0 when it leaves none, or one that isn't square or in the middle.
     */
    public static float hole(@NonNull int[] mask, int w, int h) {
        int left = w, right = -1, top = h, bottom = -1;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if ((mask[y * w + x] >>> 24) >= 128) continue;
            left = Math.min(left, x);
            right = Math.max(right, x);
            top = Math.min(top, y);
            bottom = y;
        }
        if (w != h || right < 0) return 0;
        int across = right - left + 1, down = bottom - top + 1, near = Math.max(1, w / 50);
        if (Math.abs(across - down) > near || Math.abs(left + right + 1 - w) > 2 * near || Math.abs(top + bottom + 1 - h) > 2 * near) return 0;
        return Math.max(across, down) / (float) w;
    }

    /**
     * As above for a pack with [mask] and back plate [back]; 0 too when it has no plate, or a clear one: then nothing shows
     * around an icon, whatever its outline, and it stays as the pack draws it.
     */
    public static float hole(@Nullable Bitmap back, @Nullable Bitmap mask) {
        if (back == null || mask == null || (back.getPixel(back.getWidth() / 2, back.getHeight() / 2) >>> 24) < 250) return 0;
        return hole(WholeIcon.pixels(mask), mask.getWidth(), mask.getHeight());
    }

    /** Whether a pack whose mask leaves [hole] clear means icons at [scale] to fill it. */
    public static boolean fills(float hole, float scale) {
        return hole > 0 && scale >= LEAST * hole && scale <= MOST * hole;
    }

    /** The scale to tell launchers: past the shape where [scale] fills it, else [scale]. */
    public static float factor(float hole, float scale) {
        return fills(hole, scale) ? OVER * hole : scale;
    }

    /** Whether a launcher that draws an icon at [scale] covers the whole of the [hole] a pack's mask leaves: a pack made to just its size shows a line of its plate around it. */
    public static boolean covers(float hole, float scale) {
        return scale >= ENOUGH * hole;
    }

    /** The scale an icon's visible square has in {@link #draw}: the shape's where [scale] fills it. */
    public static float shown(float hole, float scale) {
        return fills(hole, scale) ? hole : scale;
    }

    /** A pack's back plate, mask and picture on top, all [size] a side, and the square its mask leaves clear. */
    public static final class Frame {
        final int size;
        final int[] mask;
        final Bitmap back;
        @Nullable final Bitmap upon;
        /** See {@link OwnIcon#hole}. */
        public final float hole;
        final Rect box;

        private Frame(int size, int[] mask, Bitmap back, @Nullable Bitmap upon, float hole) {
            this.size = size;
            this.mask = mask;
            this.back = back;
            this.upon = upon;
            this.hole = hole;
            int side = Math.round(size * hole), at = (size - side) / 2;
            box = new Rect(at, at, at + side, at + side);
        }

        /** Null when the pack doesn't mean icons to fill its shape (or has no mask that says which, or no plate). */
        @Nullable
        public static Frame of(@Nullable Bitmap back, @Nullable Bitmap mask, @Nullable Bitmap upon, float scale) {
            float hole = hole(back, mask);
            return fills(hole, scale) ? new Frame(mask.getWidth(), WholeIcon.pixels(mask), back, upon, hole) : null;
        }
    }

    /**
     * App icon [icon] in [f]. [live]: the face of a clock whose hands are drawn over it, so it keeps its place and size
     * whatever it looks like. ([icon]'s bounds change.)
     */
    @NonNull
    public static Bitmap draw(@NonNull Drawable icon, @NonNull Frame f, boolean live) {
        int side = f.box.width();
        Bitmap art = picture(icon, side);
        Bitmap full = live ? (WholeIcon.seeThrough(WholeIcon.pixels(art)) ? null : art) : filling(art);
        Bitmap out = Bitmap.createBitmap(f.size, f.size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        if (full != null) {
            // (A pixel more on every side, for the shape's soft edge.)
            Rect at = new Rect(f.box);
            at.inset(-1, -1);
            c.drawBitmap(full, null, at, smooth);
            out.setPixels(fill(WholeIcon.pixels(out), WholeIcon.pixels(f.back), f.mask, f.size), 0, f.size, 0, 0, f.size, f.size);
        } else {
            Paint plate = new Paint();
            if (!live && IconRender.isPale(art) && white(WholeIcon.pixels(f.back), f.size)) plate.setColorFilter(new LightingColorFilter(DARK, 0));
            c.drawBitmap(f.back, 0, 0, plate);
            c.drawBitmap(art, null, live ? new RectF(f.box) : logo(art, f.box), smooth);
        }
        if (f.upon != null) c.drawBitmap(f.upon, 0, 0, null);
        return out;
    }

    /**
     * Whether app icon [icon], drawn over [f]'s plate by a launcher that only knows the scale ({@link #factor}), leaves
     * the plate around it, or black where it is see-through: one a pack is better off drawing itself.
     */
    public static boolean fallsShort(@NonNull Drawable icon, @NonNull Frame f) {
        int side = Math.round(f.box.width() * OVER), at = (f.size - side) / 2;
        Bitmap drawn = Bitmap.createBitmap(f.size, f.size, Bitmap.Config.ARGB_8888);
        icon.setBounds(at, at, at + side, at + side);
        icon.draw(new Canvas(drawn));
        int[] px = WholeIcon.pixels(drawn);
        int inside = 0, bare = 0;
        for (int i = 0; i < px.length; i++) {
            if ((f.mask[i] >>> 24) > 32) continue;
            inside++;
            if ((px[i] >>> 24) < 250) bare++;
        }
        if (bare > inside / BARE) return true;
        Bitmap art = picture(icon, WholeIcon.SIDE * 2);
        int[] own = WholeIcon.pixels(art);
        return WholeIcon.seeThrough(own) || peeled(own, art.getWidth()) != null;
    }

    /** App icon [b] (square) as a square its plate fills, as in {@link #draw}; null when it has no plate of its own. */
    @Nullable
    public static Bitmap plate(@NonNull Bitmap b) {
        return IconRender.isPlate(b, PLATE_MISSES) ? filling(b) : null;
    }

    /** Whether [a] and [b] show the same picture, each at its own resolution: an app's icon as a launcher loaded it, and as the app declares it. */
    public static boolean same(@NonNull Drawable a, @NonNull Drawable b) {
        return alike(WholeIcon.pixels(picture(a, WholeIcon.SIDE)), WholeIcon.pixels(picture(b, WholeIcon.SIDE)), WholeIcon.SIDE);
    }

    /** Whether pictures [a] and [b] ([side] square) have about the same colours in all but a few of their parts. */
    static boolean alike(@NonNull int[] a, @NonNull int[] b, int side) {
        int parts = side / PART, other = 0;
        for (int y = 0; y < parts; y++) for (int x = 0; x < parts; x++) {
            long[] sum = new long[4];
            for (int i = 0; i < PART * PART; i++) {
                int at = (y * PART + i / PART) * side + x * PART + i % PART;
                add(sum, a[at], 1);
                add(sum, b[at], -1);
            }
            for (long s : sum) {
                if (Math.abs(s) <= APART * 255L * PART * PART) continue;
                other++;
                break;
            }
        }
        return other <= parts * parts / FEW_PARTS;
    }

    /** Colour [c] added to [sum] (or taken from it: [sign]): its alpha, and its channels as far as they are seen, each times 255. */
    private static void add(long[] sum, int c, int sign) {
        int alpha = c >>> 24;
        sum[0] += sign * alpha * 255L;
        for (int k = 1; k < 4; k++) sum[k] += sign * (long) alpha * (c >> 8 * (k - 1) & 0xFF);
    }

    /** The side of the parts two pictures are compared by (px), how far a channel may differ in one, and one in so many that may differ more. */
    private static final int PART = 4, APART = 32, FEW_PARTS = 50;

    /** [icon] in a square of [side]: the visible part of an adaptive icon's layers, uncut and on nothing; else as it is. */
    private static Bitmap picture(Drawable icon, int side) {
        Bitmap b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        icon.setBounds(0, 0, side, side);
        if (icon.getClass() == AdaptiveIconDrawable.class) {
            AdaptiveIconDrawable a = (AdaptiveIconDrawable) icon;
            if (a.getBackground() != null) a.getBackground().draw(c);
            if (a.getForeground() != null) a.getForeground().draw(c);
        } else {
            icon.draw(c);
        }
        return b;
    }

    /** [art] as a square without clear parts, when it covers its square or has a plate of its own; null for a logo. */
    @Nullable
    private static Bitmap filling(Bitmap art) {
        int[] px = WholeIcon.pixels(art);
        Bitmap full = art;
        int soft = 0;
        for (int p : px) if ((p >>> 24) < 250) soft++;
        // (A glassy plate, half clear all over, covers its square too.)
        if (soft > px.length / SOFT) {
            if (IconRender.isPlate(art, PLATE_MISSES)) full = IconRender.whole(art, within(art));
            else if (WholeIcon.seeThrough(px)) return null;
        }
        int side = full.getWidth();
        int[] inner = peeled(WholeIcon.pixels(full), side);
        if (inner == null) return full;
        Bitmap b = Bitmap.createBitmap(inner, side, side, Bitmap.Config.ARGB_8888);
        return IconRender.isPlate(b, PLATE_MISSES) ? IconRender.whole(b, within(b)) : full;
    }

    /** The square plate [b] fills, without the points at its edge that are only partly its own (they would count as an edge of another colour). */
    private static Rect within(Bitmap b) {
        Rect r = IconRender.alphaBounds(b, SOLID);
        int side = Math.max(r.width(), r.height()) - 3;
        int left = Math.round((r.left + r.right - side) / 2f), top = Math.round((r.top + r.bottom - side) / 2f);
        return new Rect(left, top, left + side, top + side);
    }

    /**
     * Picture [px] ([side] square) without the white all round a plate in it: an icon drawn inside a white edge of its own.
     * Null when its border isn't white, or what the white surrounds isn't nearly as large as the icon (a logo on white).
     */
    @Nullable
    static int[] peeled(@NonNull int[] px, int side) {
        int n = px.length, head = 0, tail = 0, other = 0;
        boolean[] white = new boolean[n];
        int[] next = new int[n];
        for (int i = 0; i < 4 * (side - 1); i++) {
            int k = i % (side - 1), at = switch (i / (side - 1)) {
                case 0 -> k;
                case 1 -> k * side + side - 1;
                case 2 -> n - 1 - k;
                default -> (side - 1 - k) * side;
            };
            if (!isWhite(px[at])) {
                other++;
            } else if (!white[at]) {
                white[at] = true;
                next[tail++] = at;
            }
        }
        if (other > 4 * (side - 1) / EDGE_MISSES) return null;
        while (head < tail) {
            int at = next[head++], x = at % side;
            for (int to : new int[]{x > 0 ? at - 1 : -1, x < side - 1 ? at + 1 : -1, at - side, at + side}) {
                if (to < 0 || to >= n || white[to] || !isWhite(px[to])) continue;
                white[to] = true;
                next[tail++] = to;
            }
        }
        // (What is beside the white is mixed with it: two points go too.)
        int from = 0;
        for (int round = 0; round < 2; round++) {
            int end = tail;
            for (int i = from; i < end; i++) {
                int at = next[i], x = at % side;
                for (int to : new int[]{x > 0 ? at - 1 : -1, x < side - 1 ? at + 1 : -1, at - side, at + side}) {
                    if (to < 0 || to >= n || white[to]) continue;
                    white[to] = true;
                    next[tail++] = to;
                }
            }
            from = end;
        }
        int left = side, right = -1, top = side, bottom = -1;
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            if (white[i]) continue;
            out[i] = px[i];
            left = Math.min(left, i % side);
            right = Math.max(right, i % side);
            top = Math.min(top, i / side);
            bottom = i / side;
        }
        float least = INNER * side, off = 2 * OFF_CENTRE * side;
        if (right - left + 1 < least || bottom - top + 1 < least) return null;
        return Math.abs(left + right + 1 - side) > off || Math.abs(top + bottom + 1 - side) > off ? null : out;
    }

    /**
     * [art] on [plate] inside what [mask] leaves clear (all [size] square, ARGB, not premultiplied), with the plate's own
     * outline: where the shape's edge is half clear the plate doesn't show through the art, as it would with one drawn
     * over the other.
     */
    @NonNull
    static int[] fill(@NonNull int[] art, @NonNull int[] plate, @NonNull int[] mask, int size) {
        int[] out = new int[art.length];
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            int i = y * size + x, clear = 0;
            for (int v = Math.max(0, y - 1); v <= Math.min(size - 1, y + 1); v++)
                for (int u = Math.max(0, x - 1); u <= Math.min(size - 1, x + 1); u++) clear = Math.max(clear, 255 - (mask[v * size + u] >>> 24));
            int under = plate[i] >>> 24, alpha = Math.max(under, 255 - (mask[i] >>> 24));
            if (alpha == 0) continue;
            // (Of 255: how much of the point is the art's.)
            int part = Math.min(255, clear * 255 / alpha) * (art[i] >>> 24) / 255;
            int over = alpha * part, below = under * (255 - part), all = over + below;
            if (all == 0) continue;
            int c = (all + 127) / 255 << 24;
            for (int s = 0; s <= 16; s += 8) c |= ((art[i] >> s & 0xFF) * over + (plate[i] >> s & 0xFF) * below + all / 2) / all << s;
            out[i] = c;
        }
        return out;
    }

    /** Where a logo goes in [box], its painted part in the middle. */
    private static RectF logo(Bitmap art, Rect box) {
        Rect r = IconRender.alphaBounds(art, 128);
        float cx = r.exactCenterX(), cy = r.exactCenterY(), far = reach(WholeIcon.pixels(art), art.getWidth(), cx, cy);
        float k = Math.min(LOGO * box.width() / Math.max(r.width(), r.height()), far > 0 ? LOGO_REACH * box.width() / 2 / far : Float.MAX_VALUE);
        float x = box.exactCenterX() - cx * k, y = box.exactCenterY() - cy * k;
        return new RectF(x, y, x + art.getWidth() * k, y + art.getHeight() * k);
    }

    /** How far the painted part of [px] ([w] wide) reaches from ([cx], [cy]). */
    static float reach(@NonNull int[] px, int w, float cx, float cy) {
        double far = 0;
        for (int i = 0; i < px.length; i++) if ((px[i] >>> 24) > 128) far = Math.max(far, Math.hypot(i % w + 0.5 - cx, i / w + 0.5 - cy));
        return (float) far;
    }

    /** Whether the middle of plate [px] ([size] square) is near white. */
    static boolean white(@NonNull int[] px, int size) {
        for (int y = size / 4; y < size * 3 / 4; y += Math.max(1, size / 16))
            for (int x = size / 4; x < size * 3 / 4; x += Math.max(1, size / 16)) if (!isWhite(px[y * size + x])) return false;
        return true;
    }

    private static boolean isWhite(int c) {
        return (c >>> 24) >= 250 && (c >> 16 & 0xFF) >= WHITE && (c >> 8 & 0xFF) >= WHITE && (c & 0xFF) >= WHITE;
    }
}
