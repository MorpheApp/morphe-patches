/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.utils;

import androidx.annotation.Nullable;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

/**
 * Map with weak keys that are compared by identity, because different sections and lists of the
 * app can be equal. Only used by the main thread. Changes nothing and allocates nothing if an
 * entry is added again, as this is done for each scrolled frame.
 */
public final class WeakIdentityMap<K, V> {
    private static final class WeakKey extends WeakReference<Object> {
        private final int hash;

        WeakKey(Object key, ReferenceQueue<Object> queue) {
            super(key, queue);
            hash = System.identityHashCode(key);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        // Uses the identity equals of the super class, since put() never adds a key twice.
    }

    /**
     * Finds the weak key of an object.
     */
    private static final class LookupKey {
        @Nullable
        private Object key;

        @Override
        public int hashCode() {
            return System.identityHashCode(key);
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof WeakKey weakKey && weakKey.get() == key;
        }
    }

    private final Map<Object, V> map = new HashMap<>();
    private final ReferenceQueue<Object> collectedKeys = new ReferenceQueue<>();
    private final LookupKey lookupKey = new LookupKey();

    @Nullable
    public V get(K key) {
        lookupKey.key = key;
        V value = map.get(lookupKey);
        lookupKey.key = null;
        return value;
    }

    public void put(K key, V value) {
        if (get(key) == value) return;

        for (Object collected = collectedKeys.poll(); collected != null; collected = collectedKeys.poll()) {
            map.remove(collected);
        }
        remove(key);
        map.put(new WeakKey(key, collectedKeys), value);
    }

    public void remove(@Nullable K key) {
        if (key == null) return;

        lookupKey.key = key;
        map.remove(lookupKey);
        lookupKey.key = null;
    }
}
