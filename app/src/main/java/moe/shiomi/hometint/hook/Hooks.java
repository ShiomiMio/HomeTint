// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Picture;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewParent;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import moe.shiomi.hometint.BuildConfig;
import moe.shiomi.hometint.core.IconRender;

/**
 * Launcher-side hooks (the framework keeps rendering ART+ everywhere).
 *
 * <ul>
 *   <li>Every app icon the launcher caches gets a monochrome layer (rule, then the configured stage order).</li>
 *   <li>The launcher's own themed drawable is used only for icons on the home screen, in desktop folders and in
 *       the dock; the app drawer, search, recents and everything else keep the ART+ icon, or a library's colour icon
 *       (ColorLayer, RecentsIcons).</li>
 * </ul>
 * Targets are resolved by name and signature with fallbacks for older and newer OplusLauncher versions.
 */
final class Hooks {
    private Hooks() {}

    private static final int FLAG_THEMED = 1;
    /** BitmapInfo.flags: the app is a work profile's. */
    private static final int FLAG_WORK = 1;
    private static final int DISPLAY_WORKSPACE = 0;
    private static final int DISPLAY_FOLDER = 2;
    private static final int DISPLAY_SHORTCUT_CONTAINER = 12;
    /** ItemInfo.container: not set yet (a folder's items have its id, above it). */
    private static final int NO_CONTAINER = -1;
    private static final int CONTAINER_DESKTOP = -100;
    private static final int CONTAINER_HOTSEAT = -101;
    private static final int CONTAINER_HOTSEAT_PREDICTION = -103;
    /** BubbleTextView's methods that make the icon for a changed size. */
    private static final Set<String> RESIZES = Set.of("updateWhenSwitch", "flipToMorphIcon", "flipToMorphIconWhenLoadFinish",
            "doPreviewPositionChangeAnim");
    /** All apps, search results (tall/small), prediction row, drawer categories and drawer clusters. */
    private static final Set<Integer> NON_HOME_DISPLAYS = Set.of(1, 6, 7, 8, 9, 11, 13);
    private static final Set<String> seenDisplays = ConcurrentHashMap.newKeySet();
    private static final String STATE_TAG = ",hometint:";

    /** TRUE while a home-screen icon is being created, FALSE for other launcher surfaces, null otherwise. */
    private static final ThreadLocal<Boolean> homeContext = new ThreadLocal<>();
    /** TRUE while the icon of an app that shows its Monet icon on the home screen is loaded or made (see monetItem). */
    private static final ThreadLocal<Boolean> monetContext = new ThreadLocal<>();
    private static Class<?> cItemInfo;
    private static Class<?> cWorkspaceItem;
    private static Class<?> cFolder;
    /** FolderPagedView.createNewView is hooked, so detached folder icons get their folder from homeContext. */
    private static boolean folderContextHooked;

    /** Hooks collected first and installed together, so a missing target never leaves the launcher half hooked. */
    static final class Plan {
        private final List<Executable> targets = new ArrayList<>();
        private final List<XposedInterface.Hooker> hookers = new ArrayList<>();
        /** Names of the optional hooks (null for a required one). */
        private final List<String> optional = new ArrayList<>();

        /** A required hook (false when [target] is missing or abstract: an abstract method can't be hooked). */
        boolean add(Executable target, XposedInterface.Hooker hooker) {
            return add(target, hooker, null);
        }

        boolean add(Executable target, XposedInterface.Hooker hooker, String optionalName) {
            if (target == null || java.lang.reflect.Modifier.isAbstract(target.getModifiers())) return false;
            targets.add(target);
            hookers.add(hooker);
            optional.add(optionalName);
            return true;
        }

        /**
         * Hooks everything: a required hook that fails undoes them all (the module stays off rather than half on); an
         * optional one that fails is left out with a line in the log, and the rest go on.
         */
        void apply(XposedInterface x) {
            List<XposedInterface.HookHandle> done = new ArrayList<>();
            for (int i = 0; i < targets.size(); i++) {
                try {
                    done.add(x.hook(targets.get(i)).intercept(hookers.get(i)));
                } catch (Throwable t) {
                    if (optional.get(i) != null) {
                        ModuleMain.log("skip hook " + optional.get(i) + ": " + t);
                        continue;
                    }
                    for (XposedInterface.HookHandle h : done) h.unhook();
                    throw t;
                }
            }
        }
    }

