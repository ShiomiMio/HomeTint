// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;
import io.github.libxposed.api.XposedInterface;
import moe.shiomi.hometint.core.IconRender;
import moe.shiomi.hometint.core.Keys;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Icon packs on launchers HomeTint draws no Monet icons on (Keys.PACK_LAUNCHERS), through the icons they ask the
 * framework for, and colour icons set in HomeTint in the pack's place. Both show icons as pictures: clocks are
 * drawn again each minute (PackClocks).
 *
 * <ul>
 *   <li>One UI Home (reads no icon packs): the pack chosen in HomeTint's settings, with all of its format, where it
 *       asks for an app's icon (LauncherActivityInfoWrapper.semGetBadgedIconForIconTray); a change empties its stored
 *       icons and loads them again (IconSource.clearIconCacheAndDB, reload).</li>
 *   <li>vivo's launcher (its framework applies the pack chosen in its settings, without calendars, clocks, role
 *       icons, more than one back plate and the picture on top): those added where it asks for an app's icon (LauncherActivityInfo.getIcon); a change draws the apps they
 *       are for again, as after an update of the app (LauncherApps.Callback.onPackageChanged).</li>
 * </ul>
 */
final class PackLaunchers {
    private PackLaunchers() {}

    private static volatile boolean active;
    private static volatile ClassLoader classLoader;
    /** Drawables made here, so a nested lookup doesn't draw the pack twice. */
    private static final Set<Drawable> made = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    /** Time after the launcher starts before its icons are drawn again (its cached ones may be from another pack). */
    private static final long START_REFRESH_MS = 5000;
    /** Time from that until vivo's launcher is told again: by then it has loaded its home screen and apps. */
    private static final long SECOND_REFRESH_MS = 25000;

    static boolean active() {
        return active;
    }

    private static boolean samsung() {
        return Keys.SAMSUNG_LAUNCHER.equals(ModuleMain.launcher);
    }

    static void install(XposedInterface x, ClassLoader cl) {
        LiveConfig.attach(cl);
        PackLayer.attach(null, cl);
        PackLayer.clocks = PackClocks.install(x, cl, samsung()) ? PackLayer.Clocks.PICTURE : PackLayer.Clocks.AS_DRAWN;
        classLoader = cl;
        Method lookup;
        if (samsung()) {
            Class<?> wrapper = Ref.find("com.honeyspace.common.wrapper.LauncherActivityInfoWrapper", cl);
            lookup = Ref.declared(wrapper, "semGetBadgedIconForIconTray", LauncherActivityInfo.class, int.class);
            if (lookup == null) throw new IllegalStateException("launcher has no LauncherActivityInfoWrapper.semGetBadgedIconForIconTray");
        } else {
            lookup = Ref.declared(LauncherActivityInfo.class, "getIcon", int.class);
            if (lookup == null) throw new IllegalStateException("framework has no LauncherActivityInfo.getIcon");
        }
        final boolean full = samsung();
        if (!full) hookHit(x, cl);
        x.hook(lookup).intercept(chain -> {
            Object r = chain.proceed();
            Object arg = full ? chain.getArg(0) : chain.getThisObject();
            if (!(r instanceof Drawable) || !(arg instanceof LauncherActivityInfo) || made.contains(r)) return r;
            LauncherActivityInfo lai = (LauncherActivityInfo) arg;
            try {
                Drawable d = icon(lai, (Drawable) r, full);
                String component = lai.getComponentName().flattenToString();
                PackClocks.note(lai, d != null && isClock(PackLayer.active(context()), lai.getComponentName()));
                if (d == null) {
                    supplied.remove(component);
                    return r;
                }
                supplied.add(component);
                made.add(d);
                return d;
            } catch (Throwable t) {
                ModuleMain.log("icon for " + lai.getComponentName().getPackageName() + " left as it is: " + t);
                return r;
            }
        });
        active = true;
        Handler main = new Handler(Looper.getMainLooper());
        // (Posted: the application is there by then.)
        main.post(() -> {
            Thread t = new Thread(PackLaunchers::findClocks, "HomeTint-pack");
            t.setPriority(Thread.NORM_PRIORITY - 1);
            t.start();
        });
        main.postDelayed(PackLaunchers::startRefresh, START_REFRESH_MS);
    }

