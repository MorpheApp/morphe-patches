/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5733
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import androidx.annotation.Nullable;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.CaptionTrackInterface;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.SubtitleManagerInterface;

public class CaptionOriginalLanguageTest {
    private static final String VIDEO = "L0ViytO-560";

    private static UploadedCaptionTracksTest.Track asr(String video, String language) {
        return new UploadedCaptionTracksTest.Track(language, "a." + language,
                "https://www.youtube.com/api/timedtext?v=" + video + "&lang=" + language + "&kind=asr");
    }

    private record Manager(@Nullable List<String> ids, @Nullable String current,
                           List<CaptionTrackInterface> tracks) implements SubtitleManagerInterface {
        @Override public List<CaptionTrackInterface> patch_getDirectCaptionTracks() { return tracks; }
        @Override public List<CaptionTrackInterface> patch_getAllCaptionTracks() { return tracks; }
        @Override public List<CaptionTrackInterface> patch_getAutoTranslateCaptionTracks() { return List.of(); }
        @Override public CaptionTrackInterface patch_getCaptionTranslationSource() { return null; }
        @Override public CaptionTrackInterface patch_getCurrentAudioCaptionSource() { return null; }
        @Override public List<String> patch_getCaptionAudioTrackIds() { return ids; }
        @Override public String patch_getCurrentCaptionAudioTrackId() { return current; }
    }

    @Test
    public void languageOfAudioTrackId() {
        assertEquals("en", CaptionOriginalLanguage.trackLanguage("en.4"));
        assertEquals("pt-br", CaptionOriginalLanguage.trackLanguage("pt-BR.3"));
        assertEquals("zh-hant", CaptionOriginalLanguage.trackLanguage("zh-Hant.10"));
        assertEquals("he", CaptionOriginalLanguage.trackLanguage("iw.4"));
        assertNull(CaptionOriginalLanguage.trackLanguage("en"));
        assertNull(CaptionOriginalLanguage.trackLanguage("en."));
        assertNull(CaptionOriginalLanguage.trackLanguage(".4"));
        assertNull(CaptionOriginalLanguage.trackLanguage("en.x4"));
        assertNull(CaptionOriginalLanguage.trackLanguage("mul.4"));
        assertNull(CaptionOriginalLanguage.trackLanguage("not a language.4"));
    }

    @Test
    public void originalLanguageIsTheLanguageOfTheOriginalAudioTrack() {
        assertEquals("fr", CaptionOriginalLanguage.originalLanguage(
                new Manager(List.of("en.3", "fr.4", "de.3"), "en.3", List.of()), VIDEO));
        // Dubbed audio tracks without the original audio track.
        assertNull(CaptionOriginalLanguage.originalLanguage(
                new Manager(List.of("en.3", "de.3"), "en.3", List.of()), VIDEO));
        assertNull(CaptionOriginalLanguage.originalLanguage(
                new Manager(List.of("en.4", "de.4"), "en.4", List.of()), VIDEO));
        assertNull(CaptionOriginalLanguage.originalLanguage(new Manager(null, null, List.of()), VIDEO));
    }

    @Test
    public void singleAudioTrackWithoutIdUsesItsSpeechRecognitionTrack() {
        var english = asr(VIDEO, "en");
        assertEquals("en", CaptionOriginalLanguage.originalLanguage(
                new Manager(List.of(""), "", List.of(english)), VIDEO));
        assertEquals("en", CaptionOriginalLanguage.currentAudioLanguage(
                new Manager(Arrays.asList((String) null), "", List.of(english)), VIDEO));
        assertNull(CaptionOriginalLanguage.originalLanguage(
                new Manager(List.of("", ""), "", List.of(english)), VIDEO));
        // The video ID of the track is checked.
        assertNull(CaptionOriginalLanguage.originalLanguage(
                new Manager(List.of(""), "", List.of(english)), "otherVideo2"));
    }

