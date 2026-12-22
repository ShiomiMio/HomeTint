// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import io.github.libxposed.api.XposedInterface;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * HyperOS keeps the icons HomeTint writes as a theme (app.data.HyperOsIcons) in system_server: there, every 8 hours
 * (the first time 30 minutes after a start), miui.drm.ThemeReceiver checks each part of the applied theme in
 * /data/system/theme against a rights file signed by Xiaomi, DrmManager.isLegal(Context, File, File), and puts the
 * default theme back for a part that has none. The check answers "legal" for one file only: /data/system/theme/icons
 * while it is the very file HomeTint put there (its SHA-256 is the one HomeTint recorded, {@link #RECORD}, and it
 * holds {@link #MARK}); every other file, and every phone without miui.drm, is left to the system. Nothing is hooked
 * where the class isn't there.
 */
final class ThemeGuard {
    private ThemeGuard() {}

    /** The applied theme's icons (an extension-less zip). */
    static final String ICONS = "/data/system/theme/icons";

    /** The entry HomeTint writes into the icons it makes (app.data.HyperOsIcons.MARK). */
    static final String MARK = "META-INF/hometint.properties";

    /** The checksum HomeTint recorded for the icons it wrote (app.data.HyperOsIcons; a folder the check skips). */
    static final String RECORD = "/data/system/theme/.runtime/hometint/icons.sha256";

    /** The files last looked at: the icons' size and time, the record's, and whether they matched. */
    private static long seenLength = -1;
    private static long seenTime = -1;
    private static long seenRecordTime = -1;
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
            keepCalls(module, cl);
            ModuleMain.log("theme guard: " + hooked + " check(s) in system_server");
            return hooked > 0;
        } catch (Throwable t) {
            ModuleMain.log(Log.ERROR, "theme guard failed: " + t, t);
            return false;
        }
    }

    /**
     * The receiver's compiled code may hold a copy of the short isLegal, which no hook reaches: it runs interpreted
     * instead, and calls it. The hook alone stands where that isn't possible.
     */
    private static void keepCalls(@NonNull ModuleMain module, @NonNull ClassLoader cl) {
        for (Method m : Ref.methods(Ref.find("miui.drm.ThemeReceiver", cl))) {
            if (!m.getName().contains("validateTheme")) continue;
            try {
                if (!module.deoptimize(m)) ModuleMain.log("theme guard: " + m.getName() + " stays compiled");
            } catch (Throwable t) {
                ModuleMain.log("theme guard: " + m.getName() + " stays compiled: " + t);
            }
        }
    }

    /** Whether [f] is the applied theme's icons as HomeTint wrote them; false on any doubt (the system decides). */
    static synchronized boolean ours(@NonNull File f) {
        try {
            if (!ICONS.equals(f.getCanonicalPath())) return false;
            long length = f.length();
            long time = f.lastModified();
            long recordTime = new File(RECORD).lastModified();
            if (length == seenLength && time == seenTime && recordTime == seenRecordTime) return seenOurs;
            boolean ours = recorded(f) && hasMark(f);
            seenLength = length;
            seenTime = time;
            seenRecordTime = recordTime;
            seenOurs = ours;
            return ours;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Whether [f]'s SHA-256 is the one in {@link #RECORD}. */
    private static boolean recorded(@NonNull File f) {
        try {
            String want = new String(Files.readAllBytes(new File(RECORD).toPath()), StandardCharsets.US_ASCII).trim();
            if (want.length() != 64) return false;
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            try (InputStream in = Files.newInputStream(f.toPath())) {
                for (int n; (n = in.read(buf)) > 0; ) sha.update(buf, 0, n);
            }
            StringBuilder hex = new StringBuilder(64);
            for (byte b : sha.digest()) hex.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
            return want.contentEquals(hex);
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
