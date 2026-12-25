/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7060
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

public class UploadedImageTest {

    private static final long HOUR_MS = 60 * 60 * 1000L;

    private static UploadedImage upload(String query) throws JSONException {
        return new UploadedImage(new JSONObject().put("proxy_url",
                "https://media.discordapp.net/ephemeral-attachments/1/2/artwork.webp" + query));
    }

    @Test
    public void assetKeyKeepsTheSignature() throws JSONException {
        String expected = "mp:ephemeral-attachments/1/2/artwork.webp?ex=65f0a1b2&is=65ef5032&hm=ab%2Bcd&animated=true";
        assertEquals(expected, upload("?ex=65f0a1b2&is=65ef5032&hm=ab%2Bcd&").assetKey);
        assertEquals(expected, upload("?ex=65f0a1b2&is=65ef5032&hm=ab%2Bcd").assetKey);
    }

    @Test
    public void notUsableShortlyBeforeItExpires() throws JSONException {
        // The name of another parameter also ends with "ex".
        UploadedImage image = upload("?index=1&ex=65f0a1b2&hm=abcd&");
        final long expiresAtMs = 0x65f0a1b2L * 1000;
        assertTrue(image.isUsable(expiresAtMs - 2 * HOUR_MS));
        assertFalse(image.isUsable(expiresAtMs - HOUR_MS / 2));
        assertFalse(image.isUsable(expiresAtMs));
    }

    @Test
    public void unsignedLinkIsRefused() {
        assertThrows(JSONException.class, () -> upload(""));
        assertThrows(JSONException.class, () -> upload("?hm=abcd"));
    }
}
