// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Draws an icon the way stock Android does: an adaptive icon as its background and foreground layers inside the
 * icon mask, without the vendor's own draw() (HyperOS adds a 20 % black outline along the mask edge there).
 */
public final class AdaptiveDraw {
    private AdaptiveDraw() {}

    /** [d] into the square (0, 0, [size], [size]) of [canvas]; [layer] is a [size]-square scratch bitmap, or null. */
    public static void draw(@NonNull Drawable d, @NonNull Canvas canvas, int size, @Nullable Bitmap layer) {
        d.setBounds(0, 0, size, size);
        if (!(d instanceof AdaptiveIconDrawable)) {
            d.draw(canvas);
            return;
        }
        AdaptiveIconDrawable a = (AdaptiveIconDrawable) d;
        Bitmap b = layer != null && layer.getWidth() == size && layer.getHeight() == size && layer.isMutable()
                ? layer : Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        // (Black under the layers, as AdaptiveIconDrawable draws them.)
        b.eraseColor(Color.BLACK);
        Canvas c = new Canvas(b);
        Drawable bg = a.getBackground();
        Drawable fg = a.getForeground();
        if (bg != null) bg.draw(c);
        if (fg != null) fg.draw(c);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        p.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        canvas.drawPath(a.getIconMask(), p);
    }
}
