// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;
import android.util.AttributeSet;
import android.util.LruCache;
import io.github.libxposed.api.XposedInterface;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * vivo's launcher, beside the icon it asks the framework for (PackLaunchers): it keeps one picture of an app for all its
 * places in an icon cache (IconManager). Its dock draws icons in a style of its own, and the folder of hidden apps has
 * the apps' own: both get the cache's here. The app list gets a colour picture where Monet icons are for the home
 * screen alone (Keys.SCOPE).
 */
final class VivoIcons {
    private VivoIcons() {}

    /** vivo's kinds of items that show an app's own icon: an app, a cloned one, a work profile's. */
    private static final Set<Integer> APPS = Set.of(30, 31, 46);
    private static final int CLONED = 31;

    /** The launcher's icon cache, and its picture of an item, and of an app by its intent and user. */
    private static Method instance;
    private static Method ofItem;
    private static Method ofApp;
    /** An item's parts. */
    private static Method kind;
    private static Method component;
    private static Method intent;
    private static Method user;
    private static Method view;
    /** An item's icon and what goes with it (a class of its own). */
    private static Method parts;
    /** The user behind the launcher's own class for one. */
    private static Method plainUser;

    static void install(XposedInterface x, ClassLoader cl) {
        try {
            Class<?> cache = null;
            for (String name : PackLaunchers.ICON_MANAGERS) if (cache == null) cache = Ref.find(name, cl);
            find(cache);
            findList(cl, cache);
            follow(x);
            dock(x, cache);
            if (ofListed != null) x.hook(ofListed).intercept(chain -> {
                Object item = chain.getArg(0);
                noteOther(item);
                return inList(item, chain.proceed());
            });
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("the dock and the app list show icons as they are: " + e);
            return;
        }
        if (drawer) try {
            folders(x, cl);
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("folders in the app list show Monet icons, too: " + e);
        }
        try {
            hidden(x, cl);
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("hidden apps show their own icons: " + e);
        }
    }

    private static void find(Class<?> cache) throws ReflectiveOperationException {
        instance = Ref.method(cache, "getInstance");
        for (Method m : Ref.methods(cache)) {
            Class<?>[] p = m.getParameterTypes();
            if ("getDrawable".equals(m.getName()) && p.length == 1 && p[0].isInterface()) ofItem = m;
            else if ("getIconDrawable".equals(m.getName()) && p.length == 2 && p[0] == Intent.class) ofApp = m;
        }
        if (instance == null || ofItem == null || ofApp == null) throw new NoSuchMethodException("getDrawable");
        Class<?> item = ofItem.getParameterTypes()[0];
        kind = item.getMethod("getItemType");
        component = item.getMethod("getComponentName");
        intent = item.getMethod("getIntent");
        view = item.getMethod("getItemIcon");
        Class<?> users = ofApp.getParameterTypes()[1];
        for (Method m : item.getMethods()) if (m.getParameterCount() == 0 && m.getReturnType() == users) user = m;
        for (Method m : users.getDeclaredMethods()) if (m.getParameterCount() == 0 && m.getReturnType() == UserHandle.class) plainUser = m;
        for (Method m : item.getMethods()) {
            if (m.getParameterCount() == 0 && Ref.method(m.getReturnType(), "setIconBitmap", Bitmap.class, boolean.class) != null) parts = m;
        }
        if (user == null || plainUser == null || parts == null) throw new NoSuchMethodException("an item's user");
        plainUser.setAccessible(true);
    }

    /** The app [item] shows the icon of; null for anything else. */
    private static ComponentName app(Object item) throws ReflectiveOperationException {
        return item != null && kind.invoke(item) instanceof Integer type && APPS.contains(type) && component.invoke(item) instanceof ComponentName cn ? cn : null;
    }

    /**
     * What the launcher shows for one item. Its dock has pictures of its own, those stored when the home screen loads:
     * for a clock from here the cache gives it the one all other places show. In the app list, a live icon and one the
     * launcher looks at again are asked for here, too.
     */
    private static void follow(XposedInterface x) {
        x.hook(ofItem).intercept(chain -> {
            Object r = chain.proceed();
            Object item = chain.getArg(0);
            boolean list = drawer && colourList();
            ComponentName cn = list || PackClocks.anyClock() ? app(item) : null;
            if (cn == null) return r;
            if (PackClocks.anyClock(cn)) {
                Object target = intent.invoke(item);
                Object by = user.invoke(item);
                Object clock = target == null || by == null ? null : ofApp.invoke(chain.getThisObject(), target, by);
                if (clock != null) r = clock;
            }
            if (!list) return r;
            Object shown = view.invoke(item);
            return listView.isInstance(shown) && viewItem.invoke(shown) == item || inFolder(item, shown) ? inList(item, r) : r;
        });
    }

