/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6402
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.WebRequests;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.returnyoutubedislike.ReturnYouTubeDislike;

/**
 * Shows the view count of the song or video in the player, before the like button of the action bar.
 */
@SuppressWarnings("unused")
public final class PlayerViewCountPatch {

    static final boolean ENABLED = Settings.PLAYER_VIEW_COUNT.get();

    private static final String PLAYER_URL = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false";
    private static final int MAX_CACHED_COUNTS = 100;

    private static final Map<String, Long> viewCounts = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MAX_CACHED_COUNTS));

    @Nullable
    private static volatile String currentVideoId;

    /**
     * Formatted count of the track on screen, or null if it is not known. Main thread only.
     */
    @Nullable
    private static String currentCount;

    /**
     * If the count of the track on screen is being fetched. Main thread only.
     */
    private static boolean currentLoading;

    /**
     * Views of the players that are attached. Main thread only.
     */
    private static final Set<PlayerViewCountView> views = Collections.newSetFromMap(new WeakHashMap<>());

    private PlayerViewCountPatch() {
    }

    /**
     * Injection point.
     */
    public static void newVideoLoaded(@Nullable String videoId) {
        if (!ENABLED || videoId == null || videoId.isEmpty() || videoId.equals(currentVideoId)) {
            return;
        }
        try {
            currentVideoId = videoId;
            Long cached = viewCounts.get(videoId);
            showCount(videoId, cached, cached == null);
            if (cached != null) {
                return;
            }
            Utils.runOnBackgroundThread(() -> {
                Long count = fetchViewCount(videoId);
                if (count != null) {
                    viewCounts.put(videoId, count);
                }
                showCount(videoId, count, false);
            });
        } catch (Exception ex) {
            Logger.printException(() -> "newVideoLoaded failure", ex);
        }
    }

    static void addView(PlayerViewCountView view) {
        views.add(view);
        view.setCount(currentCount, currentLoading);
    }

    static void removeView(PlayerViewCountView view) {
        views.remove(view);
    }

    /**
     * @param loading If the count is being fetched. The count of the previous track is then kept in
     *                view without its number, so the buttons do not move until the count is known.
     */
    private static void showCount(String videoId, @Nullable Long count, boolean loading) {
        Utils.runOnMainThread(() -> {
            if (!videoId.equals(currentVideoId)) {
                return;
            }
            currentCount = count == null ? null : ReturnYouTubeDislike.formatLikeCount(count);
            currentLoading = loading;
            for (PlayerViewCountView view : views) {
                view.setCount(currentCount, loading);
            }
        });
    }

    @Nullable
    private static Long fetchViewCount(String videoId) {
        Utils.verifyOffMainThread();
        try {
            // The track does not have to be playable with this client, the details are still there.
            JSONObject details = WebRequests.requestWebRemix(PLAYER_URL,
                    new JSONObject().put("videoId", videoId)).optJSONObject("videoDetails");
            if (details == null || !details.has("viewCount")) {
                Logger.printDebug(() -> "No view count for " + videoId);
                return null;
            }
            final long count = details.getLong("viewCount");
            Logger.printDebug(() -> "View count of " + videoId + ": " + count);
            return count;
        } catch (Exception ex) {
            Logger.printInfo(() -> "View count request failed for " + videoId, ex);
        }
        return null;
    }
}