    /** The components whose icon came from here last (vivo: hookHit). */
    private static final Set<String> supplied = ConcurrentHashMap.newKeySet();

    /**
     * vivo's framework puts an icon the pack's map doesn't list on the pack's back plate, smaller
     * (IconRedrawManger.createIconBitmap asks ThirdPartyIconPackHelper.isIconHit, its only caller). One from here stands
     * for the pack's own: a picture is drawn as it is, another drawable cut to the icon shape.
     */
    private static void hookHit(XposedInterface x, ClassLoader cl) {
        try {
            Method hit = Ref.declared(Ref.find("com.vivo.content.iconsplit.ThirdPartyIconPackHelper", cl), "isIconHit", String.class, String.class);
            if (hit == null) {
                ModuleMain.log("icons added to the pack show on its back plate: no pack helper");
                return;
            }
            x.hook(hit).intercept(chain -> {
                Object known = chain.proceed();
                if (Boolean.TRUE.equals(known)) return known;
                Object pkg = chain.getArg(0);
                Object cls = chain.getArg(1);
                return pkg instanceof String && cls instanceof String
                        && supplied.contains(new ComponentName((String) pkg, (String) cls).flattenToString()) ? Boolean.TRUE : known;
            });
        } catch (Throwable t) {
            ModuleMain.log("icons added to the pack show on its back plate: " + t);
        }
    }

    /** The pack's icon for [lai] in place of the launcher's [own] ([full]: everything, else what the framework leaves out). */
    private static Drawable icon(LauncherActivityInfo lai, Drawable own, boolean full) {
        Context ctx = context();
        if (ctx == null) return null;
        // (Dark mode is known from the first icon on.)
        LiveConfig.ensureWatched();
        PackSource p = PackLayer.active(ctx);
        if (p == null) return null;
        ComponentName cn = lai.getComponentName();
        // A colour icon set in HomeTint shows in the pack's place; the system's own icon ("-") leaves the app's alone.
        LiveConfig.ColorIcon color = LiveConfig.colorFor(cn.getPackageName(), cn.getClassName());
        Bitmap picture = color == null ? null
                : color.bitmap(Math.round(64 * ctx.getResources().getDisplayMetrics().density));
        Drawable clock = picture == null ? null : LibraryLive.colorClock(ctx, cn);
        if (clock != null) return badged(ctx, clock, lai.getUser(), full);
        if (picture != null) return badged(ctx, shown(ctx, picture, color.shaped, full), lai.getUser(), full);
        if (LiveConfig.colorSet(cn.getPackageName(), cn.getClassName())) return null;
        // (A work profile's icon comes with its badge: without it on the pack's plate, which gets one of its own.)
        Drawable plain = full && !Process.myUserHandle().equals(lai.getUser()) ? lai.getIcon(0) : null;
        Drawable d = full ? PackLayer.full(ctx, p, cn, plain != null ? plain : own) : PackLayer.rest(ctx, p, cn, own);
        return d == null ? null : badged(ctx, d, lai.getUser(), full);
    }

    /** Whether [cn] shows a clock from here, drawn again each minute: a library's colour clock, else the pack's. */
    private static boolean isClock(PackSource p, ComponentName cn) {
        if (p == null || PackLayer.clocks != PackLayer.Clocks.PICTURE) return false;
        String pkg = cn.getPackageName();
        if (LiveConfig.colorSet(pkg, cn.getClassName())) {
            return LibraryLive.hasColorClock(cn) && LiveConfig.colorFor(pkg, cn.getClassName()) != null;
        }
        String item = p.itemFor(cn);
        return item != null && p.clocks.containsKey(item);
    }

