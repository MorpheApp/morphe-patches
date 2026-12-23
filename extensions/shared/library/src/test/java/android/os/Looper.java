/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package android.os;

/**
 * Takes the place of the Android stub, which has no main looper, so code that must run off
 * the main thread can be tested.
 */
public final class Looper {

    private static final Looper MAIN = new Looper();

    private Looper() {
    }

    public static Looper getMainLooper() {
        return MAIN;
    }

    /**
     * @return Always false, as no test runs on the main thread.
     */
    public boolean isCurrentThread() {
        return false;
    }
}