    static void install(XposedInterface x, ClassLoader cl) {
        LiveConfig.attach(cl);
        PackLayer.attach(null, cl);
        IconRender.setFrameworkLoader(cl);
        // Required targets throw here, before anything is hooked: mono layers must never be attached without the
        // guard in front of the icon-cache write.
        Class<?> cBitmapInfo = require(Ref.find("com.android.launcher3.icons.BitmapInfo", cl), "BitmapInfo");
        Class<?> cItem = require(Ref.find("com.android.launcher3.model.data.ItemInfoWithIcon", cl), "ItemInfoWithIcon");
        cItemInfo = cItem;
        Class<?> cCache = require(Ref.find("com.android.launcher3.icons.cache.BaseIconCache", cl), "BaseIconCache");
        // Launcher 17.5 folded ThemedIconDrawable into OplusThemedIconDrawable (same fields).
        cThemed = Ref.find("com.android.launcher3.icons.ThemedIconDrawable", cl);
        if (cThemed == null) cThemed = Ref.find("com.android.launcher3.icons.OplusThemedIconDrawable", cl);
        final Class<?> themed = cThemed;
        // newIcon(Context, int) became newIcon(int, Context) in launcher 17.5.
        Method newIcon = Ref.declared(cBitmapInfo, "newIcon", Context.class, int.class);
        if (newIcon == null) newIcon = Ref.declared(cBitmapInfo, "newIcon", int.class, Context.class);
        require(newIcon, "BitmapInfo.newIcon");
        final int flagsArg = newIcon.getParameterTypes()[0] == int.class ? 0 : 1;
        makeIcon = newIcon;
        flagsFirst = flagsArg == 0;
        final Method iconOf = newIcon;
        // newContentValues gained a parameter in launcher 17.5; any overload taking the BitmapInfo first will do.
        Method contentValues = require(Ref.firstParam(cCache, "newContentValues", cBitmapInfo),
                "BaseIconCache.newContentValues");
        Method loadIcon = require(Ref.declared(Ref.find("com.android.launcher3.icons.OplusLauncherActivityCachingLogic", cl),
                "loadIcon", Context.class, LauncherActivityInfo.class), "OplusLauncherActivityCachingLogic.loadIcon");
        cFolder = Ref.find("com.android.launcher3.folder.Folder", cl);
        Plan plan = new Plan();

        plan.add(loadIcon, chain -> {
            Object info = chain.proceed();
            if (info != null) {
                LiveConfig.beginIcon();
                IconRender.clearDegraded();
                LiveConfig.watchDate((Context) chain.getArg(0));
                MonoLayer.attach((Context) chain.getArg(0), (LauncherActivityInfo) chain.getArg(1), info);
                // (The colour layer may hand back a rebuilt entry: see ColorLayer.apply.)
                info = ColorLayer.apply((Context) chain.getArg(0), (LauncherActivityInfo) chain.getArg(1), info);
                // What ColorOS leaves out of the icon pack in use (calendars, clocks, keywords), unless a library
                // gives the app a colour icon or the system's own icon.
                LauncherActivityInfo lai = (LauncherActivityInfo) chain.getArg(1);
                if (!ColorLayer.overPack(lai, info)) {
                    info = PackLayer.applyBitmap((Context) chain.getArg(0), lai, info);
                }
                // A library's colour clock turns (its live clock entry).
                info = LibraryLive.applyBitmap((Context) chain.getArg(0), lai, info);
                // Made without a file that couldn't be read, or with a fallback that may pass: the launcher's cache entry
                // for it is marked stale when written.
                if (LiveConfig.iconFileFailed() || IconRender.degraded()) MonoLayer.markDegraded(info);
            }
            return info;
        });

        // Mono layers restored from app_icons.db come with the launcher's plate; swap in the ART+-shaped one.
        // (Launcher 17.5 inlines this setter into the cache code, so ThemedComposite also fixes it later.)
        plan.add(require(Ref.declared(cBitmapInfo, "setMonoIcon", Bitmap.class, Bitmap.class), "BitmapInfo.setMonoIcon"),
                chain -> {
                    Bitmap mono = (Bitmap) chain.getArg(0);
                    Bitmap plate = mono == null ? null : MonoLayer.plate(mono.getWidth());
                    if (plate == null) return chain.proceed();
                    return chain.proceed(new Object[]{mono, plate});
                });

        if (themed == null) ModuleMain.log("themed drawable class not found, animations will show the ART+ icon");
        Class<?> clockIcon = Ref.find("com.android.launcher3.icons.ClockDrawableWrapper$ClockIconDrawable", cl);
        XposedInterface.Hooker themedOrNot = chain -> {
            Object[] args = chain.getArgs().toArray();
            int flags = (Integer) args[flagsArg];
            Boolean home = homeContext.get();
            // (Following the system: the launcher decides where themed icons show, as without HomeTint.)
            Object self = chain.getThisObject();
            if (home != null && !LiveConfig.followSystem()) flags = home ? flags | FLAG_THEMED : flags & ~FLAG_THEMED;
            // ColorOS passes the entry's own flags here, where a work profile's has the same value: not a wish for Monet.
            else if ((Ref.getInt(self, "flags", 0) & FLAG_WORK) != 0) flags &= ~FLAG_THEMED;
            args[flagsArg] = flags;
            // A live clock's entry makes its icon itself, in colours when it has no Monet layers that turn.
            if ((flags & FLAG_THEMED) != 0 && PackLayer.isClockEntry(self)) {
                Object mono = PackLayer.monoEntry(self);
                if (mono != null && mono != self) return iconOf.invoke(mono, args);
            }
            Object d = chain.proceed(args);
            if (themed != null && themed.isInstance(d)) applyComposite(d, false);
            // (Read straight from the drawable in places: its copy's picture is the clock as it shows, below.)
            if (clockIcon != null && clockIcon.isInstance(d) && Ref.get(((Drawable) d).getConstantState(), "mBitmap") instanceof Bitmap now) {
                Ref.set(d, "mBitmap", now);
            }
            return InstallProgress.still(d);
        };
        plan.add(newIcon, themedOrNot);
        Class<?> cClockInfo = Ref.find("com.android.launcher3.icons.ClockDrawableWrapper$ClockBitmapInfo", cl);
        optional(plan, Ref.declared(cClockInfo, "newIcon", newIcon.getParameterTypes()), themedOrNot, "ClockBitmapInfo.newIcon");
        // Opening and closing an app, a drag and the like show an icon's picture (a copy of the drawable, its mBitmap): a
        // clock's is the app's icon as it was loaded, in colours and at that time. It becomes the clock as it shows now.
        optional(plan, Ref.declared(clockIcon, "newConstantState"), chain -> {
            Object state = chain.proceed();
            if (state instanceof Drawable.ConstantState copy) drawInto(copy);
            return state;
        }, "ClockIconDrawable.newConstantState");
        // A copy of a clock entry (the launcher makes one for each flag it sets) gets the factory's edge back, so its hands
        // would be smaller than its face (PackLayer.fit).
        optional(plan, Ref.declared(cClockInfo, "clone"), chain -> {
            Object copy = chain.proceed();
            Object offset = Ref.get(chain.getThisObject(), "boundsOffset");
            if (copy != null && offset != null) Ref.set(copy, "boundsOffset", offset);
            return copy;
        }, "ClockBitmapInfo.clone");

        plan.add(contentValues, Hooks::guardCacheWrite);
        // (Launchers that keep a second picture of each icon, for dark mode.)
        if (Ref.field(cCache, "mIsDarkIconActive") != null) {
            optional(plan, Ref.declared(cCache, "addIconToDB", ContentValues.class, ComponentName.class, PackageInfo.class,
                    long.class, long.class), chain -> {
                dropOtherMode(chain.getThisObject(), (ContentValues) chain.getArg(0), (ComponentName) chain.getArg(1),
                        (Long) chain.getArg(3));
                return chain.proceed();
            }, "BaseIconCache.addIconToDB");
        }
        // HomeTint's config in the state the icon cache stores with each icon, which the launcher compares per package
        // (IconCache.getIconSystemState(pkg) = IconProvider.getSystemStateForPackage(mSystemState, pkg)): the global
        // part in the cache's system state, each app's own lines added per package (IconStamps). After a change only
        // the apps whose state changed are drawn again. Without the per-package hook, the whole config's stamp goes
        // into the system state, and every icon is drawn again.
        Class<?> cProvider = Ref.find("com.android.launcher3.icons.IconProvider", cl);
        boolean perApp = optional(plan, Ref.declared(cProvider, "getSystemStateForPackage", String.class, String.class), chain -> {
            Object s = chain.proceed();
            Object pkg = chain.getArg(1);
            return s instanceof String && ((String) s).contains(STATE_TAG) && pkg instanceof String
                    ? s + LiveConfig.appPart((String) pkg) : s;
        }, "IconProvider.getSystemStateForPackage");
        boolean stamped = optional(plan, Ref.declared(cCache, "updateSystemState"), chain -> {
            Object r = chain.proceed();
            Object self = chain.getThisObject();
            Object s = Ref.get(self, "mSystemState");
            if (s instanceof String && !((String) s).contains(STATE_TAG)) {
                Ref.set(self, "mSystemState", s + STATE_TAG + (perApp ? LiveConfig.stamps().global
                        : BuildConfig.VERSION_CODE + "-" + LiveConfig.rules().stamp));
            }
            // (LiveConfig calls it after each change, the launcher itself when it loads its icons.)
            RecentsIcons.changed(self);
            return r;
        }, "BaseIconCache.updateSystemState");
        // The getter entries are compared with, per package: the whole state when the system state couldn't carry the
        // global part; else the app's part when the provider hook didn't add it (a launcher whose IconProvider subclass
        // answers getSystemStateForPackage without the base class).
        // (Declared abstract in BaseIconCache on ColorOS 17 and newer Launcher3; IconCache has the body that runs.)
        Method stateGetter = Ref.declared(Ref.find("com.android.launcher3.icons.IconCache", cl), "getIconSystemState", String.class);
        if (stateGetter == null) stateGetter = Ref.declared(cCache, "getIconSystemState", String.class);
        boolean getter = optional(plan, stateGetter, chain -> {
            Object s = chain.proceed();
            Object pkg = chain.getArg(0);
            if (!(s instanceof String)) return s;
            String state = (String) s;
            String name = pkg instanceof String ? (String) pkg : null;
            if (name != null) StoredIcons.told(name, LiveConfig.forPackage(name));
            if (!state.contains(STATE_TAG)) return state + STATE_TAG + LiveConfig.forPackage(name);
            String app = perApp ? LiveConfig.appPart(name) : "";
            return app.isEmpty() || state.endsWith(app) ? state : state + app;
        }, "IconCache.getIconSystemState");
        if (!stamped && !getter) {
            ModuleMain.log("no config stamp in the icon cache: changes reach cached icons only on a live refresh");
        } else {
            // (One line to check on a device: after a change, only these apps' icons are drawn again, or all.)
            ModuleMain.log("icon cache state: " + (perApp ? "per app (IconProvider)" : getter ? "per app (getter)" : "whole config")
                    + (stamped ? ", global part in the system state" : ""));
        }

        XposedInterface.Hooker iconView = contextHook(chain -> isHomeIcon(chain.getThisObject(), chain.getArg(0)));
        Class<?> cBtv = require(Ref.find("com.android.launcher3.BubbleTextView", cl), "BubbleTextView");
        optional(plan, Ref.declared(cBtv, "applyIconAndLabel", cItem), iconView, "BubbleTextView.applyIconAndLabel");
        optional(plan, Ref.declared(cBtv, "getIconDrawable", cItem), iconView, "BubbleTextView.getIconDrawable");
        Class<?> cOplusBtv = Ref.find("com.android.launcher3.OplusBubbleTextView", cl);
        if (cOplusBtv != null) {
            optional(plan, Ref.declared(cOplusBtv, "applyIconAndLabel", cItem), chain -> {
                Object r = iconView.intercept(chain);
                Object view = chain.getThisObject();
                TimeLimit.shown(view, chain.getArg(0), isHomeIcon(view, chain.getArg(0)), ((View) view).getContext());
                return r;
            }, "OplusBubbleTextView.applyIconAndLabel");
        }
        // An icon made larger or back to its usual size: the view makes the one for its new size itself.
        for (Method m : Ref.methods(cBtv)) {
            if (RESIZES.contains(m.getName())) {
                Class<?>[] p = m.getParameterTypes();
                boolean sized = p.length > 1 && p[0] == int.class && p[1] == int.class;
                plan.add(m, chain -> {
                    View view = (View) chain.getThisObject();
                    Object item = view.getTag();
                    boolean usual = sized ? (Integer) chain.getArg(0) == 1 && (Integer) chain.getArg(1) == 1 : usualSize(item);
                    boolean home = isHomeIcon(view, item);
                    return withHome(home, home && usual && monetItem(item, Ref.get(item, "bitmap")), item, chain);
                }, "BubbleTextView." + m.getName());
            } else if (m.getName().equals("loadMorphIcon") && m.getParameterCount() == 1) {
                plan.add(m, chain -> {
                    Object request = chain.getArg(0);
                    for (java.lang.reflect.Field f : request.getClass().getDeclaredFields()) {
                        if (cItem.isAssignableFrom(f.getType())) addLiveIcon(Ref.get(request, f.getName()));
                    }
                    return chain.proceed();
                }, "BubbleTextView.loadMorphIcon");
            }
        }

        // A clock turns its hands each minute while its icon is visible. ColorOS tells an icon so only when it is set, not
        // when its view comes on screen (Launcher3's BubbleTextView.onVisibilityAggregated is missing): a clock set before
        // the home screen shows stood still. One that is drawn is visible; drawing it plans the next minute.
        if (Ref.declared(cBtv, "onVisibilityAggregated", boolean.class) == null) {
            optional(plan, Ref.declared(clockIcon, "drawInternal", Canvas.class, Rect.class), chain -> {
                Drawable clock = (Drawable) chain.getThisObject();
                if (!clock.isVisible()) clock.setVisible(true, false);
                return chain.proceed();
            }, "ClockIconDrawable.drawInternal");
        }

        PackLayer.readUpdatedPacks(plan, cl);

        // Folder preview icons; getNewIconInner was renamed getNewIcon in launcher 17.5.
        Class<?> cPreview = Ref.find("com.android.launcher3.folder.PreviewItemManager", cl);
        cWorkspaceItem = Ref.find("com.android.launcher3.model.data.WorkspaceItemInfo", cl);
        Method preview = Ref.declared(cPreview, "getNewIconInner", cWorkspaceItem, int.class);
        if (preview == null) preview = Ref.declared(cPreview, "getNewIcon", cWorkspaceItem, int.class);
        XposedInterface.Hooker folderPreview = contextHook(chain -> containerIsHome(Ref.get(chain.getThisObject(), "mIcon")));
        optional(plan, preview, folderPreview, "PreviewItemManager.getNewIcon");
        // A folder in the dock on a taskbar that stays makes its preview icons itself.
        Class<?> cTaskbarPreview = Ref.find("com.android.launcher3.folder.taskbar.TaskBarPreviewItemManager", cl);
        if (cTaskbarPreview != null) {
            optional(plan, Ref.declared(cTaskbarPreview, "getNewIcon", cWorkspaceItem, int.class), folderPreview,
                    "TaskBarPreviewItemManager.getNewIcon");
        }

        // Folder contents are inflated and filled before they are added to the folder, so the view has no Folder
        // ancestor yet; the FolderPagedView knows its folder.
        folderContextHooked = optional(plan, Ref.declared(Ref.find("com.android.launcher3.folder.FolderPagedView", cl),
                "createNewView", Ref.find("com.android.launcher3.model.data.ItemInfo", cl)),
                contextHook(chain -> containerIsHome(Ref.get(chain.getThisObject(), "mFolder"))),
                "FolderPagedView.createNewView");

        // Themed drawable constructors are inlined by AOT, so constant states (animations clone them) get the
        // themed mBitmap here, and drawables returned by BitmapInfo.newIcon in its hook above.
        optional(plan, Ref.declared(themed, "newConstantState"), chain -> {
            Object state = chain.proceed();
            if (state != null && applyComposite(chain.getThisObject(), true)) {
                Ref.set(state, "mBitmap", Ref.get(chain.getThisObject(), "mBitmap"));
            }
            return state;
        }, "newConstantState");
        // It draws with the filters of its own two paints: a colour filter set on it (pressing the icon darkens it, an app
        // held back while the phone is hot turns grey) didn't show.
        optional(plan, Ref.declared(themed, "updateFilter"), chain -> {
            Object r = chain.proceed();
            ThemedComposite.applyFilter((Drawable) chain.getThisObject());
            return r;
        }, "themed updateFilter");

        InstallProgress.install(plan, cl, themed, clockIcon, cItem, cWorkspaceItem, preview);
        TimeLimit.install(plan, cOplusBtv, cItem, cPreview, cWorkspaceItem, cl);
        RecentsIcons.install(plan, cProvider, cl);
        WidgetHeadings.install(plan, cl);
        AppListIcons.install(plan, cl);
        LargerIcons.install(plan, cl);

        // ColorOS' own live calendar and clock ("fancy" icons, drawn over the cached one): left out for an app whose
        // calendar or clock the icon pack in use has, or that a library gives a colour icon, calendar or clock, so that
        // one shows, and where the app shows its Monet icon.
        Class<?> cFancy = Ref.find("com.android.launcher3.icons.IconCacheExtImplV2", cl);
        for (Method m : Ref.methods(cFancy)) {
            if (!m.getName().startsWith("loadFancyIcon")) continue;
            plan.add(m, chain -> Boolean.TRUE.equals(monetContext.get()) || ownsLiveIcon(fancyPackage(chain)) ? null : chain.proceed(),
                    "IconCacheExtImplV2." + m.getName());
        }
        // It is made when an item gets its icon from the cache, and stays with the item: its picture replaces the cache's,
        // without the Monet layer.
        optional(plan, Ref.declared(Ref.find("com.android.launcher3.icons.IconCache", cl), "applyCacheEntry",
                Ref.find("com.android.launcher3.icons.cache.BaseIconCache$CacheEntry", cl), cItem), chain -> {
            if (iconCache.get() != chain.getThisObject()) iconCache = new java.lang.ref.WeakReference<>(chain.getThisObject());
            Object item = chain.getArg(1);
            Object cached = Ref.get(chain.getArg(0), "bitmap");
            Object r = withMonet(usualSize(item) && placedOnHome(item) && monetItem(item, cached), item, chain);
            // (An app list's item becomes a home screen's when it is dragged there.)
            Object shown = Ref.get(item, "bitmap");
            if (shown != null && cached != null && shown != cached && Ref.get(cached, "mMono") instanceof Bitmap mono
                    && Ref.get(shown, "mMono") == null && hasLiveIcon(item)) {
                Ref.set(shown, "mMono", mono);
                Ref.set(shown, "mWhiteShadowLayer", Ref.get(cached, "mWhiteShadowLayer"));
            }
            return r;
        }, "IconCache.applyCacheEntry");

        // The workspace finished binding: the start succeeded. Launcher 17.5 moved finishBindingItems from
        // launcher3.Launcher into its subclasses; hook every declaration (startupFinished runs once).
        Class<?> cIntSet = Ref.find("com.android.launcher3.util.IntSet", cl);
        boolean signal = false;
        for (String name : new String[]{"com.android.launcher3.Launcher", "com.android.launcher3.BaseQuickstepLauncher",
                "com.android.launcher.Launcher"}) {
            signal |= plan.add(Ref.declared(Ref.find(name, cl), "finishBindingItems", cIntSet), chain -> {
                Object r = chain.proceed();
                CrashGuard.startupFinished();
                return r;
            }, name + ".finishBindingItems");
        }
        if (!signal) ModuleMain.log("startup signal not found, crash streak resets after the launcher stays up");

        plan.apply(x);
        ClockMinute.install(x, cl);
    }

