// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import moe.shiomi.hometint.core.IconRender;

/** A colour icon that fills the launcher's icon shape: one cut to it, or any with the Fill setting (LiveConfig.fillShape). */
final class FilledIcon {
    private FilledIcon() {}

    /**
     * [picture] as an adaptive icon, which the launcher cuts to its shape, as the app shows it (IconRender.cutToShape,
     * fitOnPlate). [shaped], or on a plate of its own: its painted part fills the shape, over the colours along its edge. Any
     * other: on a white plate, scaled by its outline, its farthest point at 72 % of the shape's circle. [mono]: its
     * monochrome layer.
     */
    static Drawable of(Context ctx, Bitmap picture, boolean shaped, Drawable mono) {
        boolean plate = shaped || IconRender.isPlate(picture);
        float far = plate ? 0 : IconRender.farRadius(picture);
        if (far > 0) {
            // (In the 108 dp layer: the circle's radius is 36 dp, the picture's side W * 36 * 0.72 / far dp.)
            float side = picture.getWidth() * 36f * 0.72f / far;
            return adaptive(new ColorDrawable(Color.WHITE),
                    new InsetDrawable(new BitmapDrawable(ctx.getResources(), picture), (108f - side) / 2f / 108f), mono);
        }
        Rect c = plate ? ColorLayer.contentOf(picture) : null;
        Bitmap art = c == null ? picture : IconRender.whole(picture, c);
        // (Nothing painted: the picture in the circle the shapes share, on white.)
        float inset = c != null ? Launcher3Hooks.BLEED : Launcher3Hooks.OUTSIDE + (1 - 2 * Launcher3Hooks.OUTSIDE) * (1 - 0.7071f) / 2;
        return adaptive(new ColorDrawable(c != null ? IconRender.edgeColor(picture, c) : Color.WHITE),
                new InsetDrawable(new BitmapDrawable(ctx.getResources(), art), inset), mono);
    }

    /** (Before Android 13 icons have no monochrome layer.) */
    private static Drawable adaptive(Drawable back, Drawable front, Drawable mono) {
        return android.os.Build.VERSION.SDK_INT < 33 ? new AdaptiveIconDrawable(back, front) : new AdaptiveIconDrawable(back, front, mono);
    }
}
