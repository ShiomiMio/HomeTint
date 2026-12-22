// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.app.Activity;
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
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.UserHandle;
import io.github.libxposed.api.XposedInterface;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Clocks of icon packs and libraries on One UI Home and vivo's launcher, which show icons as pictures: drawn at the
 * time (PackLayer.liveClock) and again each minute while the launcher is on screen.
 *
 * <ul>
 *   <li>One UI Home draws Samsung's own clock app each minute itself (LiveIconSupplier), through the lookup PackLaunchers
 *       hooks. Another clock app's picture is given to its icons here (AppItem.getIcon, what LiveIconSupplier sets).</li>
 *   <li>vivo's launcher does so for its own clock app (DynamicIconUpdateManager): its two steps, for the others.</li>
 * </ul>
 * Where a launcher has not the parts for this, clocks stay as the pack draws them (install returns false).
 */
final class PackClocks {
    private PackClocks() {}

    /** Samsung's clock app, drawn each minute by One UI Home itself. */
    private static final String SAMSUNG_CLOCK = "com.sec.android.app.clockpackage";
    private static final String VIVO_UPDATER = "com.bbk.launcher2.changed.dynamicicon.DynamicIconUpdateManager";

    /** Clock apps shown with a clock from here, by component and user. */
    private static final Map<String, LauncherActivityInfo> clocks = new ConcurrentHashMap<>();
    /** One UI: the items shown on its screens (their identity: an item's equals follows its content). */
    private static final List<WeakReference<Object>> items = new ArrayList<>();

    private static Method itemComponent;
    private static Method itemIcon;
    private static Method keyComponent;
    private static Method keyUser;
    /** One UI's lookup of a live icon's picture, in the shape it gives every icon (LiveIconSupplier.Companion). */
    private static Object liveIcons;
    private static Method liveIcon;
    /** vivo: its icon cache, that cache's update for an activity, and its updater's step showing updated icons. */
    private static Method cacheInstance;
    private static Method cacheUpdate;
    private static Method updaterInstance;
    private static Method updaterShow;
    static Handler handler;
    static int drawnMinute = -1;

