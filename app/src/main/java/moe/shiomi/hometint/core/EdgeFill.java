// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

/**
 * What goes behind the clear parts of a picture that is cut to a shape squarer than its own: each clear point takes the
 * colours of the picture's edge beside and above or below it, so a plate with a colour gradient goes on into the corners
 * without a seam. A picture whose edge has several colours (a colour wheel) takes one colour, their average: carried on,
 * they would be stripes.
 */
final class EdgeFill {
    private EdgeFill() {}

    /** Alpha from which a point is the picture's own. */
    private static final int OPAQUE = 250;
    /** How far a colour channel may change from one point of the edge to the next. */
    private static final int JUMP = 24;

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
        if (!even(px, w, left, right, true) || !even(px, w, top, bottom, false)) return out;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int beside = left[y] > right[y] ? -1 : x < left[y] ? left[y] : x > right[y] ? right[y] : -1;
            int along = top[x] > bottom[x] ? -1 : y < top[x] ? top[x] : y > bottom[x] ? bottom[x] : -1;
            if (beside < 0 && along < 0) continue;
            int i = y * w + x;
            if (along < 0) out[i] = px[y * w + beside] | 0xFF000000;
            else if (beside < 0) out[i] = px[along * w + x] | 0xFF000000;
            else out[i] = mix(px[y * w + beside], Math.abs(x - beside), px[along * w + x], Math.abs(y - along));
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
                if (any && (far(c, before, 16) || far(c, before, 8) || far(c, before, 0))) return false;
                before = c;
                any = true;
            }
        }
        return true;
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
