/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7379
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.playback.speed;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.misc.MediaTime;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class RemainingTimePatch {

    /**
     * Forces the same left to right layout the player uses for the time and length in all languages.
     */
    private static final char LEFT_TO_RIGHT_OVERRIDE = 0x202D;

    /**
     * Injection point.
     *
     * @param totalTime     Total time text of the player, such as " / 5:13".
     * @param remainingTime Remaining time at normal speed, such as "4:05".
     *                      Unlike the time of the player, this also changes while seeking.
     */
    public static String appendRemainingTime(String totalTime, CharSequence remainingTime) {
        try {
            if (!Settings.SHOW_REMAINING_TIME.get() || VideoInformation.isLiveStream()) {
                return totalTime;
            }

            final long remainingMs = MediaTime.parse(remainingTime);
            if (remainingMs < 0) {
                return totalTime;
            }

            final long remainingAtSpeedMs = (long) (remainingMs / VideoInformation.getPlaybackSpeed());
            return LEFT_TO_RIGHT_OVERRIDE + totalTime + " (-" + MediaTime.format(remainingAtSpeedMs) + ")";
        } catch (Exception ex) {
            Logger.printException(() -> "appendRemainingTime failure", ex);
        }

        return totalTime;
    }
}
