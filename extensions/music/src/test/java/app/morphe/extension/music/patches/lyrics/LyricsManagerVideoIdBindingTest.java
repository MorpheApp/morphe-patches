/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6790
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import static org.junit.Assert.assertEquals;

import org.junit.Before;
import org.junit.Test;

/**
 * Unit tests for the video-id binding helper: the media session's {@code METADATA_KEY_MEDIA_ID}
 * when valid, otherwise the player's id hook.
 */
public class LyricsManagerVideoIdBindingTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void bindsToValidMediaIdEvenWhenGlobalHoldsAnotherVideo() {
        // On a skip the metadata of the new song can arrive before the player's id hook updates,
        // so the global still names the previous video. The media id is authoritative.
        String mediaId = "abcdefghijk";
        String staleGlobal = "01234567890";
        assertEquals(mediaId, LyricsManager.resolveBindingVideoId(mediaId, staleGlobal));
    }

    @Test
    public void fallsBackToGlobalWhenMediaIdIsMissing() {
        String global = "abcdefghijk";
        assertEquals(global, LyricsManager.resolveBindingVideoId(null, global));
        assertEquals(global, LyricsManager.resolveBindingVideoId("", global));
    }

    @Test
    public void fallsBackToGlobalWhenMediaIdIsNotAValidId() {
        String global = "abcdefghijk";
        // A media id that is not an 11-char url-safe base64 string is not a video id.
        assertEquals(global, LyricsManager.resolveBindingVideoId("not-an-id", global));
        assertEquals(global, LyricsManager.resolveBindingVideoId("tooshort", global));
        assertEquals(global, LyricsManager.resolveBindingVideoId("waytoolongforavideoid", global));
    }

    @Test
    public void returnsEmptyWhenNeitherIsKnown() {
        assertEquals("", LyricsManager.resolveBindingVideoId(null, ""));
        assertEquals("", LyricsManager.resolveBindingVideoId(null, null));
        assertEquals("", LyricsManager.resolveBindingVideoId("not-an-id", ""));
    }

    @Test
    public void acceptsTheFullVideoIdAlphabet() {
        String id = "aA0_-9ZzXx1";
        assertEquals(id, LyricsManager.resolveBindingVideoId(id, ""));
    }

    @Test
    public void rejectsUrlUnsafeCharacters() {
        String global = "abcdefghijk";
        assertEquals(global, LyricsManager.resolveBindingVideoId("abc.defg*ij?", global));
    }
}
