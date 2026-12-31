// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.ComponentName;
import android.content.Context;
import android.os.Process;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.ImageView;
import android.widget.TextView;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.stream.Stream;

/**
 * {@link LauncherMenu} on One UI Home, which has a menu of its own: the row of its quick options (Select, Remove,
 * Uninstall…) is made by GlobalOptionView from a list of factories, each asked whether it suits the item and then for its
 * option. One more is added at the end. Its option is the launcher's own "App info" one with another label, icon and
 * action. The same row is shown in folders, on the apps screen and in the taskbar. (None of these names is obfuscated.)
 */
final class OneUiMenu {
    private OneUiMenu() {}

    private static final String OPTIONS = "com.honeyspace.ui.common.quickoption.";
    private static final String APP_ITEM = "com.honeyspace.sdk.source.entity.AppItem";

    static void install(XposedInterface x, ClassLoader cl, List<XposedInterface.HookHandle> done) throws ReflectiveOperationException {
        Class<?> row = LauncherMenu.need(Ref.find(OPTIONS + "GlobalOptionView", cl), "GlobalOptionView");
        Class<?> option = LauncherMenu.need(Ref.find(OPTIONS + "GlobalOption", cl), "GlobalOption");
        Class<?> factory = LauncherMenu.need(Ref.find(OPTIONS + "GlobalOption$Factory", cl), "GlobalOption.Factory");
        Class<?> info = LauncherMenu.need(Ref.find(OPTIONS + "GlobalOptionAppInfo", cl), "GlobalOptionAppInfo");
        Class<?> app = LauncherMenu.need(Ref.find(APP_ITEM, cl), "AppItem");
        for (String name : new String[]{"getComponent", "isNonMainActivity"}) LauncherMenu.need(Ref.method(app, name), "AppItem." + name);
        for (String name : new String[]{"getClose", "getContext", "getItemInfo", "getLabelResId"}) {
            LauncherMenu.need(Ref.method(option, name), "GlobalOption." + name);
        }
        // (Read when a menu asks for it: this runs before the launcher has started.)
        Field own = null;
        for (Field f : info.getDeclaredFields()) if (Modifier.isStatic(f.getModifiers()) && f.getType() == factory) own = f;
        LauncherMenu.need(own, "GlobalOptionAppInfo's factory").setAccessible(true);
        Field appInfo = own;
        Method close = Class.forName("kotlin.jvm.functions.Function0", false, cl).getMethod("invoke");
        Method click = LauncherMenu.need(Ref.declared(info, "onClick", View.class), "GlobalOptionAppInfo.onClick");
        Method look = LauncherMenu.need(Ref.declared(option, "setIconAndLabel", ImageView.class, TextView.class, boolean.class),
                "GlobalOption.setIconAndLabel");
        Method options = LauncherMenu.need(Ref.declared(row, "getSupportedGlobalOptions"), "GlobalOptionView.getSupportedGlobalOptions");
        if (options.getReturnType() != Stream.class) throw new NoSuchMethodException("getSupportedGlobalOptions as a stream");

        Object ours = Proxy.newProxyInstance(factory.getClassLoader(), new Class<?>[]{factory}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "isSupported": return supported(app, appInfo, method, args);
                case "getOption": {
                    Object made;
                    try {
                        made = method.invoke(appInfo.get(null), args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause(); // As from the launcher's own factory.
                    }
                    LauncherMenu.ours.add(made);
                    return made;
                }
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return args != null && proxy == args[0];
                case "toString": return "HomeTint";
                default: return null;
            }
        });
        done.add(x.hook(click).intercept(chain -> {
            Object self = chain.getThisObject();
            if (!LauncherMenu.ours.contains(self)) return chain.proceed();
            try {
                close.invoke(Ref.call(self, "getClose"));
                LauncherMenu.start((Context) Ref.call(self, "getContext"), component(app, Ref.call(self, "getItemInfo")));
            } catch (Throwable t) {
                ModuleMain.log("HomeTint not opened from the menu: " + t);
            }
            return null;
        }));
        done.add(x.hook(look).intercept(chain -> {
            Object r = chain.proceed();
            Object self = chain.getThisObject();
            if (LauncherMenu.ours.contains(self)) dress(self, (ImageView) chain.getArg(0), (TextView) chain.getArg(1));
            return r;
        }));
        // Last: without the hooks above, the added option would be a second "App info".
        done.add(x.hook(options).intercept(chain -> {
            Object r = chain.proceed();
            if (!(r instanceof Stream) || !LiveConfig.launcherMenu()) return r;
            return Stream.concat((Stream<?>) r, Stream.of(ours));
        }));
    }

    /** Whether the item in [args] (context, item, …) gets the entry: an app of this user the launcher has "App info" for. */
    private static boolean supported(Class<?> app, Field appInfo, Method isSupported, Object[] args) {
        try {
            // (That one leaves out apps shown grey: suspended, or still to be installed.)
            return component(app, args[1]) != null && Boolean.TRUE.equals(isSupported.invoke(appInfo.get(null), args))
                    && LauncherMenu.Look.of((Context) args[0]) != null;
        } catch (Throwable t) {
            ModuleMain.log("menu entry left out: " + t);
            return false;
        }
    }

    /** The component of the app the menu belongs to; null for anything but this user's own apps in the app list. */
    private static ComponentName component(Class<?> app, Object anchor) throws ReflectiveOperationException {
        Object item = Ref.call(anchor, "getItemInfo");
        if (!app.isInstance(item) || Boolean.TRUE.equals(Ref.call(item, "isNonMainActivity"))) return null;
        Object key = Ref.call(item, "getComponent");
        return Process.myUserHandle().equals(Ref.call(key, "getUser")) ? (ComponentName) Ref.call(key, "getComponentName") : null;
    }

    /** Our label and icon on the option's view, which the launcher has just made for "App info". */
    private static void dress(Object option, ImageView icon, TextView label) {
        try {
            LauncherMenu.Look look = LauncherMenu.Look.of(icon.getContext());
            if (look == null) return;
            // (The view's colour filter, the colour of the row's icons, goes over our tint.)
            icon.setImageDrawable(look.icon);
            if (label == null) return;
            String info = label.getResources().getString((Integer) Ref.call(option, "getLabelResId"));
            label.setText(look.label);
            fit(label);
            for (ViewParent p = icon.getParent(); p instanceof View; p = p.getParent()) {
                View v = (View) p;
                if (v.getTag() != option) continue;
                // ("App info, Button")
                CharSequence said = v.getContentDescription();
                if (said != null) v.setContentDescription(said.toString().replace(info, look.label));
                break;
            }
        } catch (Throwable t) {
            ModuleMain.log("menu entry keeps the launcher's label: " + t);
        }
    }

    /** The row has one line for each label, cut at its end: ours, the fourth or fifth, gets a little smaller before that. */
    private static void fit(TextView label) {
        ViewGroup.LayoutParams p = label.getLayoutParams();
        int size = Math.round(label.getTextSize()), least = Math.round(size * 0.8f);
        if (p == null || least < 1 || least >= size) return;
        p.width = ViewGroup.LayoutParams.MATCH_PARENT;
        label.setLayoutParams(p);
        // (With five of them, that is not enough in English: the space beside it, too. The options' edges are clear.)
        if (label.getParent() instanceof View column && column.getLayoutParams() instanceof ViewGroup.MarginLayoutParams beside) {
            beside.setMarginStart(0);
            beside.setMarginEnd(0);
            column.setLayoutParams(beside);
        }
        label.setGravity(Gravity.CENTER);
        label.setAutoSizeTextTypeUniformWithConfiguration(least, size, 1, TypedValue.COMPLEX_UNIT_PX);
    }
}