    /** Whose app [item] is; null where the launcher has nobody. */
    private static UserHandle userOf(Object item) throws ReflectiveOperationException {
        Object by = user.invoke(item);
        return by == null ? null : (UserHandle) plainUser.invoke(by);
    }

    private static LauncherActivityInfo activity(Context ctx, Object item) throws ReflectiveOperationException {
        LauncherApps apps = ctx == null ? null : ctx.getSystemService(LauncherApps.class);
        UserHandle of = userOf(item);
        return apps != null && of != null && intent.invoke(item) instanceof Intent i ? apps.resolveActivity(i, of) : null;
    }

    private static Bitmap bitmap(Object d) {
        if (d instanceof BitmapDrawable b) return b.getBitmap();
        if (!(d instanceof Drawable any) || any.getIntrinsicWidth() <= 0 || any.getIntrinsicHeight() <= 0) return null;
        Bitmap b = Bitmap.createBitmap(any.getIntrinsicWidth(), any.getIntrinsicHeight(), Bitmap.Config.ARGB_8888);
        any.setBounds(0, 0, b.getWidth(), b.getHeight());
        any.draw(new Canvas(b));
        return b;
    }

    /**
     * Whether the icon of [item], an app's ([cn]), everywhere else is one from here, or from the icon pack chosen. (By what
     * is set: the launcher takes the pictures it stored without asking for an icon.)
     */
    private static boolean changed(Context ctx, Object item, ComponentName cn) throws ReflectiveOperationException {
        if (ctx == null) return false;
        PackSource p = PackLayer.active(ctx);
        if (p != null && PackLayer.gives(ctx, p, cn.getPackageName())) return true;
        if (LiveConfig.colorFor(cn.getPackageName(), cn.getClassName()) != null) return true;
        LauncherActivityInfo lai = MonetPictures.on() && MonetPictures.wanted(cn) ? activity(ctx, item) : null;
        return lai != null && MonetPictures.gives(ctx, lai);
    }

    // --------------------------------------------------------------------------------------------------------- the dock

