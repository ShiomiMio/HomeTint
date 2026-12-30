// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.PathParser;
import java.util.function.Supplier;

/**
 * What is done to every colour icon alike: cut to one shape and drawn at another size. Used for the icons the module draws
 * in the launcher (Keys.COLOR_LOOK), for the app's previews of them and for icon packs (PackLook). The result is a picture
 * with an outline of its own, so whatever shows it treats it as an icon kept as its library has it.
 */
public final class ColorLook {
    /** The shape every icon gets, as path data on a 100 × 100 canvas; null: each as its library says. */
    @Nullable public final String shape;
    /** 1: as large as the icons around it. */
    public final float size;
    /** Without a [shape]: the ones their library keeps as made fill the launcher's icon shape as well (Keys.FILL_SHAPE). */
    public final boolean fill;

    private ColorLook(@Nullable String shape, float size, boolean fill) {
        this.shape = shape;
        this.size = size;
        this.fill = fill;
    }

    /** Null when nothing is to be done: every icon as its library says. */
    @Nullable
    public static ColorLook of(@Nullable String shape, float size, boolean fill) {
        boolean none = shape == null || shape.isEmpty();
        return none && size == 1f && !fill ? null : new ColorLook(none ? null : shape, size, fill);
    }

    /** As the launcher gets it (Keys.COLOR_LOOK); empty where the size and the shape are as they come. */
    @NonNull
    public static String text(@Nullable ColorLook look) {
        return look == null || look.shape == null && look.size == 1f ? "" : look.size + "|" + (look.shape == null ? "" : look.shape);
    }

