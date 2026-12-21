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
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility.OFF;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility.ON;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility.UNSET;
import static app.morphe.extension.youtube.patches.captions.KnownCaptionLanguages.confirmedTrack;
import static app.morphe.extension.youtube.patches.captions.KnownCaptionLanguages.matches;
import static app.morphe.extension.youtube.patches.captions.KnownCaptionLanguages.selectionNonce;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.CaptionTrackInterface;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.SubtitleManagerInterface;

public class KnownCaptionLanguagesTest {
    private record AudioModel(int itag, String tags, long modified, String track)
            implements KnownCaptionLanguages.AudioModel {
        @Override public String patch_captionAudioTrackId() { return track; }
    }

    @Test
    public void sabrOnlyAcceptsAnExactAndUnambiguousCatalogMatch() {
        KnownCaptionLanguages.SabrAudioFormat format = candidate -> candidate instanceof AudioModel model
                && model.itag == 140 && model.tags.equals("track") && model.modified == 25;
        var older = new AudioModel(140, "track", 24, "tr.4");
        var wrong = new AudioModel(140, "other", 25, "tr.4");
        var dub = new AudioModel(140, "track", 25, "en-US.10");
        var conflict = new AudioModel(140, "track", 25, "tr.4");
        var unlabelled = new AudioModel(140, "track", 25, "");
        assertNull(KnownCaptionLanguages.resolveSabrAudioTrack(format, null));
        assertNull(KnownCaptionLanguages.resolveSabrAudioTrack(format, List.of(older, wrong)));
        assertEquals("en-us.10", KnownCaptionLanguages.resolveSabrAudioTrack(format, List.of(older, dub)));
        assertNull(KnownCaptionLanguages.resolveSabrAudioTrack(format, List.of(dub, conflict)));
        assertNull(KnownCaptionLanguages.resolveSabrAudioTrack(format, List.of(unlabelled, dub)));
        assertEquals("", KnownCaptionLanguages.resolveSabrAudioTrack(format, List.of(unlabelled)));
    }

    @Test
    public void onlyAudioAcceptedForThisVideoCanSuppressCaptions() {
        var english = new KnownCaptionLanguages.Audio("cpn", "video", "en.4");
        var turkish = new KnownCaptionLanguages.Audio("cpn", "video", "tr.3");
        var nextVideo = new KnownCaptionLanguages.Audio("cpn", "next", "tr.3");
        assertSame(turkish, confirmedTrack(null, turkish, turkish));
        assertNull(confirmedTrack(null, turkish, english));
        assertNull(confirmedTrack(turkish, turkish, nextVideo));
        assertNull(confirmedTrack(turkish, nextVideo, null));
        assertTrue(matches(turkish, "cpn", "video", "en,tr", null));
        assertFalse(matches(turkish, "cpn", "next", "tr", null));
        assertFalse(matches(turkish, "cpn", "video", "", null));
    }

    @Test
    public void changingFormatDoesNotAffectCcUntilTheNewAudioIsAccepted() {
        var original = new KnownCaptionLanguages.Audio("cpn", "video", "en.4");
        var dub = new KnownCaptionLanguages.Audio("cpn", "video", "tr.3");
        assertSame(original, confirmedTrack(original, dub, original));
        assertSame(dub, confirmedTrack(original, dub, dub));
        assertNull(confirmedTrack(original, original, dub));
        assertSame(dub, confirmedTrack(null, dub, dub));
    }

    @Test
    public void lateAudioFromTheSameVideoCannotHideCaptionsInAReopenedSession() {
        String video = "L0ViytO-560";
        var old = new KnownCaptionLanguages.Audio("old", video, "en.4");
        var reopened = new KnownCaptionLanguages.Audio("new", video, "en.4");
        assertEquals("new", selectionNonce("new", "new"));
        assertNull(selectionNonce("old", "new"));
        assertNull(selectionNonce(null, "new"));
        assertNull(selectionNonce("", ""));
        assertNull(confirmedTrack(null, reopened, old));
        assertFalse(matches(old, "new", video, "en", null));
        assertTrue(matches(reopened, "new", video, "en", null));
    }

