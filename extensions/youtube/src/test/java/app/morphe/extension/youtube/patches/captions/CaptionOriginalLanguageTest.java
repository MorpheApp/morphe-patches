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
        @Override public Object patch_getCaptionCatalogIdentity() { return this; }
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
        var translation = new UploadedCaptionTracksTest.Track("en", "ta.de.en", german.url() + "&tlang=en");
        assertEquals("en", CaptionOriginalLanguage.speechRecognitionLanguage(VIDEO, List.of(english)));
        assertNull(CaptionOriginalLanguage.speechRecognitionLanguage(VIDEO, List.of()));
        assertNull(CaptionOriginalLanguage.speechRecognitionLanguage(VIDEO, List.of(otherVideo)));
        assertNull(CaptionOriginalLanguage.speechRecognitionLanguage(VIDEO, List.of(english, german)));
        assertNull(CaptionOriginalLanguage.speechRecognitionLanguage(VIDEO, List.of(translation)));
        assertNull(CaptionOriginalLanguage.speechRecognitionLanguage(null, List.of(english)));
    }
}