    /**
     * Whether an icon pack or a library draws package [pkg]'s icon in place of the launcher's own live calendar or clock.
     * (Not where the system's own icon was picked for it: that one is the live one.)
     */
    static boolean ownsLiveIcon(String pkg) {
        return LiveConfig.anyColorPicture(pkg)
                || !LiveConfig.systemIconSet(pkg) && (PackLayer.ownsLiveIcon(pkg) || LibraryLive.ownsLiveIcon(pkg));
    }

    /**
     * Whether app item [item] has a Monet icon for the home screen: [info], its icon, has a Monet layer. (The app list's
     * items have a class of their own.)
     */
    static boolean monetItem(Object item, Object info) {
        if (LiveConfig.followSystem() || cWorkspaceItem == null || !cWorkspaceItem.isInstance(item)) return false;
        // (The second: a clock whose Monet layers turn, PackLayer.theme.)
        return Ref.get(info, "mMono") instanceof Bitmap || Ref.get(info, "themeData") != null;
    }

    /** Whether [item], whose icon is being loaded, belongs on the home screen (it has no place yet when the launcher starts). */
    private static boolean placedOnHome(Object item) {
        Boolean home = homeContext.get();
        if (home != null) return home;
        int container = Ref.getInt(item, "container", NO_CONTAINER);
        return container >= NO_CONTAINER || container == CONTAINER_DESKTOP || container == CONTAINER_HOTSEAT
                || container == CONTAINER_HOTSEAT_PREDICTION;
    }