    /** The dock in a style of its own (Settings › dock) draws each app's own icon in it, or has a picture of vivo's for it. */
    private static void dock(XposedInterface x, Class<?> cache) {
        Class<?> item = ofItem.getParameterTypes()[0];
        Method draw = Ref.declared(cache, "getExploreHotseatIcon", item, boolean.class, int.class, Bitmap.class, Drawable.class);
        if (draw == null) {
            ModuleMain.log("a dock with its own style shows icons as they are: not found in this version");
            return;
        }
        x.hook(draw).intercept(chain -> {
            Object of = chain.getArg(0);
            try {
                ComponentName cn = app(of);
                if (cn != null && changed(StatusReport.application(), of, cn)) {
                    Bitmap shared = chain.getArg(3) instanceof Bitmap given ? given : bitmap(ofItem.invoke(chain.getThisObject(), of));
                    if (shared != null) return shared;
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                ModuleMain.log("icon in the dock left as it is: " + e);
            }
            return chain.proceed();
        });
    }

    // ------------------------------------------------------------------------------------------------------ hidden apps

    private static Object hiddenApps;
    private static Method hiddenAgain;

    private static void hidden(XposedInterface x, ClassLoader cl) throws ReflectiveOperationException {
        Class<?> manager = Ref.find("com.bbk.launcher2.hideapps.HideAppsManager", cl);
        Method take = null;
        if (manager != null) for (Method m : manager.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (m.getReturnType() != void.class || Modifier.isStatic(m.getModifiers())) continue;
            if (p.length == 1 && p[0] == List.class) take = m;
            else if (p.length == 0 && Modifier.isSynchronized(m.getModifiers())) hiddenAgain = m;
        }
        if (take == null || hiddenAgain == null) throw new NoSuchMethodException("the list of hidden apps");
        hiddenAgain.setAccessible(true);
        Method set = Ref.method(parts.getReturnType(), "setIconBitmap", Bitmap.class, boolean.class);
        x.hook(take).intercept(chain -> {
            try {
                Context ctx = StatusReport.application();
                List<?> items = (List<?>) chain.getArg(0);
                // (Taken again after a change, once there are any.)
                hiddenApps = items == null || items.isEmpty() ? null : chain.getThisObject();
                if (items != null) for (Object item : items) {
                    ComponentName cn = app(item);
                    if (cn == null || !changed(ctx, item, cn) || activity(ctx, item) == null) continue;
                    Bitmap shared = bitmap(ofApp.invoke(instance.invoke(null), intent.invoke(item), user.invoke(item)));
                    if (shared != null) set.invoke(parts.invoke(item), shared, true);
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                ModuleMain.log("hidden apps show their own icons: " + e);
            }
            return chain.proceed();
        });
    }

    /** How long the launcher has to draw its icons again before the folder of hidden apps takes them. */
    private static final long HIDDEN_AFTER_MS = 3000;

    /** The launcher draws icons again now: the folder of hidden apps follows. */
    static void again() {
        if (!colourList()) letGo();
        Handler main = new Handler(Looper.getMainLooper());
        for (long after : OTHERS_AFTER_MS) main.postDelayed(() -> {
            List<Object> shown = PackClocks.kept(others);
            if (!shown.isEmpty()) PackLaunchers.later(() -> shown.forEach(VivoIcons::showOther));
        }, after);
        if (hiddenApps == null) return;
        main.postDelayed(() -> {
            Object manager = hiddenApps;
            try {
                if (manager != null) hiddenAgain.invoke(manager);
            } catch (ReflectiveOperationException e) {
                ModuleMain.log("hidden apps keep their icons until the launcher restarts: " + e);
            }
        }, HIDDEN_AFTER_MS);
    }

    // ---------------------------------------------------------------------------------- the app list: other profiles' apps

    /** Shows an item's icon in its view anew. */
    private static Method show;
    /** The apps of a work profile the app list has shown. */
    private static final List<WeakReference<Object>> others = new ArrayList<>();
    /** How long after a change the launcher has their new icons. */
    private static final long[] OTHERS_AFTER_MS = {2000, 6000};

    private static void noteOther(Object item) throws ReflectiveOperationException {
        if (show != null && item != null && !Process.myUserHandle().equals(userOf(item))) PackClocks.keep(others, item);
    }

    /**
     * An app of a work profile, shown in the app list, gets its icon as when the list is opened; false for any other item.
     * (The launcher shows a changed icon only in lists of one profile, and a live one without its badge and too large.)
     * Not on the main thread: its picture is drawn here.
     */
    static boolean showOther(Object item) {
        try {
            if (show == null || item == null || Process.myUserHandle().equals(userOf(item))) return false;
            Object shown = view.invoke(item);
            if (!listView.isInstance(shown) || viewItem.invoke(shown) != item) return false;
            Context ctx = StatusReport.application();
            ComponentName cn = drawer && colourList() ? app(item) : null;
            if (ctx != null && cn != null) picture(ctx, item, cn);
            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    if (viewItem.invoke(shown) == item) show.invoke(shown, item, parts.invoke(item), "HomeTint");
                } catch (ReflectiveOperationException | RuntimeException e) {
                    ModuleMain.log("icon of a work app shows when the app list is opened again: " + e);
                }
            });
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("icon of a work app looked at when the app list is opened again: " + e);
            return false;
        }
    }

    // ---------------------------------------------------------------------------------------------------- the app list

    /** An app's picture in the app list, and what it was drawn with. */
    private static final class InColour {
        /** Null where the cache's is right: the app has no Monet icon. */
        final Bitmap picture;
        final String state;
        /** How often the launcher had drawn the app's icon by then: with a new version, style or theme it does so again. */
        final int draws;
        /** Of a live icon, the minute it is of; else -1. */
        final int minute;

        InColour(Bitmap picture, String state, int draws, int minute) {
            this.picture = picture;
            this.state = state;
            this.draws = draws;
            this.minute = minute;
        }
    }

    /** How often the launcher has drawn an app's icon since the start, by component. */
    private static final Map<ComponentName, Integer> draws = new ConcurrentHashMap<>();

    /** The launcher draws the icon of [cn] for its cache. */
    static void drawn(ComponentName cn) {
        if (drawer) draws.merge(cn, 1, Integer::sum);
    }

    private static int draws(ComponentName cn) {
        Integer n = draws.get(cn);
        return n == null ? 0 : n;
    }

    private static String state(Context ctx, String pkg) {
        return LiveConfig.forPackage(pkg) + (LiveConfig.isNight(ctx.getResources().getConfiguration()) ? "N" : "");
    }

    /** Room for some 170 icons of a usual size. */
    private static final int COLOUR_BYTES = 24 << 20;

    private static final LruCache<String, InColour> colours = new LruCache<>(COLOUR_BYTES) {
        @Override
        protected int sizeOf(String key, InColour of) {
            return of.picture == null ? 100 : of.picture.getAllocationByteCount();
        }
    };

    /** The pictures of the app list are drawn again when it is opened. */
    static void letGo() {
        colours.evictAll();
    }

    private static Class<?> listView;
    private static Method viewItem;
    private static Method ofListed;
    private static Method draw;
    private static Method drawCloned;
    private static Method placeholder;
    private static volatile boolean drawer;

    private static void findList(ClassLoader cl, Class<?> cache) {
        for (Method m : Ref.methods(cache)) {
            Class<?>[] p = m.getParameterTypes();
            if ("getDrawableAllappsUpdate".equals(m.getName()) && p.length == 2 && ofItem.getParameterTypes()[0].isAssignableFrom(p[0])) ofListed = m;
        }
        listView = Ref.find("com.bbk.launcher2.icon.AllAppIcon", cl);
        viewItem = Ref.method(listView, "getInfo");
        draw = Ref.method(cache, "getExploreAppIcon", String.class, String.class, Drawable.class);
        drawCloned = Ref.method(cache, "getCloneAppIconFromPackageManager", Context.class, ofItem.getParameterTypes()[0], PackageManager.class,
                String.class, String.class, Drawable.class, UserHandle.class);
        placeholder = Ref.method(cache, "getAllAppsOccupiedDrawable");
        if (viewItem != null) for (Method m : view.getReturnType().getMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (m.getReturnType() == void.class && p.length == 3 && p[0] == ofItem.getParameterTypes()[0] && p[1] == parts.getReturnType() && p[2] == String.class) show = m;
        }
        if (show == null) ModuleMain.log("changed icons of work apps show once the app list is opened again: not found in this version");
        if (ofListed == null || viewItem == null || draw == null || drawCloned == null || placeholder == null) {
            ModuleMain.log("the app list shows Monet icons, too: not found in this version");
            return;
        }
        drawer = true;
    }

    /** Whether the app list can be in colour while the home screen has Monet icons. */
    static boolean ready() {
        return drawer;
    }

    /** Whether the app list is to be in colour while the home screen has Monet icons. */
    static boolean colourList() {
        return MonetPictures.on() && !LiveConfig.followSystem();
    }

    /** What the app list shows for [item] in place of the cache's picture [r]. */
    private static Object inList(Object item, Object r) {
        Context ctx = StatusReport.application();
        if (!drawer || ctx == null || !colourList() || !(r instanceof BitmapDrawable shared) || shared.getBitmap() == null) return r;
        try {
            // (The gap an app leaves while it is dragged.)
            ComponentName cn = app(item);
            if (cn == null || bitmap(placeholder.invoke(instance.invoke(null))) == shared.getBitmap()) return r;
            Bitmap picture = picture(ctx, item, cn);
            return picture == null ? r : like(shared, picture, ctx.getResources());
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("icon in the app list left as it is: " + e);
            return r;
        }
    }

    /** The app of [item] in colour, drawn once; null where the cache's picture is right, or it can't be drawn. */
    private static Bitmap picture(Context ctx, Object item, ComponentName cn) throws ReflectiveOperationException {
        String key = cn.flattenToShortString() + "#" + userOf(item) + "#" + kind.invoke(item);
        String state = state(ctx, cn.getPackageName());
        InColour known = colours.get(key);
        if (known == null || !known.state.equals(state) || known.draws != draws(cn) || known.minute >= 0 && known.minute != PackClocks.minute()) {
            known = inColour(ctx, item, state, draws(cn));
            if (known == null) return null;
            // (One whose file couldn't be read: looked for again the next time.)
            if (!LiveConfig.iconFileFailed()) colours.put(key, known);
        }
        return known.picture;
    }

    /** [picture] in a drawable of [shared]'s class: the launcher's own dims and lights up. */
    private static Drawable like(BitmapDrawable shared, Bitmap picture, Resources res) {
        try {
            return (Drawable) shared.getClass().getConstructor(Resources.class, Bitmap.class).newInstance(res, picture);
        } catch (ReflectiveOperationException e) {
            return new BitmapDrawable(res, picture);
        }
    }

    /** On a thread drawing an icon of the app list: whether what is drawn is from here (PackLaunchers.drawnHere). Else null. */
    static final ThreadLocal<boolean[]> drawing = new ThreadLocal<>();

    /** The app of [item] in colour; null when that can't be drawn. */
    private static InColour inColour(Context ctx, Object item, String state, int draws) throws ReflectiveOperationException {
        LauncherActivityInfo lai = activity(ctx, item);
        if (lai == null) return null;
        LiveConfig.beginIcon();
        if (!MonetPictures.gives(ctx, lai)) return new InColour(null, state, draws, -1);
        ComponentName cn = lai.getComponentName();
        String pkg = cn.getPackageName();
        String cls = cn.getClassName();
        boolean live = PackLaunchers.liveInColour(lai);
        int minute = PackClocks.minute();
        ActivityManager am = ctx.getSystemService(ActivityManager.class);
        Object drawn;
        drawing.set(new boolean[1]);
        try {
            Drawable own = lai.getIcon(am.getLauncherLargeIconDensity());
            Object cache = instance.invoke(null);
            drawn = Integer.valueOf(CLONED).equals(kind.invoke(item))
                    ? drawCloned.invoke(cache, ctx, null, ctx.getPackageManager(), pkg, cls, own, lai.getUser())
                    : draw.invoke(cache, pkg, cls, own);
        } finally {
            drawing.remove();
        }
        return drawn instanceof Bitmap b ? new InColour(b, state, draws, live ? minute : -1) : null;
    }

    // ------------------------------------------------------------------------------------------- folders in the app list

    /** The folders in the app list, and an icon's folder. */
    private static final List<WeakReference<Object>> folders = new ArrayList<>();
    private static Method folderOf;
    private static Method id;
    /** The items in a folder, itself an item. */
    private static Method contents;

    private static void folders(XposedInterface x, ClassLoader cl) throws ReflectiveOperationException {
        Class<?> any = ofItem.getParameterTypes()[0];
        id = any.getMethod("getId");
        for (Method m : any.getMethods()) if (m.getParameterCount() == 0 && m.getReturnType() == CopyOnWriteArrayList.class) contents = m;
        folderOf = Ref.method(listView, "getItemContainer");
        Class<?> small = Ref.find("com.bbk.launcher2.folder.DrawerFolderIcon", cl);
        Class<?> large = Ref.find("com.bbk.launcher2.folder.OriginDrawerFolderIcon", cl);
        if (folderOf == null || contents == null || small == null && large == null) throw new NoSuchMethodException("folders");
        // (Made, with their folder, before the icons in them are.)
        for (Class<?> c : new Class<?>[]{small, large}) if (c != null) x.hook(c.getConstructor(Context.class, AttributeSet.class)).intercept(chain -> {
            Object r = chain.proceed();
            PackClocks.keep(folders, chain.getThisObject());
            return r;
        });
        // The icons a closed folder shows as they are.
        Class<?> icon = Ref.find("com.bbk.launcher2.folder.OriginFolderClickIcon", cl);
        Class<?> square = Ref.find("com.bbk.launcher2.icon.morph.SquareIcon", cl);
        Method folder = Ref.method(icon, "getOriginFolderIcon");
        Method of = Ref.method(icon, "getInfo");
        Method show = null;
        for (Method m : Ref.methods(square)) {
            if (Modifier.isAbstract(m.getModifiers()) && Arrays.equals(m.getParameterTypes(), new Class<?>[]{Bitmap.class, int.class, int.class, int.class, boolean.class}))
                show = Ref.declared(icon, m.getName(), m.getParameterTypes());
        }
        if (folder == null || of == null || show == null) throw new NoSuchMethodException("icons of a closed folder");
        x.hook(show).intercept(chain -> {
            Context ctx = StatusReport.application();
            if (ctx == null || !colourList() || !(chain.getArg(0) instanceof Bitmap)) return chain.proceed();
            Bitmap picture = null;
            try {
                Object item = large != null && large.isInstance(folder.invoke(chain.getThisObject())) ? of.invoke(chain.getThisObject()) : null;
                ComponentName cn = app(item);
                if (cn != null) picture = picture(ctx, item, cn);
            } catch (ReflectiveOperationException | RuntimeException e) {
                ModuleMain.log("icon in a folder of the app list left as it is: " + e);
            }
            return picture == null ? chain.proceed()
                    : chain.proceed(new Object[]{picture, chain.getArg(1), chain.getArg(2), chain.getArg(3), chain.getArg(4)});
        });
    }

    /** Whether [item], which has view [shown], is in a folder of the app list. (A folder on the home screen may have the same number.) */
    private static boolean inFolder(Object item, Object shown) throws ReflectiveOperationException {
        List<Object> all = shown == null ? List.of() : PackClocks.kept(folders);
        if (all.isEmpty() || !(folderOf.getDeclaringClass().isInstance(shown)) || !(folderOf.invoke(shown) instanceof Long in) || in < 0) return false;
        for (Object folder : all) {
            Object of = Ref.call(folder, "getInfo");
            if (of == null || !in.equals(id.invoke(of)) || !(contents.invoke(of) instanceof List<?> apps)) continue;
            for (Object app : apps) if (app == item) return true;
        }
        return false;
    }
}
