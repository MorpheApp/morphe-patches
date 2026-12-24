/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6402
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.SongDetailsRequest;
import app.morphe.extension.music.shared.SongDetailsRequest.SongDetails;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.returnyoutubedislike.ReturnYouTubeDislike;

/**
 * Shows the view count of the song or video in the player, before the like button of the action bar.
 */
@SuppressWarnings("unused")
public final class PlayerViewCountPatch {

    static final boolean ENABLED = Settings.PLAYER_VIEW_COUNT.get();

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
            SongDetails cached = SongDetailsRequest.getCached(videoId);
            showCount(videoId, cached, cached == null);
            if (cached == null) {
                SongDetailsRequest.fetch(videoId, details -> showCount(videoId, details, false));
            }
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
    private static void showCount(String videoId, @Nullable SongDetails details, boolean loading) {
        Long count = details == null ? null : details.viewCount();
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
}
