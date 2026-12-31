// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Process;
import android.os.UserHandle;
import android.view.View;
import io.github.libxposed.api.XposedInterface;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * One UI: where it doesn't take an app's icon from its icon store (PackLaunchers), but from the package manager: the
 * list of widgets, the pages that pick apps (to hide, for a folder), the row of apps on Alt+Tab, an app shrinking to a
 * picture in the picture; and app pairs, whose picture it makes once, with a clock in it.
 */
final class OneUiIcons {
    private OneUiIcons() {}

    static void install(XposedInterface x, ClassLoader cl) {
        each("the list of widgets", () -> widgetList(x, cl));
        each("the pages that pick apps", () -> picker(x, cl));
        each("the row of apps on Alt+Tab", () -> switcher(x, cl));
        each("app pairs", () -> pairs(x, cl));
    }

    private interface Part {
        /** Whether what it hooks is there. */
        boolean hook() throws ReflectiveOperationException;
    }

    private static void each(String where, Part part) {
        try {
            if (part.hook()) return;
            ModuleMain.log(where + ": icons as they are, not found in this version");
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log(where + ": icons as they are: " + e);
        }
    }

    /**
     * The list of widgets has the icons of the store, but for Samsung's clock and calendar, and for an app with more than
     * one activity in the launcher, or with a copy in another profile: there it is the app's, not the activity's. (It adds
     * the profile's badge itself.)
     */
    private static boolean widgetList(XposedInterface x, ClassLoader cl) {
        Class<?> key = Ref.find("com.honeyspace.sdk.source.entity.ComponentKey", cl);
        Method live = Ref.declared(Ref.find("com.honeyspace.ui.common.widget.WidgetProviderUtils", cl), "getLiveIcon", key);
        Method pkg = Ref.method(key, "getPackageName");
        Method user = Ref.method(key, "getUser");
        if (live == null || pkg == null || user == null) return false;
        x.hook(live).intercept(chain -> {
            Object own = chain.proceed();
            try {
                String app = (String) pkg.invoke(chain.getArg(0));
                if (own == null && activities(app) == 1) return null;
                Drawable d = PackLaunchers.instead(app, "", (UserHandle) user.invoke(chain.getArg(0)), (Drawable) own, false);
                return d != null ? d : own;
            } catch (ReflectiveOperationException | RuntimeException e) {
                ModuleMain.log("icon in the widget list left as it is: " + e);
                return own;
            }
        });
        return true;
    }

    /** How many entries app [pkg] has in the launcher, over all profiles. */
    private static int activities(String pkg) {
        Context ctx = StatusReport.application();
        LauncherApps apps = ctx == null ? null : ctx.getSystemService(LauncherApps.class);
        int n = 0;
        if (apps != null) for (UserHandle user : apps.getProfiles()) n += apps.getActivityList(pkg, user).size();
        return n;
    }

    /** Samsung's page to pick apps on, in the launcher's settings (hidden apps) and a folder's "+". */
    private static boolean picker(XposedInterface x, ClassLoader cl) {
        Class<?> app = Ref.find("androidx.picker.model.AppInfo", cl);
        Method make = Ref.declared(Ref.find("androidx.picker.loader.DataLoaderImpl", cl), "createAppIcon", app);
        Method pkg = Ref.method(app, "getPackageName");
        Method cls = Ref.method(app, "getActivityName");
        Method user = Ref.method(app, "getUser");
        if (make == null || pkg == null || cls == null || user == null) return false;
        x.hook(make).intercept(chain -> {
            Object own = chain.proceed();
            if (!(own instanceof Drawable icon)) return own;
            try {
                Object of = chain.getArg(0);
                Drawable d = PackLaunchers.instead((String) pkg.invoke(of), (String) cls.invoke(of), user((Integer) user.invoke(of)), icon, true);
                return d == null ? own : sized(d, icon);
            } catch (ReflectiveOperationException | RuntimeException e) {
                ModuleMain.log("icon on a page to pick apps left as it is: " + e);
                return own;
            }
        });
        return true;
    }

    private static boolean switcher(XposedInterface x, ClassLoader cl) {
        Class<?> tasks = Ref.find("com.honeyspace.common.reflection.RunningTaskInfoExtensionKt", cl);
        Method icon = Ref.declared(tasks, "getDrawable", ActivityManager.RunningTaskInfo.class, Context.class);
        Method user = Ref.declared(tasks, "getUserId", ActivityManager.RunningTaskInfo.class);
        if (icon == null || user == null) return false;
        x.hook(icon).intercept(chain -> {
            Object own = chain.proceed();
            ActivityManager.RunningTaskInfo task = (ActivityManager.RunningTaskInfo) chain.getArg(0);
            ComponentName cn = task.baseIntent.getComponent();
            if (!(own instanceof Drawable shown) || cn == null) return own;
            try {
                Drawable d = PackLaunchers.instead(cn.getPackageName(), cn.getClassName(), user((Integer) user.invoke(null, task)), shown, true);
                return d == null ? own : sized(d, shown);
            } catch (ReflectiveOperationException | RuntimeException e) {
                ModuleMain.log("icon on Alt+Tab left as it is: " + e);
                return own;
            }
        });
        return true;
    }