    /** A colour icon's [picture]: as made, or, for one cut to the icon shape ([shaped]), its painted part filling the shape. */
    private static Drawable shown(Context ctx, Bitmap picture, boolean shaped, boolean full) {
        if (!shaped) {
            // (vivo's framework may change the picture it is given, its colour space: a copy of the kept one.)
            Bitmap own = full ? null : picture.copy(Bitmap.Config.ARGB_8888, false);
            return new BitmapDrawable(ctx.getResources(), own != null ? own : picture);
        }
        Rect c = ColorLayer.contentOf(picture);
        if (!c.intersect(0, 0, picture.getWidth(), picture.getHeight())) c.set(0, 0, picture.getWidth(), picture.getHeight());
        Bitmap art = Bitmap.createBitmap(c.width(), c.height(), Bitmap.Config.ARGB_8888);
        new Canvas(art).drawBitmap(picture, c, new Rect(0, 0, art.getWidth(), art.getHeight()), new Paint(Paint.FILTER_BITMAP_FLAG));
        // Over the colour along its edge, as the app shows it (IconRender.cutToShape): both launchers cut an adaptive
        // icon to their shape.
        return new AdaptiveIconDrawable(new ColorDrawable(IconRender.edgeColor(picture, c)),
                new InsetDrawable(new BitmapDrawable(ctx.getResources(), art), Launcher3Hooks.OUTSIDE));
    }

    /**
     * [d] for an app of [user]: One UI's lookup gives a work profile's icon with its badge. vivo's gives it without and the
     * launcher adds it; a badged one would be a plain picture to it, larger than the icons around it.
     */
    private static Drawable badged(Context ctx, Drawable d, UserHandle user, boolean full) {
        return !full || Process.myUserHandle().equals(user) ? d : ctx.getPackageManager().getUserBadgedIcon(d, user);
    }

    private static Context context() {
        return StatusReport.application();
    }

    /**
     * At start, off the main thread: reads the pack, and finds the clocks. The launcher's icons may all be stored ones,
     * drawn before this start: the clocks among them show an old time, and are not asked for again.
     */
    private static void findClocks() {
        Context ctx = context();
        try {
            LauncherApps apps = ctx == null ? null : ctx.getSystemService(LauncherApps.class);
            PackSource p = PackLayer.active(ctx);
            if (apps == null || p == null) return;
            for (UserHandle user : apps.getProfiles()) noteClocks(p, apps.getActivityList(null, user));
        } catch (Throwable t) {
            ModuleMain.log("pack clocks not looked up at start: " + t);
        }
    }

    private static void noteClocks(PackSource p, List<LauncherActivityInfo> activities) {
        for (LauncherActivityInfo lai : activities) PackClocks.note(lai, isClock(p, lai.getComponentName()));
    }

    /**
     * At start: the icons the launcher kept from before may be another pack's or another day's (they changed while it was
     * away). vivo's drops what it is told while it is still loading, so it is told a second time.
     */
    private static void startRefresh() {
        Context ctx = context();
        if (ctx != null) LiveConfig.watchDate(ctx);
        refresh(samsung());
        if (!samsung()) new Handler(Looper.getMainLooper()).postDelayed(PackLaunchers::refresh, SECOND_REFRESH_MS);
    }

    /** After a config change (or a new day, for a calendar): the launcher draws the pack's icons again. */
    static void refresh() {
        refresh(true);
    }

