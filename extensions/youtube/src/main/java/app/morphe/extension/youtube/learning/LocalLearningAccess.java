/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

/**
 * Entry points of {@link LocalLearning} for other packages.
 */
public final class LocalLearningAccess {

    public static boolean isHidingEnabled() {
        return LocalLearning.isHidingEnabled();
    }

    public static boolean shouldHide(String title, String contextText) {
        return LocalLearning.shouldHide(title, contextText);
    }

    /** Deletes the learned profile now, after the user confirms it. */
    public static void eraseNow() {
        LocalLearning.eraseNow();
    }

    private LocalLearningAccess() {
    }
}
