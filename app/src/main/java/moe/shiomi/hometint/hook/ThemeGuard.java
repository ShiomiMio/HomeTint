// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import io.github.libxposed.api.XposedInterface;
import java.io.File;
import java.lang.reflect.Method;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * HyperOS keeps the icons HomeTint writes as a theme (app.data.HyperOsIcons) in system_server: there, every 8 hours
 * (the first time 30 minutes after a start), miui.drm.ThemeReceiver checks each part of the applied theme in
 * /data/system/theme against a rights file signed by Xiaomi, DrmManager.isLegal(Context, File, File), and puts the
 * default theme back for a part that has none. The check answers "legal" for one file only: /data/system/theme/icons
 * while it is HomeTint's (it holds {@link #MARK}); every other file, and every phone without miui.drm, is left to the
 * system. Nothing is hooked where the class isn't there.
 */
final class ThemeGuard {
    private ThemeGuard() {}

    /** The applied theme's icons (an extension-less zip). */
    static final String ICONS = "/data/system/theme/icons";

    /** The entry HomeTint writes into the icons it makes (app.data.HyperOsIcons.MARK). */
    static final String MARK = "META-INF/hometint.properties";

    /** The file last looked at: its size and time, and whether it was HomeTint's (the check runs for every part). */
    private static long seenLength = -1;
    private static long seenTime = -1;
    private static boolean seenOurs;

    /** Installs the check's answer in system_server ([cl]: its class loader); false where there is no miui.drm. */
    static boolean install(@NonNull ModuleMain module, @NonNull ClassLoader cl) {
        Class<?> drm;
        try {
            drm = cl.loadClass("miui.drm.DrmManager");
        } catch (Throwable t) {
            return false;
        }
        try {
            Class<?> result = cl.loadClass("miui.drm.DrmManager$DrmResult");
            Object success = result.getField("DRM_SUCCESS").get(null);
            int hooked = 0;
            for (Method m : drm.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (!m.getName().equals("isLegal") || m.getReturnType() != result || p.length != 3 || p[1] != File.class) continue;
                XposedInterface.Hooker answer = chain -> {
                    Object file = chain.getArg(1);
                    if (file instanceof File && ours((File) file)) return success;
                    return chain.proceed();
                };
                module.hook(m).intercept(answer);
                hooked++;
            }
            ModuleMain.log("theme guard: " + hooked + " check(s) in system_server");
            return hooked > 0;
        } catch (Throwable t) {
            ModuleMain.log(Log.ERROR, "theme guard failed: " + t, t);
            return false;
        }
    }

    /** Whether [f] is the applied theme's icons as HomeTint wrote them; false on any doubt (the system decides). */
    static synchronized boolean ours(@NonNull File f) {
        try {
            if (!ICONS.equals(f.getCanonicalPath())) return false;
            long length = f.length();
            long time = f.lastModified();
            if (length == seenLength && time == seenTime) return seenOurs;
            boolean mark = hasMark(f);
            seenLength = length;
            seenTime = time;
            seenOurs = mark;
            return mark;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean hasMark(@NonNull File f) {
        try (ZipFile zip = new ZipFile(f)) {
            @Nullable ZipEntry e = zip.getEntry(MARK);
            return e != null && !e.isDirectory() && e.getSize() > 0;
        } catch (Throwable t) {
            return false;
        }
    }
}
