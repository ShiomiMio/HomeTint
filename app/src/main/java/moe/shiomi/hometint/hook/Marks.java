// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Objects marked, while they are there: each one itself, not another that equals it. From any thread. */
final class Marks {
    private final Set<Mark> marked = ConcurrentHashMap.newKeySet();
    private final ReferenceQueue<Object> gone = new ReferenceQueue<>();

    void add(Object o) {
        for (Reference<?> r = gone.poll(); r != null; r = gone.poll()) marked.remove(r);
        marked.add(new Mark(o, gone));
    }

    boolean has(Object o) {
        return o != null && !marked.isEmpty() && marked.contains(new Mark(o, null));
    }

    int size() {
        return marked.size();
    }

    private static final class Mark extends WeakReference<Object> {
        private final int hash;

        Mark(Object o, ReferenceQueue<Object> gone) {
            super(o, gone);
            hash = System.identityHashCode(o);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            // (Of a gone one nothing is left but itself, to take it out by.)
            Object mine = get();
            return mine != null && other instanceof Mark m && m.get() == mine;
        }
    }
}
