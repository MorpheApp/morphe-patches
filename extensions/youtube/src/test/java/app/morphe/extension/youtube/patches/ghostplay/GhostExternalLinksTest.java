/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5545
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.ghostplay;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GhostExternalLinksTest {

    private static final String ID = "dQw4w9WgXcQ";

    @Test
    public void readsTheVideoOfVideoLinks() {
        String[] links = {
                "https://www.youtube.com/watch?v=" + ID,
                "https://youtube.com/watch?v=" + ID + "&t=42s",
                "https://m.youtube.com/watch?feature=share&v=" + ID,
                "https://www.youtube.com/watch?v=" + ID + "&list=PL0123456789",
                "http://www.youtube.com/watch?v=" + ID,
                "https://WWW.YouTube.com/watch?v=" + ID,
                "https://youtu.be/" + ID,
                "https://youtu.be/" + ID + "?si=abc&t=10",
                "https://www.youtube.com/shorts/" + ID,
                "https://youtube.com/shorts/" + ID + "?si=abc",
                "https://www.youtube.com/live/" + ID + "?feature=share",
                "https://www.youtube.com/embed/" + ID,
                "vnd.youtube:" + ID,
                "vnd.youtube://" + ID,
                "vnd.youtube:" + ID + "?t=5",
        };
        for (String link : links) {
            assertEquals(link, ID, GhostExternalLinks.parseVideoId(link));
        }
    }

    @Test
    public void ignoresLinksWithoutAVideo() {
        String[] links = {
                null,
                "",
                "https://www.youtube.com/",
                "https://www.youtube.com/@channel",
                "https://www.youtube.com/channel/UC0123456789012345678901",
                "https://www.youtube.com/playlist?list=PL0123456789",
                "https://www.youtube.com/results?search_query=cats",
                "https://www.youtube.com/watch",
                "https://www.youtube.com/watch?v=short",
                "https://www.youtube.com/watch?vv=" + ID,
                "https://music.youtube.com/watch?v=" + ID,
                "https://www.youtube.com.example.com/watch?v=" + ID,
                "https://example.com/watch?v=" + ID,
                "https://youtu.be/",
                "https://studio.youtube.com/video/" + ID,
                "mailto:someone@example.com",
                "not a link",
        };
        for (String link : links) {
            assertNull(link, GhostExternalLinks.parseVideoId(link));
        }
    }

    @Test
    public void recognizesShortsLinks() {
        assertTrue(GhostExternalLinks.isShortsLink("https://www.youtube.com/shorts/" + ID));
        assertTrue(GhostExternalLinks.isShortsLink("https://m.youtube.com/shorts/" + ID));
        assertFalse(GhostExternalLinks.isShortsLink("https://www.youtube.com/watch?v=" + ID));
        assertFalse(GhostExternalLinks.isShortsLink("https://youtu.be/" + ID));
        assertFalse(GhostExternalLinks.isShortsLink(null));
    }
}
