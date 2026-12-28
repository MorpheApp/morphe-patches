/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.voiceovertranslation;

import android.os.SystemClock;

import app.morphe.extension.youtube.patches.PlayerVolumePatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Lowers the original audio of the video while any of the voices speaks.
 * Must be used on the main thread.
 */
final class OriginalAudioDucker {

    /**
     * Longer than the pauses between sentences, where the original audio would be heard for a moment.
     * Short enough that a video whose voice does not respond is not left silent.
     */
    private static final long MAX_SILENCE_MILLISECONDS = 1_500;

    private static long lastSpeechTime;

    private OriginalAudioDucker() {
    }

    static void onSpeech() {
        restartSilence();
        PlayerVolumePatch.setDuckMultiplier(Settings.VOT_ORIGINAL_AUDIO_VOLUME.get() / 100f);
    }

    /**
     * Must be called repeatedly while the video plays and no voice speaks.
     */
    static void onSilence() {
        // The track of Yandex can be silent while a text-to-speech voice speaks instead of it.
        if (TTSEngine.INSTANCE.isSpeaking()) {
            restartSilence();
        } else if (SystemClock.elapsedRealtime() - lastSpeechTime > MAX_SILENCE_MILLISECONDS) {
            restore();
        }
    }

    /**
     * Counts the silence from now, such as when a sentence ends or after the video was paused.
     */
    static void restartSilence() {
        lastSpeechTime = SystemClock.elapsedRealtime();
    }

    static void restore() {
        PlayerVolumePatch.clearDuckMultiplier();
    }
}