    /** The launcher's Monet icon; null when not found. */
    private static Class<?> cThemed;
    /** BitmapInfo.newIcon, and whether its flags come before the context. */
    private static Method makeIcon;
    private static boolean flagsFirst;

    static boolean isThemed(Object drawable) {
        return cThemed != null && cThemed.isInstance(drawable);
    }

    /** The picture of cache entry [info]'s Monet icon; null when it has none. */
    static Object monetPicture(Object info, Context ctx) throws ReflectiveOperationException {
        Boolean outer = homeContext.get();
        homeContext.set(true);
        try {
            Object d = flagsFirst ? makeIcon.invoke(info, FLAG_THEMED, ctx) : makeIcon.invoke(info, ctx, FLAG_THEMED);
            return isThemed(d) && applyComposite(d, true) ? Ref.get(d, "mBitmap") : null;
        } finally {
            if (outer == null) homeContext.remove();
            else homeContext.set(outer);
        }
    }

    /** Whether [item] isn't enlarged: the launcher makes larger icons itself, in colours (LargerIcons). */
    static boolean usualSize(Object item) {
        return Ref.getInt(item, "spanX", 1) <= 1 && Ref.getInt(item, "spanY", 1) <= 1;
    }

    /** The launcher's IconCache; set where items get their icons, read where a larger one is loaded (threads of their own). */
    private static volatile java.lang.ref.WeakReference<Object> iconCache = new java.lang.ref.WeakReference<>(null);

