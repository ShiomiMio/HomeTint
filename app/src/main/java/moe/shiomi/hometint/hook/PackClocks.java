// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;
import io.github.libxposed.api.XposedInterface;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Clocks of icon packs and libraries on One UI Home and vivo's launcher, which show icons as pictures: drawn at the
 * time (PackLayer.liveClock) and again each minute while the launcher is on screen.
 *
 * <ul>
 *   <li>One UI Home draws Samsung's own clock app each minute itself (LiveIconSupplier), through the lookup PackLaunchers
 *       hooks. Another clock app's picture is given to its icons here (AppItem.getIcon, what LiveIconSupplier sets).
 *       A closed folder's small picture keeps the time it was drawn at: one with a clock is drawn again here, as One UI
 *       does when an app in it changed (FolderEvent.notifyItemChanged).</li>
 *   <li>vivo's launcher does so for its own clock app (DynamicIconUpdateManager): its two steps, for the others. A
 *       closed folder's small picture it leaves as it was, its own clock's too: folders are told to look at their icons
 *       again after each one shown anew (VivoFolders).</li>
 * </ul>
 * Where a launcher has not the parts for this, clocks stay as the pack draws them (install returns false).
 */
final class PackClocks {
    private PackClocks() {}

    /** Samsung's clock app, drawn each minute by One UI Home itself. */
    static final String SAMSUNG_CLOCK = "com.sec.android.app.clockpackage";
    private static final String VIVO_UPDATER = "com.bbk.launcher2.changed.dynamicicon.DynamicIconUpdateManager";

    /** Clock apps shown with a clock from here, by component and user; on One UI's home screen alone with [HOME] at the end. */
    private static final Map<String, LauncherActivityInfo> clocks = new ConcurrentHashMap<>();
    /** One UI: the items shown on its screens (their identity: an item's equals follows its content). */
    private static final List<WeakReference<Object>> items = new ArrayList<>();
    /** One UI: its folders, likewise; null where a folder's parts aren't found. */
    private static List<WeakReference<Object>> folders;

    private static Method itemComponent;
    private static Method itemIcon;
    private static Method folderChildren;
    private static Method folderEvent;
    /** One UI's own word that something in a folder changed: its flow, how to put a value in, and the value. */
    private static Method itemChanged;
    private static Method emit;
    private static Object unit;
    private static Method keyComponent;
    private static Method keyUser;
    /** One UI's lookup of a live icon's picture, in the shape it gives every icon (LiveIconSupplier.Companion). */
    private static Object liveIcons;
    private static Method liveIcon;
    /**
     * One UI: the pictures it keeps of Samsung's own clock (of the minute) and calendar (of the day), and what asks an icon
     * of theirs on screen for a new one (drawOwn); null where not found.
     */
    private static Map<?, ?> ownPictures;
    private static Class<?> ownSupplier;
    private static Method itemSupplier;
    private static Method supplierForget;
    private static Method supplierGet;
    /** vivo: its icon cache, that cache's update for an activity, and its updater's steps showing updated icons. */
    private static Method cacheInstance;
    private static Method cacheUpdate;
    private static Method updaterInstance;
    private static final List<Method> updaterSteps = new ArrayList<>();
    /** The one of them used; null until the first minute. */
    private static Method updaterShow;
    static Handler handler;
    static int drawnMinute = -1;

    /** Finds what drawing clocks again takes; false where the launcher has it not. */
    static boolean install(XposedInterface x, ClassLoader cl, boolean samsung) {
        try {
            return samsung ? installSamsung(x, cl) : installVivo(x, cl);
        } catch (Throwable t) {
            ModuleMain.log("pack clocks show as drawn: " + t);
            return false;
        }
    }

