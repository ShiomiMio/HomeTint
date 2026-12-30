// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.os.UserHandle;
import java.util.List;

/**
 * ColorOS: the icon over each app's widgets in the widget list, and the one on a shortcut made for an app as a whole. The
 * launcher asks for these by package, and keeps them apart from the icons of the app list: a library's colour icon is
 * put on what it hands out, not on what it keeps, so the list always shows the library in use.
 */
final class WidgetHeadings {
    private WidgetHeadings() {}

    static void install(Hooks.Plan plan, ClassLoader cl) {
        Class<?> heading = Ref.find("com.android.launcher3.model.data.PackageItemInfo", cl);
        if (heading == null) return;
        Hooks.optional(plan, Ref.declared(Ref.find("com.android.launcher3.icons.IconCache", cl), "getTitleAndIconForApp", heading), chain -> {
            Object r = chain.proceed();
            Object item = chain.getArg(0);
            // (A group of widgets that isn't one app's has a picture of its own.)
            if (Ref.getInt(item, "widgetCategory", -1) == -1 && Ref.get(item, "packageName") instanceof String pkg
                    && LiveConfig.anyColorPicture(pkg) && Ref.get(item, "user") instanceof UserHandle user
                    && Ref.get(chain.getThisObject(), "mContext") instanceof Context ctx) icon(ctx, item, pkg, user);
            return r;
        }, "IconCache.getTitleAndIconForApp");
    }

    private static void icon(Context ctx, Object item, String pkg, UserHandle user) {
        try {
            LauncherApps apps = ctx.getSystemService(LauncherApps.class);
            List<LauncherActivityInfo> all = apps == null ? List.of() : apps.getActivityList(pkg, user);
            Object info = all.isEmpty() ? null : Ref.get(item, "bitmap");
            Object own = info == null ? null : ColorLayer.copy(ctx, all.get(0).getComponentName(), info);
            if (own != null) Ref.set(item, "bitmap", own);
        } catch (Exception e) {
            ModuleMain.debug("colour icon over the widgets of " + pkg + " left out: " + e);
        }
    }
}
