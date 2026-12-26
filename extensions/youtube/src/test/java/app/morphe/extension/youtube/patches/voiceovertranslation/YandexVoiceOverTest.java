/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.voiceovertranslation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.morphe.extension.youtube.yandex.YandexTranslationJob.Step;

public class YandexVoiceOverTest {
    @Test
    public void progressOnlyGrows() {
        final float[] progress = {
                YandexVoiceOver.progressOf(Step.CHECKING, 0, 0, 0, 0),
                YandexVoiceOver.progressOf(Step.DOWNLOADING, 0, 0, 0, 0),
                YandexVoiceOver.progressOf(Step.DOWNLOADING, 50, 100, 0, 0),
                YandexVoiceOver.progressOf(Step.UPLOADING, 0, 2, 0, 0),
                YandexVoiceOver.progressOf(Step.UPLOADING, 1, 2, 0, 0),
                YandexVoiceOver.progressOf(Step.TRANSLATING, 0, 0, 0, 0),
                YandexVoiceOver.progressOf(Step.TRANSLATING, 0, 0, 30_000, 15_000),
                YandexVoiceOver.progressOf(Step.TRANSLATING, 0, 0, 30_000, -5_000),
        };
        for (int i = 1; i < progress.length; i++) {
            assertTrue("Step " + i, progress[i] >= progress[i - 1]);
        }
        assertEquals(0.95f, progress[progress.length - 1], 0.001f);
    }
}
