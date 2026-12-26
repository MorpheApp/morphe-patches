/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.TestEnvironment;

public class SmartTasteProfileTest {

    private final SmartRecommendationFeedback feedback = new SmartRecommendationFeedback();

    @BeforeClass
    public static void setUp() {
        TestEnvironment.bootstrap();
    }

    @Before
    public void reset() {
        feedback.reset();
    }

    private static SmartDownloadTrack track(String videoId, String title, String artist, int playCount) {
        SmartDownloadTrack track = new SmartDownloadTrack(videoId);
        track.title = title;
        track.artist = artist;
        track.playCount = playCount;
        return track;
    }

    @Test
    public void stylesAreWholeWords() {
        assertEquals(Set.of(), SmartTasteProfile.findStyles("Lost and Alive"));
        assertEquals(Set.of("ost", "live"), SmartTasteProfile.findStyles("Theme (OST) [Live]"));
        assertEquals(Set.of("lofi", "remix"), SmartTasteProfile.findStyles("Rain - Lo-Fi Remix"));
    }

    @Test
    public void profileUsesPlayedSongs() {
        SmartDownloadTrack excluded = track("excluded", "Song", "Artist C", 50);
        excluded.isExcluded = true;

        SmartTasteProfile profile = SmartTasteProfile.create(List.of(
                track("first", "One (Live)", "Artist A, Artist B", 2),
                track("second", "Two (Live)", "Artist B", 8),
                track("opened", "Three (Remix)", "Artist D", 0),
                excluded), feedback, 0);

        assertEquals(List.of("Artist B", "Artist A"), profile.topArtists());
        assertEquals(Set.of("live"), profile.styles());
        assertEquals(List.of("second", "first"), profile.seeds().stream().map(seed -> seed.videoId).toList());
    }

    @Test
    public void lessLikeThisLowersTheArtist() {
        String artistKey = SmartTasteProfile.artistKey("Artist B");
        feedback.onHidden(new SmartRecommendation("video", "Song", "Artist B & Artist A", "", 80), true);

        assertTrue("Bias of the first artist", feedback.getArtistBias(artistKey) < 0);
        assertEquals(0, feedback.getArtistBias(SmartTasteProfile.artistKey("Artist A")), 0);
    }
}
