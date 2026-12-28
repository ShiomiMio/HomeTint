// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * ColorOS: new icons in the app list. The list isn't drawn again when the launcher hands it the same apps with other
 * pictures: it only compares whether each app has one, and the items it shows are the apps themselves, changed in place.
 * It is told which pictures changed the way the launcher tells it when an app was updated.
 */
final class AppListIcons {
    private AppListIcons() {}

    /** An app's picture as an app list was given it: its BitmapInfo, that one's bitmap, and whether it is a live icon's. */
    static final class Shown {
        final Object info;
        private final Object icon;
        private final boolean live;

        Shown(Object info, Object icon, boolean live) {
            this.info = info;
            this.icon = icon;
            this.live = live;
        }

        /** (A live clock's or calendar's picture is a new one each time it is loaded, and it draws itself.) */
        boolean replacedBy(Shown now) {
            return icon != now.icon && !(live && now.live);
        }
    }

    /** By app list (the launcher's store for one), then app and user: what it was given last. UI thread only. */
    private static final Map<Object, Map<List<Object>, Shown>> lists = new WeakHashMap<>();
    private static boolean failed;

    static void install(Hooks.Plan plan, ClassLoader cl) {
        Class<?> store = Ref.find("com.android.launcher3.allapps.OplusAllAppsStore", cl);
        Class<?> apps = Ref.find("[Lcom.android.launcher3.model.data.AppInfo;", cl);
        if (Ref.method(store, "notifyPackageIconChanged", HashMap.class) == null) {
            ModuleMain.log("skip app list icons: not in this launcher version");
            return;
        }
        Hooks.optional(plan, Ref.declared(store, "setApps", apps, int.class, int.class, int.class), chain -> {
            tell(chain.getThisObject(), (Object[]) chain.getArg(0));
            return chain.proceed();
        }, "OplusAllAppsStore.setApps");
    }

    /** App list [store] is about to get [apps]: it hears which of them have another picture than last time. */
    private static void tell(Object store, Object[] apps) {
        if (failed) return;
        try {
            Map<List<Object>, Shown> before = lists.get(store);
            Map<List<Object>, Shown> now = new HashMap<>(apps.length * 2);
            // The old pictures, which the items shown keep until the list is drawn again: so the new ones differ from them.
            HashMap<Object, Object> old = new HashMap<>();
            for (Object app : apps) {
                Object component = Ref.get(app, "componentName");
                Object user = Ref.get(app, "user");
                Object info = Ref.get(app, "bitmap");
                if (component == null || user == null || info == null) continue;
                List<Object> key = List.of(component, user);
                Shown last = before == null ? null : before.get(key);
                // (Not loaded yet, or let go of: the launcher itself notices when it is there.)
                Shown shown = Boolean.TRUE.equals(Ref.call(info, "isLowRes")) ? last
                        : new Shown(info, Ref.get(info, "icon"), Hooks.hasLiveIcon(app));
                if (shown == null) continue;
                now.put(key, shown);
                if (last != null && last.replacedBy(shown)) old.put(app, last.info);
            }
            lists.put(store, now);
            if (!old.isEmpty()) Ref.method(store.getClass(), "notifyPackageIconChanged", HashMap.class).invoke(store, old);
        } catch (ReflectiveOperationException | RuntimeException e) {
            failed = true;
            lists.clear();
            ModuleMain.log("the app list may keep old icons until the launcher restarts: " + e);
        }
    }
}