    @Test
    public void currentAudioLanguageIsTheLanguageOfThePlayingAudioTrack() {
        assertEquals("de", CaptionOriginalLanguage.currentAudioLanguage(
                new Manager(List.of("en.4", "de.3"), "de.3", List.of(asr(VIDEO, "en"))), VIDEO));
        assertNull(CaptionOriginalLanguage.currentAudioLanguage(
                new Manager(List.of("en.4"), null, List.of()), VIDEO));
    }

    @Test
    public void onlyASingleSpeechRecognitionTrackOfTheVideoIsUsed() {
        var english = asr(VIDEO, "en");
        var german = asr(VIDEO, "de");
        var otherVideo = asr("otherVideo2", "en");
        var translation = new UploadedCaptionTracksTest.Track("en", "ta.de.en",
                german.url() + "&tlang=en");
        assertEquals("en", CaptionOriginalLanguage.singleAssociatedAsr(EXAMPLE_VIDEO, List.of(english)));
        assertNull(CaptionOriginalLanguage.singleAssociatedAsr(EXAMPLE_VIDEO, List.of()));
        assertNull(CaptionOriginalLanguage.singleAssociatedAsr(EXAMPLE_VIDEO, List.of(otherVideo)));
        assertNull(CaptionOriginalLanguage.singleAssociatedAsr(EXAMPLE_VIDEO, List.of(english, german)));
        assertNull(CaptionOriginalLanguage.singleAssociatedAsr(EXAMPLE_VIDEO, List.of(translation)));
    }

