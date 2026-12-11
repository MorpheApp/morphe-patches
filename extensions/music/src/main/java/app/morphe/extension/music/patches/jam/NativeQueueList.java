/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3014
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.jam;

import androidx.annotation.NonNull;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Patched to implement YTM's observable-list ABI. Items are genuine native queue models. */
@SuppressWarnings("unused")
public final class NativeQueueList extends AbstractList<Object> {

    private final List<Object> items = new ArrayList<>();

    public synchronized Object get(int index) {
        return items.get(index);
    }

    public synchronized int size() {
        return items.size();
    }

    // The native list interface declares these List methods again. AbstractList has them, but
    // they are declared here so the patcher can see the interface is fully implemented.

    @Override
    public synchronized boolean isEmpty() {
        return items.isEmpty();
    }

    @Override
    public synchronized boolean contains(Object item) {
        return items.contains(item);
    }

    @Override
    public synchronized int indexOf(Object item) {
        return items.indexOf(item);
    }

    @Override
    public void add(int index, Object item) {
        super.add(index, item);
    }

    @Override
    public boolean addAll(int index, Collection<?> collection) {
        return super.addAll(index, collection);
    }

    @Override
    public void clear() {
        super.clear();
    }

    @NonNull
    public synchronized List<Object> subList(int from, int to) {
        return new ArrayList<>(items.subList(from, to));
    }

    public synchronized void replace(List<Object> next) {
        items.clear();
        items.addAll(next);
    }

    @Override
    public Object remove(int index) {
        Object item = get(index);
        JamMirror.remove(item);
        return item;
    }

    public void move(int from, int to) {
        JamMirror.move(this, from, to);
    }

}