    /**
     * [text] of a look, with the Fill setting beside it ([fill]); null for none, and for one that can't be read. (With the
     * Fill setting alone there is none: the launcher then cuts the icons to its shape itself.)
     */
    @Nullable
    public static ColorLook parse(@Nullable String text, boolean fill) {
        if (text == null || text.isEmpty()) return null;
        int bar = text.indexOf('|');
        if (bar < 0) return null;
        try {
            float size = Float.parseFloat(text.substring(0, bar));
            String shape = text.substring(bar + 1);
            if (Float.isNaN(size)) return null;
            if (!shape.isEmpty()) PathParser.createPathFromPathData(shape);
            return of(shape, Rules.clampScale(size), !shape.isEmpty() ? false : fill);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Shape [data] in white on transparent, [side] px square. */
    @NonNull
    public static Bitmap plate(@NonNull String data, int side) {
        Bitmap b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        new Canvas(b).drawPath(path(data, side), p);
        return b;
    }

    /** Shape [data] across [side] × [side] px. */
    @NonNull
    public static Path path(@NonNull String data, int side) {
        Path path = PathParser.createPathFromPathData(data);
        Matrix m = new Matrix();
        m.setScale(side / 100f, side / 100f);
        path.transform(m);
        return path;
    }

    /** The launcher's icon shape [plate] without the room around it, square. (Such a picture is put where that room begins.) */
    @NonNull
    public static Bitmap trimmed(@NonNull Bitmap plate) {
        Rect r = IconRender.alphaBounds(plate, 128);
        int side = Math.max(r.width(), r.height());
        if (side == plate.getWidth() && side == plate.getHeight()) return plate;
        Bitmap out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        IconRender.drawAt(new Canvas(out), plate, (side - r.width()) / 2 - r.left, (side - r.height()) / 2 - r.top, null);
        return out;
    }

    /** An icon as it is drawn, and where its picture went: a point (x, y) of that is at (left + x · scale, top + y · scale). */
    public static final class Drawn {
        @NonNull public final Bitmap picture;
        public final float scale;
        public final float left;
        public final float top;

        Drawn(@NonNull Bitmap picture, float scale, float left, float top) {
            this.picture = picture;
            this.scale = scale;
            this.left = left;
            this.top = top;
        }

        /** Where a picture [w] × [h] px in size that lies over the icon's goes with it (a clock's hand). */
        @NonNull
        public RectF place(int w, int h) {
            return new RectF(left, top, left + w * scale, top + h * scale);
        }
    }

    /**
     * Icon [src], [side] px square. [cut]: its library has it cut to the system's icon shape, [plate] (asked for only where
     * it is needed; null: it isn't known, and the icon isn't cut).
     */
    @NonNull
    public Bitmap draw(@NonNull Bitmap src, int side, boolean cut, @NonNull Supplier<Bitmap> plate) {
        return drawn(src, side, cut, plate, false).picture;
    }

    /** As draw, with the place its picture went to. */
    @NonNull
    public Drawn placed(@NonNull Bitmap src, int side, boolean cut, @NonNull Supplier<Bitmap> plate) {
        return drawn(src, side, cut, plate, true);
    }

    private Drawn drawn(Bitmap src, int side, boolean cut, Supplier<Bitmap> plate, boolean where) {
        // (An icon with a plate of its own gets the shape in its place, any other goes on a white one: cut, it would lose
        // what sticks out. One its library has cut takes the launcher's shape as it does without a look.)
        Bitmap on = shape != null ? plate(shape, side) : cut || fill ? plate.get() : null;
        boolean fills = on != null && (shape == null && cut || IconRender.isPlate(src));
        Bitmap shaped = on == null ? src : fills ? IconRender.cutToShape(src, on) : IconRender.fitOnPlate(src, on);
        float k = 1f, x = 0f, y = 0f;
        if (where && on != null) {
            RectF at = fills ? cutPlace(src, on) : IconRender.placeOnPlate(src, IconRender.alphaBounds(on, 128));
            k = at.width() / src.getWidth();
            x = at.left;
            y = at.top;
        }
        float scale = drawnSize(shaped);
        if (scale == 1f && shaped.getWidth() == side && shaped.getHeight() == side) return new Drawn(shaped, k, x, y);
        // (The longer side fills the square, as launchers fit a picture.)
        float fit = side / (float) Math.max(shaped.getWidth(), shaped.getHeight()) * scale;
        float w = shaped.getWidth() * fit / 2, h = shaped.getHeight() * fit / 2, middle = side / 2f;
        Bitmap out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        new Canvas(out).drawBitmap(shaped, null, new RectF(middle - w, middle - h, middle + w, middle + h),
                new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
        return new Drawn(out, k * fit, middle - w + x * fit, middle - h + y * fit);
    }

    /** Where all of [src] goes when its opaque part fills [shape] (IconRender.cutToShape). */
    private static RectF cutPlace(Bitmap src, Bitmap shape) {
        Rect area = IconRender.alphaBounds(shape, 128), content = IconRender.opaqueSquare(src);
        float k = area.width() / (float) content.width();
        float left = area.left - content.left * k, top = area.top - content.top * k;
        return new RectF(left, top, left + src.getWidth() * k, top + src.getHeight() * k);
    }

    /** [size] for icon [b]: made larger only until what is painted reaches the picture's edge, so nothing is cut off. */
    private float drawnSize(Bitmap b) {
        return size <= 1f ? size : Math.min(size, reach(b));
    }

    /** How much larger icon [b] can be drawn before what is painted reaches the picture's edge; 1 at least. */
    public static float reach(@NonNull Bitmap b) {
        Rect r = IconRender.alphaBounds(b, PAINTED);
        return r.isEmpty() ? 1f : Math.max(1f, Math.min(room(r.left, r.right, b.getWidth()), room(r.top, r.bottom, b.getHeight())));
    }

    /** Alpha from which a pixel counts as painted (a soft shadow's rim doesn't). */
    private static final int PAINTED = 16;

    /** How much larger what lies between [from] and [to] of [of] pixels can be drawn about the middle within them. */
    public static float room(int from, int to, int of) {
        float middle = of / 2f;
        return middle / Math.max(Math.max(middle - from, to - middle), 1f);
    }

    /** The largest size icons can have: ones [cut] to a shape fill the picture already. */
    public static float largest(boolean cut) {
        return cut ? 1f : Keys.MAX_SCALE;
    }
}
