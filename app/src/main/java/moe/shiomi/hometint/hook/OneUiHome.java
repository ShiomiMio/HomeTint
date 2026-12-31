// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.view.View;
import android.view.ViewParent;
import io.github.libxposed.api.XposedInterface;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One UI: Monet icons on the home screen alone (Keys.SCOPE): on its pages, in the dock and in the folders there. All
 * other places show an app in colour.
 *
 * <p>The launcher's icon store has two pictures of an app, by a flag "default theme" no part of it sets: here the second
 * one is the home screen's. An item of the launcher asks for its icon by its component key; a home-screen item has a key
 * of its own, known here ({@link Marks}), and gets the second picture for it, also when its app is updated or everything
 * is loaded again. An item gets such a key
 * <ul>
 *   <li>when it is made, by where the launcher's database has it (its picture is the right one from the start);</li>
 *   <li>when its view comes on screen in the home screen or the dock: one dragged there from the app list;</li>
 *   <li>when it is put in a folder there, or shown in that folder's small picture;</li>
 *   <li>when all icons are loaded again, by the list it is in: the setting may have been changed just now.</li>
 * </ul>
 * Without one of the parts this takes, Monet icons show everywhere, as with the setting for that.
 */
final class OneUiHome {
    private OneUiHome() {}

    private static final String ENTITIES = "com.honeyspace.sdk.source.entity.";
    private static final String MODELS = "com.honeyspace.ui.common.model.";
    /** Samsung's clock and calendar, whose icons One UI draws itself each minute and day, one picture for all places. */
    static final Set<String> LIVE = Set.of(PackClocks.SAMSUNG_CLOCK, "com.samsung.android.calendar");

    /** Whether the parts are there. */
    private static volatile boolean ready;

    /** Component keys of the home screen's items. */
    private static final Marks marks = new Marks();
    /** The activities whose icon is being drawn for the store's home-screen picture. */
    private static final Set<LauncherActivityInfo> drawing = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    /** Set while this thread draws an icon for the home screen outside the store. */
    private static final ThreadLocal<Boolean> home = new ThreadLocal<>();
    /** The item each icon view shows. */
    private static final Map<View, WeakReference<Object>> views = Collections.synchronizedMap(new WeakHashMap<>());

    private static Class<?> appItem;
    private static Method itemKey;
    private static Method setItemKey;
    private static Method itemIcon;
    private static Method itemSupplier;
    private static Method keyComponent;
    private static Method keyUser;
    private static Constructor<?> newKey;
    private static final List<Field> keyParts = new ArrayList<>();
    /** The launcher's icon source, how it is asked, and what its answer has. */
    private static Object source;
    private static Method ask;
    private static Class<?> answer;
    private static Method answerIcon;
    /** What makes the launcher's own badge for a key, and puts it on a picture; null without them. */
    private static Object badges;
    private static Method badgeFor;
    private static Method withBadge;
    /** What a page, the dock or a folder keeps for an item: the item, and where it is. */
    private static Class<?> holder;
    private static Method held;
    private static Class<?> place;
    private static Method onPage;
    private static Method inDock;
    /** Samsung's live icons: what gives a view one, and its class. */
    private static Object liveIcons;
    private static Method attach;
    private static Class<?> live;
    private static ClassLoader classLoader;

    /** Whether the launcher can have Monet icons on the home screen alone. */
    static boolean ready() {
        return ready;
    }

    /** Whether Monet icons are for the home screen alone now. */
    static boolean split() {
        return ready && !LiveConfig.followSystem() && MonetPictures.on();
    }

    /** Whether the icon of [lai] being drawn may be a Monet one: everywhere, or for the home screen. */
    static boolean monet(LauncherActivityInfo lai) {
        return !split() || forHome(lai);
    }

    /** Whether the icon of [lai] being drawn is the home screen's own. */
    static boolean forHome(LauncherActivityInfo lai) {
        return split() && (home.get() != null || drawing.contains(lai));
    }

