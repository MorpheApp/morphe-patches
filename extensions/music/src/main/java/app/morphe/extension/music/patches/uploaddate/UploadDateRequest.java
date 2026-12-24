/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7018
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.uploaddate;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.shared.WebRequests;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * Fetches the upload dates of songs and videos.
 */
final class UploadDateRequest {

    private static final String PLAYER_URL = "https://music.youtube.com/youtubei/v1/player"
            + "?prettyPrint=false&fields=microformat.microformatDataRenderer.uploadDate";

    private static final int NUMBER_OF_DATES_TO_CACHE = 500;

    /**
     * Video ID -> upload date, in the format of the app language.
     */
    @GuardedBy("itself")
    private static final Map<String, String> dates = Utils.createSizeRestrictedMap(NUMBER_OF_DATES_TO_CACHE);

    /**
     * Video ID of each fetch in flight -> what to call when it's done.
     */
    @GuardedBy("dates")
    private static final Map<String, List<Runnable>> pending = new HashMap<>();

    private UploadDateRequest() {
    }

    /**
     * @return The upload date, or null if it's not fetched or not available.
     */
    @Nullable
    static String getDate(String videoId) {
        synchronized (dates) {
            return dates.get(videoId);
        }
    }

    /**
     * Fetches the upload date if it's not cached. A failed fetch is tried again by the next call.
     *
     * @param onFinished Called on a background thread when the fetch is done, also if it failed.
     *                   Not called if the date is already cached.
     */
    static void fetch(String videoId, Runnable onFinished) {
        synchronized (dates) {
            if (dates.containsKey(videoId)) return;

            List<Runnable> callbacks = pending.get(videoId);
            if (callbacks != null) {
                callbacks.add(onFinished);
                return;
            }
            callbacks = new ArrayList<>();
            callbacks.add(onFinished);
            pending.put(videoId, callbacks);
        }

        Utils.runOnBackgroundThread(() -> {
            String date = fetchDate(videoId);
            List<Runnable> callbacks;
            synchronized (dates) {
                if (date != null) dates.put(videoId, date);
                callbacks = pending.remove(videoId);
            }
            callbacks.forEach(Runnable::run);
        });
    }

    @Nullable
    private static String fetchDate(String videoId) {
        try {
            JSONObject response = WebRequests.requestWebRemix(PLAYER_URL, new JSONObject().put("videoId", videoId));
            String uploadDate = JsonUtils.findString(response, "microformat", "microformatDataRenderer", "uploadDate");
            if (uploadDate == null) {
                // Such as private videos, and songs the user uploaded to the library.
                Logger.printDebug(() -> "No upload date: " + videoId);
                return null;
            }

            return OffsetDateTime.parse(uploadDate)
                    .atZoneSameInstant(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                            .withLocale(Requester.getAppLocale()));
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not fetch upload date: " + videoId, ex);
        } catch (Exception ex) {
            Logger.printException(() -> "fetchDate failure", ex);
        }
        return null;
    }
}
