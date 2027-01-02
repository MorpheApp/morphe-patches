/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.youtube.patches.captions.CaptionTrackRequest.Track;
import app.morphe.extension.youtube.yandex.YandexTranslationJob.Failure;

public class YandexTranslationJobTest {
    private static Track track(String language, boolean automatic) {
        return new Track("", language, automatic);
    }

    @Test
    public void spokenLanguageIsOfAutomaticCaptions() {
        assertEquals("ko", YandexTranslationJob.spokenLanguage(List.of(track("en", false), track("ko", true))));
        assertEquals("en", YandexTranslationJob.spokenLanguage(List.of(track("en-US", true), track("en", true))));
    }

    @Test
    public void spokenLanguageIsUnknownWithoutOrWithDubbedCaptions() {
        assertEquals("auto", YandexTranslationJob.spokenLanguage(List.of()));
        assertEquals("auto", YandexTranslationJob.spokenLanguage(List.of(track("ru", false))));
        assertEquals("auto", YandexTranslationJob.spokenLanguage(List.of(track("en", true), track("ru", true))));
    }

    @Test
    public void selectedSourceLanguageIsUsedIfTheVideoHasCaptionsInIt() {
        List<Track> mixed = List.of(track("ru", true), track("en-US", false));
        assertEquals("en", YandexTranslationJob.sourceLanguage("en", mixed));
        assertEquals("ru", YandexTranslationJob.sourceLanguage("ru", mixed));
        assertEquals("en", YandexTranslationJob.sourceLanguage("en", List.of(track("en", true), track("ru", true))));
    }

    @Test
    public void spokenLanguageReplacesMissingSourceLanguage() {
        assertEquals("ko", YandexTranslationJob.sourceLanguage("en", List.of(track("ko", true))));
        assertEquals("auto", YandexTranslationJob.sourceLanguage("en", List.of(track("ko", false))));
        assertEquals("auto", YandexTranslationJob.sourceLanguage("en", List.of()));
        assertEquals("auto", YandexTranslationJob.sourceLanguage("auto", List.of()));
        assertEquals("ko", YandexTranslationJob.sourceLanguage("auto", List.of(track("en", false), track("ko", true))));
    }

    @Test
    public void pollsBeforeTheEstimateEnds() {
        assertEquals(15, YandexTranslationJob.pollSeconds(0));
        assertEquals(5, YandexTranslationJob.pollSeconds(2));
        assertEquals(21, YandexTranslationJob.pollSeconds(30));
        assertEquals(45, YandexTranslationJob.pollSeconds(600));
    }

    @Test
    public void recognizesVideoWithoutSpeech() {
        assertEquals(Failure.NO_SPEECH, YandexTranslationJob.failureOf(
                "Не удалось перевести видео — похоже, в нём нет речи"));
        assertEquals(Failure.TRANSLATION, YandexTranslationJob.failureOf(
                "Возникла ошибка при переводе, попробуйте позже"));
    }

    @Test
    public void onlyOriginalAudioIsSent() {
        assertTrue(SourceAudio.isOriginal(""));
        assertTrue(SourceAudio.isOriginal("en-US.4"));
        assertFalse(SourceAudio.isOriginal("id.10"));
        assertFalse(SourceAudio.isOriginal("ru.3"));
    }
}