    @Test public void associatedAsrIsSecondaryOnlyAndCannotOverrideAudioEvidence() {
        var noTrackIds = CaptionOriginalLanguage.fromFormats(List.of(new Format(null, false)));
        var dubbed = CaptionOriginalLanguage.fromFormats(List.of(new Format(null, true)));
        var original = CaptionOriginalLanguage.fromFormats(List.of(new Format("fr.4", false)));
        try {
            assertFalse(CaptionOriginalLanguage.Catalog.recordAssociatedAsr(EXAMPLE_VIDEO, "en"));
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, noTrackIds);
            assertTrue(CaptionOriginalLanguage.Catalog.recordAssociatedAsr(EXAMPLE_VIDEO, "en"));
            assertNull(CaptionOriginalLanguage.forVideo(EXAMPLE_VIDEO));
            assertEquals("en", CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO));
            assertFalse(CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, noTrackIds));
            assertEquals("en", CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO));
            assertEquals("en", CaptionTracks.originalSecondaryOutput("en", "en", "tr", false, false));
            assertEquals("en", CaptionTracks.originalSecondaryOutput("en", "de", "tr", true, false));
            assertNull(CaptionTracks.originalSecondaryOutput("en", "de", "tr", false, false));
            assertNull(CaptionTracks.originalSecondaryOutput("en", "en", "en", false, false));
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, dubbed);
            assertFalse(CaptionOriginalLanguage.Catalog.recordAssociatedAsr(EXAMPLE_VIDEO, "en"));
            assertNull(CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO));
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, original);
            assertFalse(CaptionOriginalLanguage.Catalog.recordAssociatedAsr(EXAMPLE_VIDEO, "en"));
            assertEquals("fr", CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO));
        } finally {
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, null);
        }
    }

    private record Format(String id, boolean dubbed) implements CaptionOriginalLanguage.Format {
        @Override public String patch_getCaptionAudioTrackId() { return id; }
        @Override public boolean patch_isCaptionAudioAutoDubbed() { return dubbed; }
    }

    private static String language(List<?> formats) {
        return CaptionOriginalLanguage.fromFormats(formats).language();
    }

    @Test public void reportsWhyOriginalLanguageCouldNotBeVerified() {
        assertEquals(CaptionOriginalLanguage.Evidence.NO_TRACK_IDS,
                CaptionOriginalLanguage.fromFormats(List.of(new Format(null, false), new Format("", false))).evidence());
        assertEquals(CaptionOriginalLanguage.Evidence.NO_ORIGINAL_TRACK_ID,
                CaptionOriginalLanguage.fromFormats(List.of(new Format("en", false), new Format("de.3", true))).evidence());
        assertEquals(CaptionOriginalLanguage.Evidence.AUTO_DUB_FLAG,
                CaptionOriginalLanguage.fromFormats(List.of(new Format("en.4", true))).evidence());
        assertEquals(CaptionOriginalLanguage.Evidence.INVALID_LANGUAGE,
                CaptionOriginalLanguage.fromFormats(List.of(new Format("mul.4", false))).evidence());
        assertEquals(CaptionOriginalLanguage.Evidence.CONFLICTING_LANGUAGES,
                CaptionOriginalLanguage.fromFormats(List.of(new Format("en.4", false), new Format("de.4", false))).evidence());
        assertEquals(CaptionOriginalLanguage.Evidence.VERIFIED,
                CaptionOriginalLanguage.fromFormats(List.of(new Format("en.4", false))).evidence());
    }

    @Test public void readsOnlyAnExplicitOriginalLanguageAndKeepsItsVariant() {
        assertEquals("pt-pt", language(List.of(
                new Format("en.3", true), new Format("es.0", false),
                new Format("pt-PT.4", false), new Format("pt-pt.4", false))));
        assertEquals("he", language(List.of(new Format("iw.4", false))));
        assertNull(language(List.of(new Format("en.3", true))));
        assertNull(language(List.of(new Format("en", false))));
    }

    @Test public void unknownMalformedAndConflictingMetadataLeaveLanguageUnresolved() {
        assertNull(language(List.of(new Format(null, false))));
        assertNull(language(List.of(new Format("original.4", false))));
        assertNull(language(List.of(new Format("mul.4", false))));
        assertNull(language(List.of(new Format("en.4", true))));
        assertNull(language(List.of(
                new Format("es.4", false), new Format("en.4", false))));
        assertNull(language(List.of(
                new Format("en.4", false), new Format("en-US.4", false))));
    }

    @Test public void neverReadsMetadataFromAnotherVideoAndClearsUnknownResponses() {
        String first = "firstVideo1", second = "otherVideo2";
        var japanese = CaptionOriginalLanguage.fromFormats(List.of(new Format("ja.4", false)));
        var french = CaptionOriginalLanguage.fromFormats(List.of(new Format("fr.4", false)));
        var english = CaptionOriginalLanguage.fromFormats(List.of(new Format("en.4", false)));
        try {
            CaptionOriginalLanguage.Catalog.record(first, japanese);
            CaptionOriginalLanguage.Catalog.record(second, french);
            assertEquals("ja", CaptionOriginalLanguage.forVideo(first));
            assertEquals("fr", CaptionOriginalLanguage.forVideo(second));
            assertNull(CaptionOriginalLanguage.forVideo("thirdVideo3"));
            CaptionOriginalLanguage.Catalog.record(first, japanese);
            assertEquals("ja", CaptionOriginalLanguage.forVideo(first));
            CaptionOriginalLanguage.Catalog.record(first, english);
            assertNull(CaptionOriginalLanguage.forVideo(first));
            CaptionOriginalLanguage.Catalog.record(second, null);
            assertNull(CaptionOriginalLanguage.forVideo(second));
        } finally {
            CaptionOriginalLanguage.Catalog.record(first, null);
            CaptionOriginalLanguage.Catalog.record(second, null);
        }
    }

    @Test public void partialResponsesCannotDowngradeVerifiedOrConflictingEvidence() {
        var verified = CaptionOriginalLanguage.fromFormats(List.of(new Format("en.4", false)));
        var other = CaptionOriginalLanguage.fromFormats(List.of(new Format("tr.4", false)));
        var partial = CaptionOriginalLanguage.fromFormats(List.of(new Format(null, false)));
        try {
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, verified);
            assertFalse(CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, partial));
            assertEquals("en", CaptionOriginalLanguage.forVideo(EXAMPLE_VIDEO));
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, other);
            assertFalse(CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, partial));
            assertFalse(CaptionOriginalLanguage.Catalog.recordAssociatedAsr(EXAMPLE_VIDEO, "en"));
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, verified);
            assertNull(CaptionOriginalLanguage.forVideo(EXAMPLE_VIDEO));
        } finally {
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, null);
        }
    }
}