    /**
     * ColorOS, before the picture for app item [item], which was made larger, is loaded: its app's live icon, which it went
     * without while it showed its Monet icon (the launcher makes the larger live one only for an item that has it). On the
     * launcher's icon thread, as here: its cache allows no other.
     */
    private static void addLiveIcon(Object item) {
        Object cache = iconCache.get();
        // (Not for an app shown larger with its shortcuts: an item of another type, which holds the app's.)
        if (cache == null || cWorkspaceItem == null || !cWorkspaceItem.isInstance(item) || usualSize(item) || hasLiveIcon(item)
                || Ref.getInt(item, "itemType", 0) != 0) return;
        Method load = Ref.method(cache.getClass(), "getTitleAndIcon", cItemInfo, boolean.class);
        if (load == null) return;
        try {
            load.invoke(cache, item, false);
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.debug("live icon left out: " + e);
        }
    }

    /** ColorOS: the live icons an item keeps, by size (missing in other versions). */
    private static java.util.Map<?, ?> liveIcons(Object item) {
        return Ref.get(item, "mFancyMorphIconCache") instanceof java.util.Map<?, ?> m ? m : java.util.Map.of();
    }

    static boolean hasLiveIcon(Object item) {
        return !liveIcons(item).isEmpty();
    }

    /** The hooked call with monetContext set to [monet] for its duration; a Monet item loses the live icon it kept. */
    private static Object withMonet(boolean monet, Object item, XposedInterface.Chain chain) throws Throwable {
        if (monet && hasLiveIcon(item)) liveIcons(item).clear();
        Boolean prev = monetContext.get();
        monetContext.set(monet);
        try {
            return chain.proceed();
        } finally {
            if (prev == null) monetContext.remove();
            else monetContext.set(prev);
        }
    }

