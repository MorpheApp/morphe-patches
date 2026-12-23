/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

public final class Bytes {

    private Bytes() {
    }

    /**
     * @return The index of the first occurrence of the target at or after the index {@code from}, or -1.
     */
    public static int indexOf(byte[] array, byte[] target, int from) {
        outer:
        for (int i = from, last = array.length - target.length; i <= last; i++) {
            for (int j = 0; j < target.length; j++) {
                if (array[i + j] != target[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