    /** [last]: the icons count as drawn afterwards; else the next refresh asks for the same ones again. */
    private static synchronized void refresh(boolean last) {
        Context ctx = context();
        ClassLoader cl = classLoader;
        if (ctx == null || cl == null) return;
        try {
            PackSource p = PackLayer.active(ctx);
            LauncherApps apps = ctx.getSystemService(LauncherApps.class);
            if (apps == null) return;
            Map<UserHandle, List<LauncherActivityInfo>> all = new HashMap<>();
            for (UserHandle user : apps.getProfiles()) all.put(user, apps.getActivityList(null, user));
            for (List<LauncherActivityInfo> of : all.values()) noteClocks(p, of);
            Map<String, String> now = states(ctx, p, all);
            Map<String, String> before = drawn();
            if (now.equals(before)) return;
            if (samsung()) {
                // Hilt's singleton entry point, as the launcher's own code reaches its sources.
                Object component = Ref.call(ctx, "generatedComponent");
                Class<?> entry = Ref.find("com.honeyspace.common.di.SingletonEntryPoint", cl);
                Class<?> system = Ref.find("com.honeyspace.sdk.HoneySystemSource", cl);
                Class<?> icons = Ref.find("com.honeyspace.sdk.source.IconSource", cl);
                if (entry == null || system == null || icons == null || !entry.isInstance(component)) {
                    ModuleMain.log("icon pack applies after the launcher restarts: no icon source");
                    return;
                }
                Object sys = entry.getMethod("getHoneySystemSource").invoke(component);
                Object source = sys == null ? null : system.getMethod("getIconSource").invoke(sys);
                if (source == null) return;
                // reload means "dark mode may have changed": it does nothing while this is the mode it last loaded in.
                // Without it, it drops the pictures in memory and has every icon loaded again, from the launcher's own
                // database: the stored ones have to go first.
                Method reload = icons.getMethod("reload", String.class);
                clearStored(cl, icons, source, () -> {
                    try {
                        ctx.getSharedPreferences("com.sec.android.app.launcher.prefs.IconCache", Context.MODE_PRIVATE).edit()
                                .remove("dark_mode_icon_enabled").apply();
                        reload.invoke(source, REASON);
                    } catch (Throwable t) {
                        ModuleMain.log("icon pack applies after the launcher restarts: " + t);
                    }
                });
            } else {
                for (Map.Entry<UserHandle, List<LauncherActivityInfo>> e : all.entrySet()) {
                    List<LauncherActivityInfo> changed = new ArrayList<>();
                    for (LauncherActivityInfo lai : e.getValue()) {
                        String pkg = lai.getComponentName().getPackageName();
                        if (!Objects.equals(now.get(pkg), before.get(pkg))) changed.add(lai);
                    }
                    if (!changed.isEmpty()) redraw(apps, cl, e.getKey(), changed);
                }
            }
            if (last) keepDrawn(now);
        } catch (Throwable t) {
            ModuleMain.log("icon pack applies after the launcher restarts: " + t);
        }
    }

    /** What One UI Home's log names as the cause. */
    private static final String REASON = "HomeTint icon pack";

