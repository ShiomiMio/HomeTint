// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.BlendModeColorFilter;
import android.graphics.Canvas;
import android.graphics.Picture;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.lang.reflect.Method;

/**
 * Renders the two masks a themed icon is drawn from: the plate (tinted with the background colour) and the glyph
 * (tinted with the foreground colour). On ColorOS both go through the framework's ART+ builder
 * (OplusUXIconLoaderImpl.buildAdaptiveIconDrawable), so shape and size match the ART+ icons; elsewhere through a
 * plain AdaptiveIconDrawable.
 */
public final class IconRender {
    private IconRender() {}

    private static volatile Object loader;
    private static volatile Method build;
    private static volatile boolean unavailable;
    private static volatile boolean validated;
    /**
     * After the builder's setup failed for a reason that may pass (not a missing class or method): no new try before
     * this uptime, renders fall back meanwhile and say so ({@link #degraded}); {@link #setupFailures} makes the wait longer.
     */
    private static volatile long retryAt;
    private static int setupFailures;
    /** Set once the framework's icon config has been parsed; it stays parsed for the life of the process. */
    private static volatile boolean configParsed;

    /**
     * Glyph size relative to a plain adaptive-icon layout, for renders without the framework builder (the settings
     * app, which may not call it). The launcher measures the real value and reports it to the app.
     */
    private static volatile float fallbackGlyphScale = 1f;

    public static void setFallbackGlyphScale(float s) {
        if (s > 0.2f && s < 3f) fallbackGlyphScale = s;
    }

    /** 0 = software replay of the recorded icon not checked yet, 1 = matches the GPU render, -1 = don't use it. */
    private static volatile int softReplay;

    /** The framework builder is called by one thread at a time (the launcher's loader and its status bridge). */
    private static final Object BUILD_LOCK = new Object();

    /**
     * Set on this thread when a render fell back for a reason that passes: the framework's icon config not parsed
     * yet. Callers that keep results check it ({@link #clearDegraded} first). (A drawable the builder refuses falls
     * back the same way every time, so it doesn't count.)
     */
    private static final ThreadLocal<boolean[]> degraded = ThreadLocal.withInitial(() -> new boolean[1]);

    public static void clearDegraded() {
        degraded.get()[0] = false;
    }

    public static boolean degraded() {
        return degraded.get()[0];
    }

    public static void setDegraded() {
        degraded.get()[0] = true;
    }

