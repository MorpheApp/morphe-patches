/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.dsp;

import java.util.Arrays;

/**
 * small sorted multisets of non negative floats (magnitudes) so a moving median is one replacement, no sort
 * kept as their bits, those sort like the values with NaN last like Arrays.sort
 */
public final class SortedWindows {
    private final int[] values;
    private final int capacity;
    private final int[] sizes;

    public SortedWindows(int sets, int capacity) {
        this.capacity = capacity;
        values = new int[sets * capacity];
        sizes = new int[sets];
    }

    public void fillZero() {
        Arrays.fill(values, 0);
        Arrays.fill(sizes, capacity);
    }

    public void insert(int set, float added) {
        int v = Float.floatToIntBits(added);
        int base = set * capacity, i = base + sizes[set]++;
        while (i > base && values[i - 1] > v) {
            values[i] = values[i - 1];
            i--;
        }
        values[i] = v;
    }

    private void remove(int set, float removed) {
        int base = set * capacity, end = base + --sizes[set];
        for (int i = indexOf(base, end, Float.floatToIntBits(removed)); i < end; i++) values[i] = values[i + 1];
    }

    public void replace(int set, float removed, float added) {
        int old = Float.floatToIntBits(removed), v = Float.floatToIntBits(added);
        if (old == v) return;
        int[] a = values;
        int base = set * capacity, end = base + sizes[set] - 1;
        int i = indexOf(base, end, old);
        if (v > old) {
            for (; i < end && a[i + 1] < v; i++) a[i] = a[i + 1];
        } else {
            for (; i > base && a[i - 1] > v; i--) a[i] = a[i - 1];
        }
        a[i] = v;
    }

    /**
     * Moves the set on to hold x from at - radius to at + radius, as far as there is any of its n values.
     * Goes through x one by one from 0.
     */
    public void slide(int set, float[] x, int n, int radius, int at) {
        if (at == 0) {
            sizes[set] = 0;
            for (int i = 0; i < Math.min(radius, n); i++) insert(set, x[i]);
        }
        int gone = at - radius - 1, come = at + radius;
        if (gone >= 0 && come < n) replace(set, x[gone], x[come]);
        else if (gone >= 0) remove(set, x[gone]);
        else if (come < n) insert(set, x[come]);
    }

    private int indexOf(int lo, int hi, int v) {
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1, at = values[mid];
            if (at == v) return mid;
            if (at < v) lo = mid + 1;
            else hi = mid - 1;
        }
        throw new IllegalStateException("value not in its window");
    }

    public float median(int set) {
        int n = sizes[set];
        return (n & 1) == 1 ? middle(set) : 0.5f * (Float.intBitsToFloat(values[set * capacity + n / 2 - 1]) + middle(set));
    }

    // the upper one of an even count
    public float middle(int set) {
        return Float.intBitsToFloat(values[set * capacity + (sizes[set] >> 1)]);
    }
}
