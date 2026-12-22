/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6790
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;

/** Unit tests for the video-id trust gate and metadata consistency. */
public class LyricsVideoIdTrustTest {

    private static final String ID = "abcdefghijk";

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    private static LyricsProvider.FetchResult keyed() {
        return LyricsProvider.FetchResult.of(new Lyrics(java.util.List.of(),
                "Captions", true, null, null, null, null, "", "json3", null));
    }

    private static LyricsProvider.FetchResult blind() {
        return LyricsProvider.FetchResult.blind(new Lyrics(java.util.List.of(),
                "Genius", true, null, null, null, null, "", "lrc", null));
    }

    @Test
    public void grantsTrustWhenIdsMatchAndNoMetadata() {
        assertTrue(keyed().grantsVideoIdTrust(ID, ID,
                new TrackInfo("Bul Beni", "Emre Aydin", "", 200)));
    }

    @Test
    public void deniesTrustWhenRequestIdIsMissing() {
        assertFalse(keyed().grantsVideoIdTrust(null, ID,
                new TrackInfo("Bul Beni", "Emre Aydin", "", 200)));
    }

    @Test
    public void deniesTrustWhenAuthoritativeIdIsMissing() {
        assertFalse(keyed().grantsVideoIdTrust(ID, null,
                new TrackInfo("Bul Beni", "Emre Aydin", "", 200)));
    }

    @Test
    public void deniesTrustWhenIdsDiffer() {
        // The player moved to another video while the lookup was running. A result fetched for
        // the old id must not be trusted for the new one.
        assertFalse(keyed().grantsVideoIdTrust(ID, "01234567890",
                new TrackInfo("Bul Beni", "Emre Aydin", "", 200)));
    }

    @Test
    public void deniesTrustForBlindResultEvenWhenIdsMatch() {
        assertFalse(blind().grantsVideoIdTrust(ID, ID,
                new TrackInfo("Bul Beni", "Emre Aydin", "", 200)));
    }

    @Test
    public void deniesTrustWhenMetadataNamesDifferentArtist() {
        // Same title, different artist: the id lookup returned the wrong recording.
        LyricsProvider.FetchResult result = new LyricsProvider.FetchResult(
                new Lyrics(java.util.List.of(), "Captions", true, null, null, null, null,
                        "", "json3", null),
                "Bul Beni", "Ezhel", 200, null, true);
        assertFalse(result.grantsVideoIdTrust(ID, ID,
                new TrackInfo("Bul Beni", "Emre Aydin", "", 200)));
    }

    @Test
    public void grantsTrustWhenMetadataAgreesWithTrack() {
        LyricsProvider.FetchResult result = new LyricsProvider.FetchResult(
                new Lyrics(java.util.List.of(), "Captions", true, null, null, null, null,
                        "", "json3", null),
                "Bul Beni", "Emre Aydin", 200, null, true);
        assertTrue(result.grantsVideoIdTrust(ID, ID,
                new TrackInfo("Bul Beni", "Emre Aydin", "", 200)));
    }

    @Test
    public void deniesTrustWhenMetadataDurationContradictsWithoutMatchingArtist() {
        LyricsProvider.FetchResult result = new LyricsProvider.FetchResult(
                new Lyrics(java.util.List.of(), "Captions", true, null, null, null, null,
                        "", "json3", null),
                "Bul Beni", "", 60, null, true);
        assertFalse(result.grantsVideoIdTrust(ID, ID,
                new TrackInfo("Bul Beni", "Emre Aydin", "", 200)));
    }

    // -- isMetadataConsistent --

    @Test
    public void metadataConsistentWhenNoCounterEvidence() {
        assertTrue(LyricsRequests.isMetadataConsistent(
                LyricsRequests.MatchVerdict.videoIdTrust()));
    }

    @Test
    public void metadataInconsistentOnArtistMismatch() {
        LyricsRequests.MatchVerdict v = new LyricsRequests.MatchVerdict(
                5, LyricsRequests.Evidence.EQUAL, LyricsRequests.Evidence.MISMATCH,
                LyricsRequests.Evidence.MISSING, LyricsRequests.Evidence.MISSING);
        assertFalse(LyricsRequests.isMetadataConsistent(v));
    }

    @Test
    public void metadataInconsistentOnTitleMismatch() {
        LyricsRequests.MatchVerdict v = new LyricsRequests.MatchVerdict(
                5, LyricsRequests.Evidence.NONE, LyricsRequests.Evidence.MATCH,
                LyricsRequests.Evidence.MISSING, LyricsRequests.Evidence.MISSING);
        assertFalse(LyricsRequests.isMetadataConsistent(v));
    }

    @Test
    public void metadataInconsistentOnDurationMismatchWithoutArtistMatch() {
        LyricsRequests.MatchVerdict v = new LyricsRequests.MatchVerdict(
                5, LyricsRequests.Evidence.EQUAL, LyricsRequests.Evidence.PARTIAL,
                LyricsRequests.Evidence.MISMATCH, LyricsRequests.Evidence.MISSING);
        assertFalse(LyricsRequests.isMetadataConsistent(v));
    }
}
