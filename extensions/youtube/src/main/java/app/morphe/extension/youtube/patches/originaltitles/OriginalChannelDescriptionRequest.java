/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3418
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.originaltitles;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.JsonUtils;
import app.morphe.extension.youtube.patches.utils.requests.ChannelSearchRoutes;
import app.morphe.extension.youtube.patches.utils.requests.InnertubeRequests;

/**
 * Fetches the original description of a channel from the browse endpoint without an account,
 * which always returns the description as set by the uploader.
 */
final class OriginalChannelDescriptionRequest {

    /**
     * Keys from the response to the description of the profile page, which is the description
     * in the default language of the channel.
     */
    private static final String[] DESCRIPTION_PATH = {
            "microformat", "microformatDataRenderer", "channelProfileMicroformatDetails", "profilePage", "description"
    };

    /**
     * Channel id -> original description. A null description means the channel has no description.
     * Requests that fail because of network errors are removed, so they are fetched again later.
     */
    private static final Map<String, CompletableFuture<String>> cache =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(50));

    private OriginalChannelDescriptionRequest() {
    }

    static CompletableFuture<String> fetch(String channelId) {
        return cache.computeIfAbsent(channelId, key -> CompletableFuture.supplyAsync(
                () -> fetchDescription(key), Utils::runOnBackgroundThread));
    }

    /**
     * Starts fetching the description if needed, and does not wait for it.
     *
     * @return The original description, or null if not yet fetched or the channel has no description.
     */
    @Nullable
    static String getIfAvailable(String channelId) {
        return fetch(channelId).getNow(null);
    }

    /**
     * @return If the description is being fetched.
     */
    static boolean isPending(String channelId) {
        CompletableFuture<String> future = cache.get(channelId);
        return future != null && !future.isDone();
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private static String fetchDescription(String channelId) {
        try {
            // The original description does not depend on the country, and the endpoint
            // rejects some countries, such as CN, so the default country is used.
            byte[] requestBody = ChannelSearchRoutes.createChannelBody(channelId,
                    new Locale(Locale.getDefault().getLanguage()));
            JSONObject response = InnertubeRequests.send(
                    ChannelSearchRoutes.getConnection(ChannelSearchRoutes.GET_CHANNEL_DESCRIPTION),
                    requestBody, "Description request of channel " + channelId);
            String description = JsonUtils.findString(response, DESCRIPTION_PATH);
            return description == null ? null : description.trim();
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not fetch original description of channel: " + channelId, ex);
            cache.remove(channelId);
        } catch (Exception ex) {
            Logger.printException(() -> "fetchDescription failure", ex);
        }
        return null;
    }
}
