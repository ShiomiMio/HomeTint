// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Process;
import android.os.UserHandle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * {@link LauncherMenu} on vivo's launcher, which has a menu of its own: PopupContainerWithArrow fills
 * CustomDeepShortcutViews with a row for each entry of a list the view makes for the item. An entry has a type, which
 * gives its title, icon and action, and one type ({@link #OWN}) brings a title and an icon itself: ours is one of those,
 * added at the end of the list. The two views are named in a layout, so their names stay; everything else is
 * obfuscated and told by its types, and has to be there exactly once.
 */
final class VivoMenu {
    private static final String ROWS = "com.bbk.launcher2.launcherBasic.shortcut.CustomDeepShortcutView";
    private static final String MENU = "com.bbk.launcher2.launcherBasic.popup.PopupContainerWithArrow";
    /** The type of an entry with its own title and icon (the launcher has it for what a widget offers). */
    private static final int OWN = 12;
    /** The item type of an app of the launcher's own user (a cloned one is 31, one of the work profile 46). */
    private static final int ITEM_APP = 30;

    /** The entries made here with their apps, and the icons made for them (by identity, held weakly). */
    private static final Map<Object, ComponentName> apps = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<Object> icons = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private final Constructor<?> make;
    private final Method setIcon, setTitle, iconOf, titleOf;
    private final Method data;
    private final Field user;

    static void install(XposedInterface x, ClassLoader cl, List<XposedInterface.HookHandle> done) throws ReflectiveOperationException {
        Class<?> rows = LauncherMenu.need(Ref.find(ROWS, cl), "CustomDeepShortcutView");
        Class<?> menu = LauncherMenu.need(Ref.find(MENU, cl), "PopupContainerWithArrow");
        Class<?> entry = entryClass(rows);
        // The entries for an item (the item, whether …), and the view of one of them (its layout, type, icon, …).
        Method list = only(Ref.methods(rows), List.class, null, boolean.class);
        Method row = only(Ref.methods(rows), void.class, LinearLayout.class, int.class, Drawable.class, boolean.class, int.class,
                boolean.class, View.OnClickListener.class);
        Method click = only(Ref.methods(menu), void.class, int.class, entry);
        Method close = LauncherMenu.need(Ref.method(menu, "close", boolean.class), "AbstractFloatingView.close");
        VivoMenu made = new VivoMenu(entry, list.getParameterTypes()[0]);

        done.add(x.hook(click).intercept(chain -> {
            ComponentName app = apps.get(chain.getArg(1));
            if (app == null) return chain.proceed();
            View self = (View) chain.getThisObject();
            try {
                close.invoke(self, true);
                LauncherMenu.start(self.getContext(), app);
            } catch (Throwable t) {
                ModuleMain.log("HomeTint not opened from the menu: " + t);
            }
            return null;
        }));
        done.add(x.hook(row).intercept(chain -> {
            Object r = chain.proceed();
            Object icon = chain.getArg(2);
            if (icon != null && icons.contains(icon)) tint((ViewGroup) chain.getArg(0), (Drawable) icon);
            return r;
        }));
        // Last: without the hooks above, a tap on the added entry would do nothing.
        done.add(x.hook(list).intercept(chain -> {
            Object r = chain.proceed();
            if (r instanceof List && LiveConfig.launcherMenu()) made.add((List<?>) r, (View) chain.getThisObject(), chain.getArg(0));
            return r;
        }));
    }

    private VivoMenu(Class<?> entry, Class<?> item) throws ReflectiveOperationException {
        make = entry.getDeclaredConstructor(int.class);
        make.setAccessible(true);
        Method[] all = entry.getMethods();
        setIcon = only(all, void.class, Drawable.class);
        iconOf = only(all, Drawable.class, Context.class);
        titleOf = only(all, String.class, Context.class);
        // An entry has several texts: its title is the one it then gives as such.
        Method title = null;
        for (Method m : all) {
            if (!shaped(m, void.class, String.class)) continue;
            Object probe = make.newInstance(OWN);
            m.invoke(probe, "HomeTint");
            if (!"HomeTint".equals(titleOf.invoke(probe, (Object) null))) continue;
            if (title != null) throw new NoSuchMethodException("one title in " + entry.getName());
            title = m;
        }
        setTitle = LauncherMenu.need(title, "the title in " + entry.getName());

        // What the item stands for is in an object of its own, whose names are kept.
        Method of = null;
        for (Method m : item.getMethods()) {
            Class<?> r = m.getReturnType();
            if (m.getParameterCount() != 0 || r.isPrimitive() || Ref.method(r, "getItemType") == null
                    || Ref.method(r, "getComponentName") == null || Ref.method(r, "getUser") == null) continue;
            if (of != null && of.getReturnType() != r) throw new NoSuchMethodException("one app in " + item.getName());
            of = m;
        }
        data = LauncherMenu.need(of, "the app in " + item.getName());
        Field handle = null;
        for (Field f : Ref.method(data.getReturnType(), "getUser").getReturnType().getDeclaredFields()) {
            if (f.getType() == UserHandle.class && !Modifier.isStatic(f.getModifiers())) handle = f;
        }
        user = LauncherMenu.need(handle, "the user's handle");
        user.setAccessible(true);
    }

    /** The class of an entry: what the listener of the rows gets with the entry's type when one is tapped. */
    private static Class<?> entryClass(Class<?> rows) throws NoSuchMethodException {
        for (Method set : Ref.methods(rows)) {
            // (The launcher's spelling.)
            if (!set.getName().equals("setLisener") || set.getParameterCount() != 1) continue;
            for (Method m : set.getParameterTypes()[0].getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 2 && p[0] == int.class && !p[1].isPrimitive()) return p[1];
            }
        }
        throw new NoSuchMethodException("the entries of the menu");
    }

    /** The one method of this shape in [all]; none or several of them is no match. */
    private static Method only(Method[] all, Class<?> returns, Class<?>... params) throws NoSuchMethodException {
        Method found = null;
        for (Method m : all) {
            if (!shaped(m, returns, params)) continue;
            if (found != null) throw new NoSuchMethodException("one " + returns.getSimpleName() + " method like " + m);
            found = m;
        }
        LauncherMenu.need(found, returns.getSimpleName() + " method with " + java.util.Arrays.toString(params)).setAccessible(true);
        return found;
    }

    /** Whether [m], not a static one, returns [returns] and takes [params] (null: any class or interface). */
    private static boolean shaped(Method m, Class<?> returns, Class<?>... params) {
        Class<?>[] p = m.getParameterTypes();
        if (Modifier.isStatic(m.getModifiers()) || m.isBridge() || m.getReturnType() != returns || p.length != params.length) return false;
        for (int i = 0; i < p.length; i++) if (params[i] == null ? p[i].isPrimitive() : p[i] != params[i]) return false;
        return true;
    }

    /** Adds the entry for [item] to its [entries], which stay as they are for anything but this user's own apps. */
    @SuppressWarnings("unchecked")
    private void add(List<?> entries, View rows, Object item) {
        try {
            ComponentName app = component(item);
            LauncherMenu.Look look = app != null ? LauncherMenu.Look.of(rows.getContext()) : null;
            if (look == null) return;
            Object entry = make.newInstance(OWN);
            setIcon.invoke(entry, look.icon);
            setTitle.invoke(entry, look.label.toString());
            if (iconOf.invoke(entry, rows.getContext()) != look.icon) throw new IllegalStateException("another icon");
            icons.add(look.icon);
            apps.put(entry, app);
            ((List<Object>) entries).add(entry);
        } catch (Throwable t) {
            ModuleMain.log("menu entry left out: " + t);
        }
    }

    private ComponentName component(Object item) throws ReflectiveOperationException {
        Object app = item != null ? data.invoke(item) : null;
        if (app == null || (Integer) Ref.call(app, "getItemType") != ITEM_APP) return null;
        Object of = Ref.call(app, "getUser");
        return of != null && Process.myUserHandle().equals(user.get(of)) ? (ComponentName) Ref.call(app, "getComponentName") : null;
    }

    /** Our icon in the colour of the row's text, as the launcher's own are (its theme's text colour is the wallpaper's). */
    private static void tint(ViewGroup row, Drawable icon) {
        for (int i = 0; i < row.getChildCount(); i++) {
            View v = row.getChildAt(i);
            if (v instanceof TextView) icon.setTint(((TextView) v).getCurrentTextColor());
        }
    }
}
