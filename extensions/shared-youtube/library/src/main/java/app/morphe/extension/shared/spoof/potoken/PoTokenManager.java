/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2533
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.spoof.potoken;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class PoTokenManager {
    /**
     * More than the visitor ids used at once, such as the signed in and the signed out visitor id of a client.
     */
    private static final int MAX_CACHED_PO_TOKENS = 5;

    /**
     * PoTokens by the visitor id they are made for.
     * A client uses another visitor id for its signed out requests, such as in the incognito mode of the app,
     * and a PoToken works only with the visitor id of the request.
     */
    private static final Map<String, PoTokenResult> poTokenResults = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MAX_CACHED_PO_TOKENS));

    private PoTokenManager() {
    }

    public static void reset() {
        poTokenResults.clear();
    }

    /**
     * @param visitorId The visitor id the request is sent with.
     */
    @Nullable
    private static PoTokenResult getAndUpdatePoTokenIfNeeded(String videoId, @Nullable String visitorId) {
        if (!Utils.isNetworkConnected()) {
            return null;
        }

        PoTokenResult poTokenResult = poTokenResults.get(visitorId);
        if (poTokenResult != null && !poTokenResult.isExpired()) {
            return poTokenResult;
        }

        try {
            PoTokenGenerator poTokenGenerator = new PoTokenGenerator();
            poTokenResult = poTokenGenerator.getWebClientPoToken(videoId, visitorId);
            if (poTokenResult != null) {
                poTokenResults.put(visitorId, poTokenResult);
            }
            return poTokenResult;
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to generate PoToken", ex);
        }

        return null;
    }

    /**
     * @param visitorId The visitor id the player request is sent with.
     */
    @Nullable
    public static String getPlayerPoToken(String videoId, @Nullable String visitorId) {
        PoTokenResult result = getAndUpdatePoTokenIfNeeded(videoId, visitorId);
        if (result != null) {
            return result.playerRequestPoToken;
        }
        return null;
    }

    /**
     * @param visitorId The visitor id the player request of the streams is sent with.
     */
    @Nullable
    public static String getStreamingPoToken(String videoId, @Nullable String visitorId) {
        PoTokenResult result = getAndUpdatePoTokenIfNeeded(videoId, visitorId);
        if (result != null) {
            return result.streamingDataPoToken;
        }
        return null;
    }
}
