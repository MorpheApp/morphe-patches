/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7303
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

/** Small geometry and visibility rules kept independent of Android for regression tests. */
final class ClassicMiniplayerOptions {
    enum Position { HIDDEN, FOOTER, OVERLAY }

    static Position position(boolean visible, boolean corner) {
        return !visible ? Position.HIDDEN : corner ? Position.OVERLAY : Position.FOOTER;
    }

    static float opacity(int percent) {
        return Math.max(25, Math.min(100, percent)) / 100f;
    }

    static int cornerSize(int width, int height, int preferred) {
        return Math.max(0, Math.min(preferred, Math.min(width, height) / 2));
    }

    static int footerSize(int width, int buttonCount, int preferred, int labelRoom) {
        return buttonCount <= 0 ? 0 : Math.max(0, Math.min(preferred, (width - Math.min(width / 3, labelRoom)) / buttonCount));
    }

    static boolean supportsQueueAction(long actions, long requiredAction) {
        return requiredAction != 0 && (actions & requiredAction) == requiredAction;
    }

    static float progress(long time, long duration) {
        return duration <= 0 ? 0f : (float) Math.max(0, Math.min(duration, time)) / duration;
    }
}
