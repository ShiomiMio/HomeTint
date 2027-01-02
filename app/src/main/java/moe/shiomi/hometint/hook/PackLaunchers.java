// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;
import io.github.libxposed.api.XposedInterface;
import moe.shiomi.hometint.core.ColorLook;
import moe.shiomi.hometint.core.IconRender;
import moe.shiomi.hometint.core.Keys;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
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
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Icon packs on launchers HomeTint draws no Monet icons on (Keys.PACK_LAUNCHERS), through the icons they ask the
 * framework for, and colour icons set in HomeTint, in the pack's place or without one. Both show icons as pictures:
 * clocks are drawn again each minute (PackClocks).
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
    private static volatile XposedInterface xposed;
    /** Drawables made here, so a nested lookup doesn't draw the pack twice. */
    private static final Set<Drawable> made = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    /** Time after the launcher starts before its icons are drawn again (its cached ones may be from another pack). */
    private static final long START_REFRESH_MS = 5000;
    /** vivo's: its home screen is there by then on a fast phone. */
    private static final long VIVO_START_REFRESH_MS = 2000;
    /** Times from that until it is told again: on a slow one, and when it has loaded everything for sure. */
    private static final long SECOND_REFRESH_MS = 3000;
    private static final long LAST_REFRESH_MS = 28_000;

    static boolean active() {
        return active;
    }

    private static boolean samsung() {
        return Keys.SAMSUNG_LAUNCHER.equals(ModuleMain.launcher);
    }

    static void install(XposedInterface x, ClassLoader cl) {
        LiveConfig.attach(cl);
        PackLayer.attach(null, cl);
        if (!samsung()) VivoFolders.install(x, cl);
        PackLayer.clocks = PackClocks.install(x, cl, samsung()) ? PackLayer.Clocks.PICTURE : PackLayer.Clocks.AS_DRAWN;
        classLoader = cl;
        xposed = x;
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
        if (full) {
            OneUiShape.install(cl);
            OneUiIcons.install(x, cl);
            OneUiHome.install(x, cl);
        }
        if (!full) {
            hookHit(x, cl);
            hookDrawn(x, cl);
            hookOwnLive(x, cl);
            VivoIcons.install(x, cl);
            VivoShape.install(x, cl);
            LargerIcons.installVivo(x, cl);
        }
        x.hook(lookup).intercept(chain -> {
            Object r = chain.proceed();
            Object arg = full ? chain.getArg(0) : chain.getThisObject();
            if (!(r instanceof Drawable) || !(arg instanceof LauncherActivityInfo) || made.contains(r)) return r;
            LauncherActivityInfo lai = (LauncherActivityInfo) arg;
            boolean[] listed = VivoIcons.drawing.get();
            if (listed != null) return inColour(lai, r, listed);
            VivoIcons.drawn(lai.getComponentName());
            LiveConfig.beginIcon();
            try {
                Drawable d = icon(lai, (Drawable) r, full);
                String component = lai.getComponentName().flattenToString();
                PackClocks.note(lai, OneUiHome.forHome(lai), d != null && isClock(PackLayer.active(context()), lai, OneUiHome.monet(lai)));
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
            } finally {
                LiveConfig.endIcon(lai.getComponentName().getPackageName());
            }
        });
        active = true;
        Handler main = new Handler(Looper.getMainLooper());
        // (Posted: the application is there by then.)
        main.post(() -> worker.execute(PackLaunchers::findClocks));
        main.postDelayed(PackLaunchers::startRefresh, full ? START_REFRESH_MS : VIVO_START_REFRESH_MS);
    }

    /** The components whose icon came from here last (vivo: hookHit). */
    private static final Set<String> supplied = ConcurrentHashMap.newKeySet();

    /** vivo's app list, while Monet icons are for the home screen alone: [lai]'s icon in colour ([listed]: whether it is from here), else [own]. */
    private static Object inColour(LauncherActivityInfo lai, Object own, boolean[] listed) {
        try {
            Drawable d = colour(context(), lai, false, false);
            if (d == null) return own;
            listed[0] = true;
            made.add(d);
            return d;
        } catch (RuntimeException e) {
            ModuleMain.log("icon for " + lai.getComponentName().getPackageName() + " in the app list left as it is: " + e);
            return own;
        }
    }

    /** vivo: whether [lai]'s icon in colour is one that changes with the time: the launcher's own live one, or a library's clock. */
    static boolean liveInColour(LauncherActivityInfo lai) {
        ComponentName cn = lai.getComponentName();
        boolean set = LiveConfig.colorFor(cn.getPackageName(), cn.getClassName()) != null;
        boolean live = set ? LibraryLive.hasColorClock(cn) : OWN_LIVE.contains(cn.getPackageName());
        PackClocks.noteListed(lai, live && set);
        return live;
    }

    /** vivo: whether the icon of [pkg]'s activity [cls] being drawn is from here. */
    private static boolean drawnHere(String pkg, String cls) {
        boolean[] listed = VivoIcons.drawing.get();
        return listed != null ? listed[0] : supplied.contains(new ComponentName(pkg, cls).flattenToString());
    }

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

    /**
     * One UI: what goes in place of the icon [own] (null: there is none yet) of app [pkg] of [user], of its activity
     * [cls] or, where the launcher has no such one, of its first; null where the app's own stays. [badge]: with the profile's.
     */
    static Drawable instead(String pkg, String cls, UserHandle user, Drawable own, boolean badge) {
        Context ctx = context();
        LauncherApps apps = ctx == null ? null : ctx.getSystemService(LauncherApps.class);
        LauncherActivityInfo of = null;
        if (apps != null) for (LauncherActivityInfo lai : apps.getActivityList(pkg, user)) {
            if (of == null || lai.getComponentName().getClassName().equals(cls)) of = lai;
        }
        if (of == null) return null;
        LiveConfig.beginIcon();
        try {
            return icon(of, own != null ? own : of.getIcon(0), true, badge);
        } finally {
            LiveConfig.endIcon(pkg);
        }
    }

    /** vivo's launcher draws these apps' icons itself (a clock, a calendar, the weather): it asks for none. */
    private static final Set<String> OWN_LIVE = Set.of("com.android.BBKClock", "com.android.deskclock", "com.bbk.calendar", "com.vivo.weather");

    /**
     * vivo's word on what the user gave an app as its icon (0: nothing, 1: another icon), which its own live icons stay
     * out for: the class by launcher version, renamed in each, and the method's name there. In a version not listed it is
     * looked for in the launcher's code, once (CodeSearch): its class is the one with this text for the log.
     */
    private static final String[][] CHOSEN_ICONS = {{"s3.c", "A"}};
    private static final String CHOSEN_LOG = "Launcher.CustomIconResourceHandler";
    /** What was found for which version: the launcher's file as it was, the class and the method (nothing where there is none). */
    private static final String CHOSEN_FILE = "own_live";

    /** Without a pack, vivo's own live clock, calendar and weather icons leave room for a Monet icon or a colour icon set in HomeTint. */
    private static void hookOwnLive(XposedInterface x, ClassLoader cl) {
        for (String[] at : CHOSEN_ICONS) if (hookChosen(x, cl, at)) return;
        // (Once the launcher is up: not while it starts.)
        ownLiveOpen = true;
        String[] noted = notedChosen();
        if (noted != null && (noted.length != 3 || hookChosen(x, cl, new String[]{noted[1], noted[2]}))) ownLiveOpen = false;
    }

    /** Whether vivo's word on chosen icons is still to be looked for in the launcher's code. */
    private static volatile boolean ownLiveOpen;

    /** On the worker, after the start: looks for it, and has the apps it is for drawn again. */
    private static void findOwnLive() {
        XposedInterface x = xposed;
        ClassLoader cl = classLoader;
        String apk = ModuleMain.launcherApk;
        if (!ownLiveOpen || x == null || cl == null || apk == null) return;
        ownLiveOpen = false;
        try {
            String[] found = CodeSearch.lookup(new File(apk), CHOSEN_LOG);
            boolean hooked = found != null && hookChosen(x, cl, found);
            CrashGuard.replace(new File(CrashGuard.dir(), CHOSEN_FILE), version(apk) + (hooked ? "\n" + found[0] + "\n" + found[1] : ""));
            if (!hooked) {
                ModuleMain.log("the launcher's own live clock, calendar and weather icons stay: not found in this version");
                return;
            }
            ModuleMain.log("the launcher's own live icons: " + found[0] + "." + found[1]);
            Map<String, String> states = new HashMap<>(drawn());
            for (String pkg : OWN_LIVE) states.computeIfPresent(pkg, (app, state) -> NOT_STORED);
            keepDrawn(states);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            ModuleMain.log("the launcher's own live clock, calendar and weather icons stay: " + e);
        }
    }

    /** What was found in this version of the launcher before: its file, the class and the method, or its file alone; null when it wasn't looked for yet. */
    private static String[] notedChosen() {
        File f = new File(CrashGuard.dir(), CHOSEN_FILE);
        if (!f.isFile()) return null;
        try {
            String[] noted = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n");
            String apk = ModuleMain.launcherApk;
            return apk != null && noted[0].equals(version(apk)) ? noted : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** The launcher's file [apk] as it is now: another one after each update. */
    private static String version(String apk) {
        File f = new File(apk);
        return apk + ' ' + f.length() + ' ' + f.lastModified();
    }

    /** Hooks vivo's word on chosen icons, the method [at] this class and name; whether it is there. */
    private static boolean hookChosen(XposedInterface x, ClassLoader cl, String[] at) {
        Class<?> c = Ref.find(at[0], cl);
        // (By its shape, too: in another version this may be the name of something else.)
        boolean kept = false;
        if (c != null) for (Field f : c.getDeclaredFields()) kept |= f.getType() == ConcurrentHashMap.class;
        Method chosen = kept ? Ref.declared(c, at[1], String.class, String.class) : null;
        if (chosen == null || chosen.getReturnType() != int.class || !Modifier.isStatic(chosen.getModifiers())) return false;
        x.hook(chosen).intercept(chain -> {
            Object r = chain.proceed();
            if (!Integer.valueOf(0).equals(r) || !(chain.getArg(0) instanceof String pkg) || !OWN_LIVE.contains(pkg)) return r;
            // (Asked for the app alone, too, as for its size when enlarged: its main activity's.)
            String cls = chain.getArg(1) instanceof String of ? of : String.valueOf(MonetPictures.mainOf(pkg));
            Context ctx = context();
            // (One it has and that can be read: else vivo's own is better than a still one.)
            if (ctx != null && VivoIcons.drawing.get() == null && MonetPictures.on() && MonetPictures.has(new ComponentName(pkg, cls))) return 1;
            LiveConfig.ColorIcon color = LiveConfig.colorFor(pkg, cls);
            // (It asks each time it draws the clock's icon, on the main thread: nothing is drawn for the answer.)
            return ctx != null && color != null && color.readable(size(ctx)) ? 1 : r;
        });
        return true;
    }

    /**
     * vivo's framework reads a pack again when another one is chosen, not when the same one was updated: its back plate,
     * scale and icons would stay the old version's until the launcher restarts.
     */
    static void packReplaced() {
        if (!active || samsung()) return;
        try {
            Class<?> helper = Ref.find("com.vivo.content.iconsplit.ThirdPartyIconPackHelper", classLoader);
            Object known = Ref.callStatic(helper, "getInstance");
            Field none = helper == null ? null : Ref.field(helper, "EMPTY_CACHE");
            if (known == null || none == null || !Ref.set(known, "mCache", none.get(null))) throw new NoSuchFieldException("mCache");
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("the updated icon pack is read again after the launcher restarts: " + e);
        }
    }

    /**
     * vivo: what the enlarged icon of activity [info] is made of in place of the app's own icon, which the launcher takes
     * while no pack is chosen (LargerIcons.installVivo); null: that one.
     */
    static Drawable enlarged(ActivityInfo info, Drawable own) {
        Context ctx = context();
        LauncherApps apps = ctx == null ? null : ctx.getSystemService(LauncherApps.class);
        if (apps == null) return null;
        for (LauncherActivityInfo lai : apps.getActivityList(info.packageName, Process.myUserHandle())) {
            if (!lai.getComponentName().getClassName().equals(info.name)) continue;
            Drawable d = icon(lai, own, false);
            if (d instanceof BitmapDrawable picture && picture.getBitmap() != null && IconRender.isPlate(picture.getBitmap())) {
                d = FilledIcon.of(ctx, picture.getBitmap(), true, null);
            }
            // (Dark icons all get the same dark plate: only a Monet icon is made for one.)
            boolean light = !LiveConfig.isNight(ctx.getResources().getConfiguration());
            if (d instanceof AdaptiveIconDrawable whole) {
                boolean monet = MonetPictures.on() && MonetPictures.wanted(lai.getComponentName());
                return (light || monet) && whole.getBackground() instanceof ColorDrawable back
                        ? onPlate(ctx, whole.getForeground(), LAYER, plateOf(ctx, whole.getForeground(), back.getColor())) : whole;
            }
            return d == null ? null : outlined(ctx, d);
        }
        return null;
    }

    /** The side of an adaptive icon's layers, of the part an icon shows. */
    private static final float LAYER = 1.5f;

    /** The colour behind [front] on a layer of [back]: that, or, where it is clear (a clock's picture has its plate), the one along [front]'s edge. */
    private static int plateOf(Context ctx, Drawable front, int back) {
        if (Color.alpha(back) == 255) return back;
        int side = size(ctx);
        Bitmap b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        int out = Math.round(side * (LAYER - 1) / 2);
        front.setBounds(-out, -out, side + out, side + out);
        front.draw(new Canvas(b));
        return IconRender.edgeColor(b, new Rect(0, 0, side, side));
    }

    /** [d], an icon with an outline of its own, all of it in the circle the launcher cuts: on white, or on grey when it is nearly white itself. */
    private static Drawable outlined(Context ctx, Drawable d) {
        int side = size(ctx);
        Bitmap b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, side, side);
        d.draw(new Canvas(b));
        float far = IconRender.farRadius(b);
        if (far <= 0) return d;
        return onPlate(ctx, new BitmapDrawable(ctx.getResources(), b), side / 2f / far, IconRender.isPale(b) ? Color.GRAY : Color.WHITE);
    }

    /**
     * [picture], [scale] times as large as the circle the launcher cuts an enlarged icon to, for a plate of [color]: the
     * corners, which are cut off, have the colour the launcher is to make the plate of (LargerIcons.plate).
     */
    private static Drawable onPlate(Context ctx, Drawable picture, float scale, int color) {
        int side = Math.round(108 * ctx.getResources().getDisplayMetrics().density);
        Bitmap b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        int at = Math.round(side * (1 - scale) / 2);
        picture.setBounds(at, at, side - at, side - at);
        picture.draw(new Canvas(b));
        int corner = plateSource(color);
        Path outside = new Path();
        outside.setFillType(Path.FillType.INVERSE_WINDING);
        // (Not up to the circle's edge, where some of it would be left.)
        outside.addCircle(side / 2f, side / 2f, side / 2f + 3, Path.Direction.CW);
        Paint paint = new Paint();
        paint.setColor(corner);
        new Canvas(b).drawPath(outside, paint);
        LargerIcons.plate.set(corner);
        return new BitmapDrawable(ctx.getResources(), b);
    }

    /** The colour vivo's launcher makes a plate of about [color] of: its own rule, by hue, the other way round. */
    private static int plateSource(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        plateSource(hsv);
        return Color.HSVToColor(hsv);
    }

    static void plateSource(float[] hsv) {
        boolean green = hsv[0] >= 45 && hsv[0] <= 195;
        if (hsv[1] <= 0.06f) {
            hsv[2] = Math.min(hsv[2] - (green ? 0.08f : 0.02f), 0.95f);
        } else {
            hsv[1] = Math.min(1, hsv[1] + (green ? 0.10f : 0.16f));
            hsv[2] -= green ? 0.08f : 0.02f;
        }
        hsv[2] = Math.max(hsv[2], 0.15f);
    }

    /** What an app or activity name gets added that no theme of vivo's has a picture for. */
    private static final String NOT_IN_THEME = ".hometint";
    /** Flag of IconRedrawManger.createIconBitmap: not darkened in dark mode (IconRedrawUtil.isSkipDarkPreProcessEnabled). */
    private static final int AS_BRIGHT = 0x10;

    /**
     * vivo's framework, without a pack: an app its theme has a picture for is drawn as that picture comes, whole; any
     * other is cut to the icon shape and darkened in dark mode. One from here (a colour icon set in HomeTint) is cut to the shape
     * as an app's outside the theme, but not darkened, or, when it keeps its own outline, drawn as a pack's would be.
     */
    private static void hookDrawn(XposedInterface x, ClassLoader cl) {
        Class<?> manager = Ref.find("com.vivo.content.IconRedrawManger", cl);
        Class<?> tools = Ref.find("com.vivo.content.IconRedrawUtil", cl);
        Method draw = Ref.declared(manager, "createIconBitmap", Context.class, Drawable.class, String.class, String.class, boolean.class, int.class);
        Method chosen = Ref.method(manager, "loadCustomIcon", Context.class, String.class, String.class);
        Method toBitmap = Ref.method(tools, "drawableToBitmap", Drawable.class, boolean.class, int.class);
        Method margin = Ref.method(tools, "scaleForegroundWithMargin", Bitmap.class, int.class);
        Field util = manager == null ? null : Ref.field(manager, "mIconRedrawUtil");
        Field size = manager == null ? null : Ref.field(manager, "mIconSize");
        if (draw == null || chosen == null || toBitmap == null || margin == null || util == null || size == null) {
            ModuleMain.log("colour icons take vivo's icon shape without a pack: no " + (draw == null ? "icon drawing" : "picture drawing"));
            return;
        }
        x.hook(draw).intercept(chain -> {
            Object d = chain.getArg(1);
            Object pkg = chain.getArg(2);
            Object cls = chain.getArg(3);
            if (!(d instanceof Drawable) || !(pkg instanceof String) || !(cls instanceof String) || !drawnHere((String) pkg, (String) cls)) return chain.proceed();
            Object self = chain.getThisObject();
            try {
                // (An icon picked for this app in the phone's own settings stays in front.)
                Context ctx = context();
                if (ctx == null || PackLayer.active(ctx) != null || chosen.invoke(self, chain.getArg(0), pkg, cls) != null) return chain.proceed();
                if (!(d instanceof AdaptiveIconDrawable)) {
                    Object u = util.get(self);
                    int side = size.getInt(self);
                    Object picture = side <= 0 ? null : toBitmap.invoke(u, d, true, side);
                    // (One already drawn comes back, for a cloned app and to ask before an uninstall: it has its margin.)
                    Object drawn = picture == null || !made.contains(d) ? picture : margin.invoke(u, picture, side);
                    if (drawn != null) return drawn;
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                ModuleMain.log("icon of " + pkg + " drawn as vivo draws an app's: " + e);
                return chain.proceed();
            }
            return chain.proceed(new Object[]{chain.getArg(0), d, pkg + NOT_IN_THEME, cls + NOT_IN_THEME, chain.getArg(4),
                    (Integer) chain.getArg(5) | AS_BRIGHT});
        });
    }

    /** One UI: where in the theme's shape ([plate]) a Monet glyph goes; null without one, and on other launchers. */
    static float[] glyphRoom() {
        Context ctx = context();
        return active && samsung() && ctx != null ? OneUiShape.glyphRoom(ctx) : null;
    }

    /**
     * vivo: the shape its framework and then its launcher cut icons to, in white, [size] pixels a side; null where that
     * isn't what decides it (a pack has its own) or it can't be drawn. One UI: the theme's, null without one.
     */
    static Bitmap plate(int size) {
        Context ctx = context();
        if (active && samsung() && ctx != null) return OneUiShape.plate(ctx, size);
        if (!active || ctx == null || PackLayer.packChosen()) return null;
        try {
            Class<?> manager = Ref.find("com.vivo.content.IconRedrawManger", classLoader);
            Method draw = Ref.declared(manager, "createIconBitmap", Context.class, Drawable.class, String.class, String.class, boolean.class, int.class);
            Method instance = Ref.method(manager, "getInstance", Context.class);
            if (draw == null || instance == null) return null;
            Drawable white = new AdaptiveIconDrawable(new ColorDrawable(Color.WHITE), new ColorDrawable(Color.WHITE));
            String none = moe.shiomi.hometint.BuildConfig.APPLICATION_ID + NOT_IN_THEME;
            if (!(draw.invoke(instance.invoke(null, ctx), ctx, white, none, none, false, AS_BRIGHT) instanceof Bitmap b)) return null;
            Rect at = IconRender.alphaBounds(b, 128);
            if (at == null || at.isEmpty()) return null;
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.drawBitmap(b, at, new Rect(0, 0, size, size), new Paint(Paint.FILTER_BITMAP_FLAG));
            VivoShape.cut(c, size);
            return out.extractAlpha();
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("vivo's icon shape isn't known to the app: " + e);
            return null;
        }
    }

    /**
     * The pack's icon for [lai] in place of the launcher's [own] ([full]: everything, else what the framework leaves out).
     * An archived app has none of its own any more, [own] is the system's picture of it, darkened under a cloud: only
     * what a library or the pack has for it goes in its place.
     */
    private static Drawable icon(LauncherActivityInfo lai, Drawable own, boolean full) {
        return icon(lai, own, full, full);
    }

    /** The same, with the profile's badge ([badge]) or without. */
    private static Drawable icon(LauncherActivityInfo lai, Drawable own, boolean full, boolean badge) {
        Context ctx = context();
        if (ctx == null) return null;
        // (Dark mode is known from the first icon on.)
        LiveConfig.ensureWatched();
        boolean archived = archived(lai);
        ComponentName cn = lai.getComponentName();
        // Monet icons first, as on other launchers: a colour icon shows where an app has none.
        // (One UI: not where they are for the home screen alone, and this is another place.)
        Drawable monet = MonetPictures.on() && OneUiHome.monet(lai) ? MonetPictures.picture(ctx, lai, archived) : null;
        if (monet != null) return finished(ctx, monet, lai, full, badge);
        // A colour icon set in HomeTint shows in the pack's place; the system's own icon ("-") leaves the app's alone.
        Drawable colour = colour(ctx, lai, full, badge);
        if (colour != null) return colour;
        // (One whose file can't be read: the pack's.)
        if (LiveConfig.colorFor(cn.getPackageName(), cn.getClassName()) == null && LiveConfig.colorSet(cn.getPackageName(), cn.getClassName())) return null;
        PackSource p = PackLayer.active(ctx);
        if (p == null) return null;
        // (A work profile's icon comes with its badge: without it on the pack's plate, which gets one of its own.)
        Drawable plain = full && !Process.myUserHandle().equals(lai.getUser()) ? lai.getIcon(0) : null;
        Drawable app = archived ? null : plain != null ? plain : own;
        Drawable d = full ? PackLayer.full(ctx, p, cn, app) : PackLayer.rest(ctx, p, cn, archived ? null : own);
        return d == null ? null : finished(ctx, d, lai, full, badge);
    }

    /** The colour icon set for [lai] in HomeTint, or its clock; null when there is none that can be read. */
    private static Drawable colour(Context ctx, LauncherActivityInfo lai, boolean full, boolean badge) {
        ComponentName cn = lai.getComponentName();
        LiveConfig.ColorIcon color = ctx == null ? null : LiveConfig.colorFor(cn.getPackageName(), cn.getClassName());
        if (color == null) return null;
        // (Its clock first: that is kept, and drawn each minute without the still picture.)
        Drawable clock = LibraryLive.colorClock(ctx, cn);
        Bitmap picture = clock != null ? null : color.bitmap(size(ctx));
        if (clock == null && picture == null) return null;
        Drawable d = clock != null ? clock : shown(ctx, picture, color.shaped, full);
        // (One UI cuts an adaptive one to its own shape, not to the theme's.)
        return finished(ctx, samsung() ? OneUiShape.cut(ctx, d) : d, lai, full, badge);
    }

    /** [d] with what goes on top: the cloud of an archived app where only the picture tells (One UI; vivo's has one by the name), the profile's badge. */
    private static Drawable finished(Context ctx, Drawable d, LauncherActivityInfo lai, boolean full, boolean badge) {
        Drawable shown = full && archived(lai) ? clouded(ctx, d) : d;
        return shown == null || !badge ? shown : badged(ctx, shown, lai.getUser(), full);
    }

    /** [d] as Android draws an archived app's icon: darkened, under its cloud; null when the system has no such cloud. */
    private static Drawable clouded(Context ctx, Drawable d) {
        Resources system = Resources.getSystem();
        @SuppressLint("DiscouragedApi") int id = system.getIdentifier("archived_app_cloud_overlay", "drawable", "android");
        Drawable cloud = id == 0 ? null : system.getDrawable(id, null);
        if (cloud == null) return null;
        int side = size(ctx);
        Bitmap b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        d.setBounds(0, 0, side, side);
        d.draw(c);
        c.drawColor(ARCHIVED_SHADE, PorterDuff.Mode.SRC_ATOP);
        cloud.setBounds(0, 0, side, side);
        cloud.draw(c);
        return new BitmapDrawable(ctx.getResources(), b);
    }

    /** What Android darkens an archived app's icon with. */
    private static final int ARCHIVED_SHADE = 0x80000000;

    private static boolean archived(LauncherActivityInfo lai) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && lai.getActivityInfo().isArchived;
    }

    /** What colour icons are read for: One UI's own icon size where it is larger (tablets). */
    private static int size(Context ctx) {
        int usual = Launcher3Hooks.colorSize(ctx);
        if (!samsung()) return usual;
        try {
            Class<?> info = Ref.find("com.honeyspace.common.utils.IconBaseInfo", classLoader);
            Field one = info == null ? null : Ref.field(info, "INSTANCE");
            return one != null && Ref.call(one.get(null), "getRequiredIconSize") instanceof Integer own ? Math.max(usual, own) : usual;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return usual;
        }
    }

    /** Whether [lai] shows a clock from here, drawn again each minute: a library's Monet clock (where [monet] icons go) or colour clock, else the pack's. */
    private static boolean isClock(PackSource p, LauncherActivityInfo lai, boolean monet) {
        if (PackLayer.clocks != PackLayer.Clocks.PICTURE) return false;
        ComponentName cn = lai.getComponentName();
        String pkg = cn.getPackageName();
        Context ctx = context();
        if (ctx != null && monet && MonetPictures.on() && MonetPictures.wanted(cn)) {
            if (MonetPictures.clock(ctx, lai)) return true;
            // (Its Monet icon, where it has one, is in front of a colour clock and the pack's.)
            if ((LibraryLive.hasColorClock(cn) || p != null && p.clockFor(ctx, cn) != null) && MonetPictures.picture(ctx, lai, archived(lai)) != null) return false;
        }
        if (LibraryLive.hasColorClock(cn) && LiveConfig.colorFor(pkg, cn.getClassName()) != null) return true;
        if (p == null) return false;
        return p.clockFor(ctx, cn) != null && (ctx == null || !LiveConfig.overPack(pkg, cn.getClassName(), size(ctx)));
    }

    /** A colour icon's [picture]: as made, or, for one cut to the icon shape ([shaped]) or with the Fill setting, filling the shape. */
    private static Drawable shown(Context ctx, Bitmap picture, boolean shaped, boolean full) {
        // (Both launchers cut an adaptive icon to their shape.)
        if (shaped || LiveConfig.fillShape()) return FilledIcon.of(ctx, picture, shaped, null);
        // (vivo's framework may change the picture it is given, its colour space: a copy of the kept one.)
        Bitmap own = full ? null : picture.copy(Bitmap.Config.ARGB_8888, false);
        return new BitmapDrawable(ctx.getResources(), own != null ? own : picture);
    }

    /**
     * [d] for an app of [user]: One UI's lookup gives a work profile's icon with its badge. vivo's gives it without and the
     * launcher adds it; a badged one would be a plain picture to it, larger than the icons around it.
     */
    private static Drawable badged(Context ctx, Drawable d, UserHandle user, boolean full) {
        return !full || Process.myUserHandle().equals(user) ? d : ctx.getPackageManager().getUserBadgedIcon(d, user);
    }

    static Context context() {
        return StatusReport.application();
    }

    /**
     * At start, on the worker: reads the pack, and finds the clocks. The launcher's icons may all be stored ones,
     * drawn before this start: the clocks among them show an old time, and are not asked for again.
     */
    private static void findClocks() {
        Context ctx = context();
        try {
            LauncherApps apps = ctx == null ? null : ctx.getSystemService(LauncherApps.class);
            PackSource p = PackLayer.active(ctx);
            if (apps == null) return;
            for (UserHandle user : apps.getProfiles()) noteClocks(p, apps.getActivityList(null, user));
            MonetPictures.look(ctx, samsung() ? OneUiHome.LIVE : OWN_LIVE);
        } catch (Throwable t) {
            ModuleMain.log("pack clocks not looked up at start: " + t);
        }
    }

    private static void noteClocks(PackSource p, List<LauncherActivityInfo> activities) {
        boolean split = OneUiHome.split();
        for (LauncherActivityInfo lai : activities) {
            PackClocks.note(lai, false, isClock(p, lai, !split));
            if (samsung()) PackClocks.note(lai, true, split && isClock(p, lai, true));
        }
    }

    /**
     * At start: the icons the launcher kept from before may be another pack's or another day's (they changed while it was
     * away, or vivo's kept the old ones: unstored). vivo's drops what it is told while it is still loading, so it is told
     * again later.
     */
    private static void startRefresh() {
        Context ctx = context();
        if (ctx != null) LiveConfig.watchDate(ctx);
        if (samsung()) {
            worker.execute(PackLaunchers::followIcons);
            if (ctx != null) OneUiShape.watch(ctx);
        }
        settled = samsung();
        if (ownLiveOpen) worker.execute(PackLaunchers::findOwnLive);
        refresh();
        if (samsung()) return;
        Handler main = new Handler(Looper.getMainLooper());
        main.postDelayed(PackLaunchers::refresh, SECOND_REFRESH_MS);
        main.postDelayed(() -> {
            settled = true;
            refresh();
        }, LAST_REFRESH_MS);
    }

    /** [work] on the thread that has the launcher draw its icons again, after what waits there. */
    static void later(Runnable work) {
        worker.execute(work);
    }

    /** What the launcher is told now reaches its icons (startRefresh). */
    private static volatile boolean settled;

    /** vivo: the apps it was asked to draw again before that: with a change taken back by then, they look unchanged since the last start. */
    private static final Set<String> asked = new HashSet<>();

    /** One UI: the states it is emptying its store of icons for, until that is through; as with [asked], one taken back meanwhile looks unchanged. */
    private static Map<String, String> clearing;

    /** What takes a while of a refresh, one after the other, off the main thread. */
    private static final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
        Thread t = new Thread(r, "HomeTint-pack");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    /**
     * After a config change (or a new day, for a calendar): the launcher draws the pack's icons again. The pack (a large
     * one has some 30 000 entries), the apps and their icons' states are read first.
     */
    static void refresh() {
        worker.execute(() -> {
            try {
                Context ctx = context();
                if (ctx == null) return;
                MonetPictures.look(ctx, samsung() ? OneUiHome.LIVE : OWN_LIVE);
                // (One UI keeps its icons where they can't be reached before the first unlock: LiveConfig.watchDate asks again then.)
                UserManager users = samsung() ? ctx.getSystemService(UserManager.class) : null;
                LauncherApps apps = ctx.getSystemService(LauncherApps.class);
                if (apps == null || users != null && !users.isUserUnlocked()) return;
                if (!lookedBack) {
                    lookedBack = true;
                    if (CrashGuard.ranWithout(ctx)) {
                        ModuleMain.log("the launcher ran without the module meanwhile: icons drawn again");
                        forgetDrawn();
                    }
                }
                PackSource p = PackLayer.active(ctx);
                Map<UserHandle, List<LauncherActivityInfo>> all = new HashMap<>();
                for (UserHandle user : apps.getProfiles()) all.put(user, apps.getActivityList(null, user));
                for (List<LauncherActivityInfo> of : all.values()) noteClocks(p, of);
                Map<String, String> now = states(ctx, p, all);
                new Handler(Looper.getMainLooper()).post(() -> refresh(ctx, apps, all, now, settled));
            } catch (Throwable t) {
                ModuleMain.log("icon pack applies after the launcher restarts: " + t);
            }
        });
    }

    /** The apps whose state is another one [now]; [last]: they count as drawn afterwards, else the next refresh asks for them again. */
    private static synchronized void refresh(Context ctx, LauncherApps apps, Map<UserHandle, List<LauncherActivityInfo>> all,
            Map<String, String> now, boolean last) {
        ClassLoader cl = classLoader;
        if (cl == null) return;
        try {
            Map<String, String> before = drawn();
            if (!samsung() && !(now.isEmpty() && before.isEmpty())) now.put(LAYOUT, layout(ctx));
            if (now.equals(before) && asked.isEmpty() && clearing == null) return;
            PackClocks.again();
            if (samsung()) {
                Set<String> changed = new HashSet<>(before.keySet());
                changed.addAll(now.keySet());
                changed.removeIf(pkg -> Objects.equals(now.get(pkg), before.get(pkg)));
                if (clearing == null && !changed.contains("") && !changed.contains(HOME_ALONE) && changed.size() <= FEW) {
                    for (Map.Entry<UserHandle, List<LauncherActivityInfo>> e : all.entrySet()) {
                        List<LauncherActivityInfo> of = new ArrayList<>(e.getValue());
                        of.removeIf(lai -> !changed.contains(lai.getComponentName().getPackageName()));
                        if (!of.isEmpty() && !redraw(apps, cl, e.getKey(), of)) return;
                    }
                    keepDrawn(now);
                    return;
                }
                Class<?> icons = Ref.find(ICON_SOURCE, cl);
                Object source = iconSource(ctx, cl);
                if (icons == null || source == null) {
                    ModuleMain.log("icon pack applies after the launcher restarts: no icon source");
                    return;
                }
                // reload means "dark mode may have changed": it does nothing while this is the mode it last loaded in.
                // Without it, it drops the pictures in memory and has every icon loaded again, from the launcher's own
                // database: the stored ones have to go first.
                Method reload = icons.getMethod("reload", String.class);
                // (Counted as drawn once that is through: until then the stored ones may come back.)
                clearing = now;
                clearStored(cl, icons, source, cleared -> {
                    try {
                        cleared(now);
                        ctx.getSharedPreferences("com.sec.android.app.launcher.prefs.IconCache", Context.MODE_PRIVATE).edit()
                                .remove("dark_mode_icon_enabled").apply();
                        reload.invoke(source, REASON);
                        if (cleared) keepDrawn(now);
                    } catch (Throwable t) {
                        ModuleMain.log("icon pack applies after the launcher restarts: " + t);
                    }
                });
            } else {
                // (Each layout has pictures of its own: in another one, those of every app may be from before.)
                boolean moved = !before.isEmpty() && !Objects.equals(now.get(LAYOUT), before.get(LAYOUT));
                Set<String> folders = last ? VivoFolders.packages() : null;
                Map<UserHandle, List<LauncherActivityInfo>> again = new HashMap<>();
                Set<String> packages = new HashSet<>();
                for (Map.Entry<UserHandle, List<LauncherActivityInfo>> e : all.entrySet()) {
                    List<LauncherActivityInfo> changed = new ArrayList<>();
                    for (LauncherActivityInfo lai : e.getValue()) {
                        String pkg = lai.getComponentName().getPackageName();
                        if (!moved && !asked.contains(pkg) && Objects.equals(now.get(pkg), before.get(pkg))) continue;
                        changed.add(lai);
                        packages.add(pkg);
                        if (!last) asked.add(pkg);
                        else if (folders == null || folders.contains(pkg)) unstored.add(pkg);
                        else unstored.remove(pkg);
                    }
                    if (!changed.isEmpty()) again.put(e.getKey(), changed);
                }
                storing(packages);
                for (Map.Entry<UserHandle, List<LauncherActivityInfo>> e : again.entrySet()) redraw(apps, cl, e.getKey(), e.getValue());
                VivoIcons.again();
                if (last) {
                    asked.clear();
                    keepDrawn(now);
                }
            }
        } catch (Throwable t) {
            ModuleMain.log("icon pack applies after the launcher restarts: " + t);
        }
    }

    /** One UI's store is empty, for [states]: unless it is being emptied for later ones by now. */
    private static synchronized void cleared(Map<String, String> states) {
        if (clearing == states) clearing = null;
    }

    private static final String ICON_SOURCE = "com.honeyspace.sdk.source.IconSource";

    /** One UI's icon source, by Hilt's singleton entry point, as the launcher's own code reaches it; null where it isn't there. */
    private static Object iconSource(Context ctx, ClassLoader cl) throws ReflectiveOperationException {
        Object component = Ref.call(ctx, "generatedComponent");
        Class<?> entry = Ref.find("com.honeyspace.common.di.SingletonEntryPoint", cl);
        Class<?> system = Ref.find("com.honeyspace.sdk.HoneySystemSource", cl);
        if (entry == null || system == null || !entry.isInstance(component)) return null;
        Object sys = entry.getMethod("getHoneySystemSource").invoke(component);
        return sys == null ? null : system.getMethod("getIconSource").invoke(sys);
    }

    /** One UI: the clocks recents and app pairs ask its icon source for (PackClocks.followAsked). */
    private static void followIcons() {
        Context ctx = context();
        XposedInterface x = xposed;
        try {
            Object source = ctx == null || x == null ? null : iconSource(ctx, classLoader);
            if (source != null) PackClocks.followAsked(x, classLoader, source.getClass());
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("clocks in recents show as stored: " + e);
        }
    }

    /** What One UI Home's log names as the cause. */
    private static final String REASON = "HomeTint icon pack";

    /** One UI: empties the database the launcher keeps its icons in (a Kotlin suspend function), then tells [then] whether it could. */
    private static void clearStored(ClassLoader cl, Class<?> icons, Object source, Consumer<Boolean> then) throws ReflectiveOperationException {
        Class<?> continuation = Class.forName("kotlin.coroutines.Continuation", false, cl);
        AtomicBoolean ran = new AtomicBoolean();
        Consumer<Boolean> once = done -> {
            if (ran.compareAndSet(false, true)) then.accept(done);
        };
        Object done = continuation(cl, once);
        Object r = icons.getMethod("clearIconCacheAndDB", String.class, boolean.class, boolean.class, continuation)
                .invoke(source, REASON, false, false, done);
        // (Not suspended: it is done already, and doesn't call back.)
        if (!"COROUTINE_SUSPENDED".equals(String.valueOf(r))) once.accept(true);
    }

    /** What a suspending method of the launcher takes last: tells [then] once it is through, and whether it worked. */
    static Object continuation(ClassLoader cl, Consumer<Boolean> then) throws ReflectiveOperationException {
        return resumed(cl, r -> then.accept(r == null || !r.getClass().getName().endsWith("Result$Failure")));
    }

    /** The same, telling [then] what the method gives: a Kotlin Result, the value itself or a Failure around what was thrown. */
    static Object resumed(ClassLoader cl, Consumer<Object> then) throws ReflectiveOperationException {
        Object context = Class.forName("kotlin.coroutines.EmptyCoroutineContext", true, cl).getField("INSTANCE").get(null);
        return Proxy.newProxyInstance(cl, new Class<?>[]{Class.forName("kotlin.coroutines.Continuation", false, cl)}, (proxy, m, args) -> {
            switch (m.getName()) {
                case "getContext":
                    return context;
                case "resumeWith":
                    then.accept(args[0]);
                    return null;
                case "equals":
                    return proxy == args[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                default:
                    return m.getReturnType() == String.class ? REASON : null;
            }
        });
    }

    /**
     * The icon state (LiveConfig.forPackage) of each app with an icon of its own from here: a Monet icon, a colour icon in
     * the pack's place, what the launcher leaves out of the pack (PackLayer.gives). One UI, where the whole pack comes from here:
     * those that may change without the pack, and "" for all the others.
     */
    private static Map<String, String> states(Context ctx, PackSource p, Map<UserHandle, List<LauncherActivityInfo>> all) {
        Map<String, String> now = new HashMap<>();
        if (p != null && samsung()) now.put("", LiveConfig.forPackage(""));
        if (OneUiHome.split()) now.put(HOME_ALONE, "1");
        String monet = MonetPictures.on() ? MonetPictures.state(ctx) : null;
        String kind = samsung() ? "" : LARGER_TOO;
        // (vivo: smaller icons are drawn in the outline set in its launcher, known once an icon is on screen.)
        ColorLook look = samsung() ? null : LiveConfig.look;
        String outline = look == null || look.shape != null ? "" : "-S" + ColorLayer.shapeMark();
        // (One UI: the theme's shape, which Monet icons and colour icons cut to the system's have.)
        if (samsung()) outline = OneUiShape.state(ctx);
        for (List<LauncherActivityInfo> of : all.values()) for (LauncherActivityInfo lai : of) {
            ComponentName cn = lai.getComponentName();
            String pkg = cn.getPackageName();
            boolean colour = LiveConfig.colorSet(pkg, cn.getClassName());
            if (monet != null) {
                now.put(pkg, LiveConfig.forPackage(pkg) + monet + kind + (colour || samsung() ? outline : ""));
                continue;
            }
            if (!now.containsKey(pkg) && (colour
                    || p != null && (samsung() ? p.hasCalendar(pkg) || p.keywordFor(ctx, pkg) != null || p.hasNight(ctx, pkg)
                    : PackLayer.gives(ctx, p, pkg)))) {
                now.put(pkg, LiveConfig.forPackage(pkg) + kind + (colour ? outline : ""));
            }
        }
        return now;
    }

    /** One UI: among the states while Monet icons are for the home screen alone, where every item then asks for its icon anew. */
    private static final String HOME_ALONE = "home";

    /**
     * vivo: in an app's state since enlarged icons are made here, too (LargerIcons.installVivo): the launcher keeps the
     * colour of their plates until the app's icon is drawn again.
     */
    private static final String LARGER_TOO = "-L";

    /**
     * The states the launcher's icons were last drawn with. Both launchers keep their pictures over a restart, so these
     * are kept too, beside the crash guard's file: one "package=state" a line.
     */
    private static Map<String, String> drawn;

    static final String DRAWN_FILE = "pack_icons";

    /** vivo: the layout they were drawn in, among them (no app's name is without a dot). */
    private static final String LAYOUT = "layout";

    /**
     * vivo: apps whose icon changed in a folder. Its database has the one from before, which the launcher shows after a
     * restart: in the file they count as not drawn.
     */
    private static final Set<String> unstored = new HashSet<>();

    /** One UI: up to this many apps are drawn again alone, more with all the others. */
    private static final int FEW = 24;
    private static final String NOT_STORED = "-";

    /**
     * vivo: which of its layouts is on screen. The home screen with and without an app drawer, a second home screen and
     * the simple mode each have their own icons in its database, and only those of the one on screen are kept current.
     */
    private static String layout(Context ctx) {
        ContentResolver r = ctx.getContentResolver();
        try {
            return Settings.System.getString(r, "currentDesktop") + "," + Settings.Secure.getString(r, "system_simple_style");
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** When the icons were last drawn (keepDrawn), and how long the launcher takes to store them all. */
    private static volatile long drawnAt;
    private static final long STORE_MS = 8000;

    /** Whether the launcher shows its own icons again, and has stored them (Keys.OWN_ICONS). */
    static synchronized boolean ownIconsBack() {
        if (!active || !LiveConfig.ownIcons() || !settled) return false;
        for (String app : drawn().keySet()) if (!LAYOUT.equals(app)) return false;
        return SystemClock.elapsedRealtime() - drawnAt > STORE_MS;
    }

    private static File drawnFile() {
        return new File(CrashGuard.dir(), DRAWN_FILE);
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

    /** Whether this start has asked for launcher runs without the module (on the worker alone). */
    private static boolean lookedBack;

    /**
     * What the launcher draws while the module stays out is not from here: every icon noted as drawn is drawn again once
     * it is back. (Still noted, so those of a pack taken away meanwhile go, too.)
     */
    static synchronized void forgetDrawn() {
        Map<String, String> before = drawn();
        Map<String, String> none = new HashMap<>(before);
        none.replaceAll((app, state) -> LAYOUT.equals(app) ? state : NOT_STORED);
        if (!none.equals(before)) keepDrawn(none);
    }

    /** An icon was made without a file that couldn't be read (LiveConfig.incomplete): the next refresh asks for it again. */
    static void notDrawn() {
        // (Not on the launcher's icon thread: a refresh holds this class while it calls the launcher.)
        if (active) worker.execute(() -> keepDrawn(drawn()));
    }

    private static synchronized void keepDrawn(Map<String, String> states) {
        Map<String, String> now = new HashMap<>(states);
        for (String pkg : LiveConfig.incomplete) now.put(pkg, LiveConfig.UNREAD);
        drawn = now;
        drawnAt = SystemClock.elapsedRealtime();
        noteDrawn();
    }

    /**
     * vivo: the apps just told to be drawn again, whose new pictures its database may not have yet: ended before it does,
     * the launcher shows the ones from before at its next start. In the file they count as not drawn for so long.
     */
    private static final Set<String> storing = new HashSet<>();
    private static final Handler stores = new Handler(Looper.getMainLooper());
    private static final Runnable stored = PackLaunchers::allStored;

    private static synchronized void storing(Set<String> packages) {
        if (packages.isEmpty()) return;
        storing.addAll(packages);
        noteDrawn();
        stores.removeCallbacks(stored);
        stores.postDelayed(stored, STORE_MS);
    }

    private static synchronized void allStored() {
        storing.clear();
        noteDrawn();
    }

    /** Writes down what was drawn. */
    private static synchronized void noteDrawn() {
        Map<String, String> stored = new HashMap<>(drawn());
        for (String pkg : unstored) stored.put(pkg, NOT_STORED);
        for (String pkg : storing) stored.put(pkg, NOT_STORED);
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : stored.entrySet()) b.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        worker.execute(() -> {
            try {
                if (b.length() == 0) Files.deleteIfExists(drawnFile().toPath());
                else CrashGuard.replace(drawnFile(), b.toString());
            } catch (IOException | RuntimeException e) {
                ModuleMain.log("drawn icons not noted, drawn again at the next start: " + e);
            }
        });
    }

    /**
     * [activities] of [user] drawn again, as after an update of their apps: the launcher's own listener
     * (LauncherApps.Callback.onPackageChanged) reloads their icons and shows them everywhere. Where it can't be reached,
     * vivo's icon cache takes the new ones (IconManager.updateIconDrawable), which show once it draws the icon again.
     * Whether anything could be told.
     */
    private static boolean redraw(LauncherApps apps, ClassLoader cl, UserHandle user, List<LauncherActivityInfo> activities)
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
        if (told) return true;
        Class<?> manager = null;
        for (String name : ICON_MANAGERS) if (manager == null) manager = Ref.find(name, cl);
        Object m = manager == null ? null : Ref.callStatic(manager, "getInstance");
        Method update = Ref.method(manager, "updateIconDrawable", LauncherActivityInfo.class);
        if (m == null || update == null) {
            ModuleMain.log("icon pack applies after the launcher restarts: no icon cache");
            return false;
        }
        for (LauncherActivityInfo lai : activities) update.invoke(m, lai);
        return true;
    }

    /** vivo's icon cache by launcher version (OriginOS 6's 17.0 first). */
    static final String[] ICON_MANAGERS = {"com.bbk.launcher2.icon.data.iconcache.IconManager",
            "com.bbk.launcher2.data.iconcache.IconManager"};
}