    /** ColorOS: live clock drawable state [copy]'s picture becomes the clock as it draws itself now. */
    private static void drawInto(Drawable.ConstantState copy) {
        try {
            if (!(Ref.get(copy, "mBitmap") instanceof Bitmap old) || old.getWidth() <= 1) return;
            Drawable d = copy.newDrawable();
            d.setBounds(0, 0, old.getWidth(), old.getHeight());
            // (Recorded: the clock's own pictures are hardware bitmaps, which a canvas on a bitmap doesn't take.)
            Picture p = new Picture();
            d.draw(p.beginRecording(old.getWidth(), old.getHeight()));
            p.endRecording();
            Ref.set(copy, "mBitmap", Bitmap.createBitmap(p, old.getWidth(), old.getHeight(), Bitmap.Config.ARGB_8888));
        } catch (RuntimeException e) {
            ModuleMain.log("clock's picture left as it was: " + e);
        }
    }

    /** The package a fancy-icon lookup is for: its String argument, or its ComponentName's. */
    private static String fancyPackage(XposedInterface.Chain chain) {
        for (Object a : chain.getArgs()) {
            if (a instanceof String) return (String) a;
            if (a instanceof android.content.ComponentName) return ((android.content.ComponentName) a).getPackageName();
        }
        return null;
    }

