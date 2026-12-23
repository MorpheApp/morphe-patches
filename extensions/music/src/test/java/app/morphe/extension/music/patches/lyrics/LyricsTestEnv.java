/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4439
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;

/**
 * Loads the settings for lyrics unit tests. Tests that touch {@code Settings} must call
 * {@link #bootstrap()} from a {@code @BeforeClass} (or {@code @Before}) before the first
 * {@code Settings.*} access.
 */
public final class LyricsTestEnv {

    private static boolean bootstrapped;

    private LyricsTestEnv() {
    }

    /**
     * Installs the fake context and loads the settings if not already done. Safe to call repeatedly
     * and from any thread.
     */
    public static synchronized void bootstrap() {
        if (bootstrapped) {
            return;
        }
        TestEnvironment.bootstrap();
        // Settings and LyricsFilterDefaults use each other in their static initializers. Load them
        // here on one thread. Otherwise two LyricsManager fetch threads started by a test can load
        // them at the same time and deadlock.
        Settings.LYRICS_ENABLED.get();
        bootstrapped = true;
    }
}
