/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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

/**
 * Tracks unique YouTube video IDs watched on the current local calendar day (YYYY-MM-DD)
 * in {@link SharedPreferences} and automatically resets the counter when the day changes.
 */
@SuppressWarnings("unused")
public final class DailyLimitManager {

    private static final String PREFS_NAME = "morphe_daily_video_limit";
    private static final String KEY_DATE = "current_date";
    private static final String KEY_VIDEO_IDS = "watched_video_ids";

    private static final Object LOCK = new Object();

    @Nullable
    private static String loadedDate;

    private static final Set<String> watchedVideoIds = new HashSet<>();

    private DailyLimitManager() {
    }

    /**
     * Injection point.
     * <p>
     * Records a watched video ID for the current day. Duplicate calls for the same video ID
     * (e.g. pause/resume or screen rotation) are ignored.
     */
    public static void recordVideoId(@Nullable String videoId) {
        try {
            if (!Settings.DAILY_VIDEO_LIMIT_ENABLED.get()) {
                return;
            }
            if (videoId == null || videoId.isEmpty()) {
                return;
            }

            String today = getCurrentDate();
            synchronized (LOCK) {
                ensureLoadedForTodayLocked(today);
                if (!watchedVideoIds.add(videoId)) {
                    return;
                }

                SharedPreferences prefs = getPreferences();
                if (prefs != null) {
                    // Store a defensive copy since SharedPreferences keeps the set reference in memory.
                    prefs.edit()
                            .putString(KEY_DATE, today)
                            .putStringSet(KEY_VIDEO_IDS, new HashSet<>(watchedVideoIds))
                            .apply();
                }

                final int count = watchedVideoIds.size();
                final int max = getMaxVideosPerDay();
                Logger.printDebug(() -> "Daily video limit recorded videoId=" + videoId
                        + " (" + count + "/" + max + " on " + today + ")");
            }

            // Immediately update any active Home/Subscriptions feed containers.
            DailyLimitFeedBlocker.refreshAll();
        } catch (Exception ex) {
            Logger.printException(() -> "recordVideoId failure", ex);
        }
    }

    /**
     * @return {@code true} if the daily video limit feature is enabled and the user has watched
     *         at least the configured maximum number of unique videos today.
     */
    public static boolean isLimitReached() {
        if (!Settings.DAILY_VIDEO_LIMIT_ENABLED.get()) {
            return false;
        }

        final int maxVideos = getMaxVideosPerDay();
        String today = getCurrentDate();
        synchronized (LOCK) {
            ensureLoadedForTodayLocked(today);
            return watchedVideoIds.size() >= maxVideos;
        }
    }

    /**
     * @return The number of unique videos watched today.
     */
    public static int getWatchedCountToday() {
        String today = getCurrentDate();
        synchronized (LOCK) {
            ensureLoadedForTodayLocked(today);
            return watchedVideoIds.size();
        }
    }

    /**
     * @return The configured daily maximum number of videos (never negative).
     */
    public static int getMaxVideosPerDay() {
        return Math.max(0, Settings.DAILY_VIDEO_LIMIT_MAX.get());
    }

    private static String getCurrentDate() {
        return LocalDate.now().toString();
    }

    @Nullable
    private static SharedPreferences getPreferences() {
        Context context = Utils.getContext();
        return context != null ? context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) : null;
    }

    /**
     * Loads today's watched video IDs from SharedPreferences on first access,
     * or resets the persisted set when the calendar date changes.
     * Caller must hold {@link #LOCK}.
     */
    private static void ensureLoadedForTodayLocked(String today) {
        if (today.equals(loadedDate)) {
            return;
        }

        SharedPreferences prefs = getPreferences();
        if (loadedDate == null && prefs != null) {
            String storedDate = prefs.getString(KEY_DATE, null);
            if (today.equals(storedDate)) {
                Set<String> storedIds = prefs.getStringSet(KEY_VIDEO_IDS, null);
                watchedVideoIds.clear();
                if (storedIds != null) {
                    watchedVideoIds.addAll(storedIds);
                }
                loadedDate = today;
                final int count = watchedVideoIds.size();
                Logger.printDebug(() -> "Loaded " + count + " daily watched videos for " + today);
                return;
            }
        }

        // First run or calendar date rolled over: reset state for the new day.
        watchedVideoIds.clear();
        loadedDate = today;
        if (prefs != null) {
            prefs.edit()
                    .putString(KEY_DATE, today)
                    .putStringSet(KEY_VIDEO_IDS, new HashSet<>())
                    .apply();
        }
        Logger.printDebug(() -> "Reset daily watched videos for " + today);
    }
}