    /**
     * Alpha-only render, what the launcher stores (mono == null gives the plate, otherwise the glyph). The same as
     * {@code toAlpha8(render(...))}, but the recording is replayed on the CPU instead of a GPU render and read-back:
     * the outline is chosen while recording, so the result is the same. Checked against the GPU path once.
     */
    @Nullable
    public static Bitmap renderAlpha(@NonNull Context ctx, @Nullable Drawable mono, int size) {
        if (size <= 0) return null;
        if (softReplay < 0) return toAlpha8(render(ctx, mono, size));
        Drawable[] layers = layers(mono);
        Drawable d = buildFramework(ctx, layers[0], layers[1]);
        if (d == null) return toAlpha8(render(ctx, mono, size));
        d.setBounds(0, 0, size, size);
        Picture picture = record(d, size);
        try {
            Bitmap soft = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8);
            new Canvas(soft).drawPicture(picture);
            if (softReplay == 1) return soft;
            Bitmap gpu = toAlpha8(fromPicture(picture, size));
            if (gpu == null) return soft;
            softReplay = sameAlpha(soft, gpu) ? 1 : -1;
            return gpu;
        } catch (Throwable t) {
            // e.g. a hardware bitmap inside the drawable, which a software canvas can't draw
            return toAlpha8(fromPicture(picture, size));
        }
    }

    /** "replay", "gpu" or "untested": how alpha renders are produced (log export). */
    @NonNull
    public static String replay() {
        return softReplay > 0 ? "replay" : softReplay < 0 ? "gpu" : "untested";
    }

    /** Same alpha within rounding: fewer than 0.5 % of the pixels differ by more than 24. */
    private static boolean sameAlpha(Bitmap a, Bitmap b) {
        if (a.getWidth() != b.getWidth() || a.getHeight() != b.getHeight()) return false;
        int w = a.getWidth(), h = a.getHeight();
        int ra = a.getRowBytes(), rb = b.getRowBytes();
        java.nio.ByteBuffer ba = java.nio.ByteBuffer.allocate(a.getByteCount());
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocate(b.getByteCount());
        a.copyPixelsToBuffer(ba);
        b.copyPixelsToBuffer(bb);
        int off = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (Math.abs((ba.get(y * ra + x) & 0xFF) - (bb.get(y * rb + x) & 0xFF)) > 24) off++;
            }
        }
        return off * 200 < w * h;
    }

    /** Foreground and background layers for the framework builder. */
    private static Drawable[] layers(Drawable mono) {
        if (mono == null) return new Drawable[]{new ColorDrawable(0), new ColorDrawable(0xFFFFFFFF)};
        Drawable fg = new InsetDrawable(mono, -AdaptiveIconDrawable.getExtraInsetFraction());
        fg.setColorFilter(new BlendModeColorFilter(0xFFFFFFFF, BlendMode.SRC_IN));
        return new Drawable[]{fg, new ColorDrawable(0)};
    }

    /**
     * A library's colour icon at [size], as the launcher stores icons. [shaped]: cut to the system's icon shape, the
     * [shape] plate at this size (cutToShape), or without one the framework builder with the image as foreground on its
     * edge colour; otherwise drawn as its author made it into [content], the square a normal icon covers in this
     * launcher's bitmaps.
     */
    @Nullable
    public static Bitmap renderColor(@NonNull Context ctx, @Nullable Bitmap color, int size, boolean shaped,
            @Nullable android.graphics.Rect content, @Nullable Bitmap shape) {
        if (size <= 0 || color == null) return null;
        Bitmap src = color.getConfig() == Bitmap.Config.HARDWARE ? color.copy(Bitmap.Config.ARGB_8888, false) : color;
        if (shaped && shape != null && shape.getWidth() == size && shape.getHeight() == size) return cutToShape(src, shape);
        if (shaped) {
            // The visible 72 dp of the 108 dp canvas: the image fills it, the edge colour shows wherever it is see-through.
            Drawable fg = new InsetDrawable(new android.graphics.drawable.BitmapDrawable(ctx.getResources(), src), 1f / 6f);
            Drawable bg = new ColorDrawable(edgeColor(src));
            Drawable d = buildFramework(ctx, fg, bg);
            if (d == null) d = new AdaptiveIconDrawable(bg, fg);
            d.setBounds(0, 0, size, size);
            return drawLikeLauncher(d, size);
        }
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        android.graphics.Rect dst = content != null ? content : new android.graphics.Rect(0, 0, size, size);
        new Canvas(out).drawBitmap(src, null, dst, new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    /**
     * [src] cut to [shape] (the system's icon shape at the icon's size, as the Monet plates use): the image's opaque
     * part fills the shape's box and is cut to it; see-through parts take the colours along its edge (whole).
     */
    @NonNull
    public static Bitmap cutToShape(@NonNull Bitmap src, @NonNull Bitmap shape) {
        int size = shape.getWidth();
        android.graphics.Rect area = alphaBounds(shape, 128);
        android.graphics.Rect content = opaqueSquare(src);
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        // As compose(): the shape filled with a colour (SRC_IN tint of the alpha plate), then the image only inside
        // it (SRC_ATOP). (Masking afterwards with DST_IN and the ALPHA_8 plate left the square uncut on the phone.)
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG
                | android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColorFilter(new BlendModeColorFilter(edgeColor(src, content), BlendMode.SRC_IN));
        drawAt(c, shape, 0, 0, p);
        android.graphics.Paint q = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG
                | android.graphics.Paint.ANTI_ALIAS_FLAG);
        q.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP));
        c.drawBitmap(whole(src, content), null, area, q);
        return out;
    }

    /** The part [r] of [b] (it may reach past its edges) on what goes behind it where it is clear ({@link EdgeFill}). */
    @NonNull
    public static Bitmap whole(@NonNull Bitmap b, @NonNull android.graphics.Rect r) {
        Bitmap own = b.getConfig() == Bitmap.Config.HARDWARE ? b.copy(Bitmap.Config.ARGB_8888, false) : b;
        Bitmap out = Bitmap.createBitmap(r.width(), r.height(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        drawAt(c, own, -r.left, -r.top, null);
        Bitmap behind = behind(out, edgeColor(own, r));
        drawAt(c, behind, 0, 0, null);
        behind.recycle();
        drawAt(c, own, -r.left, -r.top, null);
        return out;
    }

    /** What goes behind [b] where it is clear, [average] where nothing else fits ({@link EdgeFill}): opaque, its size. */
    @NonNull
    public static Bitmap behind(@NonNull Bitmap b, int average) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        return Bitmap.createBitmap(EdgeFill.behind(px, w, h, average), w, h, Bitmap.Config.ARGB_8888);
    }

    /**
     * Whether [b] is drawn on a plate of its own: a square, rounded square, squircle or circle whose inside is opaque. The
     * circle inside the opaque part's box (92 % of it, centred) must be opaque all round, and the box roughly square.
     */
    public static boolean isPlate(@NonNull Bitmap b) {
        return isPlate(b, 0);
    }

    /** As above, where at most [misses] of the points looked at may be see-through. */
    static boolean isPlate(@NonNull Bitmap b, int misses) {
        android.graphics.Rect r = alphaBounds(b, 200);
        if (r.width() < 8 || r.height() < 8 || Math.abs(r.width() - r.height()) > Math.max(r.width(), r.height()) / 12) return false;
        float cx = r.exactCenterX(), cy = r.exactCenterY();
        float radius = Math.min(r.width(), r.height()) * 0.46f;
        for (float f : new float[]{1f, 0.66f, 0.33f}) {
            for (int k = 0; k < 72; k++) {
                double t = k * Math.PI / 36;
                int x = Math.round(cx + (float) Math.cos(t) * radius * f), y = Math.round(cy + (float) Math.sin(t) * radius * f);
                if ((x < 0 || y < 0 || x >= b.getWidth() || y >= b.getHeight() || (b.getPixel(x, y) >>> 24) < 250) && misses-- <= 0) return false;
            }
        }
        return true;
    }

    /**
     * [src] on a white plate cut to [shape] (the system's icon shape at the icon's size), scaled by its outline: its
     * farthest painted point from the centre at 72 % of the shape's radius (Launcher3Hooks.decorate, Fill setting).
     */
    @NonNull
    public static Bitmap fitOnPlate(@NonNull Bitmap src, @NonNull Bitmap shape) {
        return fitOnPlate(src, shape, farRadius(src));
    }

    /**
     * As above, scaled as a picture whose farthest painted point is [far] pixels from the centre: pictures that belong
     * together (a calendar's days, a clock's face and hands) keep one size.
     */
    @NonNull
    public static Bitmap fitOnPlate(@NonNull Bitmap src, @NonNull Bitmap shape, float far) {
        int size = shape.getWidth();
        android.graphics.Rect area = alphaBounds(shape, 128);
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG
                | android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColorFilter(new BlendModeColorFilter(0xFFFFFFFF, BlendMode.SRC_IN));
        drawAt(c, shape, 0, 0, p);
        android.graphics.Paint q = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG
                | android.graphics.Paint.ANTI_ALIAS_FLAG);
        q.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP));
        c.drawBitmap(src, null, placeOnPlate(src.getWidth(), src.getHeight(), area, far), q);
        return out;
    }

    /** Where fitOnPlate puts a picture of [w] × [h] on a plate that covers [area]. */
    @NonNull
    static android.graphics.RectF placeOnPlate(int w, int h, @NonNull android.graphics.Rect area, float far) {
        float side = sideOnPlate(w, area.width(), far);
        float cx = area.exactCenterX(), cy = area.exactCenterY();
        float high = side * h / w;
        return new android.graphics.RectF(cx - side / 2, cy - high / 2, cx + side / 2, cy + high / 2);
    }

    /** How wide a picture [w] wide gets on a plate [across] wide: [far] at 72 % of the plate's radius. */
    static float sideOnPlate(int w, int across, float far) {
        return far > 0 ? w * across / 2f * 0.72f / far : across;
    }

    /** The farthest point of [b]'s painted part (alpha > 128) from the bitmap's centre, in pixels; 0 when it is clear. */
    public static float farRadius(@NonNull Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int step = Math.max(1, Math.min(w, h) / 128);
        float cx = w / 2f, cy = h / 2f, far = 0;
        int[] row = new int[w];
        for (int y = 0; y < h; y += step) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x += step) {
                if ((row[x] >>> 24) > 128) far = Math.max(far, (float) Math.hypot(x + 0.5f - cx, y + 0.5f - cy));
            }
        }
        return far == 0 ? 0 : far + step;
    }

    /** Whether [b]'s painted part (alpha > 128) is nearly white, on the whole: nothing to be seen of it on white. */
    public static boolean isPale(@NonNull Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int step = Math.max(1, Math.min(w, h) / 64);
        int[] row = new int[w];
        long pale = 0, all = 0;
        for (int y = 0; y < h; y += step) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x += step) {
                if ((row[x] >>> 24) <= 128) continue;
                all++;
                if (Math.min(row[x] >> 16 & 0xFF, Math.min(row[x] >> 8 & 0xFF, row[x] & 0xFF)) > 0xE0) pale++;
            }
        }
        return all > 0 && pale * 10 > all * 9;
    }

    /** The square around the opaque part (alpha > 200) of [b], centred on it; all of [b] when nothing is opaque. */
    @NonNull
    public static android.graphics.Rect opaqueSquare(@NonNull Bitmap b) {
        android.graphics.Rect r = alphaBounds(b, 200);
        int side = Math.max(r.width(), r.height());
        int cx = r.centerX(), cy = r.centerY();
        return new android.graphics.Rect(cx - side / 2, cy - side / 2, cx - side / 2 + side, cy - side / 2 + side);
    }

    /** Bounding box of the pixels with alpha above [min]; the whole bitmap when there are none. */
    @NonNull
    public static android.graphics.Rect alphaBounds(@NonNull Bitmap b, int min) {
        int w = b.getWidth(), h = b.getHeight();
        // (Each side to the pixel, from the edge inwards: an icon has little room around it, so that is few pixels.)
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int top = 0;
        while (top < h && !anyAbove(px, top * w, 1, w, min)) top++;
        if (top == h) return new android.graphics.Rect(0, 0, w, h);
        int bottom = h - 1;
        while (!anyAbove(px, bottom * w, 1, w, min)) bottom--;
        int rows = bottom - top + 1;
        int left = 0;
        while (!anyAbove(px, top * w + left, w, rows, min)) left++;
        int right = w - 1;
        while (!anyAbove(px, top * w + right, w, rows, min)) right--;
        return new android.graphics.Rect(left, top, right + 1, bottom + 1);
    }

    /** Whether one of [n] pixels of [px], from [at] on, [step] apart, has alpha above [min]. */
    private static boolean anyAbove(int[] px, int at, int step, int n, int min) {
        for (int i = 0; i < n; i++, at += step) if ((px[at] >>> 24) > min) return true;
        return false;
    }

    /** Average colour of the opaque pixels along the image's edge (white when there are none). */
    public static int edgeColor(@NonNull Bitmap b) {
        return edgeColor(b, new android.graphics.Rect(0, 0, b.getWidth(), b.getHeight()));
    }

    /** Average colour of the opaque pixels along the border of [r] (inside the image; white when there are none). */
    public static int edgeColor(@NonNull Bitmap b, @NonNull android.graphics.Rect r) {
        int x0 = Math.max(0, r.left), y0 = Math.max(0, r.top);
        int x1 = Math.min(b.getWidth(), r.right) - 1, y1 = Math.min(b.getHeight(), r.bottom) - 1;
        if (x1 < x0 || y1 < y0) return 0xFFFFFFFF;
        long red = 0, green = 0, blue = 0, n = 0;
        int step = Math.max(1, Math.min(x1 - x0, y1 - y0) / 48);
        for (int i = 0; i <= Math.max(x1 - x0, y1 - y0); i += step) {
            int x = Math.min(x0 + i, x1), y = Math.min(y0 + i, y1);
            int[][] pts = {{x, y0}, {x, y1}, {x0, y}, {x1, y}};
            for (int[] pt : pts) {
                int c = b.getPixel(pt[0], pt[1]);
                if ((c >>> 24) < 200) continue;
                red += (c >> 16) & 0xFF;
                green += (c >> 8) & 0xFF;
                blue += c & 0xFF;
                n++;
            }
        }
        if (n == 0) return 0xFFFFFFFF;
        return 0xFF000000 | (int) (red / n) << 16 | (int) (green / n) << 8 | (int) (blue / n);
    }

    /** ARGB render: mono == null gives the plate, otherwise the glyph. */
    @Nullable
    public static Bitmap render(@NonNull Context ctx, @Nullable Drawable mono, int size) {
        if (size <= 0) return null;
        Drawable[] layers = layers(mono);
        Drawable fg = layers[0];
        Drawable bg = layers[1];
        Drawable d = buildFramework(ctx, fg, bg);
        if (d != null) {
            d.setBounds(0, 0, size, size);
            return drawLikeLauncher(d, size);
        }
        if (mono == null) {
            // System icon mask (AdaptiveIconDrawable paints its layer black first, fine for a solid plate).
            Drawable plate = new AdaptiveIconDrawable(bg, fg);
            plate.setBounds(0, 0, size, size);
            return drawLikeLauncher(plate, size);
        }
        // Glyph straight onto the canvas: through AdaptiveIconDrawable it would sit on an opaque black layer.
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        int s = Math.round(size * fallbackGlyphScale);
        int o = (size - s) / 2;
        fg.setBounds(o, o, o + s, o + s);
        fg.draw(new Canvas(out));
        return out;
    }

    /**
     * How large the framework draws a glyph compared with a plain adaptive layout (1 = same), measured with a
     * centred square covering a quarter of the 108 dp canvas. Launcher side; 0 if it can't be measured.
     */
    public static float measureGlyphScale(@NonNull Context ctx, int size) {
        Bitmap b = render(ctx, new InsetDrawable(new ColorDrawable(0xFFFFFFFF), 0.375f), size);
        if (b == null) return 0f;
        // (Its edges fall between pixels: each counts by how much of it is covered.)
        int covered = 0;
        int y = size / 2;
        for (int x = 0; x < size; x++) covered += b.getPixel(x, y) >>> 24;
        float expected = size * 0.25f * (1 + 2 * AdaptiveIconDrawable.getExtraInsetFraction());
        return covered / 255f / expected;
    }

    /** ALPHA_8 copy with rowBytes == width, which the launcher's icon cache relies on. */
    @Nullable
    public static Bitmap toAlpha8(@Nullable Bitmap argb) {
        if (argb == null) return null;
        Bitmap alpha = Bitmap.createBitmap(argb.getWidth(), argb.getHeight(), Bitmap.Config.ALPHA_8);
        drawAt(new Canvas(alpha), argb, 0, 0, null);
        return alpha;
    }

    /**
     * [b] with its top left corner at ([x], [y]), pixel for pixel. (Drawn at a point alone, a canvas scales a bitmap made
     * before the display size was changed, which keeps the density of then: a plate of a kept size came out shifted.)
     */
    public static void drawAt(@NonNull Canvas c, @NonNull Bitmap b, int x, int y, @Nullable android.graphics.Paint p) {
        c.drawBitmap(b, null, new android.graphics.Rect(x, y, x + b.getWidth(), y + b.getHeight()), p);
    }

    public static boolean persistable(@NonNull Bitmap mono) {
        return !mono.isRecycled() && mono.getConfig() == Bitmap.Config.ALPHA_8 && mono.getRowBytes() == mono.getWidth();
    }

    /**
     * The framework picks the icon outline by canvas: hardware and Picture recordings get the G2 mask, a plain
     * software canvas another one (since ColorOS 17.0.1 a rounded square). The launcher renders ART+ icons through
     * a Picture, so do the same to match their outline.
     */
    private static Bitmap drawLikeLauncher(Drawable d, int size) {
        Bitmap argb = fromPicture(record(d, size), size);
        if (argb != null) return argb;
        argb = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        d.draw(new Canvas(argb));
        return argb;
    }

    private static Picture record(Drawable d, int size) {
        Picture picture = new Picture();
        d.draw(picture.beginRecording(size, size));
        picture.endRecording();
        return picture;
    }

    /** GPU render of a recording, read back into a software ARGB bitmap; null if that fails. */
    private static Bitmap fromPicture(Picture picture, int size) {
        try {
            Bitmap hardware = Bitmap.createBitmap(picture);
            Bitmap argb = hardware.copy(Bitmap.Config.ARGB_8888, false);
            hardware.recycle();
            return argb;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Where ColorOS's framework classes are looked up: the launcher's own loader in its process (they are the system's there). */
    private static volatile ClassLoader frameworkCl = IconRender.class.getClassLoader();

    public static void setFrameworkLoader(@NonNull ClassLoader cl) {
        frameworkCl = cl;
    }

    // ColorOS' own icon builder: the same ART+ result the launcher gets has no public API.
    @SuppressLint("PrivateApi")
    private static Drawable buildFramework(Context ctx, Drawable fg, Drawable bg) {
        if (unavailable) return null;
        if (retryAt != 0 && android.os.SystemClock.uptimeMillis() < retryAt) {
            // The setup failed a moment ago for a passing reason: this render isn't the builder's, so it isn't kept.
            degraded.get()[0] = true;
            return null;
        }
        synchronized (BUILD_LOCK) {
            if (unavailable) return null;
            Object l;
            try {
                l = loader;
                if (l == null) {
                    Class<?> c = Class.forName("android.app.OplusUXIconLoaderImpl", true, frameworkCl);
                    l = c.getMethod("getLoader").invoke(null);
                    build = c.getMethod("buildAdaptiveIconDrawable", Resources.class, Drawable.class, Drawable.class,
                            Drawable.class, boolean.class, boolean.class);
                    loader = l;
                }
                if (!frameworkReady(ctx, l)) {
                    degraded.get()[0] = true;
                    return null;
                }
                if (!validated) {
                    // Outside the launcher (the settings app) the builder may hand back a drawable that draws nothing.
                    validated = true;
                    Drawable probe = (Drawable) build.invoke(l, ctx.getResources(), new ColorDrawable(0),
                            new ColorDrawable(0xFFFFFFFF), null, true, true);
                    probe.setBounds(0, 0, 96, 96);
                    if (coverage(drawLikeLauncher(probe, 96)) < 0.3f) {
                        unavailable = true;
                        return null;
                    }
                }
                if (retryAt != 0) {
                    retryAt = 0;
                    setupFailures = 0;
                }
            } catch (Throwable t) {
                if (permanent(t)) {
                    // The builder is missing here: plain adaptive icons from now on.
                    unavailable = true;
                    return null;
                }
                // Anything else may pass (the framework still starting, a call that failed once): tried again later,
                // and until then nothing rendered without it is kept (a plate of the wrong shape would be).
                validated = false;
                setupFailures = Math.min(setupFailures + 1, 6);
                retryAt = android.os.SystemClock.uptimeMillis() + retryDelay(setupFailures);
                degraded.get()[0] = true;
                return null;
            }
            try {
                Drawable d = (Drawable) build.invoke(l, ctx.getResources(), fg, bg, null, true, true);
                return d != null && enlarged(l) ? new InsetDrawable(d, (1 - PADDED) / 2) : d;
            } catch (Throwable t) {
                // This drawable only: it falls back, the builder stays in use for the others.
                return null;
            }
        }
    }

    /**
     * Whether [t], from the builder's setup, means it can never work in this process: its class or a method is missing
     * (or hidden), or it isn't what it was taken for. Anything else (a failure inside the framework's own code) may pass.
     */
    static boolean permanent(Throwable t) {
        // (A call through reflection wraps what its code threw: a class that code needs and can't find is as permanent.)
        Throwable c = t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
        return c instanceof ClassNotFoundException || c instanceof NoSuchMethodException || c instanceof LinkageError
                || c instanceof IllegalAccessException || c instanceof ClassCastException;
    }

    /** How long to wait before the [failures]th try of the setup: 1, 2, 4 … 32 s. */
    static long retryDelay(int failures) {
        return 1000L << Math.max(0, Math.min(failures, 6) - 1);
    }

    /** "framework" (ART+ builder), "adaptive" (plain AdaptiveIconDrawable) or "untested". */
    @NonNull
    public static String renderer() {
        return unavailable ? "adaptive" : validated ? "framework" : "untested";
    }

    /** Share of clearly visible pixels (alpha &gt; 128), sampled on a grid. */
    public static float coverage(@Nullable Bitmap b) {
        if (b == null) return 0f;
        Bitmap s = b.getConfig() == Bitmap.Config.HARDWARE ? b.copy(Bitmap.Config.ARGB_8888, false) : b;
        int w = s.getWidth(), h = s.getHeight();
        int step = Math.max(1, Math.min(w, h) / 48);
        int on = 0, all = 0;
        for (int y = step / 2; y < h; y += step) {
            for (int x = step / 2; x < w; x += step) {
                all++;
                if ((s.getPixel(x, y) >>> 24) > 128) on++;
            }
        }
        return all == 0 ? 0f : on / (float) all;
    }

    /** The part of its canvas a picture of ColorOS's Material icon style covers. */
    private static final float PADDED = 0.875f;

    /**
     * Whether the builder draws everything 1 / {@link #PADDED} as large: in the Material icon style ColorOS's own
     * pictures come with a margin, which this fills. A plate would reach past the bitmap and lose its corners.
     */
    private static boolean enlarged(Object loader) {
        try {
            java.lang.reflect.Field f = loader.getClass().getDeclaredField("mSupportMaterialThemeNoPadding");
            f.setAccessible(true);
            return f.getBoolean(loader);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /**
     * buildAdaptiveIconDrawable copies the shape path from the framework's icon config with a native call that
     * crashes (SIGSEGV) if the config was never parsed, which happens when the launcher starts purely from its
     * icon cache. Parse it first by loading one icon through PackageManager; skip if still not ready.
     */
    private static boolean frameworkReady(Context ctx, Object loader) {
        if (configParsed) return true;
        if (configReady(loader)) return configParsed = true;
        try {
            ctx.getPackageManager().getApplicationIcon(ctx.getPackageName());
        } catch (Throwable ignored) {
        }
        return configParsed = configReady(loader);
    }

    private static boolean configReady(Object loader) {
        try {
            Object cfg = loader.getClass().getMethod("getIconConfig").invoke(loader);
            if (cfg == null) return false;
            Class<?> c = cfg.getClass();
            return !(Boolean) c.getMethod("isEmpty").invoke(cfg) && c.getMethod("getShapePath").invoke(cfg) != null
                    && (Integer) c.getMethod("getIconSize").invoke(cfg) > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Plate + glyph tinted with the given colours, as the launcher draws a themed icon. */
    @NonNull
    public static Bitmap compose(@NonNull Bitmap plate, @Nullable Bitmap glyph, int bg, int fg) {
        int w = plate.getWidth();
        int h = plate.getHeight();
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG
                | android.graphics.Paint.ANTI_ALIAS_FLAG);
        android.graphics.Rect dst = new android.graphics.Rect(0, 0, w, h);
        p.setColorFilter(new BlendModeColorFilter(bg, BlendMode.SRC_IN));
        c.drawBitmap(plate, null, dst, p);
        if (glyph != null) {
            // OplusThemedIconDrawable draws the glyph with SRC_ATOP, i.e. only inside the plate.
            p.setColorFilter(new BlendModeColorFilter(fg, BlendMode.SRC_IN));
            p.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP));
            c.drawBitmap(glyph, null, dst, p);
        }
        return out;
    }
}
