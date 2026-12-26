/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class CaptionOriginalLanguageTest {
    private static final String EXAMPLE_VIDEO = "L0ViytO-560";

    private static UploadedCaptionTracksTest.Track asr(String video, String language) {
        return new UploadedCaptionTracksTest.Track(language, "a." + language,
                "https://www.youtube.com/api/timedtext?v=" + video + "&lang=" + language + "&kind=asr");
    }

    @Test public void onlyTheAudioLinkedAsrOfTheSameVideoIsAccepted() {
        var english = asr(EXAMPLE_VIDEO, "en");
        var german = asr(EXAMPLE_VIDEO, "de");
        var otherVideo = asr("otherVideo2", "en");
        var translation = new UploadedCaptionTracksTest.Track("en", "ta.de.en",
                german.url() + "&tlang=en");
        assertEquals("en", CaptionOriginalLanguage.singleAssociatedAsr(EXAMPLE_VIDEO, List.of(english)));
        assertNull(CaptionOriginalLanguage.singleAssociatedAsr(EXAMPLE_VIDEO, List.of()));
        assertNull(CaptionOriginalLanguage.singleAssociatedAsr(EXAMPLE_VIDEO, List.of(otherVideo)));
        assertNull(CaptionOriginalLanguage.singleAssociatedAsr(EXAMPLE_VIDEO, List.of(english, german)));
        assertNull(CaptionOriginalLanguage.singleAssociatedAsr(EXAMPLE_VIDEO, List.of(translation)));
    }

    private static PreferredCaptionLanguagePatch.SubtitleManagerInterface audioManager(String tag) {
        var type = PreferredCaptionLanguagePatch.SubtitleManagerInterface.class;
        return type.cast(java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> switch (method.getName()) {
                    case "patch_hasSingleUnlabelledCaptionAudio" -> true;
                    case "patch_getCaptionTranslationSource" -> asr(EXAMPLE_VIDEO, tag);
                    case "patch_getDirectCaptionTracks" -> List.of(asr(EXAMPLE_VIDEO, tag));
                    default -> throw new AssertionError(method);
                }));
    }

    @Test public void associatedAsrIsSecondaryOnlyAndCannotOverrideAudioEvidence() {
        var manager = audioManager("en");
        var noTrackIds = CaptionOriginalLanguage.fromFormats(List.of(new Format(null, false)));
        var dubbed = CaptionOriginalLanguage.fromFormats(List.of(new Format(null, true)));
        var original = CaptionOriginalLanguage.fromFormats(List.of(new Format("fr.4", false)));
        try {
            assertFalse(CaptionOriginalLanguage.Catalog.allowsAssociatedAsr(EXAMPLE_VIDEO));
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, noTrackIds);
            assertTrue(CaptionOriginalLanguage.Catalog.allowsAssociatedAsr(EXAMPLE_VIDEO));
            assertEquals(EXAMPLE_VIDEO, CaptionOriginalLanguage.secondaryVideoId(null, "video", manager));
            assertNull(CaptionOriginalLanguage.secondaryVideoId(null, "de", manager));
            assertNull(CaptionOriginalLanguage.secondaryVideoId(new Object(), "video", manager));
            assertEquals("otherVideo2", CaptionOriginalLanguage.secondaryVideoId(asr("otherVideo2", "de"), "video", manager));
            assertEquals("en", CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, manager));
            assertEquals("de", CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, audioManager("de")));
            assertNull(CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, null));
            assertNull(CaptionOriginalLanguage.forVideo(EXAMPLE_VIDEO));
            assertEquals("en", CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, manager));
            assertFalse(CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, noTrackIds));
            assertEquals("en", CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, manager));
            assertEquals("en", CaptionTracks.originalSecondaryTarget("en", "en", "tr", false));
            assertNull(CaptionTracks.originalSecondaryTarget("en", "de", "tr", false));
            var shared = CaptionTracks.originalSecondaryTarget("en", "en", "en", false);
            var delivery = new CaptionTracks.Delivery("en", shared, true, null, null, null);
            assertTrue(delivery.sharedTarget());
            assertNull(delivery.companion());
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, dubbed);
            assertFalse(CaptionOriginalLanguage.Catalog.allowsAssociatedAsr(EXAMPLE_VIDEO));
            assertNull(CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, manager));
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, original);
            assertFalse(CaptionOriginalLanguage.Catalog.allowsAssociatedAsr(EXAMPLE_VIDEO));
            assertEquals("fr", CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, manager));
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
            assertFalse(CaptionOriginalLanguage.Catalog.allowsAssociatedAsr(EXAMPLE_VIDEO));
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, verified);
            assertNull(CaptionOriginalLanguage.forVideo(EXAMPLE_VIDEO));
        } finally {
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, null);
        }
    }
}