    private static <T> T require(T target, String what) {
        if (target == null) throw new IllegalStateException("launcher has no " + what);
        return target;
    }

    static boolean optional(Plan plan, Method m, XposedInterface.Hooker h, String what) {
        if (plan.add(m, h, what)) return true;
        ModuleMain.log("skip hook " + what + ": not in this launcher version");
        return false;
    }

    private static boolean applyComposite(Object themedDrawable, boolean now) {
        try {
            ThemedComposite.apply(themedDrawable, now);
            return true;
        } catch (Throwable t) {
            ModuleMain.log("themed bitmap failed: " + t);
            return false;
        }
    }

    /**
     * Last line of defence before the launcher writes an icon to app_icons.db: its code copies an ALPHA_8 mono
     * mask into a width*height buffer, so a mask with padded rows would crash the loader thread on every start.
     */
    private static Object guardCacheWrite(XposedInterface.Chain chain) throws Throwable {
        Object info = chain.getArg(0);
        boolean stale = info != null && MonoLayer.takeDegraded(info);
        if (info != null) {
            Object mono = Ref.get(info, "mMono");
            if (mono instanceof Bitmap && ((Bitmap) mono).getConfig() == Bitmap.Config.ALPHA_8
                    && !IconRender.persistable((Bitmap) mono)) {
                Ref.set(info, "mMono", null);
                ModuleMain.log("dropped a mono layer the icon cache cannot store");
            }
        }
        Object values = chain.proceed();
        // Rendered with a fallback that may pass (an upload not readable yet, the framework not ready): stored with a
        // state that won't match, so this one icon is built again on the next start instead of being kept as is.
        if (stale && values instanceof android.content.ContentValues) {
            try {
                android.content.ContentValues cv = (android.content.ContentValues) values;
                String state = cv.getAsString("system_state");
                if (state != null) cv.put("system_state", state + "-retry");
            } catch (Throwable ignored) {
            }
        }
        return values;
    }