    /** The profile of number [id]: that is what a UserHandle's hash code is. */
    private static UserHandle user(int id) {
        Context ctx = StatusReport.application();
        LauncherApps apps = ctx == null ? null : ctx.getSystemService(LauncherApps.class);
        if (apps != null) for (UserHandle user : apps.getProfiles()) if (user.hashCode() == id) return user;
        return Process.myUserHandle();
    }

    /** [d] as a picture of [own]'s size. */
    private static Drawable sized(Drawable d, Drawable own) {
        Context ctx = StatusReport.application();
        int side = own.getIntrinsicWidth();
        if (ctx == null || side <= 0) return d;
        Bitmap b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, side, side);
        d.draw(new Canvas(b));
        return new BitmapDrawable(ctx.getResources(), b);
    }

    // ---------------------------------------------------------------------------------------------------- App pairs

    /** What makes the pictures of the app pairs on screen. */
    private static final List<WeakReference<Object>> pairs = new ArrayList<>();
    private static Class<?> pairItem;
    private static Method pairOf;
    private static Method setPairOf;
    private static Method pairChildren;
    private static Method pairAgain;

    private static boolean pairs(XposedInterface x, ClassLoader cl) {
        Class<?> pair = Ref.find("com.honeyspace.sdk.source.entity.PairAppsItem", cl);
        Class<?> supplier = Ref.find("com.honeyspace.ui.common.iconview.PairAppsIconSupplier", cl);
        Constructor<?> made = null;
        int recents = -1;
        int screen = -1;
        if (supplier != null && pair != null) for (Constructor<?> c : supplier.getDeclaredConstructors()) {
            List<Class<?>> types = List.of(c.getParameterTypes());
            // (The other ones: with defaults, which call this one, and for a picture of two given icons.)
            if (!c.isSynthetic() && types.contains(pair)) {
                made = c;
                recents = types.indexOf(boolean.class);
                screen = types.indexOf(View.class);
            }
        }
        Class<?> child = Ref.find("com.honeyspace.sdk.source.entity.PairAppsItem$PairAppChildren", cl);
        pairChildren = Ref.method(pair, "getChildren");
        pairOf = Ref.method(child, "getComponentKey");
        pairAgain = Ref.method(supplier, "updateIcon");
        if (made == null || recents < 0 || pairChildren == null || pairOf == null || pairAgain == null) return false;
        java.lang.reflect.Field item = Ref.field(supplier, "pairAppsItem");
        if (item == null) return false;
        setPairOf = Ref.method(child, "setComponentKey", pairOf.getReturnType());
        int at = recents;
        int on = screen;
        int of = List.of(made.getParameterTypes()).indexOf(pair);
        pairItem = pair;
        x.hook(made).intercept(chain -> {
            // (Not one for recents, whose picture is of now.)
            if (Boolean.TRUE.equals(chain.getArg(at))) return chain.proceed();
            OneUiHome.pair(chain.getArg(of));
            Object r = chain.proceed();
            PackClocks.keep(pairs, chain.getThisObject());
            if (on >= 0 && chain.getArg(on) instanceof View v) OneUiHome.pair(chain.getArg(of), v, chain.getThisObject());
            return r;
        });
        return true;
    }

    static boolean isPair(Object item) {
        return pairItem != null && pairItem.isInstance(item);
    }

    /** The apps of app pair [item], each with a component key. */
    static List<?> apps(Object item) throws ReflectiveOperationException {
        return pairChildren.invoke(item) instanceof List<?> children ? List.copyOf(children) : List.of();
    }

    static Object keyOf(Object app) throws ReflectiveOperationException {
        return pairOf.invoke(app);
    }

    /** [app] of an app pair gets [key]; whether it can. */
    static boolean setKey(Object app, Object key) throws ReflectiveOperationException {
        if (setPairOf == null) return false;
        setPairOf.invoke(app, key);
        return true;
    }

    /** The app pair of [supplier] makes its picture again. */
    static void again(Object supplier) throws ReflectiveOperationException {
        pairAgain.invoke(supplier);
    }

    /** The app pairs with a clock in them ([clock]: whether a component key of One UI's is one) make their picture again. */
    static void drawPairs(Clock clock) throws ReflectiveOperationException {
        for (Object supplier : PackClocks.kept(pairs)) {
            Object item = Ref.get(supplier, "pairAppsItem");
            if (item == null) continue;
            for (Object app : apps(item)) {
                if (!clock.is(keyOf(app))) continue;
                again(supplier);
                break;
            }
        }
    }

    interface Clock {
        boolean is(Object key) throws ReflectiveOperationException;
    }
}