    private static boolean installSamsung(XposedInterface x, ClassLoader cl) throws ReflectiveOperationException {
        Class<?> item = Ref.find("com.honeyspace.sdk.source.entity.AppItem", cl);
        Class<?> key = Ref.find("com.honeyspace.sdk.source.entity.ComponentKey", cl);
        Class<?> supplier = Ref.find("com.honeyspace.ui.common.iconview.LiveIconSupplier", cl);
        Class<?> live = Ref.find("com.honeyspace.ui.common.iconview.LiveIconSupplier$Companion", cl);
        Method attach = Ref.firstParam(live, "attach", item);
        java.lang.reflect.Field companion = supplier == null ? null : Ref.field(supplier, "Companion");
        liveIcons = companion == null ? null : companion.get(null);
        liveIcon = Ref.method(live, "getIconFromLauncherApps", Context.class, key);
        itemComponent = Ref.method(item, "getComponent");
        itemIcon = Ref.method(item, "getIcon");
        keyComponent = Ref.method(key, "getComponentName");
        keyUser = Ref.method(key, "getUser");
        if (attach == null || liveIcons == null || liveIcon == null || itemComponent == null || itemIcon == null || keyComponent == null || keyUser == null) {
            ModuleMain.log("pack clocks show as drawn: no live icons");
            return false;
        }
        x.hook(attach).intercept(chain -> {
            Object r = chain.proceed();
            track(chain.getArg(0));
            return r;
        });
        followFolders(x, cl);
        followOwn(cl, item, supplier);
        return true;
    }