    /**
     * ColorOS keeps an icon's pictures for light and dark mode in two columns of one row, with one state. A write fills the
     * current mode's column only, but its state then vouches for the other picture too: after a change that one is still
     * the old icon, and shows when the mode changes. It is taken out ([values] for [cn] in profile [user]), so the launcher
     * makes it again then. (Not when only the mode's own letters differ: both stay, and changing the mode costs nothing.
     * HomeTint's version is in every state, so rows from an older one lose theirs the first time they are written.)
     */
    private static void dropOtherMode(Object cache, ContentValues values, ComponentName cn, long user) {
        try {
            String other = values.containsKey("icon_dark") ? "icon" : values.containsKey("icon") ? "icon_dark" : null;
            Object db = Ref.get(cache, "mIconDb");
            Method query = db == null ? null : Ref.method(db.getClass(), "query", String[].class, String.class, String[].class);
            if (other == null || query == null) return;
            try (Cursor c = (Cursor) query.invoke(db, new String[]{"system_state"},
                    "componentName = ? AND profileId = ? AND " + other + " IS NOT NULL",
                    new String[]{cn.flattenToString(), Long.toString(user)})) {
                if (c != null && c.moveToFirst()
                        && !ownState(c.getString(0)).equals(ownState(values.getAsString("system_state")))) {
                    values.putNull(other);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("icon for the other mode not checked: " + e);
        }
    }

    /** HomeTint's part of a stored icon's state, without the letters for the mode it was drawn in; empty without one. */
    static String ownState(String state) {
        int at = state == null ? -1 : state.indexOf(STATE_TAG);
        return at < 0 ? "" : state.substring(at).replaceAll("[NL]", "");
    }

    private interface HomeTest {
        boolean isHome(XposedInterface.Chain chain);
    }

    /** Sets homeContext for the duration of the call (restoring any outer value afterwards). */
    private static XposedInterface.Hooker contextHook(HomeTest test) {
        return chain -> {
            boolean home;
            try {
                home = test.isHome(chain);
            } catch (Throwable t) {
                home = false;
            }
            Object item = chain.getArg(0);
            return withHome(home, home && usualSize(item) && monetItem(item, Ref.get(item, "bitmap")), item, chain);
        };
    }

    static Object withHome(boolean home, boolean monet, Object item, XposedInterface.Chain chain) throws Throwable {
        Boolean prev = homeContext.get();
        homeContext.set(home);
        // (Larger icons are the launcher's own pictures.)
        String installing = InstallProgress.enter(home && usualSize(item) ? item : null);
        try {
            return withMonet(monet, item, chain);
        } finally {
            InstallProgress.leave(installing);
            if (prev == null) homeContext.remove();
            else homeContext.set(prev);
        }
    }

    static boolean isHomeIcon(Object view, Object info) {
        int display = Ref.getInt(view, "mDisplay", -1);
        int container = info != null ? Ref.getInt(info, "container", 0) : 0;
        boolean home;
        if (display == DISPLAY_FOLDER) {
            home = folderViewOnHome(view);
        } else if (container == CONTAINER_DESKTOP || container == CONTAINER_HOTSEAT
                || container == CONTAINER_HOTSEAT_PREDICTION) {
            home = true; // ColorOS dock icons use display 8, so the container decides first
        } else if (NON_HOME_DISPLAYS.contains(display)) {
            home = false;
        } else {
            home = display == DISPLAY_WORKSPACE || display == DISPLAY_SHORTCUT_CONTAINER;
        }
        if (LiveConfig.rules().debug && seenDisplays.add(display + "/" + container)) {
            ModuleMain.debug("icon view display=" + display + " container=" + container + " -> " + (home ? "themed" : "ART+"));
        }
        return home;
    }

    /** Icon inside a folder: themed only when that folder sits on the desktop or in the dock. */
    private static boolean folderViewOnHome(Object view) {
        if (cFolder != null && view instanceof View) {
            for (ViewParent v = ((View) view).getParent(); v != null; v = v.getParent()) {
                if (cFolder.isInstance(v)) return containerIsHome(v);
            }
        }
        // Not attached yet: the folder being filled (createNewView) decides; unknown folders keep ART+.
        Boolean outer = homeContext.get();
        return outer != null ? outer : !folderContextHooked;
    }

    /** True if the folder (or folder icon) owning this object is on the desktop or in the dock. */
    static boolean containerIsHome(Object folderOrIcon) {
        Object info = folderOrIcon == null ? null : Ref.get(folderOrIcon, "mInfo");
        int container = info == null ? 0 : Ref.getInt(info, "container", 0);
        return container == CONTAINER_DESKTOP || container == CONTAINER_HOTSEAT;
    }
}
