/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6073
 * https://github.com/MorpheApp/morphe-patches/pull/6093
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/**
 * Counts the unique videos watched on the current day.
 */
@SuppressWarnings("unused")
public final class DailyLimitManager {

    static final boolean ENABLED = Settings.DAILY_VIDEO_LIMIT_ENABLED.get();

    private static final String PREFERENCES_NAME = "morphe_daily_video_limit";
    private static final String KEY_DATE = "current_date";
    private static final String KEY_VIDEO_IDS = "watched_video_ids";

    /**
     * Day of {@link #videoIds}, or null if not yet loaded.
     */
    @Nullable
    private static String date;

    private static final Set<String> videoIds = new HashSet<>();

    static {
        if (ENABLED) {
            // A video that plays in the feed keeps playing when opened, without a new video id.
            // If another video is opened, its player response is already loaded and the
            // player still has the feed video until the video id hook is called.
            PlayerType.getOnChange().addObserver(type -> {
                try {
                    String videoId = VideoInformation.getVideoId();
                    if (isWatching() && videoId.equals(VideoInformation.getPlayerResponseVideoId())) {
                        recordVideo(videoId);
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "PlayerType observer failure", ex);
                }
            });
        }
    }

    /**
     * Injection point.
     */
    public static void setVideoId(String videoId) {
        if (!ENABLED) return;
        try {
            if (isWatching()) {
                recordVideo(videoId);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setVideoId failure", ex);
        }
    }

    /**
     * @return If a video is open in the player or the Shorts player,
     *         and not only playing in the feed.
     */
    private static boolean isWatching() {
        if (ShortsPlayerState.isOpen()) return true;
        PlayerType type = PlayerType.getCurrent();
        return !type.isNoneOrHidden() && type != PlayerType.INLINE_MINIMAL;
    }

    private static void recordVideo(String videoId) {
        if (videoId.isEmpty()) return;

        final int count;
        synchronized (DailyLimitManager.class) {
            String today = loadToday();
            if (!videoIds.add(videoId)) return;
            count = videoIds.size();
            save(today);
        }
        Logger.printDebug(() -> "Watched video: " + videoId + " count: " + count);

        DailyLimitFeedBlocker.updateAllPages();
    }

    /**
     * @return If the limit is enabled and today's number of watched videos reached it.
     */
    static boolean isLimitReached() {
        return ENABLED && getWatchedCount() >= getMaxVideos();
    }

    static synchronized int getWatchedCount() {
        loadToday();
        return videoIds.size();
    }

    static int getMaxVideos() {
        return Math.max(0, Settings.DAILY_VIDEO_LIMIT_MAX.get());
    }

    private static SharedPreferences getPreferences() {
        return Utils.getContext().getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
    }

    /**
     * Loads the videos of today, or clears them if the day changed.
     *
     * @return Today's date.
     */
    private static String loadToday() {
        String today = LocalDate.now().toString();
        if (today.equals(date)) return today;

        videoIds.clear();
        if (date == null) {
            SharedPreferences preferences = getPreferences();
            if (today.equals(preferences.getString(KEY_DATE, null))) {
                Set<String> saved = preferences.getStringSet(KEY_VIDEO_IDS, null);
                if (saved != null) {
                    videoIds.addAll(saved);
                }
            }
        }
        date = today;
        return today;
    }

    private static void save(String today) {
        // The preferences keep the set given, so they are given a copy.
        getPreferences().edit()
                .putString(KEY_DATE, today)
                .putStringSet(KEY_VIDEO_IDS, new HashSet<>(videoIds))
                .apply();
    }
}
