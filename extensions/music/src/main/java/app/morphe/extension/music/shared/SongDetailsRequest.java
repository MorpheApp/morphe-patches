/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7018
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * Fetches the details of songs and videos that the app does not have.
 * A song is fetched once, even if several patches use its details.
 */
public final class SongDetailsRequest {

    /**
     * @param viewCount  Null if not available.
     * @param uploadDate In the time zone of the device, or null if not available.
     */
    public record SongDetails(@Nullable Long viewCount, @Nullable LocalDate uploadDate) {
    }

    private static final String PLAYER_URL = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false"
            + "&fields=videoDetails.viewCount,microformat.microformatDataRenderer.uploadDate";

    private static final int NUMBER_OF_SONGS_TO_CACHE = 500;

    /**
     * Video ID -> details.
     */
    @GuardedBy("itself")
    private static final Map<String, SongDetails> songs = Utils.createSizeRestrictedMap(NUMBER_OF_SONGS_TO_CACHE);

    /**
     * Video ID of each fetch in flight -> what to call when it's done.
     */
    @GuardedBy("songs")
    private static final Map<String, List<Consumer<SongDetails>>> pending = new HashMap<>();

    private SongDetailsRequest() {
    }

    /**
     * @return The details, or null if they are not fetched or not available.
     */
    @Nullable
    public static SongDetails getCached(String videoId) {
        synchronized (songs) {
            return songs.get(videoId);
        }
    }

    /**
     * Fetches the details if they are not cached. A failed fetch is tried again by the next call.
     *
     * @param onFinished Called with the details, or with null if they are not available. Called on
     *                   the current thread if the details are cached, otherwise on a background thread.
     */
    public static void fetch(String videoId, Consumer<SongDetails> onFinished) {
        SongDetails cached;
        synchronized (songs) {
            cached = songs.get(videoId);
            if (cached == null) {
                List<Consumer<SongDetails>> callbacks = pending.get(videoId);
                if (callbacks != null) {
                    callbacks.add(onFinished);
                    return;
                }
                callbacks = new ArrayList<>();
                callbacks.add(onFinished);
                pending.put(videoId, callbacks);
            }
        }
        if (cached != null) {
            onFinished.accept(cached);
            return;
        }

        Utils.runOnBackgroundThread(() -> {
            SongDetails details = request(videoId);
            List<Consumer<SongDetails>> callbacks;
            synchronized (songs) {
                if (details != null) songs.put(videoId, details);
                callbacks = pending.remove(videoId);
            }
            for (Consumer<SongDetails> callback : callbacks) {
                callback.accept(details);
            }
        });
    }

    @Nullable
    private static SongDetails request(String videoId) {
        try {
            // The song does not have to be playable with this client, the details are still there.
            JSONObject response = WebRequests.requestWebRemix(PLAYER_URL, new JSONObject().put("videoId", videoId));
            String viewCount = JsonUtils.findString(response, "videoDetails", "viewCount");
            String uploadDate = JsonUtils.findString(response, "microformat", "microformatDataRenderer", "uploadDate");
            Logger.printDebug(() -> "Song: " + videoId + " view count: " + viewCount + " upload date: " + uploadDate);
            if (viewCount == null && uploadDate == null) {
                // Such as private videos, and songs the user uploaded to the library.
                return null;
            }

            return new SongDetails(
                    viewCount == null ? null : Long.valueOf(viewCount),
                    uploadDate == null ? null : OffsetDateTime.parse(uploadDate)
                            .atZoneSameInstant(ZoneId.systemDefault())
                            .toLocalDate()
            );
        } catch (Exception ex) {
            // Does not show an error toast, as it would be shown again for each song.
            Logger.printInfo(() -> "Could not fetch song details: " + videoId, ex);
            return null;
        }
    }
}