    /** Whether One UI's component key [key] is of an item on the home screen, with an icon of its own there. */
    static boolean isHome(Object key) {
        return split() && marks.has(key);
    }

    /** Whether [key] is Samsung's clock or calendar on the home screen with a Monet icon: not the picture One UI draws of it. */
    static boolean apart(Object key) {
        if (!isHome(key)) return false;
        try {
            return keyComponent.invoke(key) instanceof ComponentName cn && LIVE.contains(cn.getPackageName()) && MonetPictures.has(cn);
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    interface Drawing {
        Object draw() throws ReflectiveOperationException;
    }

    /** What [draw] gives, drawn for the place [key] is of. */
    static Object drawn(Object key, Drawing draw) throws ReflectiveOperationException {
        if (!isHome(key)) return draw.draw();
        home.set(true);
        try {
            return draw.draw();
        } finally {
            home.remove();
        }
    }

    // ------------------------------------------------------------------------------------------------------- Parts

    static void install(XposedInterface x, ClassLoader cl) {
        classLoader = cl;
        try {
            find(cl);
            begin(x, cl);
            follow(x);
            ready = true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            missing(e);
            return;
        }
        each("new items", () -> created(x, cl));
        each("the launcher's badges", () -> findBadges(cl));
        each("apps put in a folder", () -> inFolders(x, cl));
        each("icons loaded again", () -> reloaded(x, cl));
        each("an app's new activity", () -> renamed(x, cl));
        each("Samsung's clock and calendar", () -> ownLive(x));
        each("the opening animation", () -> opening(x, cl));
    }

    private static void missing(Throwable t) {
        ready = false;
        ModuleMain.log("Monet icons show in the app list, too: " + t);
    }

    private interface Part {
        void hook() throws ReflectiveOperationException;
    }

    private static void each(String what, Part part) {
        try {
            part.hook();
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("Monet icons on the home screen alone, " + what + ": " + e);
        }
    }

    /** [found], or an exception that names [what] is missing. */
    static <T> T need(T found, String what) throws NoSuchMethodException {
        if (found == null) throw new NoSuchMethodException(what);
        return found;
    }

    private static void find(ClassLoader cl) throws ReflectiveOperationException {
        appItem = need(Ref.find(ENTITIES + "AppItem", cl), "AppItem");
        Class<?> key = need(Ref.find(ENTITIES + "ComponentKey", cl), "ComponentKey");
        itemKey = need(Ref.method(appItem, "getComponent"), "getComponent");
        setItemKey = need(Ref.method(appItem, "setComponent", key), "setComponent");
        itemIcon = need(Ref.method(appItem, "getIcon"), "getIcon");
        itemSupplier = need(Ref.method(appItem, "getSupplier"), "getSupplier");
        keyComponent = need(Ref.method(key, "getComponentName"), "getComponentName");
        keyUser = need(Ref.method(key, "getUser"), "getUser");
        newKey = key.getConstructor(ComponentName.class, UserHandle.class);
        for (Field f : key.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            keyParts.add(f);
        }
        answer = need(Ref.find(ENTITIES + "IconAndLabel", cl), "IconAndLabel");
        answerIcon = need(Ref.method(answer, "getIcon"), "IconAndLabel.getIcon");
        holder = need(Ref.find(ENTITIES + "ModelItemSupplier", cl), "ModelItemSupplier");
        held = need(Ref.method(holder, "getItem"), "getItem");
        place = need(Ref.find("com.honeyspace.common.interfaces.quickoption.PopupAnchorInfo", cl), "PopupAnchorInfo");
        onPage = need(Ref.method(place, "isWorkspaceItem"), "isWorkspaceItem");
        inDock = need(Ref.method(place, "isHotseatItem"), "isHotseatItem");
    }

    /**
     * The launcher's icon source has a name of its own in each version: it is known, and hooked, when the launcher makes
     * what creates its items with it, before the first of them.
     */
    private static void begin(XposedInterface x, ClassLoader cl) throws ReflectiveOperationException {
        Class<?> system = need(Ref.find("com.honeyspace.sdk.HoneySystemSource", cl), "HoneySystemSource");
        Method icons = need(Ref.method(system, "getIconSource"), "getIconSource");
        Class<?> creator = need(Ref.find(MODELS + "IconItemDataCreator", cl), "IconItemDataCreator");
        Constructor<?> made = null;
        for (Constructor<?> c : creator.getDeclaredConstructors()) if (List.of(c.getParameterTypes()).contains(system)) made = c;
        int at = List.of(need(made, "IconItemDataCreator").getParameterTypes()).indexOf(system);
        AtomicBoolean begun = new AtomicBoolean();
        x.hook(made).intercept(chain -> {
            if (begun.compareAndSet(false, true)) try {
                Object of = icons.invoke(chain.getArg(at));
                hookStore(x, need(of, "icon source").getClass());
                source = of;
            } catch (ReflectiveOperationException | RuntimeException e) {
                missing(e);
            }
            return chain.proceed();
        });
    }

    /** The two pictures of an app: which of them an item gets, and which is being drawn. */
    private static void hookStore(XposedInterface x, Class<?> icons) throws ReflectiveOperationException {
        for (Method m : Ref.methods(icons)) {
            if ("getAppIconAndLabel".equals(m.getName()) && !Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 6) ask = m;
        }
        need(ask, "getAppIconAndLabel").setAccessible(true);
        Method draws = need(draws(icons), "the store's drawing");
        x.hook(ask).intercept(chain -> {
            // (Asked for an app, whatever its activity, it looks among the first pictures only.)
            if (!isHome(chain.getArg(0)) || Boolean.TRUE.equals(chain.getArg(1))) return chain.proceed();
            Object[] args = chain.getArgs().toArray();
            args[4] = true;
            return chain.proceed(args);
        });
        x.hook(draws).intercept(chain -> {
            // (Going on after a wait it is called without them.)
            if (chain.getArg(1) instanceof LauncherActivityInfo lai) {
                if (Boolean.TRUE.equals(chain.getArg(2))) drawing.add(lai);
                else drawing.remove(lai);
            }
            return chain.proceed();
        });
    }

    /** What draws an app's icon for the store of [icons], by what it is given: a key, the activity, which of the two, and the time. */
    private static Method draws(Class<?> icons) {
        List<Class<?>> given = List.of(itemKey.getReturnType(), LauncherActivityInfo.class, boolean.class, long.class);
        for (Field store : icons.getDeclaredFields()) for (Method m : Ref.methods(store.getType())) {
            List<Class<?>> p = Arrays.asList(m.getParameterTypes());
            if (p.size() == 5 && p.subList(0, 4).equals(given) && !Modifier.isStatic(m.getModifiers())) return m;
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------------- Items

    /** A component key as [key], of an item [atHome] or elsewhere: one of its own, as items hand theirs on when they are copied. */
    private static Object keyLike(Object key, boolean atHome) throws ReflectiveOperationException {
        Object own = newKey.newInstance(keyComponent.invoke(key), keyUser.invoke(key));
        for (Field f : keyParts) f.set(own, f.get(key));
        if (atHome) marks.add(own);
        return own;
    }

    /** [item], an app or an app pair, is on the home screen: from now on it asks for its icon there. Whether that is new; the icon it has stays. */
    static boolean toHome(Object item) throws ReflectiveOperationException {
        if (OneUiIcons.isPair(item)) {
            boolean fresh = false;
            for (Object app : OneUiIcons.apps(item)) {
                Object key = OneUiIcons.keyOf(app);
                if (marks.has(key)) continue;
                // (Its key may be the launcher's for all places: that of an activity put in the place of one that is gone.)
                if (!OneUiIcons.setKey(app, keyLike(key, true))) marks.add(key);
                fresh = true;
            }
            return fresh;
        }
        if (!appItem.isInstance(item)) return false;
        Object key = itemKey.invoke(item);
        if (key == null || marks.has(key)) return false;
        setItemKey.invoke(item, keyLike(key, true));
        settle(item);
        return true;
    }

    private static Object keyOf(Object item) {
        try {
            return item == null ? null : itemKey.invoke(item);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    /** Whether [item] is known to be on the home screen. */
    private static boolean known(Object item) {
        return marks.has(keyOf(item));
    }

    /** [item] gets its icon from the store. */
    private static void show(Object item) throws ReflectiveOperationException {
        Object key = itemKey.invoke(item);
        Object icon = ask.invoke(source, key, false, false, false, true, PackLaunchers.resumed(classLoader, late -> give(item, key, late)));
        if (answer.isInstance(icon)) give(item, key, icon);
    }

    /** On the main thread: the store's answer [icon] for [item], unless that has another key by now. */
    private static void give(Object item, Object key, Object icon) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            new Handler(Looper.getMainLooper()).post(() -> give(item, key, icon));
            return;
        }
        Context ctx = StatusReport.application();
        try {
            // (One pixel: a picture still to come.)
            if (ctx == null || itemKey.invoke(item) != key || !answer.isInstance(icon) || !(answerIcon.invoke(icon) instanceof Bitmap b) || b.getWidth() <= 1) return;
            Object shown = itemIcon.invoke(item);
            put(shown, badged(ctx, key, new BitmapDrawable(ctx.getResources(), b)));
            PackClocks.shownAnew(item, shown);
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("icon on the home screen left as it is: " + e);
        }
    }

    /** [picture] of the store for [key] with the launcher's own badge on it, which an item's icon has: of a work profile, an instant app, a stub to remove. */
    private static Drawable badged(Context ctx, Object key, BitmapDrawable picture) {
        try {
            Object badge = badges == null ? null : badgeFor.invoke(badges, ctx, key);
            if (badge != null && withBadge.invoke(badge, picture, picture.getBitmap().getWidth()) instanceof Drawable d) return d;
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("icon on the home screen without its badge: " + e);
        }
        return picture;
    }

    private static void findBadges(ClassLoader cl) throws ReflectiveOperationException {
        Class<?> makes = need(Ref.find("com.honeyspace.ui.common.iconview.AppShortcutBadgeCreator", cl), "AppShortcutBadgeCreator");
        badgeFor = need(Ref.method(makes, "create", Context.class, itemKey.getReturnType()), "create");
        withBadge = need(Ref.method(badgeFor.getReturnType(), "get", Drawable.class, int.class), "AppShortcutBadge.get");
        badges = need(Ref.field(makes, "INSTANCE"), "INSTANCE").get(null);
    }

    /** [value] into the launcher's LiveData [data]. */
    private static void put(Object data, Object value) throws ReflectiveOperationException {
        String how = Looper.myLooper() == Looper.getMainLooper() ? "setValue" : "postValue";
        need(Ref.method(data.getClass(), how, Object.class), how).invoke(data, value);
    }

    /** The groups of the launcher's database that are the home screen; a page is in one of them, or in the app list's. */
    static final Set<String> HOME_GROUPS = Set.of("homescreen", "workspace", "hotseat");
    private static final int DEPTH = 5;

    /**
     * New items: the launcher makes the ones it has in its database by their row there. One without is elsewhere until its
     * view is on the home screen: it is new, or in the Apps edge panel, whose database counts from 1 as well.
     */
    private static void created(XposedInterface x, ClassLoader cl) throws ReflectiveOperationException {
        Class<?> creator = need(Ref.find(MODELS + "AppItemCreator", cl), "AppItemCreator");
        Class<?> row = need(Ref.find("com.honeyspace.sdk.database.entity.ItemData", cl), "ItemData");
        Method make = null;
        for (Method m : Ref.methods(creator)) {
            Class<?>[] p = m.getParameterTypes();
            if ("create".equals(m.getName()) && p.length > 3 && p[0] == int.class && p[1] == row && p[2] == itemKey.getReturnType()) make = m;
        }
        Method database = need(Ref.method(creator, "getHoneyDataSource"), "getHoneyDataSource");
        Rows by = new Rows(database.getReturnType(), row, cl);
        x.hook(need(make, "create")).intercept(chain -> {
            Object key = chain.getArg(2);
            if (key == null || !split()) return chain.proceed();
            Object own = key;
            try {
                if (by.all == null) by.all = database.invoke(chain.getThisObject());
                rows = by;
                boolean atHome = by.atHome(chain.getArg(1));
                if (atHome != marks.has(key)) own = keyLike(key, atHome);
            } catch (ReflectiveOperationException | RuntimeException e) {
                ModuleMain.log("place of a new icon not known: " + e);
            }
            if (own == key) return chain.proceed();
            Object[] args = chain.getArgs().toArray();
            args[2] = own;
            return chain.proceed(args);
        });
    }

    /** Set by the first item made. */
    private static volatile Rows rows;

    /** The launcher's database, which it has in memory: rows of items, in groups or folders, and groups in groups. */
    private static final class Rows {
        volatile Object all;
        private final Method item;
        private final Method group;
        private final Method kind;
        private final Method in;
        private final Method text;
        private final Method type;
        private final Method groupIn;

        Rows(Class<?> database, Class<?> row, ClassLoader cl) throws NoSuchMethodException {
            Class<?> groups = need(Ref.find("com.honeyspace.sdk.database.entity.ItemGroupData", cl), "ItemGroupData");
            item = need(Ref.method(database, "getHoneyData", int.class), "getHoneyData");
            group = need(Ref.method(database, "getHoneyGroupData", int.class), "getHoneyGroupData");
            kind = need(Ref.method(row, "getContainerType"), "getContainerType");
            in = need(Ref.method(row, "getContainerId"), "getContainerId");
            text = need(Ref.method(row, "getIntent"), "getIntent");
            type = need(Ref.method(groups, "getType"), "getType");
            groupIn = need(Ref.method(groups, "getContainerId"), "getContainerId");
        }

        /** The row of number [id], if it is of the app pair with [data], which its apps are in; one in the edge panel may have the same number. */
        Object pair(int id, Object data) throws ReflectiveOperationException {
            Object r = item.invoke(all, id);
            return r != null && data != null && data.equals(text.invoke(r)) ? r : null;
        }

        /** Whether [row] is on the home screen; not when there is none. */
        boolean atHome(Object row) throws ReflectiveOperationException {
            Object r = row;
            for (int i = 0; r != null && i < DEPTH; i++) {
                int within = (Integer) in.invoke(r);
                if (!"FOLDER".equals(String.valueOf(kind.invoke(r)))) return groupAtHome(within);
                r = item.invoke(all, within);
            }
            return false;
        }

        private boolean groupAtHome(int id) throws ReflectiveOperationException {
            Object g = group.invoke(all, id);
            for (int i = 0; g != null && i < DEPTH; i++) {
                if (HOME_GROUPS.contains(String.valueOf(type.invoke(g)))) return true;
                g = group.invoke(all, groupIn.invoke(g));
            }
            return false;
        }
    }

    /** What a folder shows for an app is a copy of its item: one in a folder on the home screen is there, too. */
    private static void inFolders(XposedInterface x, ClassLoader cl) throws ReflectiveOperationException {
        Class<?> base = need(Ref.find(ENTITIES + "BaseItem", cl), "BaseItem");
        Method copies = null;
        // (The folder's model has what makes them; named anew in each version.)
        for (Class<?> c = Ref.find("com.honeyspace.ui.honeypots.folder.viewmodel.FolderViewModel", cl); c != null; c = c.getSuperclass()) {
            for (Method part : Ref.methods(c)) {
                if (part.getParameterCount() != 0 || part.getReturnType().getClassLoader() != cl || copies != null) continue;
                copies = copies(part.getReturnType(), base);
            }
        }
        x.hook(need(copies, "a folder's items")).intercept(chain -> {
            Object r = chain.proceed();
            if (!holder.isInstance(r) || !Boolean.TRUE.equals(chain.getArg(2)) || !split()) return r;
            try {
                Object of = chain.getArg(0);
                Object copy = held.invoke(r);
                if (!toHome(copy) || !appItem.isInstance(copy)) return r;
                // (With one picture for both, the folder's list and what is shown of it, they are the same app.)
                if (appItem.isInstance(of) && itemIcon.invoke(of) == itemIcon.invoke(copy)) setItemKey.invoke(of, itemKey.invoke(copy));
                show(copy);
            } catch (ReflectiveOperationException | RuntimeException e) {
                ModuleMain.log("icon in a folder left as it is: " + e);
            }
            return r;
        });
    }

    /** What makes a folder's copy of an item in [maker]: from the item, its number there, whether the folder is on the home screen, and more flags. */
    private static Method copies(Class<?> maker, Class<?> base) {
        for (Method m : Ref.methods(maker)) {
            Class<?>[] p = m.getParameterTypes();
            if (Modifier.isStatic(m.getModifiers()) || p.length < 4 || p[0] != base || p[1] != int.class || !holder.isAssignableFrom(m.getReturnType())) continue;
            boolean flags = true;
            for (int i = 2; i < p.length; i++) flags &= p[i] == boolean.class;
            if (flags) return m;
        }
        return null;
    }

    /** One UI is making the picture of app pair [pair]: it asks for the apps' icons at once. */
    static void pair(Object pair) {
        Rows by = rows;
        if (!split() || by == null) return;
        try {
            if (Ref.call(pair, "getId") instanceof Integer id && by.atHome(by.pair(id, Ref.call(pair, "getData")))) toHome(pair);
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("place of an app pair not known: " + e);
        }
    }

    /** [picture] of app pair [pair] was made for [view]: a new one on the home screen isn't in the database yet. */
    static void pair(Object pair, View view, Object picture) {
        if (!split()) return;
        View.OnAttachStateChangeListener once = new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                v.removeOnAttachStateChangeListener(this);
                try {
                    if (split() && onHomeScreen(v) && toHome(pair)) OneUiIcons.again(picture);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    ModuleMain.log("app pair on the home screen as in the app list: " + e);
                }
            }

            @Override
            public void onViewDetachedFromWindow(View v) {}
        };
        if (view.isAttachedToWindow()) once.onViewAttachedToWindow(view);
        else view.addOnAttachStateChangeListener(once);
    }

    /** All icons are loaded again, for the items of a page, the dock, a folder or the app list. */
    private static void reloaded(XposedInterface x, ClassLoader cl) throws ReflectiveOperationException {
        Method again = Ref.firstParam(Ref.find(MODELS + "PackageEventOperator", cl), "handleIconCacheUpdated", List.class);
        x.hook(need(again, "handleIconCacheUpdated")).intercept(chain -> {
            if (chain.getArg(0) instanceof List<?> all && split()) try {
                for (Object of : new ArrayList<>(all)) {
                    if (holder.isInstance(of) && place.isInstance(of) && (Boolean.TRUE.equals(onPage.invoke(of)) || Boolean.TRUE.equals(inDock.invoke(of)))) {
                        toHome(held.invoke(of));
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                ModuleMain.log("icons on the home screen as in the app list: " + e);
            }
            return chain.proceed();
        });
    }

    /** An updated app may have another activity to open: its item gets another key. */
    private static void renamed(XposedInterface x, ClassLoader cl) {
        x.hook(setItemKey).intercept(chain -> {
            Object next = chain.getArg(0);
            if (next == null || marks.has(next) || !split() || !known(chain.getThisObject())) return chain.proceed();
            Object own;
            try {
                own = keyLike(next, true);
            } catch (ReflectiveOperationException | RuntimeException e) {
                own = next;
            }
            return chain.proceed(new Object[]{own});
        });
        // (Compiled code may hold a copy of the short setter, which no hook reaches.)
        interpreted(x, cl, "PackageEventOperator", "replaceComponent", "updateComponentKeyIfNeeded");
        // (Another app chosen for calls or messages takes the place of the one before.)
        interpreted(x, cl, "ChangeDialerOperator", "changeAppItemComponent");
        interpreted(x, cl, "ChangeMessageOperator", "changeMessageToSM");
    }

    private static void interpreted(XposedInterface x, ClassLoader cl, String of, String... names) {
        Class<?> c = Ref.find(MODELS + of, cl);
        if (c == null) return;
        for (Method m : Ref.methods(c)) if (List.of(names).contains(m.getName())) x.deoptimize(m);
    }

    // ------------------------------------------------------------------------------------------------------- Views

    /** Every icon view is given its item here, before it is on screen. */
    private static void follow(XposedInterface x) throws ReflectiveOperationException {
        live = need(Ref.find("com.honeyspace.ui.common.iconview.LiveIconSupplier", classLoader), "LiveIconSupplier");
        attach = need(Ref.firstParam(Ref.find("com.honeyspace.ui.common.iconview.LiveIconSupplier$Companion", classLoader), "attach", appItem), "attach");
        Field companion = need(Ref.field(live, "Companion"), "Companion");
        liveIcons = companion.get(null);
        x.hook(attach).intercept(chain -> {
            Object r = chain.proceed();
            Object item = chain.getArg(0);
            if (item == null || !(chain.getArg(1) instanceof View v)) return r;
            views.put(v, new WeakReference<>(item));
            if (!split()) return r;
            v.removeOnAttachStateChangeListener(placed);
            v.addOnAttachStateChangeListener(placed);
            try {
                settle(item);
            } catch (ReflectiveOperationException | RuntimeException e) {
                ModuleMain.log("One UI's own icon on the home screen: " + e);
            }
            if (v.isAttachedToWindow()) placed(v);
            return r;
        });
    }

    private static final View.OnAttachStateChangeListener placed = new View.OnAttachStateChangeListener() {
        @Override
        public void onViewAttachedToWindow(View v) {
            placed(v);
        }

        @Override
        public void onViewDetachedFromWindow(View v) {}
    };

    /** Icon view [v] is on screen: its item is where that is. */
    static void placed(View v) {
        if (!split() || !onHomeScreen(v)) return;
        try {
            Object item = shownBy(v);
            if (item != null && toHome(item)) show(item);
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("icon on the home screen as in the app list: " + e);
        }
    }

    private static Object shownBy(Object view) {
        WeakReference<Object> item = view instanceof View v ? views.get(v) : null;
        return item == null ? null : item.get();
    }

    private static final String SCREENS = "com.honeyspace.ui.honeypots.";

    /** Whether [v] is on a page of the home screen or in the dock: the nearest of One UI's screens around it is. (A folder's items know where the folder is.) */
    static boolean onHomeScreen(View v) {
        for (ViewParent p = v.getParent(); p != null; p = p.getParent()) {
            String name = p.getClass().getName();
            if (name.startsWith(SCREENS)) return name.startsWith("workspace.", SCREENS.length()) || name.startsWith("hotseat.", SCREENS.length());
        }
        return false;
    }

    /** An app opened from an icon grows out of a picture of its own: that of the icon's place. */
    private static void opening(XposedInterface x, ClassLoader cl) throws ReflectiveOperationException {
        Class<?> view = need(Ref.find("com.honeyspace.sdk.transition.AnimatableIconView", cl), "AnimatableIconView");
        Method picture = Ref.firstParam(Ref.find("com.honeyspace.transition.anim.floating.utils.UtilsKt", cl), "getTargetIconDrawable", view);
        x.hook(need(picture, "getTargetIconDrawable")).intercept(chain -> {
            if (!split() || !known(shownBy(chain.getArg(0)))) return chain.proceed();
            home.set(true);
            try {
                return chain.proceed();
            } finally {
                home.remove();
            }
        });
    }

    // ------------------------------------------------------------------------------- Samsung's clock and calendar

    /** One UI draws both itself, one picture for all places: on the home screen a Monet icon is the store's. */
    private static void ownLive(XposedInterface x) throws ReflectiveOperationException {
        Object asked = need(Ref.field(live, "isAttachable"), "isAttachable").get(null);
        Method answers = Ref.method(need(asked, "isAttachable").getClass(), "invoke", Object.class);
        // (A function object, of a class it shares with others.)
        x.hook(need(answers, "isAttachable")).intercept(chain -> {
            Object r = chain.proceed();
            return Boolean.TRUE.equals(r) && chain.getThisObject() == asked && apart(chain.getArg(0)) ? Boolean.FALSE : r;
        });
        // (One it is drawing just now, on a thread of its own, comes after the store's.)
        List<Field> held = new ArrayList<>();
        for (Field f : live.getDeclaredFields()) if (f.getType() == WeakReference.class) held.add(f);
        for (Field f : held) f.setAccessible(true);
        x.hook(need(Ref.method(live, "updateIcon", View.class), "updateIcon")).intercept(chain -> {
            Object item = itemOf(chain.getThisObject(), held);
            if (item == null) return chain.proceed();
            if (apart(keyOf(item))) return null;
            Object r = chain.proceed();
            if (apart(keyOf(item))) try {
                show(item);
            } catch (ReflectiveOperationException | RuntimeException e) {
                ModuleMain.log("One UI's own icon on the home screen: " + e);
            }
            return r;
        });
    }

    /** The item [supplier] draws the icon of, in one of its fields [held]. */
    private static Object itemOf(Object supplier, List<Field> held) {
        try {
            for (Field f : held) {
                Object of = f.get(supplier) instanceof WeakReference<?> r ? r.get() : null;
                if (appItem.isInstance(of)) return of;
            }
        } catch (IllegalAccessException e) {
            ModuleMain.log("One UI's own icon on the home screen: " + e);
        }
        return null;
    }

    /** On the main thread, after a change: Samsung's clock and calendar on screen have One UI's own picture, or the store's. */
    static void again() {
        List<Map.Entry<View, WeakReference<Object>>> shown;
        synchronized (views) {
            shown = new ArrayList<>(views.size());
            for (Map.Entry<View, WeakReference<Object>> e : views.entrySet()) shown.add(Map.entry(e.getKey(), e.getValue()));
        }
        try {
            for (Map.Entry<View, WeakReference<Object>> e : shown) {
                Object item = e.getValue().get();
                if (item == null || !(keyComponent.invoke(itemKey.invoke(item)) instanceof ComponentName cn) || !LIVE.contains(cn.getPackageName())) continue;
                if (settle(item) || live.isInstance(Ref.call(itemSupplier.invoke(item), "getValue"))) continue;
                attach.invoke(liveIcons, item, e.getKey(), true, null);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("Samsung's clock and calendar as they were: " + e);
        }
    }

    /** Takes One UI's own picture from [item] where the store's goes; whether that is so. */
    private static boolean settle(Object item) throws ReflectiveOperationException {
        if (!apart(itemKey.invoke(item))) return false;
        Object supplier = itemSupplier.invoke(item);
        Object own = Ref.call(supplier, "getValue");
        if (live.isInstance(own)) {
            Ref.call(own, "clear");
            put(supplier, null);
        }
        return true;
    }
}
