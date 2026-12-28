// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.drawable.Drawable;
import android.os.Process;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import io.github.libxposed.api.XposedInterface;
import moe.shiomi.hometint.BuildConfig;
import moe.shiomi.hometint.core.Keys;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.stream.Stream;

/**
 * "Change icon" in the menu of an app touched and held on the home screen (Keys.LAUNCHER_MENU, off by default), opening
 * HomeTint's page for that app. Launchers built on Launcher3 make that menu from a list of factories
 * (getSupportedShortcuts), each giving a SystemShortcut or none for the app: one more is added to the list. Its entry is
 * the launcher's own "App info" one with another label, icon and action, so it looks and closes as the others do.
 * One UI Home and vivo's launcher have menus of their own: {@link OneUiMenu}, {@link VivoMenu}.
 *
 * <p>Every hook here is optional: without one of them the menu stays the launcher's, and the settings app, told so
 * ({@link #available}), doesn't offer the switch.
 */
final class LauncherMenu {
    private LauncherMenu() {}

    private static final String POPUP = "com.android.launcher3.popup.SystemShortcut";
    /** The launcher's activity, the most derived first: the first with a getSupportedShortcuts of its own is hooked. */
    private static final String[] ACTIVITIES = {
            "com.android.launcher.Launcher", "com.google.android.apps.nexuslauncher.NexusLauncherActivity",
            "com.android.launcher3.uioverrides.QuickstepLauncher", "com.android.launcher3.Launcher"};
    /** ItemInfo.itemType of an app (LauncherSettings.Favorites.ITEM_TYPE_APPLICATION). */
    private static final int ITEM_APP = 0;

    /** The entries made here (by identity, held weakly): only these are changed. */
    static final Set<Object> ours = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static volatile boolean available;

    /** Whether this launcher's menu can take the entry. */
    static boolean available() {
        return available;
    }

    static void install(XposedInterface x, ClassLoader cl) {
        List<XposedInterface.HookHandle> done = new ArrayList<>();
        try {
            switch (ModuleMain.launcher) {
                case Keys.SAMSUNG_LAUNCHER: OneUiMenu.install(x, cl, done); break;
                case Keys.VIVO_LAUNCHER: VivoMenu.install(x, cl, done); break;
                default: launcher3(x, cl, done);
            }
            available = true;
        } catch (Throwable t) {
            for (XposedInterface.HookHandle h : done) h.unhook();
            ModuleMain.log("no menu entry on this launcher: " + t);
        }
    }

