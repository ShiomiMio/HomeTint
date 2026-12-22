// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;

/** Cached reflection for launcher internals (libxposed modules may not use XposedHelpers). */
final class Ref {
    private Ref() {}

    private static final Object NONE = new Object();
    /**
     * By class, then name: a lookup on the hot path (several per icon, on the launcher's UI thread) allocates nothing
     * (the names are literals, their hashes cached).
     */
    private static final ConcurrentHashMap<Class<?>, ConcurrentHashMap<String, Object>> fields = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, ConcurrentHashMap<String, Object>> methods = new ConcurrentHashMap<>();

    private static ConcurrentHashMap<String, Object> of(ConcurrentHashMap<Class<?>, ConcurrentHashMap<String, Object>> m, Class<?> cls) {
        ConcurrentHashMap<String, Object> v = m.get(cls);
        if (v == null) {
            v = new ConcurrentHashMap<>();
            ConcurrentHashMap<String, Object> raced = m.putIfAbsent(cls, v);
            if (raced != null) v = raced;
        }
        return v;
    }

    static Class<?> find(String name, ClassLoader cl) {
        try {
            return Class.forName(name, false, cl);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Field declared on the class or a superclass; null when missing. */
    static Field field(Class<?> cls, String name) {
        ConcurrentHashMap<String, Object> byName = of(fields, cls);
        Object v = byName.get(name);
        if (v == null) {
            v = NONE;
            for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
                try {
                    Field f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    v = f;
                    break;
                } catch (NoSuchFieldException | LinkageError ignored) {
                }
            }
            byName.put(name, v);
        }
        return v == NONE ? null : (Field) v;
    }

    // The accessors below return the default instead of throwing on a missing field, a field of another type or a
    // null object: hook code calls them inside the launcher's own methods.
    static Object get(Object obj, String name) {
        try {
            Field f = field(obj.getClass(), name);
            return f == null ? null : f.get(obj);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    static int getInt(Object obj, String name, int def) {
        try {
            Field f = field(obj.getClass(), name);
            return f == null ? def : f.getInt(obj);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return def;
        }
    }

    static long getLong(Object obj, String name, long def) {
        try {
            Field f = field(obj.getClass(), name);
            return f == null ? def : f.getLong(obj);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return def;
        }
    }

    static boolean set(Object obj, String name, Object value) {
        try {
            Field f = field(obj.getClass(), name);
            if (f == null) return false;
            f.set(obj, value);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /** Exact method declared on the class or a superclass; null when missing. */
    static Method method(Class<?> cls, String name, Class<?>... params) {
        if (cls == null) return null;
        // (Without parameters the name is the key; with them, the name and the parameter types.)
        String key = name;
        if (params.length > 0) {
            StringBuilder k = new StringBuilder(name);
            for (Class<?> p : params) {
                if (p == null) return null;
                k.append(',').append(p.getName());
            }
            key = k.toString();
        }
        ConcurrentHashMap<String, Object> byKey = of(methods, cls);
        Object v = byKey.get(key);
        if (v == null) {
            v = NONE;
            for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
                try {
                    Method m = c.getDeclaredMethod(name, params);
                    m.setAccessible(true);
                    v = m;
                    break;
                } catch (NoSuchMethodException | LinkageError ignored) {
                }
            }
            byKey.put(key, v);
        }
        return v == NONE ? null : (Method) v;
    }

    /**
     * The methods [cls] declares; none when it is null or can't be listed (one of them names a class this launcher
     * doesn't have), so a search for an optional one finds nothing instead of throwing.
     */
    static Method[] methods(Class<?> cls) {
        try {
            return cls == null ? new Method[0] : cls.getDeclaredMethods();
        } catch (LinkageError | RuntimeException e) {
            return new Method[0];
        }
    }

    /** Declared on exactly this class (no superclasses), for hook targets. */
    static Method declared(Class<?> cls, String name, Class<?>... params) {
        if (cls == null) return null;
        for (Class<?> p : params) if (p == null) return null;
        try {
            return cls.getDeclaredMethod(name, params);
        } catch (Throwable t) {
            return null;
        }
    }

    /** The declared method called name whose first parameter is first (any further parameters), or null. */
    static Method firstParam(Class<?> cls, String name, Class<?> first) {
        if (cls == null || first == null) return null;
        for (Method m : methods(cls)) {
            Class<?>[] p = m.getParameterTypes();
            if (m.getName().equals(name) && p.length > 0 && p[0] == first) return m;
        }
        return null;
    }

    static Object call(Object obj, String name) throws ReflectiveOperationException {
        Method m = method(obj.getClass(), name);
        if (m == null) throw new NoSuchMethodException(obj.getClass().getName() + "." + name);
        return m.invoke(obj);
    }

    static Object callStatic(Class<?> cls, String name) throws ReflectiveOperationException {
        Method m = method(cls, name);
        if (m == null) throw new NoSuchMethodException(cls.getName() + "." + name);
        return m.invoke(null);
    }
}
