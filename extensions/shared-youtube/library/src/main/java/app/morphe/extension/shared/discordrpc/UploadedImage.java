/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7060
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An image uploaded to Discord. Discord deletes it after a day.
 */
final class UploadedImage {

    /**
     * Expiry time of the signed link, as hexadecimal seconds.
     */
    private static final Pattern EXPIRY_PATTERN = Pattern.compile("(?:^|&)ex=([0-9a-fA-F]+)");
    /**
     * An image that expires sooner is not used, since it has to last as long as the track plays.
     */
    private static final long MIN_REMAINING_MS = 60 * 60 * 1000L;

    /**
     * Asset key of the image to use in the presence.
     */
    final String assetKey;
    private final long expiresAtMs;

    /**
     * @param attachment The uploaded image, as returned by Discord.
     */
    UploadedImage(JSONObject attachment) throws JSONException {
        // The key is the signed link without the host. The external assets endpoint
        // cannot be used for this link, since it removes the signature.
        URI link = URI.create(attachment.getString("proxy_url"));
        String query = link.getRawQuery();
        if (query == null) throw new JSONException("Link has no signature");
        Matcher expiry = EXPIRY_PATTERN.matcher(query);
        if (!expiry.find()) throw new JSONException("Link has no expiry time");

        expiresAtMs = Long.parseLong(expiry.group(1), 16) * 1000;
        // Without the parameter only the first frame of an animated image is shown.
        assetKey = "mp:" + link.getRawPath().substring(1) + "?" + query
                + (query.endsWith("&") ? "" : "&") + "animated=true";
    }

    boolean isUsable(long nowMs) {
        return nowMs < expiresAtMs - MIN_REMAINING_MS;
    }
}