    private static void launcher3(XposedInterface x, ClassLoader cl, List<XposedInterface.HookHandle> done) throws ReflectiveOperationException {
        Class<?> shortcut = need(Ref.find(POPUP, cl), "SystemShortcut");
        Class<?> info = need(Ref.find(POPUP + "$AppInfo", cl), "SystemShortcut.AppInfo");
        Class<?> factory = need(Ref.find(POPUP + "$Factory", cl), "SystemShortcut.Factory");
        Method make = null;
        for (Method m : factory.getMethods()) if (m.getName().equals("getShortcut") && m.getParameterCount() == 3) make = m;
        // (The same three: the launcher, the app's item, its icon's view.)
        Constructor<?> ctor = info.getDeclaredConstructor(need(make, "Factory.getShortcut").getParameterTypes());
        ctor.setAccessible(true);
        Method supported = need(supported(cl), "getSupportedShortcuts");
        Method click = need(Ref.declared(info, "onClick", View.class), "AppInfo.onClick");
        Method row = need(Ref.declared(shortcut, "setIconAndLabelFor", View.class, TextView.class) != null
                ? Ref.declared(shortcut, "setIconAndLabelFor", View.class, TextView.class)
                : Ref.declared(shortcut, "setIconAndLabelFor", TextView.class, View.class), "setIconAndLabelFor");
        Method iconOnly = Ref.declared(shortcut, "setIconAndContentDescriptionFor", ImageView.class);
        // ColorOS shows the menu as a COUI list window, whose rows a builder makes.
        Method listRow = null;
        for (Method m : shortcut.getDeclaredMethods()) if (m.getName().equals("getIconAndLabelForPopupListWindow")) listRow = m;
        if (ModuleMain.oplus()) need(listRow, "getIconAndLabelForPopupListWindow");

        Object ourFactory = Proxy.newProxyInstance(factory.getClassLoader(), new Class<?>[]{factory}, (proxy, method, args) -> {
            if (method.getName().equals("getShortcut") && args != null && args.length == 3) return entry(ctor, args);
            switch (method.getName()) {
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return args != null && proxy == args[0];
                case "toString": return "HomeTint";
                default: return null;
            }
        });
        done.add(x.hook(click).intercept(chain -> {
            Object self = chain.getThisObject();
            if (!ours.contains(self)) return chain.proceed();
            open(self, (View) chain.getArg(0));
            return null;
        }));
        done.add(x.hook(row).intercept(chain -> {
            Object r = chain.proceed();
            if (ours.contains(chain.getThisObject())) {
                for (int i = 0; i < 2; i++) {
                    Object v = chain.getArg(i);
                    Look look = v instanceof View ? Look.of(((View) v).getContext()) : null;
                    if (look == null) continue;
                    if (v instanceof TextView) ((TextView) v).setText(look.label);
                    // (The row's own tint, if it has one, goes over ours.)
                    else ((View) v).setBackground(look.icon);
                }
            }
            return r;
        }));
        if (iconOnly != null) done.add(x.hook(iconOnly).intercept(chain -> {
            Object r = chain.proceed();
            Object v = chain.getArg(0);
            Look look = v instanceof ImageView && ours.contains(chain.getThisObject()) ? Look.of(((ImageView) v).getContext()) : null;
            if (look != null) {
                ((ImageView) v).setImageDrawable(look.icon);
                ((ImageView) v).setContentDescription(look.label);
            }
            return r;
        }));
        if (listRow != null) done.add(x.hook(listRow).intercept(chain -> {
            Object r = chain.proceed();
            Object self = chain.getThisObject();
            return ours.contains(self) ? listRow(self, (Context) chain.getArg(0), chain.getArg(1), r) : r;
        }));
        // Last: without the hooks above, the added entry would be a second "App info".
        done.add(x.hook(supported).intercept(chain -> {
            Object r = chain.proceed();
            if (!(r instanceof Stream) || !LiveConfig.launcherMenu()) return r;
            return Stream.concat((Stream<?>) r, Stream.of(ourFactory));
        }));
    }

    static <T> T need(T v, String what) throws NoSuchMethodException {
        if (v == null) throw new NoSuchMethodException(what);
        return v;
    }

    private static Method supported(ClassLoader cl) {
        for (String name : ACTIVITIES) {
            for (Class<?> c = Ref.find(name, cl); c != null; c = c.getSuperclass()) {
                for (Method m : c.getDeclaredMethods()) {
                    if (m.getName().equals("getSupportedShortcuts") && Stream.class.isAssignableFrom(m.getReturnType())
                            && !Modifier.isAbstract(m.getModifiers()) && !m.isBridge()) return m;
                }
            }
        }
        return null;
    }

    /** The entry for the item in [args] (launcher, item, view); null (no entry) for anything but this user's own apps. */
    private static Object entry(Constructor<?> ctor, Object[] args) {
        try {
            if (component(args[1]) == null) return null;
            Object e = ctor.newInstance(args);
            ours.add(e);
            return e;
        } catch (Throwable t) {
            ModuleMain.log("menu entry left out: " + t);
            return null;
        }
    }

