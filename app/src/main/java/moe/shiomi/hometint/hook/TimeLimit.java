// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * ColorOS: an app whose time for the day is used up. The launcher shows it grey, in a drawable of its own that has the
 * icon's colour picture, on the home screen too: there it becomes the Monet icon, grey as before.
 */
final class TimeLimit {
    private TimeLimit() {}

    static void install(Hooks.Plan plan, Class<?> view, Class<?> item, Class<?> preview, Class<?> workspaceItem, ClassLoader cl) {
        Hooks.optional(plan, Ref.declared(view, "applyLimitedState", item), chain -> {
            Object r = chain.proceed();
            Object of = chain.getThisObject();
            shown(of, chain.getArg(0), Hooks.isHomeIcon(of, chain.getArg(0)), ((View) of).getContext());
            return r;
        }, "OplusBubbleTextView.applyLimitedState");
        Hooks.optional(plan, Ref.declared(preview, "setDrawable",
                Ref.find("com.android.launcher3.folder.PreviewItemDrawingParams", cl), workspaceItem, boolean.class), chain -> {
            Object r = chain.proceed();
            Object icon = Ref.get(chain.getThisObject(), "mIcon");
            if (Ref.get(chain.getArg(0), "drawable") instanceof Drawable d && icon instanceof View folder) {
                monet(d, chain.getArg(1), Hooks.containerIsHome(icon), folder.getContext());
            }
            return r;
        }, "PreviewItemManager.setDrawable");
    }

    /** Icon view [view], on the home screen ([home]) or elsewhere, has just been given [item]'s icon. */
    static void shown(Object view, Object item, boolean home, Context ctx) {
        if (Ref.get(view, "mIcon") instanceof Drawable d) monet(d, item, home, ctx);
    }

    /** [d], shown for [item], when it isn't the Monet icon the item is to have here but one with its colour picture: gets the Monet icon's. */
    private static void monet(Drawable d, Object item, boolean home, Context ctx) {
        if (!home || Hooks.isThemed(d)) return;
        try {
            Object info = Ref.get(item, "bitmap");
            Object picture = Ref.get(d, "mBitmap");
            if (picture == null || info == null || picture != Ref.get(info, "icon") || !Hooks.usualSize(item) || !Hooks.monetItem(item, info)) return;
            Object monet = Hooks.monetPicture(info, ctx);
            if (monet != null && Ref.set(d, "mBitmap", monet)) d.invalidateSelf();
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.debug("an app whose time is up stays in colours: " + e);
        }
    }
}