    @Test
    public void usesConservativeLanguageAndTrackIdentity() {
        assertEquals("pt-br.3", KnownCaptionLanguages.canonicalTrackId("pt_BR.3"));
        assertNull(KnownCaptionLanguages.canonicalTrackId("und.4"));
        assertNull(KnownCaptionLanguages.canonicalTrackId("en"));
        assertNull(KnownCaptionLanguages.canonicalTrackId("en.auto"));
        assertTrue(matches(new KnownCaptionLanguages.Audio("cpn", "video", "pt-br.3"), "cpn", "video", "pt", null));
        assertFalse(matches(new KnownCaptionLanguages.Audio("cpn", "video", "pt-br.3"), "cpn", "video", "pt-PT", null));
        assertFalse(matches(new KnownCaptionLanguages.Audio("cpn", "video", "zh-hans.3"), "cpn", "video", "zh-Hant", null));
    }

    @Test
    public void knownAudioMatchesCanonicalAliasesAndScriptWithoutConfusingRegions() {
        for (String[] pair : new String[][]{{"iw-IL.3", "he"}, {"in-ID.4", "id"}, {"ji.4", "yi"}}) {
            String id = KnownCaptionLanguages.observedTrackId(pair[0]);
            assertEquals(pair[0].toLowerCase(java.util.Locale.ROOT), id);
            assertTrue(matches(new KnownCaptionLanguages.Audio("cpn", "video", id), "cpn", "video", pair[1], null));
        }
        assertNull(KnownCaptionLanguages.observedTrackId("iw-IL-!.3"));
        assertNull(KnownCaptionLanguages.observedTrackId("iw-IL.3x"));
        assertNull(confirmedTrack(null, new KnownCaptionLanguages.Audio("cpn", "video", "iw-il.3"),
                new KnownCaptionLanguages.Audio("cpn", "video", "he-il.3")));
        assertTrue(matches(new KnownCaptionLanguages.Audio("cpn", "video", "zh-tw.3"),
                "cpn", "video", "zh-Hant", null));
        assertFalse(matches(new KnownCaptionLanguages.Audio("cpn", "video", "zh-cn.3"),
                "cpn", "video", "zh-Hant", null));
        assertFalse(matches(new KnownCaptionLanguages.Audio("cpn", "video", "zh-hk.3"),
                "cpn", "video", "zh-TW", null));
        assertFalse(matches(new KnownCaptionLanguages.Audio("old", "video", "zh-tw.3"),
                "cpn", "video", "zh-Hant", null));
    }