    /** What drawOwn takes. */
    private static void followOwn(ClassLoader cl, Class<?> item, Class<?> supplier) {
        try {
            Class<?> manager = Ref.find("com.honeyspace.common.iconview.LiveIconManager", cl);
            java.lang.reflect.Field one = manager == null ? null : Ref.field(manager, "INSTANCE");
            Method pictures = Ref.method(manager, "getIcons");
            itemSupplier = Ref.method(item, "getSupplier");
            supplierForget = Ref.method(supplier, "updateIcon");
            supplierGet = Ref.method(supplier, "get");
            Object kept = one == null || pictures == null ? null : pictures.invoke(one.get(null));
            if (kept instanceof Map && itemSupplier != null && supplierForget != null && supplierGet != null) {
                ownPictures = (Map<?, ?>) kept;
                ownSupplier = supplier;
                return;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("Samsung's live icons: " + e);
        }
        ModuleMain.log("Samsung's clock and calendar follow a change with the next minute and day");
    }

    /** One UI's folders are kept from here on, for the clocks in their small pictures. */
    private static void followFolders(XposedInterface x, ClassLoader cl) {
        Class<?> folder = Ref.find("com.honeyspace.sdk.source.entity.FolderItem", cl);
        folderChildren = Ref.method(folder, "getChildren");
        folderEvent = Ref.method(folder, "getFolderEvent");
        itemChanged = folderEvent == null ? null : Ref.method(folderEvent.getReturnType(), "getNotifyItemChanged");
        Class<?> continuation = Ref.find("kotlin.coroutines.Continuation", cl);
        emit = itemChanged == null || continuation == null ? null : Ref.method(itemChanged.getReturnType(), "emit", Object.class, continuation);
        Class<?> units = Ref.find("kotlin.Unit", cl);
        java.lang.reflect.Field one = units == null ? null : Ref.field(units, "INSTANCE");
        java.lang.reflect.Constructor<?> made = null;
        if (folder != null) {
            // (Its other one, with default values, calls this one.)
            for (java.lang.reflect.Constructor<?> c : folder.getDeclaredConstructors()) {
                if (!c.isSynthetic() && (made == null || c.getParameterCount() > made.getParameterCount())) made = c;
            }
        }
        if (made == null || folderChildren == null || emit == null || one == null) {
            ModuleMain.log("clocks in closed folders show as drawn");
            return;
        }
        try {
            unit = one.get(null);
        } catch (IllegalAccessException e) {
            ModuleMain.log("clocks in closed folders show as drawn: " + e);
            return;
        }
        folders = new ArrayList<>();
        x.hook(made).intercept(chain -> {
            Object r = chain.proceed();
            keep(folders, chain.getThisObject());
            return r;
        });
    }

    /** [item] kept in [list] while it is there; whether it is new in it. */
    static boolean keep(List<WeakReference<Object>> list, Object item) {
        synchronized (list) {
            for (Iterator<WeakReference<Object>> i = list.iterator(); i.hasNext(); ) {
                Object o = i.next().get();
                if (o == item) return false;
                if (o == null) i.remove();
            }
            list.add(new WeakReference<>(item));
            return true;
        }
    }

    /** Those of [list] still there. */
    static List<Object> kept(List<WeakReference<Object>> list) {
        List<Object> on = new ArrayList<>();
        synchronized (list) {
            for (WeakReference<Object> r : list) {
                Object o = r.get();
                if (o != null) on.add(o);
            }
        }
        return on;
    }

    private static boolean installVivo(XposedInterface x, ClassLoader cl) {
        Class<?> cache = null;
        for (String name : PackLaunchers.ICON_MANAGERS) if (cache == null) cache = Ref.find(name, cl);
        cacheInstance = Ref.method(cache, "getInstance");
        cacheUpdate = Ref.method(cache, "updateIconDrawable", LauncherActivityInfo.class);
        Class<?> updater = Ref.find(VIVO_UPDATER, cl);
        for (Method m : Ref.methods(updater)) {
            Class<?>[] p = m.getParameterTypes();
            if (!Modifier.isStatic(m.getModifiers())) continue;
            if (p.length == 0 && m.getReturnType() == updater) {
                updaterInstance = m;
            } else if (p.length == 2 && p[0] == updater && p[1] == List.class && m.getReturnType() == void.class) {
                m.setAccessible(true);
                updaterSteps.add(m);
            }
        }
        if (cacheInstance == null || cacheUpdate == null || updaterInstance == null || updaterSteps.isEmpty()) {
            ModuleMain.log("pack clocks show as drawn: no icon updater");
            return false;
        }
        updaterInstance.setAccessible(true);
        followFolderViews(x, updater);
        return true;
    }

    static boolean anyClock() {
        return !clocks.isEmpty();
    }

    /** Whether activity [cn] of any user shows a clock from here. */
    static boolean anyClock(ComponentName cn) {
        String app = cn.flattenToString() + "#";
        for (String key : clocks.keySet()) if (key.startsWith(app)) return true;
        return false;
    }

    /** vivo's folders look at their icons again after its [updater] has shown one anew. */
    private static void followFolderViews(XposedInterface x, Class<?> updater) {
        Method show = null;
        for (Method m : Ref.methods(updater)) {
            // (Its only method given nothing but one of the launcher's own objects: an item, whose view gets its icon.)
            Class<?>[] p = m.getParameterTypes();
            if (!Modifier.isStatic(m.getModifiers()) && p.length == 1 && p[0].getClassLoader() == updater.getClassLoader() && m.getReturnType() == void.class) show = m;
        }
        if (show == null || !VivoFolders.canRefresh()) {
            ModuleMain.log("clocks in closed folders show as drawn");
            return;
        }
        AtomicBoolean posted = new AtomicBoolean();
        x.hook(show).intercept(chain -> {
            Object r = VivoIcons.showOther(chain.getArg(0)) ? null : chain.proceed();
            if (!clocks.isEmpty() && posted.compareAndSet(false, true)) new Handler(Looper.getMainLooper()).post(() -> {
                posted.set(false);
                VivoFolders.refresh();
            });
            return r;
        });
    }

    private static final String HOME = "#home";

    /** [lai]'s icon now is a clock from here ([clock]) or not; [home]: the one of its own that it has on One UI's home screen (OneUiHome). */
    static void note(LauncherActivityInfo lai, boolean home, boolean clock) {
        String key = key(lai.getComponentName(), lai.getUser()) + (home ? HOME : "");
        if (!clock) {
            clocks.remove(key);
            return;
        }
        if (clocks.put(key, lai) == null) start();
    }

    /** vivo: the clocks in colour in the app list alone (VivoIcons), whose icon everywhere else is another one. */
    private static final Map<String, LauncherActivityInfo> listed = new ConcurrentHashMap<>();

    /** [lai]'s icon in the app list is a library's clock ([clock]) or not. */
    static void noteListed(LauncherActivityInfo lai, boolean clock) {
        String key = key(lai.getComponentName(), lai.getUser());
        if (!clock || updaterSteps.isEmpty()) listed.remove(key);
        else if (listed.put(key, lai) == null) start();
    }

    private static String key(ComponentName cn, UserHandle user) {
        return cn.flattenToString() + "#" + user.hashCode();
    }

    // ------------------------------------------------------------------------------------------------- each minute

    private static final long[] START_DRAWS_MS = {300, 1000, 2500, 6000, 25_000};

    private static synchronized void start() {
        Context ctx = StatusReport.application();
        if (handler != null || !(ctx instanceof Application app)) return;
        HandlerThread t = new HandlerThread("HomeTint-clock", Process.THREAD_PRIORITY_BACKGROUND);
        t.start();
        handler = new Handler(t.getLooper());
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                drawnMinute = -1;
                draw();
            }
        };
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ctx.registerReceiver(r, f, null, handler, Context.RECEIVER_NOT_EXPORTED);
        else ctx.registerReceiver(r, f, null, handler);
        Screens.eachMinute(app, handler, PackClocks::onScreen, PackClocks::draw);
        // (The launcher is still loading its home screen: what is not there yet keeps its stored picture.)
        for (long after : START_DRAWS_MS) handler.postDelayed(() -> {
            drawnMinute = -1;
            draw();
        }, after);
    }

    private static final long[] REDRAWS_MS = {1500, 4000, 9000};

    /**
     * The launcher draws icons again now: clocks follow when it has. (One made for this minute just before the change may
     * reach its icon after the new picture, and would stay until the next minute.)
     */
    static void again() {
        Handler h = handler;
        // (Not here: one may just be drawn.)
        if (h != null) h.post(PackClocks::forgetAsked);
        if (h != null) for (long after : REDRAWS_MS) h.postDelayed(() -> {
            drawnMinute = -1;
            draw();
        }, after);
        if (itemIcon == null) return;
        Handler main = new Handler(Looper.getMainLooper());
        for (long after : REDRAWS_MS) main.postDelayed(() -> {
            OneUiHome.again();
            if (ownPictures != null) PackLaunchers.later(() -> drawOwn(main));
        }, after);
    }

    /**
     * One UI: Samsung's own clock and calendar on its screens get the icon there is now. (It draws one again only when the
     * minute or the day has changed since.)
     */
    private static void drawOwn(Handler main) {
        // (One UI's own lock; held while it draws one of them: not to be waited for on the main thread.)
        synchronized (ownPictures) {
            ownPictures.clear();
        }
        main.post(() -> {
            try {
                for (Object item : kept(items)) {
                    Object supplier = Ref.call(itemSupplier.invoke(item), "getValue");
                    if (!ownSupplier.isInstance(supplier)) continue;
                    supplierForget.invoke(supplier);
                    // (Without a picture it has one drawn, on a thread of One UI's, and shows it.)
                    supplierGet.invoke(supplier);
                }
            } catch (Throwable t) {
                ModuleMain.log("Samsung's live icons not drawn again: " + t);
            }
        });
    }

    /** Smallest width of a screen One UI shows its taskbar on over other apps (tablets, unfolded phones), in dp. */
    private static final int TASKBAR_DP = 600;

    /** Whether the launcher shows icons now: its own screens, or One UI's taskbar over another app. */
    private static boolean onScreen() {
        Context ctx = StatusReport.application();
        return Screens.shown() || itemIcon != null && ctx != null && ctx.getResources().getConfiguration().smallestScreenWidthDp >= TASKBAR_DP;
    }

    static int minute() {
        return (int) (System.currentTimeMillis() / 60_000);
    }

    /** On the clock thread: the clocks drawn again, once a minute, while the launcher is on screen. */
    static void draw() {
        int minute = minute();
        if (!onScreen() || clocks.isEmpty() && listed.isEmpty() || minute == drawnMinute) return;
        drawnMinute = minute;
        try {
            if (itemIcon != null) drawSamsung();
            else drawVivo();
        } catch (Throwable t) {
            ModuleMain.log("pack clocks not drawn again: " + t);
        }
    }

    private static void drawVivo() throws ReflectiveOperationException {
        Object cache = cacheInstance.invoke(null);
        Object updater = updaterInstance.invoke(null);
        if (cache == null || updater == null) return;
        List<LauncherActivityInfo> all = new ArrayList<>();
        Context ctx = StatusReport.application();
        LauncherApps apps = ctx == null ? null : ctx.getSystemService(LauncherApps.class);
        for (Map.Entry<String, LauncherActivityInfo> e : clocks.entrySet()) {
            // (The cache would take a removed app's again.)
            if (apps != null && !apps.isActivityEnabled(e.getValue().getComponentName(), e.getValue().getUser())) clocks.remove(e.getKey());
            else all.add(e.getValue());
        }
        for (LauncherActivityInfo lai : all) cacheUpdate.invoke(cache, lai);
        // (Shown anew only: their picture in the cache has no clock.)
        if (!VivoIcons.colourList()) listed.clear();
        for (Map.Entry<String, LauncherActivityInfo> e : listed.entrySet()) if (!clocks.containsKey(e.getKey())) all.add(e.getValue());
        // (It shows the app of every user.)
        Set<ComponentName> shown = new HashSet<>();
        all.removeIf(lai -> !shown.add(lai.getComponentName()));
        if (all.isEmpty()) return;
        if (updaterShow == null) updaterShow = step(updater);
        updaterShow.invoke(null, updater, all);
    }

    /**
     * Of the [updater]'s two steps, the one for its weather app, if there: it goes through the launcher's items at once,
     * and passes over folders. The one for its clock app does so later, and stops at a folder in the app list: from then
     * on no clock is shown anew.
     */
    private static Method step(Object updater) throws ReflectiveOperationException {
        Thread here = Thread.currentThread();
        for (Method m : updaterSteps) {
            boolean[] atOnce = {false};
            m.invoke(null, updater, new AbstractList<LauncherActivityInfo>() {
                @Override
                public LauncherActivityInfo get(int index) {
                    throw new IndexOutOfBoundsException("Index: " + index);
                }

                @Override
                public int size() {
                    if (Thread.currentThread() == here) atOnce[0] = true;
                    return 0;
                }
            });
            if (atOnce[0]) return m;
        }
        return updaterSteps.get(0);
    }

    // ----------------------------------------------------------------------------------------------------- One UI

    /** One UI shows [item] on a screen of its own. */
    private static void track(Object item) {
        if (item == null) return;
        boolean known = !keep(items, item);
        Handler h = handler;
        if (h == null || clocks.isEmpty()) return;
        // (Over another app, in the edge panel, the clocks aren't drawn each minute: draw.)
        if (known && minute() == drawnMinute) return;
        // (A clock's stored picture is from another time.)
        h.post(() -> giveLoaded(h, item, LOAD_LOOKS));
    }

    /** How often, and how far apart, a new item's icon is looked at until the launcher has loaded it. */
    private static final int LOAD_LOOKS = 20;
    private static final long LOAD_LOOK_MS = 250;

    /** On the clock thread: [item] gets its clock, once the launcher has loaded its icon. */
    private static void giveLoaded(Handler h, Object item, int looks) {
        try {
            if (!give(item, new HashMap<>(), false) && looks > 1) h.postDelayed(() -> giveLoaded(h, item, looks - 1), LOAD_LOOK_MS);
        } catch (Throwable t) {
            ModuleMain.log("pack clock not drawn again: " + t);
        }
    }

    private static void drawSamsung() throws ReflectiveOperationException {
        Map<String, Drawable> icons = new HashMap<>();
        for (Object item : kept(items)) give(item, icons, false);
        OneUiIcons.drawPairs(key -> clockKey(key) != null && !drawnByOneUi(key));
        if (folders == null) return;
        for (Object folder : kept(folders)) drawFolder(folder, icons);
    }

    /** The clocks in [folder], and its small picture with them. */
    private static void drawFolder(Object folder, Map<String, Drawable> icons) throws ReflectiveOperationException {
        Object children = folderChildren.invoke(folder);
        if (!(children instanceof Map)) return;
        List<Object> all;
        try {
            all = new ArrayList<>(((Map<?, ?>) children).keySet());
        } catch (java.util.ConcurrentModificationException e) {
            // (An app is being put in or taken out: its new picture is drawn with it, the clock with the next minute.)
            return;
        }
        boolean clock = false;
        for (Object item : all) {
            if (itemComponent.getDeclaringClass().isInstance(item) && isClock(item)) clock |= give(item, icons, true);
        }
        if (clock) changed(folder);
    }

    /** [folder] makes its small picture again: on the main thread, after icons just given to its apps, which arrive there as well. */
    private static void changed(Object folder) {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                Object flow = itemChanged.invoke(folderEvent.invoke(folder));
                if (flow != null) emit.invoke(flow, unit, PackLaunchers.continuation(folder.getClass().getClassLoader(), r -> {}));
            } catch (Throwable t) {
                ModuleMain.log("small picture of a folder not drawn again: " + t);
            }
        });
    }

    /** On the main thread: [item] was given another icon in [shown], its LiveData: so is its folder, and a clock gets the time. */
    static void shownAnew(Object item, Object shown) throws ReflectiveOperationException {
        Handler h = handler;
        if (h != null && isClock(item)) h.post(() -> giveLoaded(h, item, LOAD_LOOKS));
        if (folders == null) return;
        for (Object folder : kept(folders)) {
            if (!(folderChildren.invoke(folder) instanceof Map<?, ?> children)) continue;
            for (Object child : children.keySet()) {
                if (!itemComponent.getDeclaringClass().isInstance(child) || itemIcon.invoke(child) != shown) continue;
                changed(folder);
                break;
            }
        }
    }

    /** Whether One UI draws the icon of [key] itself, its own clock's; not one on the home screen with a Monet icon. */
    private static boolean drawnByOneUi(Object key) throws ReflectiveOperationException {
        return SAMSUNG_CLOCK.equals(((ComponentName) keyComponent.invoke(key)).getPackageName()) && !OneUiHome.apart(key);
    }

    /** Whether [item]'s icon is a clock from here. */
    private static boolean isClock(Object item) throws ReflectiveOperationException {
        return clockKey(itemComponent.invoke(item)) != null;
    }

    /** The clock from here that One UI's [key] (a component and its user) stands for, as [clocks] knows it; null for any other app. */
    private static String clockKey(Object key) throws ReflectiveOperationException {
        Object cn = key == null ? null : keyComponent.invoke(key);
        Object user = key == null ? null : keyUser.invoke(key);
        String app = cn instanceof ComponentName c && user instanceof UserHandle u ? key(c, u) + (OneUiHome.isHome(key) ? HOME : "") : null;
        return app != null && clocks.containsKey(app) ? app : null;
    }

    /** The clocks asked for in minute [askedMinute], by app and size (followAsked). */
    private static final Map<String, Bitmap> asked = new HashMap<>();
    private static int askedMinute = -1;

    /** They are drawn anew when asked for again, within the same minute, too. */
    private static void forgetAsked() {
        synchronized (asked) {
            askedMinute = -1;
        }
    }

    /**
     * One UI keeps the icon of each app it has loaded, a clock as it was then, and recents and app pairs show that one:
     * [source], the class it asks for icons, gives a clock from here at the time.
     */
    static void followAsked(XposedInterface x, ClassLoader cl, Class<?> source) {
        Class<?> answer = Ref.find("com.honeyspace.sdk.source.entity.IconAndLabel", cl);
        Method icon = Ref.method(answer, "getIcon");
        Method label = Ref.method(answer, "getLabel");
        Method copy = Ref.method(answer, "copy", Bitmap.class, CharSequence.class);
        Method ask = null;
        for (Method m : Ref.methods(source)) if ("getAppIconAndLabel".equals(m.getName()) && !Modifier.isStatic(m.getModifiers())) ask = m;
        if (icon == null || label == null || copy == null || ask == null || liveIcon == null) {
            ModuleMain.log("clocks in recents show as stored: no icon source");
            return;
        }
        x.hook(ask).intercept(chain -> {
            Object r = chain.proceed();
            // (Not one still to come: that is made at the time, or shown by an item, which gets its clock.)
            if (clocks.isEmpty() || !answer.isInstance(r)) return r;
            try {
                String app = clockKey(chain.getArg(0));
                Bitmap old = app == null ? null : (Bitmap) icon.invoke(r);
                Bitmap now = old == null || old.getWidth() <= 1 ? null : askedClock(app, chain.getArg(0), old.getWidth());
                return now == null ? r : copy.invoke(r, now, label.invoke(r));
            } catch (Throwable t) {
                ModuleMain.log("clock shown as stored: " + t);
                return r;
            }
        });
    }

    private static Bitmap askedClock(String app, Object key, int size) throws ReflectiveOperationException {
        synchronized (asked) {
            if (askedMinute != minute()) {
                asked.clear();
                askedMinute = minute();
            }
            Bitmap b = asked.get(app + size);
            Context ctx = StatusReport.application();
            if (b != null || ctx == null || !(OneUiHome.drawn(key, () -> liveIcon.invoke(liveIcons, ctx, key)) instanceof Drawable d)) return b;
            b = picture(d, size);
            asked.put(app + size, b);
            return b;
        }
    }

    private static Bitmap picture(Drawable d, int size) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, size, size);
        d.draw(new Canvas(b));
        return b;
    }

    /**
     * [item]'s icon, when it is a clock from here, becomes the clock at the time, as large as the one it has ([icons]:
     * those already drawn). Samsung's own clock app only [inFolder]: elsewhere One UI draws it itself. False while the
     * launcher is still loading the icon: one to come is a picture of one pixel (IconAndLabel.LOW_RES_ICON), and a clock
     * of that size would stay.
     */
    private static boolean give(Object item, Map<String, Drawable> icons, boolean inFolder) throws ReflectiveOperationException {
        Object key = itemComponent.invoke(item);
        String app = clockKey(key);
        if (app == null || !inFolder && drawnByOneUi(key)) return true;
        Context ctx = StatusReport.application();
        if (ctx == null) return true;
        Object live = itemIcon.invoke(item);
        Object old = Ref.call(live, "getValue");
        int size = old instanceof Drawable ? ((Drawable) old).getIntrinsicWidth() : 0;
        if (size <= 1) return false;
        Drawable d = icons.get(app);
        if (d == null) {
            Object made = OneUiHome.drawn(key, () -> liveIcon.invoke(liveIcons, ctx, key));
            if (!(made instanceof Drawable)) return true;
            d = (Drawable) made;
            icons.put(app, d);
        }
        Method post = Ref.method(live.getClass(), "postValue", Object.class);
        if (post != null) post.invoke(live, new BitmapDrawable(ctx.getResources(), picture(d, size)));
        return true;
    }
}