    /** Finds what drawing clocks again takes; false where the launcher has it not. */
    static boolean install(XposedInterface x, ClassLoader cl, boolean samsung) {
        try {
            return samsung ? installSamsung(x, cl) : findVivo(cl);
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
        return true;
    }

    private static boolean findVivo(ClassLoader cl) {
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
            } else if (p.length == 2 && p[0] == updater && p[1] == List.class && m.getReturnType() == void.class
                    && (updaterShow == null || m.getName().compareTo(updaterShow.getName()) < 0)) {
                // (Two of these, for its clock and its weather app: both show whatever apps they are given.)
                updaterShow = m;
            }
        }
        if (cacheInstance == null || cacheUpdate == null || updaterInstance == null || updaterShow == null) {
            ModuleMain.log("pack clocks show as drawn: no icon updater");
            return false;
        }
        updaterInstance.setAccessible(true);
        updaterShow.setAccessible(true);
        return true;
    }

    /** [lai]'s icon now is a clock from here ([clock]) or not. */
    static void note(LauncherActivityInfo lai, boolean clock) {
        String key = key(lai.getComponentName(), lai.getUser());
        if (!clock) {
            clocks.remove(key);
            return;
        }
        if (clocks.put(key, lai) == null) start();
    }

    private static String key(ComponentName cn, UserHandle user) {
        return cn.flattenToString() + "#" + user.hashCode();
    }

    // ------------------------------------------------------------------------------------------------- each minute

    /** The launcher's activities on screen; it counts as shown until the first one stops (they started before this). */
    static final Set<Activity> started = Collections.newSetFromMap(new WeakHashMap<>());
    static volatile boolean shown = true;

    private static final long[] START_DRAWS_MS = {300, 1000, 2500, 6000, 25_000};

    private static synchronized void start() {
        Context ctx = StatusReport.application();
        if (handler != null || !(ctx instanceof Application)) return;
        HandlerThread t = new HandlerThread("HomeTint-clock", Process.THREAD_PRIORITY_BACKGROUND);
        t.start();
        handler = new Handler(t.getLooper());
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (!Intent.ACTION_TIME_TICK.equals(i.getAction())) drawnMinute = -1;
                draw();
            }
        };
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ctx.registerReceiver(r, f, null, handler, Context.RECEIVER_NOT_EXPORTED);
        else ctx.registerReceiver(r, f, null, handler);
        ((Application) ctx).registerActivityLifecycleCallbacks(new Screens());
        // (The launcher is still loading its home screen: what is not there yet keeps its stored picture.)
        for (long after : START_DRAWS_MS) handler.postDelayed(() -> {
            drawnMinute = -1;
            draw();
        }, after);
    }

    private static final class Screens implements Application.ActivityLifecycleCallbacks {
        Screens() {}

        @Override
        public void onActivityStarted(Activity a) {
            started.add(a);
            shown = true;
            handler.post(PackClocks::draw);
        }

        @Override
        public void onActivityStopped(Activity a) {
            started.remove(a);
            shown = !started.isEmpty();
        }

        @Override
        public void onActivityCreated(Activity a, Bundle b) {}

        @Override
        public void onActivityResumed(Activity a) {
            // (One that started before this, or stayed on screen under another one that stopped.)
            if (started.add(a) && !shown) {
                shown = true;
                handler.post(PackClocks::draw);
            }
        }

        @Override
        public void onActivityPaused(Activity a) {}

        @Override
        public void onActivitySaveInstanceState(Activity a, Bundle b) {}

        @Override
        public void onActivityDestroyed(Activity a) {}
    }

    /** On the clock thread: the clocks drawn again, once a minute, while the launcher is on screen. */
    static void draw() {
        int minute = (int) (System.currentTimeMillis() / 60_000);
        if (!shown || clocks.isEmpty() || minute == drawnMinute) return;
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
        if (!all.isEmpty()) updaterShow.invoke(null, updater, all);
    }

    // ----------------------------------------------------------------------------------------------------- One UI

    /** One UI shows [item] on a screen of its own. */
    private static void track(Object item) {
        if (item == null) return;
        synchronized (items) {
            for (Iterator<WeakReference<Object>> i = items.iterator(); i.hasNext(); ) {
                Object o = i.next().get();
                if (o == item) return;
                if (o == null) i.remove();
            }
            items.add(new WeakReference<>(item));
        }
        Handler h = handler;
        if (h == null || clocks.isEmpty()) return;
        // (A clock's stored picture is from another time.)
        h.post(() -> {
            try {
                give(item, new HashMap<>());
            } catch (Throwable t) {
                ModuleMain.log("pack clock not drawn again: " + t);
            }
        });
    }

    private static void drawSamsung() throws ReflectiveOperationException {
        List<Object> on = new ArrayList<>();
        synchronized (items) {
            for (WeakReference<Object> r : items) {
                Object o = r.get();
                if (o != null) on.add(o);
            }
        }
        Map<String, Drawable> icons = new HashMap<>();
        for (Object item : on) give(item, icons);
    }

    /**
     * [item]'s icon, when it is a clock from here and not Samsung's own clock app, becomes the clock at the time, as
     * large as the one it has ([icons]: those already drawn).
     */
    private static void give(Object item, Map<String, Drawable> icons) throws ReflectiveOperationException {
        Object key = itemComponent.invoke(item);
        Object cn = key == null ? null : keyComponent.invoke(key);
        Object user = key == null ? null : keyUser.invoke(key);
        if (!(cn instanceof ComponentName) || !(user instanceof UserHandle)) return;
        if (SAMSUNG_CLOCK.equals(((ComponentName) cn).getPackageName())) return;
        String app = key((ComponentName) cn, (UserHandle) user);
        Context ctx = StatusReport.application();
        if (ctx == null || !clocks.containsKey(app)) return;
        Object live = itemIcon.invoke(item);
        Object old = Ref.call(live, "getValue");
        if (!(old instanceof Drawable) || ((Drawable) old).getIntrinsicWidth() <= 0) return;
        int size = ((Drawable) old).getIntrinsicWidth();
        Drawable d = icons.get(app);
        if (d == null) {
            Object made = liveIcon.invoke(liveIcons, ctx, key);
            if (!(made instanceof Drawable)) return;
            d = (Drawable) made;
            icons.put(app, d);
        }
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, size, size);
        d.draw(new Canvas(b));
        Method post = Ref.method(live.getClass(), "postValue", Object.class);
        if (post != null) post.invoke(live, new BitmapDrawable(ctx.getResources(), b));
    }
}
