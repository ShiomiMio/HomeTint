// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.view.View;
import android.view.ViewGroup;
import io.github.libxposed.api.XposedInterface;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The folders of vivo's launcher that show one small picture of their icons (FolderIcon; those of its icon mode,
 * OriginFolderIcon, hold the icons themselves and need nothing). Two things don't reach them:
 *
 * <ul>
 *   <li>An icon its icon updater shows anew (a clock, each minute) stays as it was in the small picture: refresh.</li>
 *   <li>An icon that changed is put in the launcher's database on the home screen, not in a folder: after a restart the
 *       old one is back (PackLaunchers asks for those again: packages).</li>
 * </ul>
 */
final class VivoFolders {
    private VivoFolders() {}

    /** The folders on its screens; null where they can't be followed. */
    private static List<WeakReference<Object>> folders;
    /** A folder's small picture drawn again where an icon in it changed. */
    private static Method refresh;
    /** An open folder's view, which holds its icons while it is closed, too. */
    private static Method opened;
    private static Class<?> icon;
    private static Method packageName;

    /** What a folder's refresh is told: nothing is to be made anew that did not change, and by whom. */
    private static final Class<?>[] REFRESH = {boolean.class, boolean.class, boolean.class, String.class};

    static void install(XposedInterface x, ClassLoader cl) {
        Class<?> folder = Ref.find("com.bbk.launcher2.folder.FolderIcon", cl);
        Method attached = Ref.declared(folder, "onAttachedToWindow");
        if (attached == null) {
            ModuleMain.log("folders not followed: no folder icons");
            return;
        }
        for (Method m : Ref.methods(folder)) {
            // (Two of these, at once and on another thread: either will do.)
            if (!Modifier.isStatic(m.getModifiers()) && m.getReturnType() == void.class && Arrays.equals(m.getParameterTypes(), REFRESH)
                    && (refresh == null || m.getName().compareTo(refresh.getName()) < 0)) {
                refresh = m;
            }
        }
        if (refresh != null) refresh.setAccessible(true);
        opened = Ref.method(folder, "getFolder");
        icon = Ref.find("com.bbk.launcher2.icon.ItemIcon", cl);
        packageName = Ref.method(icon, "getPackageName");
        List<WeakReference<Object>> on = new ArrayList<>();
        x.hook(attached).intercept(chain -> {
            Object r = chain.proceed();
            PackClocks.keep(on, chain.getThisObject());
            return r;
        });
        folders = on;
    }

    static boolean canRefresh() {
        return folders != null && refresh != null;
    }

    /** On the main thread: the folders look at their icons again, and draw what changed. */
    static void refresh() {
        for (Object folder : PackClocks.kept(folders)) {
            if (!((View) folder).isAttachedToWindow()) continue;
            try {
                refresh.invoke(folder, false, false, false, "HomeTint");
            } catch (Throwable t) {
                ModuleMain.log("clock in a closed folder not drawn again: " + t);
                return;
            }
        }
    }

    /** On the main thread: the apps with an icon in one of the folders; null where that can't be told. */
    static Set<String> packages() {
        if (folders == null || opened == null || packageName == null) return null;
        Set<String> in = new HashSet<>();
        try {
            for (Object folder : PackClocks.kept(folders)) {
                if (!((View) folder).isAttachedToWindow()) continue;
                Object icons = opened.invoke(folder);
                if (!(icons instanceof ViewGroup)) return null;
                collect((ViewGroup) icons, in);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
        return in;
    }

    private static void collect(ViewGroup group, Set<String> in) throws ReflectiveOperationException {
        for (int i = 0; i < group.getChildCount(); i++) {
            View v = group.getChildAt(i);
            if (icon.isInstance(v)) {
                Object pkg = packageName.invoke(v);
                if (pkg instanceof String) in.add((String) pkg);
            } else if (v instanceof ViewGroup) {
                collect((ViewGroup) v, in);
            }
        }
    }
}
