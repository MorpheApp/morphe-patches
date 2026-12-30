/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7379
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class RemainingTimePatch {
    private static final long MILLISECONDS_PER_SECOND = 1000;
    private static final long SECONDS_PER_MINUTE = 60;
    private static final long SECONDS_PER_HOUR = 3600;

    /**
     * Injection point.
     *
     * @param totalTime Total time text of the player, such as "5:13".
     */
    public static String appendRemainingTime(String totalTime) {
        try {
            if (!Settings.SHOW_REMAINING_TIME.get() || VideoInformation.isLiveStream()) {
                return totalTime;
            }

            final long length = VideoInformation.getVideoLength();
            final long time = VideoInformation.getVideoTime();
            final float speed = VideoInformation.getPlaybackSpeed();
            if (length <= 0 || time < 0 || speed <= 0) {
                return totalTime;
            }

            // Subtract whole seconds, so the result agrees with the times shown next to it.
            final long videoSeconds = Math.max(0,
                    length / MILLISECONDS_PER_SECOND - time / MILLISECONDS_PER_SECOND);

            // u202D = left to right override, same layout as the time and length in all languages.
            return "\u202D" + totalTime + "  (-" + formatTime((long) (videoSeconds / speed)) + ")";
        } catch (Exception ex) {
            Logger.printException(() -> "appendRemainingTime failure", ex);
        }

        return totalTime;
    }

    private static String formatTime(long totalSeconds) {
        final long hours = totalSeconds / SECONDS_PER_HOUR;
        final long minutes = totalSeconds % SECONDS_PER_HOUR / SECONDS_PER_MINUTE;
        final long seconds = totalSeconds % SECONDS_PER_MINUTE;

        return hours > 0
                ? String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
                : String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }
}
