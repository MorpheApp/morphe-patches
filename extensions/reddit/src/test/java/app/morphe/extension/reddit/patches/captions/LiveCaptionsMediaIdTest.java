/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class LiveCaptionsMediaIdTest {

    @Test
    public void keepsVideoOpenedInFullScreenWhenItPausesInTheFeed() {
        String feed = "MediaPlaybackKey(mediaId=abc, surface=feed)";
        String fullScreen = "MediaPlaybackKey(mediaId=abc, surface=fullscreen)";

        LiveCaptionsMediaId.onVideoState(feed, "Playing");
        assertEquals("abc", LiveCaptionsMediaId.currentMediaId());

        LiveCaptionsMediaId.onVideoState(fullScreen, "Playing");
        LiveCaptionsMediaId.onVideoState(feed, "Paused");
        assertEquals("abc", LiveCaptionsMediaId.currentMediaId());

        LiveCaptionsMediaId.onVideoState(fullScreen, "Paused");
        assertNull(LiveCaptionsMediaId.currentMediaId());
    }
}
