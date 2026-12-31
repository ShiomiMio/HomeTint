// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

/**
 * What goes behind the clear parts of a picture that is cut to a shape squarer than its own: each clear point takes the
 * colours of the picture's edge beside and above or below it, so a plate with a colour gradient goes on into the corners
 * without a seam. Where the edge has several colours (a colour wheel) those would be stripes: each goes on outwards from
 * the middle instead. A motley edge (a photo's), or one of a picture that is no plate, gives one colour, its average.
 */
final class EdgeFill {
    private EdgeFill() {}

    /** Alpha from which a point is the picture's own. */
    private static final int OPAQUE = 250;
    /** How far a colour channel may change from one point of the edge to the next. */
    private static final int JUMP = 24;
    /** How far inside the edge its colour is read: the outermost points are mixed with what was behind them. */
    private static final int INSIDE = 1;
    /** A part of the picture's side, over which on both sides the colours along the edge are evened out: one point's noise would be a stripe. */
    private static final int EVENED = 32;
    /** An edge that changes colour at more than one in so many of its points is motley. */
    private static final int MOTLEY = 10;
    /** The part of the edge on either side of a point that says which colour is there: what is narrower is left out. */
    private static final int NARROW = 48;
    /** How far a plate reaches from its middle on every side at least, as a share of its own. (A circle: a half.) */
    private static final double PLATE = 0.45;