    @Test
    public void aSingleUnlabelledAudioNeedsBothPlaybackAndAssociatedAsrEvidence() {
        String video = "hqWq4s3CDSg";
        var unlabelledFormat = new KnownCaptionLanguages.Audio("cpn", video, KnownCaptionLanguages.observedTrackId(null));
        var unlabelledOutput = new KnownCaptionLanguages.Audio("cpn", video, KnownCaptionLanguages.observedTrackId(""));
        var malformed = new KnownCaptionLanguages.Audio("cpn", video, KnownCaptionLanguages.observedTrackId("tr"));
        var labelled = new KnownCaptionLanguages.Audio("cpn", video, "en.4");

        assertNull(confirmedTrack(null, unlabelledFormat, malformed));
        assertNull(confirmedTrack(null, unlabelledFormat, labelled));
        assertNull(confirmedTrack(null, labelled, unlabelledOutput));
        var confirmed = confirmedTrack(null, unlabelledFormat, unlabelledOutput);
        assertSame(unlabelledOutput, confirmed);
        var turkish = new UploadedCaptionTracksTest.Track("tr", "a.tr",
                "https://www.youtube.com/api/timedtext?v=" + video + "&lang=tr&kind=asr");
        var translation = new UploadedCaptionTracksTest.Track("tr", "a.en",
                "https://www.youtube.com/api/timedtext?v=" + video + "&lang=en&kind=asr&tlang=tr");
        var uploaded = new UploadedCaptionTracksTest.Track("tr", ".tr",
                "https://www.youtube.com/api/timedtext?v=" + video + "&lang=tr");
        var english = new UploadedCaptionTracksTest.Track("en", "a.en",
                "https://www.youtube.com/api/timedtext?v=" + video + "&lang=en&kind=asr");
        var singleAudio = new CaptionManager(true, List.of(turkish));
        try {
            assertFalse(matches(confirmed, "cpn", video, "tr", singleAudio));
            CaptionOriginalLanguage.Catalog.record(video, new CaptionOriginalLanguage.Resolution(
                    null, CaptionOriginalLanguage.Evidence.NO_TRACK_IDS));
            assertFalse(matches(null, "cpn", video, "tr", singleAudio));
            assertFalse(matches(confirmed, "cpn", video, "en", singleAudio));
            assertTrue(matches(confirmed, "cpn", video, "tr", singleAudio));
            assertFalse(matches(labelled, "cpn", video, "tr", singleAudio));
            assertFalse(matches(confirmed, "cpn", video, "tr", new CaptionManager(false, List.of(turkish))));
            assertFalse(matches(confirmed, "cpn", video, "tr", new CaptionManager(true, List.of(turkish, english))));
            assertFalse(matches(confirmed, "cpn", video, "tr", new CaptionManager(true, List.of(translation, uploaded))));
            CaptionOriginalLanguage.Catalog.record(video, new CaptionOriginalLanguage.Resolution(
                    null, CaptionOriginalLanguage.Evidence.AUTO_DUB_FLAG));
            assertFalse(matches(confirmed, "cpn", video, "tr", singleAudio));
        } finally {
            CaptionOriginalLanguage.Catalog.record(video, null);
        }
    }

    private record CaptionManager(boolean singleAudio, List<CaptionTrackInterface> tracks)
            implements SubtitleManagerInterface {
        @Override public boolean patch_hasSingleUnlabelledCaptionAudio() { return singleAudio; }
        @Override public List<CaptionTrackInterface> patch_getDirectCaptionTracks() { return tracks; }
        @Override public List<CaptionTrackInterface> patch_getAllCaptionTracks() { return tracks; }
        @Override public List<CaptionTrackInterface> patch_getAutoTranslateCaptionTracks() { return List.of(); }
        @Override public CaptionTrackInterface patch_getCaptionTranslationSource() { return null; }
        @Override public CaptionTrackInterface patch_getCurrentAudioCaptionSource() { return null; }
    }

    @Test
    public void honorsNativeForcedVisibilityAndManualCcEvenOnDubChanges() {
        assertTrue(KnownCaptionLanguages.eligible(false, false, 2, UNSET));
        assertTrue(KnownCaptionLanguages.eligible(false, false, 0, UNSET));
        assertFalse(KnownCaptionLanguages.eligible(false, false, 1, UNSET));
        assertFalse(KnownCaptionLanguages.eligible(false, false, 5, UNSET));
        assertFalse(KnownCaptionLanguages.eligible(false, false, 2, ON));
        assertFalse(KnownCaptionLanguages.eligible(false, false, 2, OFF));
        assertFalse(KnownCaptionLanguages.eligible(true, false, 2, UNSET));
        assertFalse(KnownCaptionLanguages.eligible(false, true, 2, UNSET));
    }

