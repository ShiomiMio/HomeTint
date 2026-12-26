// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.view.View;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * ColorOS draws the ring of an app that is being installed or updated as the cover of a plain icon drawable
 * (OplusFastBitmapDrawable). The launcher's themed drawable and a live clock aren't one, so a Monet icon showed no
 * progress. While it lasts, a home-screen icon is a still picture of its Monet icon, or of its clock; the live one is back
 * afterwards.
 */
final class InstallProgress {
    private InstallProgress() {}

    private static Class<?> cThemed;
    private static Class<?> cClock;
    private static Class<?> cItem;
    /** Makes the still picture's drawable; null in launchers without the ring, or once something failed: all is left as is. */
    private static volatile Constructor<?> plain;
    /** The app (package) being installed or updated whose home-screen icon is being made, null otherwise. */
    private static final ThreadLocal<String> making = new ThreadLocal<>();
    /** Icon views that show the progress of an app. */
    private static final Set<View> views = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /** [folderIcon]: PreviewItemManager's method that makes a preview icon (hooked, for its context). */
    static void install(Hooks.Plan plan, ClassLoader cl, Class<?> themed, Class<?> clock, Class<?> item, Class<?> workspaceItem,
            Method folderIcon) {
        cThemed = themed;
        cClock = clock;
        cItem = item;
        Class<?> ring = Ref.find("com.android.launcher3.iconrender.impl.DownloadProgressIconRenderer", cl);
        if (!Hooks.optional(plan, Ref.declared(ring, "handleDownloadProgressChanged", int.class, item, boolean.class, boolean.class),
                InstallProgress::progress, "DownloadProgressIconRenderer.handleDownloadProgressChanged")) return;
        try {
            Constructor<?> c = Class.forName("com.oplus.icons.OplusFastBitmapDrawable", false, cl)
                    .getDeclaredConstructor(Bitmap.class, int.class);
            c.setAccessible(true);
            if (Ref.method(item, "isNewInstallingOrUpgradingApp") == null || Ref.method(item, "isRecoverOrWaitingApp") == null
                    || Ref.method(item, "getTargetPackage") == null) throw new NoSuchMethodException("install state");
            plain = c;
        } catch (ReflectiveOperationException | LinkageError e) {
            ModuleMain.log("no progress on Monet icons: " + e);
            return;
        }
        // A cancelled download isn't bound again: the icons of apps that are done get their live one here.
        Hooks.optional(plan, Ref.declared(Ref.find("com.android.launcher3.OplusWorkspace", cl), "updateRestoreItems", HashSet.class),
                chain -> {
                    Object r = chain.proceed();
                    restore();
                    return r;
                }, "OplusWorkspace.updateRestoreItems");
        // A folder's preview keeps the icon it shows and puts the ring on that.
        if (folderIcon == null) return;
        folderIcon.setAccessible(true);
        Hooks.optional(plan, Ref.declared(folderIcon.getDeclaringClass(), "setDownloadCoverDrawable",
                Ref.find("com.android.launcher3.folder.PreviewItemDrawingParams", cl), workspaceItem, boolean.class), chain -> {
            Object shown = chain.getArg(0);
            Object app = chain.getArg(1);
            Object manager = chain.getThisObject();
            String pkg = installing(app);
            if (pkg != null && Ref.get(shown, "item") == app && live(Ref.get(shown, "drawable"), pkg)
                    && Hooks.containerIsHome(Ref.get(manager, "mIcon"))) {
                try {
                    if (folderIcon.invoke(manager, app, 0) instanceof Drawable d) Ref.set(shown, "drawable", d);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    off(e);
                }
            }
            return chain.proceed();
        }, "PreviewItemManager.setDownloadCoverDrawable");
    }

    /** The launcher reports progress for an icon view's app (each time): the view shows the still picture from now on. */
    private static Object progress(io.github.libxposed.api.XposedInterface.Chain chain) throws Throwable {
        Object app = chain.getArg(1);
        String pkg = installing(app);
        if (pkg == null || !(Ref.get(Ref.get(chain.getThisObject(), "mRenderManager"), "mHostView") instanceof View view)
                || !Hooks.usualSize(app) || !Hooks.isHomeIcon(view, app)) return chain.proceed();
        views.add(view);
        if (live(Ref.get(view, "mIcon"), pkg)) {
            Drawable d = icon(view, app);
            if (d != null) show(view, d);
        }
        // (The launcher makes the icon again itself, at the start.)
        return Hooks.withHome(true, Hooks.monetItem(app, Ref.get(app, "bitmap")), app, chain);
    }

