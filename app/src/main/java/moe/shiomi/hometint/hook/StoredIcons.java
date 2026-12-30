// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.ShortcutInfo;
import android.os.UserHandle;
import android.os.UserManager;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ColorOS, Launcher3: the icons the launcher keeps in its cache, before it loads its home screen again after a change.
 * It shows what it kept first, then makes every icon that changed, and only when the last one is done puts them all on
 * the screen: with a few hundred apps the former icons stay for seconds. Icons it no longer has are made while it
 * loads, those of the page in front first.
 */
final class StoredIcons {
    private StoredIcons() {}

    /** Each app's icon state as the launcher was last told it. */
    private static final Map<String, String> told = new ConcurrentHashMap<>();

    static void told(String pkg, String state) {
        told.put(pkg, state);
    }

    static Map<String, String> told() {
        return told;
    }

    /**
     * Before the home screen is loaded again, on the thread of [cache], the launcher's icon cache: it forgets the icons
     * of the apps whose state is another one now. While the launcher is in front, only of those with a shortcut pinned
     * to the home screen, as its pages are empty until their icons are made: the launcher copies the small app icon on
     * a shortcut from the cache as it loads, before it looks for icons that changed, and doesn't look at it again.
     */
    static void forget(Context ctx, Object cache) {
        try {
            Method byName = Ref.method(cache.getClass(), "removeIconsForPkg", String.class, UserHandle.class);
            Method byUser = byName != null ? null : Ref.method(cache.getClass(), "removeIconsForPkg", UserHandle.class, String.class);
            UserManager users = ctx.getSystemService(UserManager.class);
            LauncherApps apps = ctx.getSystemService(LauncherApps.class);
            if (byName == null && byUser == null || users == null || apps == null) return;
            boolean front = inFront();
            for (UserHandle user : users.getUserProfiles()) {
                Set<String> of = new TreeSet<>();
                if (!front) for (LauncherActivityInfo a : apps.getActivityList(null, user)) of.add(a.getComponentName().getPackageName());
                // (A locked one's shortcuts can't be asked for.)
                if (users.isUserUnlocked(user)) {
                    List<ShortcutInfo> pinned = apps.getShortcuts(new LauncherApps.ShortcutQuery()
                            .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED), user);
                    if (pinned != null) for (ShortcutInfo s : pinned) of.add(s.getPackage());
                }
                for (String pkg : of) {
                    if (LiveConfig.forPackage(pkg).equals(told.get(pkg))) continue;
                    if (byName != null) byName.invoke(cache, pkg, user);
                    else byUser.invoke(cache, user, pkg);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("icons that changed follow later, those on shortcuts after the launcher restarts: " + e);
        }
    }

    /** True while the launcher is what the user looks at. (Its Recents service alone makes it a foreground service.) */
    private static boolean inFront() {
        ActivityManager.RunningAppProcessInfo me = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(me);
        return me.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
    }
}