    private static ComponentName component(Object item) {
        if (item == null || Ref.getInt(item, "itemType", -1) != ITEM_APP || !Process.myUserHandle().equals(Ref.get(item, "user"))) return null;
        try {
            return (ComponentName) Ref.call(item, "getTargetComponent");
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** Closes the menu as the launcher's own entries do, then opens HomeTint's page for the app. */
    private static void open(Object entry, View view) {
        try {
            Object target = Ref.get(entry, "mTarget");
            Method close = Ref.method(entry.getClass(), "dismissTaskMenuView");
            Method closeOf = close != null ? null : Ref.method(entry.getClass(), "dismissTaskMenuView", Context.class);
            if (close != null) close.invoke(entry);
            else if (closeOf != null) closeOf.invoke(null, target);
            ComponentName app = component(Ref.get(entry, "mItemInfo"));
            start(target instanceof Context ? (Context) target : view.getContext(), app);
        } catch (Throwable t) {
            ModuleMain.log("HomeTint not opened from the menu: " + t);
        }
    }

    /** HomeTint's page for [app]; nothing for null. */
    static void start(Context ctx, ComponentName app) {
        if (app == null) return;
        ctx.startActivity(new Intent(Keys.ACTION_CHANGE_ICON).setClassName(BuildConfig.APPLICATION_ID, Keys.CHANGE_ICON_ACTIVITY)
                .putExtra(Intent.EXTRA_COMPONENT_NAME, app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /**
     * ColorOS: the row of the list window for [entry], made again by its [builder] with our label and icon. The builder's
     * names are obfuscated, so its fields are told by what the launcher has just put there: the label's text, the icon's
     * id, and its one drawable. The launcher's own [row] when that doesn't work out.
     */
    private static Object listRow(Object entry, Context ctx, Object builder, Object row) {
        try {
            Look look = Look.of(ctx);
            if (look == null || builder == null || row == null) return row;
            String label = ctx.getString(Ref.getInt(entry, "mLabelResId", 0));
            int iconId = Ref.getInt(entry, "mIconResId", 0);
            boolean text = false, icon = false;
            for (Field f : builder.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                if (f.getType() == String.class && label.equals(f.get(builder))) {
                    f.set(builder, look.label.toString());
                    text = true;
                } else if (f.getType() == Drawable.class) {
                    f.set(builder, look.icon);
                    icon = true;
                } else if (f.getType() == int.class && iconId != 0 && f.getInt(builder) == iconId) f.setInt(builder, 0);
            }
            for (Method m : builder.getClass().getDeclaredMethods()) {
                if (!text || !icon || m.getParameterCount() != 0 || m.getReturnType() != row.getClass()) continue;
                m.setAccessible(true);
                Object made = m.invoke(builder);
                return made != null ? made : row;
            }
            ModuleMain.log("menu entry keeps the launcher's label: its row's builder is another one");
        } catch (Throwable t) {
            ModuleMain.log("menu entry keeps the launcher's label: " + t);
        }
        return row;
    }

    /** The entry's label and icon, from HomeTint's own resources in the launcher's language. */
    static final class Look {
        final CharSequence label;
        final Drawable icon;

        private Look(CharSequence label, Drawable icon) {
            this.label = label;
            this.icon = icon;
        }

        // (By name, not by id: an update of HomeTint may number them anew while the launcher still runs this code.)
        @SuppressLint("DiscouragedApi")
        static Look of(Context ctx) {
            try {
                Resources r = ctx.createPackageContext(BuildConfig.APPLICATION_ID, 0).getResources();
                int label = r.getIdentifier("change_icon", "string", BuildConfig.APPLICATION_ID);
                int icon = r.getIdentifier("ic_palette", "drawable", BuildConfig.APPLICATION_ID);
                Drawable d = r.getDrawable(icon, null).mutate();
                try (TypedArray a = ctx.obtainStyledAttributes(new int[]{android.R.attr.textColorPrimary})) {
                    ColorStateList c = a.getColorStateList(0);
                    if (c != null) d.setTintList(c);
                }
                return new Look(r.getString(label), d);
            } catch (Throwable t) {
                ModuleMain.log("menu entry without its label and icon: " + t);
                return null;
            }
        }
    }
}