    /** The opaque colours to draw behind picture [px] ([w] × [h], ARGB, not premultiplied); [average] is its edge's. */
    static int[] behind(int[] px, int w, int h, int average) {
        int[] out = new int[px.length];
        java.util.Arrays.fill(out, average | 0xFF000000);
        int[] left = new int[h], right = new int[h], top = new int[w], bottom = new int[w];
        java.util.Arrays.fill(left, w);
        java.util.Arrays.fill(right, -1);
        java.util.Arrays.fill(top, h);
        java.util.Arrays.fill(bottom, -1);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if ((px[y * w + x] >>> 24) < OPAQUE) continue;
            if (x < left[y]) left[y] = x;
            right[y] = x;
            if (y < top[x]) top[x] = y;
            bottom[x] = y;
        }
        if (!even(px, w, left, right, true) || !even(px, w, top, bottom, false)) {
            outwards(px, w, h, left, right, top, bottom, out);
            return out;
        }
        int[] lefts = along(px, w, left, right, true, true), rights = along(px, w, left, right, true, false);
        int[] tops = along(px, w, top, bottom, false, true), bottoms = along(px, w, top, bottom, false, false);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int beside = left[y] > right[y] ? -1 : x < left[y] ? left[y] : x > right[y] ? right[y] : -1;
            int along = top[x] > bottom[x] ? -1 : y < top[x] ? top[x] : y > bottom[x] ? bottom[x] : -1;
            if (beside < 0 && along < 0) continue;
            int i = y * w + x;
            int row = x < left[y] ? lefts[y] : rights[y], column = y < top[x] ? tops[x] : bottoms[x];
            if (along < 0) out[i] = row;
            else if (beside < 0) out[i] = column;
            else out[i] = mix(row, Math.abs(x - beside), column, Math.abs(y - along));
        }
        return out;
    }

    /** [out]: what is clear outside of the picture takes the colour of its edge towards the middle; nothing where that is motley, or for no plate. */
    private static void outwards(int[] px, int w, int h, int[] left, int[] right, int[] top, int[] bottom, int[] out) {
        int x0 = w, x1 = -1, y0 = -1, y1 = -1;
        for (int y = 0; y < h; y++) {
            if (left[y] > right[y]) continue;
            if (y0 < 0) y0 = y;
            y1 = y;
            x0 = Math.min(x0, left[y]);
            x1 = Math.max(x1, right[y]);
        }
        if (x1 < 0) return;
        double cx = (x0 + x1) / 2.0, cy = (y0 + y1) / 2.0;
        int n = 2 * (w + h), jumps = 0;
        int[] ring = new int[n];
        for (int k = 0; k < n; k++) {
            double t = 2 * Math.PI * k / n, dx = Math.cos(t), dy = Math.sin(t);
            // (From outside inwards to the first point that is the picture's own.)
            double r = Math.min(dx == 0 ? w : (dx > 0 ? w - 1 - cx : cx) / Math.abs(dx), dy == 0 ? h : (dy > 0 ? h - 1 - cy : cy) / Math.abs(dy));
            while (r >= 0 && (at(px, w, h, cx + r * dx, cy + r * dy) >>> 24) < OPAQUE) r--;
            // (No plate: a triangle or a pinwheel would run into what is behind it, its own colours.)
            if (r < PLATE * Math.min(x1 - x0, y1 - y0)) return;
            int inside = at(px, w, h, cx + (r - INSIDE) * dx, cy + (r - INSIDE) * dy);
            ring[k] = (inside >>> 24) < OPAQUE ? at(px, w, h, cx + r * dx, cy + r * dy) : inside;
        }
        for (int k = 0; k < n; k++) if (jump(ring[k], ring[(k + 1) % n])) jumps++;
        if (jumps > n / MOTLEY) return;
        ring = broad(ring);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if (x >= left[y] && x <= right[y] && y >= top[x] && y <= bottom[x]) continue;
            double t = Math.atan2(y - cy, x - cx) / (2 * Math.PI) * n;
            int k = (int) Math.floor(t), part = (int) ((t - k) * 256);
            out[y * w + x] = mix(ring[Math.floorMod(k, n)], part, ring[Math.floorMod(k + 1, n)], 256 - part);
        }
    }

    /** [ring] without what is narrow on it (a line that ends at the edge would go on as one): of the points around each, the middle one by lightness. */
    private static int[] broad(int[] ring) {
        int n = ring.length, half = n / NARROW;
        int[] out = new int[n], near = new int[half * 2 + 1];
        int count = 0;
        for (int k = -half; k < half; k++) put(near, count++, ring[Math.floorMod(k, n)]);
        for (int k = 0; k < n; k++) {
            put(near, count, ring[(k + half) % n]);
            out[k] = near[half];
            int gone = ring[Math.floorMod(k - half, n)], i = 0;
            while (near[i] != gone) i++;
            System.arraycopy(near, i + 1, near, i, count - i);
        }
        return out;
    }

    /** Puts [c] where its lightness belongs among the first [count] of [sorted]. */
    private static void put(int[] sorted, int count, int c) {
        int i = count;
        for (int l = light(c); i > 0 && light(sorted[i - 1]) > l; i--) sorted[i] = sorted[i - 1];
        sorted[i] = c;
    }

    private static int light(int c) {
        return (c >> 16 & 0xFF) * 2 + (c >> 8 & 0xFF) * 5 + (c & 0xFF);
    }

    private static int at(int[] px, int w, int h, double x, double y) {
        int i = (int) Math.round(x), j = (int) Math.round(y);
        return i < 0 || j < 0 || i >= w || j >= h ? 0 : px[j * w + i];
    }

    /** The colours along one side of the picture, line by line: at the [first] or the last point of each, evened out. */
    private static int[] along(int[] px, int w, int[] first, int[] last, boolean rows, boolean atFirst) {
        int n = first.length, from = 0, to = n - 1;
        while (from < n && first[from] > last[from]) from++;
        while (to >= from && first[to] > last[to]) to--;
        int[] out = new int[n];
        for (int k = from; k <= to; k++) {
            // (As many lines on either side: a gradient keeps its colour.)
            int reach = Math.min(n / EVENED, Math.min(k - from, to - k));
            int red = 0, green = 0, blue = 0, count = 0;
            for (int j = k - reach; j <= k + reach; j++) {
                if (first[j] > last[j]) continue;
                int at = atFirst ? Math.min(first[j] + INSIDE, last[j]) : Math.max(last[j] - INSIDE, first[j]);
                int c = rows ? px[j * w + at] : px[at * w + j];
                red += c >> 16 & 0xFF;
                green += c >> 8 & 0xFF;
                blue += c & 0xFF;
                count++;
            }
            if (count > 0) out[k] = 0xFF000000 | (red + count / 2) / count << 16 | (green + count / 2) / count << 8 | (blue + count / 2) / count;
        }
        return out;
    }

    /** Whether the edge's points, line after line, change colour little by little on both sides. */
    private static boolean even(int[] px, int w, int[] first, int[] last, boolean rows) {
        for (int[] side : new int[][]{first, last}) {
            int before = 0;
            boolean any = false;
            for (int k = 0; k < side.length; k++) {
                if (first[k] > last[k]) continue;
                int c = rows ? px[k * w + side[k]] : px[side[k] * w + k];
                if (any && jump(c, before)) return false;
                before = c;
                any = true;
            }
        }
        return true;
    }

    private static boolean jump(int a, int b) {
        return far(a, b, 16) || far(a, b, 8) || far(a, b, 0);
    }

    private static boolean far(int a, int b, int shift) {
        return Math.abs((a >> shift & 0xFF) - (b >> shift & 0xFF)) > JUMP;
    }

    /** [a] and [b], each the more the nearer it is ([da], [db]: how far). */
    private static int mix(int a, int da, int b, int db) {
        int n = da + db, out = 0xFF000000;
        for (int s = 0; s <= 16; s += 8) out |= ((a >> s & 0xFF) * db + (b >> s & 0xFF) * da + n / 2) / n << s;
        return out;
    }
}