    /** One UI: empties the database the launcher keeps its icons in (a Kotlin suspend function), then runs [then]. */
    private static void clearStored(ClassLoader cl, Class<?> icons, Object source, Runnable then) throws ReflectiveOperationException {
        Class<?> continuation = Class.forName("kotlin.coroutines.Continuation", false, cl);
        Object context = Class.forName("kotlin.coroutines.EmptyCoroutineContext", true, cl).getField("INSTANCE").get(null);
        AtomicBoolean ran = new AtomicBoolean();
        Runnable once = () -> {
            if (ran.compareAndSet(false, true)) then.run();
        };
        Object done = Proxy.newProxyInstance(cl, new Class<?>[]{continuation}, (proxy, m, args) -> {
            switch (m.getName()) {
                case "getContext":
                    return context;
                case "resumeWith":
                    once.run();
                    return null;
                case "equals":
                    return proxy == args[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                default:
                    return m.getReturnType() == String.class ? REASON : null;
            }
        });
        Object r = icons.getMethod("clearIconCacheAndDB", String.class, boolean.class, boolean.class, continuation)
                .invoke(source, REASON, false, false, done);
        // (Not suspended: it is done already, and doesn't call back.)
        if (!"COROUTINE_SUSPENDED".equals(String.valueOf(r))) once.run();
    }

    /**
     * The icon state (LiveConfig.forPackage) of each app with an icon of its own from here: a colour icon in the pack's
     * place, what the launcher leaves out of the pack (PackLayer.gives). One UI, where the whole pack comes from here: "" for all the others.
     * Empty without a pack.
     */
    private static Map<String, String> states(Context ctx, PackSource p, Map<UserHandle, List<LauncherActivityInfo>> all) {
        Map<String, String> now = new HashMap<>();
        if (p == null) return now;
        if (samsung()) now.put("", LiveConfig.forPackage(""));
        for (List<LauncherActivityInfo> of : all.values()) for (LauncherActivityInfo lai : of) {
            ComponentName cn = lai.getComponentName();
            String pkg = cn.getPackageName();
            if (!now.containsKey(pkg) && (LiveConfig.colorSet(pkg, cn.getClassName())
                    || (samsung() ? p.hasCalendar(pkg) || p.keywordFor(ctx, pkg) != null : PackLayer.gives(ctx, p, pkg)))) now.put(pkg, LiveConfig.forPackage(pkg));
        }
        return now;
    }

    /**
     * The states the launcher's icons were last drawn with. Both launchers keep their pictures over a restart, so these
     * are kept too, beside the crash guard's file: one "package=state" a line.
     */
    private static Map<String, String> drawn;

    private static File drawnFile() {
        return new File(CrashGuard.dir(), "pack_icons");
    }

    private static Map<String, String> drawn() {
        if (drawn != null) return drawn;
        Map<String, String> m = new HashMap<>();
        File f = drawnFile();
        if (f.isFile()) try {
            for (String l : Files.readAllLines(f.toPath())) {
                int eq = l.indexOf('=');
                if (eq >= 0) m.put(l.substring(0, eq), l.substring(eq + 1));
            }
        } catch (IOException | RuntimeException e) {
            // (Drawn again once.)
            m.clear();
        }
        return drawn = m;
    }

    private static void keepDrawn(Map<String, String> now) {
        drawn = now;
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : now.entrySet()) b.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        try {
            if (now.isEmpty()) Files.deleteIfExists(drawnFile().toPath());
            else Files.write(drawnFile().toPath(), b.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            ModuleMain.log("drawn icons not noted, drawn again at the next start: " + e);
        }
    }

    /**
     * vivo: [activities] of [user] drawn again, as after an update of their apps: the launcher's own listener
     * (LauncherApps.Callback.onPackageChanged) reloads their icons and shows them everywhere. Where it can't be reached,
     * its icon cache takes the new ones (IconManager.updateIconDrawable), which show once it draws the icon again.
     */
    private static void redraw(LauncherApps apps, ClassLoader cl, UserHandle user, List<LauncherActivityInfo> activities)
            throws ReflectiveOperationException {
        List<Object> listeners = new ArrayList<>();
        // (The framework guards the list with the LauncherApps itself.)
        synchronized (apps) {
            Object all = Ref.get(apps, "mCallbacks");
            if (all instanceof List) listeners.addAll((List<?>) all);
        }
        Set<String> packages = new HashSet<>();
        for (LauncherActivityInfo lai : activities) packages.add(lai.getComponentName().getPackageName());
        boolean told = false;
        for (Object l : listeners) {
            Method changed = Ref.method(l.getClass(), "postOnPackageChanged", String.class, UserHandle.class);
            if (changed == null) continue;
            for (String pkg : packages) changed.invoke(l, pkg, user);
            told = true;
        }
        if (told) return;
        Class<?> manager = null;
        for (String name : ICON_MANAGERS) if (manager == null) manager = Ref.find(name, cl);
        Object m = manager == null ? null : Ref.callStatic(manager, "getInstance");
        Method update = Ref.method(manager, "updateIconDrawable", LauncherActivityInfo.class);
        if (m == null || update == null) {
            ModuleMain.log("icon pack applies after the launcher restarts: no icon cache");
            return;
        }
        for (LauncherActivityInfo lai : activities) update.invoke(m, lai);
    }

    /** vivo's icon cache by launcher version (OriginOS 6's 17.0 first). */
    static final String[] ICON_MANAGERS = {"com.bbk.launcher2.icon.data.iconcache.IconManager",
            "com.bbk.launcher2.data.iconcache.IconManager"};
}