    @Test
    public void confirmedSabrAudioDrivesTheTurkishEnglishTurkishDecision() {
        var turkish = new AudioModel(140, "turkish", 25, "tr.4");
        var english = new AudioModel(140, "english", 26, "en.0");
        var catalog = List.of(turkish, english);
        var trFormat = dubAudio("tr.4");
        var enFormat = dubAudio("en.0");

        assertFalse(disabledForDub(confirmedTrack(null, trFormat, null), UNSET, 2, false));
        var confirmed = confirmedTrack(null, trFormat, acceptedAudio(turkish, catalog));
        assertEquals(trFormat, confirmed);
        assertTrue(disabledForDub(confirmed, UNSET, 2, false));

        confirmed = confirmedTrack(confirmed, enFormat, acceptedAudio(turkish, catalog));
        assertEquals(trFormat, confirmed); // The new format arrived before the English write.
        assertTrue(disabledForDub(confirmed, UNSET, 2, false));
        var written = acceptedAudio(english, catalog);
        confirmed = confirmedTrack(confirmed, enFormat, written);
        assertEquals(enFormat, confirmed);
        assertFalse(disabledForDub(confirmed, UNSET, 2, false));

        written = acceptedAudio(turkish, catalog); // The Turkish write arrives first on the way back.
        confirmed = confirmedTrack(confirmed, enFormat, written);
        assertNull(confirmed);
        assertFalse(disabledForDub(confirmed, UNSET, 2, false));
        confirmed = confirmedTrack(confirmed, trFormat, written);
        assertEquals(trFormat, confirmed);
        assertTrue(disabledForDub(confirmed, UNSET, 2, false));

        var conflict = new AudioModel(140, "turkish", 25, "en.0");
        var unresolved = acceptedAudio(turkish, List.of(turkish, conflict));
        assertNull(unresolved.track());
        confirmed = confirmedTrack(confirmed, trFormat, unresolved);
        assertNull(confirmed);
        assertFalse(disabledForDub(confirmed, UNSET, 2, false));
        assertTrue(disabledForDub(confirmed, UNSET, 2, true)); // Unknown preserves the native baseline.
    }

    @Test
    public void manualChoicePreventsAnAudioChangeFromUndoingIt() {
        var turkish = dubAudio("tr.4");
        var english = dubAudio("en.0");
        KnownCaptionLanguages.Audio confirmed = null;
        for (var selected : List.of(turkish, english, turkish)) {
            confirmed = confirmedTrack(confirmed, selected, selected);
            assertEquals(selected, confirmed);
            assertEquals(selected == turkish, disabledForDub(confirmed, UNSET, 2, false));
            assertFalse(disabledForDub(confirmed, ON, 2, true));
            assertTrue(disabledForDub(confirmed, OFF, 2, false));
        }
        assertFalse(disabledForDub(confirmed, OFF, 1, false)); // CC button turns it on.
        assertTrue(disabledForDub(confirmed, ON, 1, true)); // CC button turns it off.
        assertFalse(disabledForDub(new KnownCaptionLanguages.Audio("old", confirmed.video(), "tr.4"),
                UNSET, 2, false));
    }

    private static KnownCaptionLanguages.Audio dubAudio(String track) {
        return new KnownCaptionLanguages.Audio("current", "L0ViytO-560", track);
    }

    private static KnownCaptionLanguages.Audio acceptedAudio(AudioModel written, List<AudioModel> catalog) {
        return dubAudio(KnownCaptionLanguages.resolveSabrAudioTrack(
                candidate -> candidate instanceof AudioModel model && model.itag == written.itag
                        && model.tags.equals(written.tags) && model.modified == written.modified, catalog));
    }

    private static boolean disabledForDub(KnownCaptionLanguages.Audio audio,
            CaptionVisibility.ManualVisibility memory, int reason, boolean nativeDisabled) {
        boolean baseline = memory.disableCaptionsForReason(
                CaptionVisibility.AutoCaptionsStyle.DEFAULT, nativeDisabled, reason == 2, reason);
        return KnownCaptionLanguages.eligible(baseline, false, reason, memory)
                ? matches(audio, "current", "L0ViytO-560", "tr", null) : baseline;
    }
}
