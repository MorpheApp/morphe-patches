/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.ModelDownloadListener;
import android.speech.RecognitionListener;
import android.speech.RecognitionSupport;
import android.speech.RecognitionSupportCallback;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;

import app.morphe.extension.assistant.captions.CaptionEngine;
import app.morphe.extension.assistant.captions.CaptionEngines;
import app.morphe.extension.shared.Logger;

/**
 * Uses the speech recognition of Android, which can read sound from a pipe since Android 13.
 */
final class CaptionPlatformEngine implements CaptionEngine {

    private final Context appContext;
    private final Executor mainExecutor = new Handler(Looper.getMainLooper())::post;

    @Nullable
    private SpeechRecognizer recognizer;
    @Nullable
    private ParcelFileDescriptor activeReadFd;
    /**
     * Listener of the active run, or null if the engine is stopped.
     */
    @Nullable
    private Listener activeListener;
    private boolean closed;

    CaptionPlatformEngine(Context context) {
        this.appContext = context.getApplicationContext();
    }

    @Override
    public void checkStatus(String language, StatusCallback callback) {
        SpeechRecognizer sr = ensureRecognizer();
        if (sr == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            callback.onStatus(Availability.UNAVAILABLE);
            return;
        }
        String target = normalizeLanguage(language);
        Intent intent = baseIntent(language);
        try {
            sr.checkRecognitionSupport(intent, mainExecutor, new RecognitionSupportCallback() {
                @Override
                public void onSupportResult(RecognitionSupport support) {
                    if (closed) {
                        return;
                    }
                    if (containsLanguage(support.getInstalledOnDeviceLanguages(), target)) {
                        callback.onStatus(Availability.READY);
                    } else if (containsLanguage(support.getPendingOnDeviceLanguages(), target)) {
                        callback.onStatus(Availability.DOWNLOADING);
                    } else if (containsLanguage(support.getSupportedOnDeviceLanguages(), target)) {
                        callback.onStatus(Availability.NEEDS_DOWNLOAD);
                    } else {
                        callback.onStatus(Availability.UNAVAILABLE);
                    }
                }

                @Override
                public void onError(int error) {
                    if (closed) {
                        return;
                    }
                    callback.onStatus(Availability.UNAVAILABLE);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "checkStatus failure", ex);
            callback.onStatus(Availability.UNAVAILABLE);
        }
    }

    @Override
    public void download(String language, DownloadCallback callback) {
        SpeechRecognizer sr = ensureRecognizer();
        if (sr == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            callback.onError();
            return;
        }
        Intent intent = baseIntent(language);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                sr.triggerModelDownload(intent, mainExecutor, new ModelDownloadListener() {
                    @Override
                    public void onProgress(int completedPercent) {
                    }

                    @Override
                    public void onSuccess() {
                        if (!closed) {
                            callback.onComplete();
                        }
                    }

                    @Override
                    public void onScheduled() {
                    }

                    @Override
                    public void onError(int error) {
                        if (!closed) {
                            callback.onError();
                        }
                    }
                });
            } else {
                sr.triggerModelDownload(intent);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "download failure", ex);
            callback.onError();
        }
    }

    @Override
    public void start(ParcelFileDescriptor audioReadFd, String language, Listener listener) {
        stop();
        SpeechRecognizer sr = ensureRecognizer();
        if (sr == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            CaptionEngines.close(audioReadFd);
            listener.onError(false);
            return;
        }

        activeReadFd = audioReadFd;
        activeListener = listener;

        sr.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onError(int error) {
                if (activeListener != listener) {
                    return;
                }
                Logger.printDebug(() -> "Speech recognition error: " + error);
                finishRun();
                if (error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED) {
                    destroyRecognizer();
                }
                listener.onError(error == SpeechRecognizer.ERROR_NO_MATCH
                        || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT);
            }

            @Override
            public void onResults(Bundle results) {
                if (activeListener != listener) {
                    return;
                }
                finishRun();
                String text = firstText(results);
                if (!text.isEmpty()) {
                    listener.onFinal(text);
                }
                listener.onDone();
            }

            @Override
            public void onPartialResults(Bundle partialResults) {
                String text = firstText(partialResults);
                if (activeListener == listener && !text.isEmpty()) {
                    listener.onPartial(text);
                }
            }

            @Override
            public void onSegmentResults(Bundle segmentResults) {
                String text = firstText(segmentResults);
                if (activeListener == listener && !text.isEmpty()) {
                    listener.onFinal(text);
                }
            }

            @Override
            public void onEndOfSegmentedSession() {
                if (activeListener == listener) {
                    finishRun();
                    listener.onDone();
                }
            }

            @Override public void onReadyForSpeech(Bundle params) {}
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onEvent(int eventType, Bundle params) {}
        });

        Intent intent = baseIntent(language);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, audioReadFd);
        intent.putExtra(
                RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING,
                AudioFormat.ENCODING_PCM_16BIT);
        intent.putExtra(
                RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE,
                PcmConverter.TARGET_SAMPLE_RATE);
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
        intent.putExtra(
                RecognizerIntent.EXTRA_SEGMENTED_SESSION,
                RecognizerIntent.EXTRA_AUDIO_SOURCE);
        intent.putExtra(
                RecognizerIntent.EXTRA_ENABLE_FORMATTING,
                RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY);
        intent.putExtra(RecognizerIntent.EXTRA_HIDE_PARTIAL_TRAILING_PUNCTUATION, true);
        try {
            sr.startListening(intent);
        } catch (Exception ex) {
            Logger.printException(() -> "startListening failure", ex);
            if (activeListener == listener) {
                finishRun();
                listener.onError(false);
            }
        }
    }

    @Override
    public void stop() {
        final boolean wasActive = activeListener != null;
        finishRun();
        if (wasActive && recognizer != null) {
            try {
                recognizer.cancel();
            } catch (Exception ex) {
                Logger.printException(() -> "stop failure", ex);
            }
        }
    }

    @Override
    public void close() {
        closed = true;
        stop();
        destroyRecognizer();
    }

    private void finishRun() {
        activeListener = null;
        CaptionEngines.close(activeReadFd);
        activeReadFd = null;
    }

    @Nullable
    private SpeechRecognizer ensureRecognizer() {
        if (recognizer != null) {
            return recognizer;
        }
        if (closed || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return null;
        }
        try {
            if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
                return null;
            }
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext);
            return recognizer;
        } catch (Exception ex) {
            Logger.printException(() -> "create recognizer failure", ex);
            return null;
        }
    }

    private void destroyRecognizer() {
        SpeechRecognizer sr = recognizer;
        recognizer = null;
        if (sr != null) {
            try {
                sr.destroy();
            } catch (Exception ex) {
                Logger.printException(() -> "destroy failure", ex);
            }
        }
    }

    private static Intent baseIntent(String language) {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, language);
        return intent;
    }

    private static String firstText(@Nullable Bundle bundle) {
        if (bundle == null) {
            return "";
        }
        ArrayList<String> results = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (results == null || results.isEmpty()) {
            return "";
        }
        String first = results.get(0);
        return first != null ? first : "";
    }

    private static boolean containsLanguage(@Nullable List<String> languages, String normalizedTarget) {
        if (languages == null || normalizedTarget.isEmpty()) {
            return false;
        }
        for (String lang : languages) {
            if (normalizeLanguage(lang).equals(normalizedTarget)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeLanguage(@Nullable String language) {
        if (language == null) {
            return "";
        }
        return language.trim().replace('_', '-').toLowerCase(Locale.ROOT);
    }
}
