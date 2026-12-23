/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

public class TrackArtworkTest {

    private static String largest(String thumbnails) throws JSONException {
        return TrackArtwork.getLargestSquareThumbnail(new JSONObject(
                "{\"thumbnail\": {\"thumbnails\": [" + thumbnails + "]}}"));
    }

    private static String thumbnail(int width, int height) {
        return "{\"url\": \"" + width + "x" + height + "\", \"width\": " + width + ", \"height\": " + height + "}";
    }

    @Test
    public void largestSquareIsUsed() throws JSONException {
        assertEquals("226x226", largest(String.join(",",
                thumbnail(60, 60), thumbnail(226, 226), thumbnail(120, 120), thumbnail(1280, 720))));
    }

    @Test
    public void videosHaveNoSquareThumbnail() throws JSONException {
        assertNull(largest(thumbnail(1280, 720)));
        assertNull(largest(""));
        assertNull(TrackArtwork.getLargestSquareThumbnail(new JSONObject()));
    }
}