    /** Views whose app is done get the live icon back, unless the launcher has given them theirs. */
    private static void restore() {
        if (views.isEmpty()) return;
        List<View> now;
        synchronized (views) {
            now = new ArrayList<>(views);
        }
        for (View view : now) {
            Object app = view.getTag();
            if (installing(app) != null) continue;
            views.remove(view);
            Constructor<?> c = plain;
            if (c == null || !cItem.isInstance(app) || !c.getDeclaringClass().isInstance(Ref.get(view, "mIcon"))
                    || !Hooks.usualSize(app) || !Hooks.isHomeIcon(view, app)) continue;
            Drawable d = icon(view, app);
            if (isLive(d)) show(view, d);
        }
    }

    /** [app]'s icon as the launcher makes it now for [view] (through the hook on this method). */
    private static Drawable icon(View view, Object app) {
        try {
            Method m = Ref.method(view.getClass(), "getIconDrawable", cItem);
            return m == null ? null : (Drawable) m.invoke(view, app);
        } catch (ReflectiveOperationException | RuntimeException e) {
            off(e);
            return null;
        }
    }

    private static void show(View view, Drawable icon) {
        try {
            Method m = Ref.method(view.getClass(), "setIcon", Drawable.class);
            if (m != null) m.invoke(view, icon);
        } catch (ReflectiveOperationException | RuntimeException e) {
            off(e);
        }
    }

    /** [item]'s app while it is being installed, updated or restored; null otherwise. */
    private static String installing(Object item) {
        if (plain == null || !cItem.isInstance(item)) return null;
        try {
            if (!Boolean.TRUE.equals(Ref.call(item, "isNewInstallingOrUpgradingApp"))
                    && !Boolean.TRUE.equals(Ref.call(item, "isRecoverOrWaitingApp"))) return null;
            return (String) Ref.call(item, "getTargetPackage");
        } catch (ReflectiveOperationException | RuntimeException e) {
            off(e);
            return null;
        }
    }

    /** The home-screen icon of [item] (null: another one) is made next; what to hand to {@link #leave} after it. */
    static String enter(Object item) {
        String before = making.get();
        making.set(item == null ? null : installing(item));
        return before;
    }

    static void leave(String before) {
        making.set(before);
    }

    /** Icon [d] as the launcher made it, or the still picture to show in its place now. */
    static Object still(Object d) {
        String pkg = making.get();
        Constructor<?> c = plain;
        if (pkg == null || c == null || !live(d, pkg)) return d;
        try {
            // (The picture in its copy: the Monet icon, built at once, or the clock as it shows now. See Hooks.)
            Object copy = ((Drawable) d).getConstantState();
            if (!(Ref.get(copy, "mBitmap") instanceof Bitmap picture)) return d;
            Object s = c.newInstance(picture, Ref.getInt(d, "mIconColor", 0));
            Ref.set(s, "mDisabledAlpha", Ref.get(d, "mDisabledAlpha"));
            Method badge = Ref.method(s.getClass(), "setBadge", Drawable.class);
            Object mark = Ref.get(d, "mBadge");
            if (badge != null && mark != null) badge.invoke(s, mark);
            return s;
        } catch (ReflectiveOperationException | RuntimeException e) {
            off(e);
            return d;
        }
    }

    /** Whether [d] is an icon of HomeTint's without the ring (the launcher's own clock for [pkg] stays as it is). */
    private static boolean live(Object d, String pkg) {
        return isLive(d) && (cThemed != null && cThemed.isInstance(d) || Hooks.ownsLiveIcon(pkg));
    }

    private static boolean isLive(Object d) {
        return cThemed != null && cThemed.isInstance(d) || cClock != null && cClock.isInstance(d);
    }

    private static void off(Exception e) {
        if (plain == null) return;
        plain = null;
        ModuleMain.log("no progress on Monet icons any more: " + (e instanceof InvocationTargetException ? e.getCause() : e));
    }
}
