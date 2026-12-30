// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.BitSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Finds a method of the launcher by what its code does, where its class and its name are others in each version: reads
 * the launcher's dex files (https://source.android.com/docs/core/runtime/dex-format). Takes about a second.
 */
final class CodeSearch {
    /** What a map is asked by. */
    private static final String[] MAPS = {"Ljava/util/concurrent/ConcurrentHashMap;", "Ljava/util/concurrent/ConcurrentMap;", "Ljava/util/Map;"};
    private static final int STATIC = 0x8;
    /** The instructions looked for (the last two are the calls with many registers). */
    private static final int CONST_STRING = 0x1a, CONST_STRING_JUMBO = 0x1b;
    private static final int INVOKE_VIRTUAL = 0x6e, INVOKE_INTERFACE = 0x72, INVOKE_VIRTUAL_RANGE = 0x74, INVOKE_INTERFACE_RANGE = 0x78;

    /** Where the header has each table's size and, after it, its place. */
    private static final int STRINGS = 0x38, TYPES = 0x40, PROTOS = 0x48, METHODS = 0x58, CLASSES = 0x60;

    private final ByteBuffer dex;
    /** Where the last LEB128 number read ends. */
    private int at;

    private CodeSearch(byte[] file) {
        dex = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
    }

    /**
     * The class and the name of the static method in [apk] that takes two strings, looks something up in a map and gives
     * a whole number, in a class whose code has the text [tag] (as for its log); null when there is none, or more than one.
     */
    static String[] lookup(File apk, String tag) throws IOException {
        try (ZipFile zip = new ZipFile(apk)) {
            for (int i = 1; ; i++) {
                ZipEntry e = zip.getEntry(i == 1 ? "classes.dex" : "classes" + i + ".dex");
                if (e == null) return null;
                byte[] file = new byte[Math.toIntExact(e.getSize())];
                try (DataInputStream in = new DataInputStream(zip.getInputStream(e))) {
                    in.readFully(file);
                }
                String[] found = new CodeSearch(file).lookup(tag);
                if (found != null) return found;
            }
        }
    }

    private String[] lookup(String tag) {
        int text = string(tag);
        int number = type("I");
        int word = type("Ljava/lang/String;");
        if (text < 0 || number < 0 || word < 0) return null;
        BitSet shaped = new BitSet();
        for (int i = 0; i < size(PROTOS); i++) {
            int p = offset(PROTOS) + 12 * i;
            int params = dex.getInt(p + 8);
            if (dex.getInt(p + 4) == number && params != 0 && dex.getInt(params) == 2
                    && unsigned(params + 4) == word && unsigned(params + 6) == word) shaped.set(i);
        }
        BitSet maps = new BitSet();
        for (String map : MAPS) {
            int t = type(map);
            if (t >= 0) maps.set(t);
        }
        int get = string("get");
        BitSet candidates = new BitSet();
        BitSet lookups = new BitSet();
        BitSet in = new BitSet();
        for (int i = 0; i < size(METHODS); i++) {
            int m = offset(METHODS) + 8 * i;
            if (maps.get(unsigned(m)) && dex.getInt(m + 4) == get) lookups.set(i);
            if (!shaped.get(unsigned(m + 2))) continue;
            candidates.set(i);
            in.set(unsigned(m));
        }
        String[] found = null;
        for (int i = 0; i < size(CLASSES); i++) {
            int c = offset(CLASSES) + 32 * i;
            int data = dex.getInt(c + 24);
            if (data == 0 || !in.get(dex.getInt(c))) continue;
            int method = in(data, text, candidates, lookups);
            if (method < 0) continue;
            if (found != null) return null;
            String type = text(dex.getInt(offset(TYPES) + 4 * dex.getInt(c)));
            found = new String[]{type.substring(1, type.length() - 1).replace('/', '.'), text(dex.getInt(offset(METHODS) + 8 * method + 4))};
        }
        return found;
    }

    /**
     * The one static method among [candidates] that calls one of [lookups], in the class with this [data]; -1 when the
     * class' code doesn't have string [text], or it has no such method, or more than one.
     */
    private int in(int data, int text, BitSet candidates, BitSet lookups) {
        at = data;
        int fields = leb() + leb();
        int direct = leb();
        int virtual = leb();
        for (int i = 0; i < 2 * fields; i++) leb();
        boolean says = false;
        int found = -1;
        for (int i = 0, method = 0; i < direct + virtual; i++) {
            method = i == direct ? leb() : method + leb();
            int access = leb();
            int code = leb();
            if (code == 0) continue;
            says |= has(code, text, null);
            if ((access & STATIC) == 0 || !candidates.get(method) || !has(code, -1, lookups)) continue;
            if (found >= 0) return -1;
            found = method;
        }
        return says ? found : -1;
    }

    /**
     * Whether the method with this [code] loads string [text], or calls one of [called] where that is given. (Every
     * unit is looked at, not only those an instruction starts at: another one looks the same by chance only.)
     */
    private boolean has(int code, int text, BitSet called) {
        int first = code + 16;
        int end = first + 2 * dex.getInt(code + 12);
        for (int p = first; p + 4 <= end; p += 2) {
            int op = dex.get(p) & 0xFF;
            if (called == null) {
                if (op == CONST_STRING && unsigned(p + 2) == text) return true;
                if (op == CONST_STRING_JUMBO && p + 6 <= end && dex.getInt(p + 2) == text) return true;
            } else if ((op == INVOKE_VIRTUAL || op == INVOKE_INTERFACE || op == INVOKE_VIRTUAL_RANGE || op == INVOKE_INTERFACE_RANGE)
                    && called.get(unsigned(p + 2))) {
                return true;
            }
        }
        return false;
    }

    private int size(int table) {
        return dex.getInt(table);
    }

    private int offset(int table) {
        return dex.getInt(table + 4);
    }

    private int unsigned(int p) {
        return dex.getShort(p) & 0xFFFF;
    }

    private int leb() {
        int r = 0;
        for (int shift = 0; ; shift += 7) {
            int b = dex.get(at++);
            r |= (b & 0x7F) << shift;
            if (b >= 0) return r;
        }
    }

    /** The number of type [name]; -1 when the file has none. */
    private int type(String name) {
        int s = string(name);
        if (s >= 0) for (int i = 0; i < size(TYPES); i++) if (dex.getInt(offset(TYPES) + 4 * i) == s) return i;
        return -1;
    }

    /** The number of string [s] (plain ASCII; the file has them sorted); -1 when it has none. */
    private int string(String s) {
        int low = 0, high = size(STRINGS) - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            int order = order(mid, s);
            if (order == 0) return mid;
            if (order < 0) low = mid + 1;
            else high = mid - 1;
        }
        return -1;
    }

    private int order(int index, String s) {
        int p = characters(index);
        for (int i = 0; ; i++) {
            int have = dex.get(p + i) & 0xFF;
            int want = i < s.length() ? s.charAt(i) : 0;
            if (have != want || have == 0) return Integer.compare(have, want);
        }
    }

    private String text(int index) {
        StringBuilder b = new StringBuilder();
        for (int p = characters(index); dex.get(p) != 0; p++) b.append((char) (dex.get(p) & 0xFF));
        return b.toString();
    }

    /** Where string [index]'s characters start, after their count. */
    private int characters(int index) {
        at = dex.getInt(offset(STRINGS) + 4 * index);
        leb();
        return at;
    }
}
