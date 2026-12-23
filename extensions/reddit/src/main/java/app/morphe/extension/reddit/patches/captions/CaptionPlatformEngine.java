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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;

import app.morphe.extension.assistant.captions.CaptionEngine;
import app.morphe.extension.shared.Logger;

final class CaptionPlatformEngine implements CaptionEngine {

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Executor mainExecutor = mainHandler::post;

    private SpeechRecognizer recognizer;
    private ParcelFileDescriptor activeReadFd;
    private Listener activeListener;
    private int runSeq;
    private boolean runActive;
    private boolean closed;

    CaptionPlatformEngine(Context context) {
        this.appContext = context.getApplicationContext();
    }

    @Override
    public void checkStatus(String language, StatusCallback callback) {
        mainHandler.post(() -> {
            if (closed) {
                return;
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                callback.onStatus(Availability.UNAVAILABLE);
                return;
            }
            SpeechRecognizer sr = ensureRecognizer();
            if (sr == null) {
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
            } catch (Throwable t) {
                Logger.printDebug(() -> "CaptionPlatformEngine checkStatus failed: " + t);
                callback.onStatus(Availability.UNAVAILABLE);
            }
        });
    }

    @Override
    public void download(String language, DownloadCallback callback) {
        mainHandler.post(() -> {
            if (closed) {
                return;
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                callback.onError();
                return;
            }
            SpeechRecognizer sr = ensureRecognizer();
            if (sr == null) {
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
            } catch (Throwable t) {
                Logger.printDebug(() -> "CaptionPlatformEngine download failed: " + t);
                callback.onError();
            }
        });
    }

    @Override
    public void start(ParcelFileDescriptor audioReadFd, String language, Listener listener) {
        mainHandler.post(() -> {
            if (closed) {
                closeQuietly(audioReadFd);
                return;
            }
            stopInternal();
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                closeQuietly(audioReadFd);
                listener.onError("API 33+ required");
                return;
            }
            SpeechRecognizer sr = ensureRecognizer();
            if (sr == null) {
                closeQuietly(audioReadFd);
                listener.onError("on-device recognizer unavailable");
                return;
            }

            final int runId = ++runSeq;
            runActive = true;
            activeReadFd = audioReadFd;
            activeListener = listener;

            sr.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                }

                @Override
                public void onBeginningOfSpeech() {
                }

                @Override
                public void onRmsChanged(float rmsdB) {
                }

                @Override
                public void onBufferReceived(byte[] buffer) {
                }

                @Override
                public void onEndOfSpeech() {
                }

                @Override
                public void onError(int error) {
                    if (!isActive(runId)) {
                        return;
                    }
                    Listener l = finishRun();
                    if (error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED) {
                        destroyRecognizer();
                    }
                    if (l != null) {
                        l.onError(formatError(error));
                    }
                }

                @Override
                public void onResults(Bundle results) {
                    if (!isActive(runId)) {
                        return;
                    }
                    String text = firstText(results);
                    Listener l = finishRun();
                    if (l != null) {
                        if (!text.isEmpty()) {
                            l.onFinal(text);
                        }
                        l.onDone();
                    }
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    if (!isActive(runId)) {
                        return;
                    }
                    String text = firstText(partialResults);
                    if (!text.isEmpty() && activeListener != null) {
                        activeListener.onPartial(text);
                    }
                }

                @Override
                public void onSegmentResults(Bundle segmentResults) {
                    if (!isActive(runId)) {
                        return;
                    }
                    String text = firstText(segmentResults);
                    if (!text.isEmpty() && activeListener != null) {
                        activeListener.onFinal(text);
                    }
                }

                @Override
                public void onEndOfSegmentedSession() {
                    if (!isActive(runId)) {
                        return;
                    }
                    Listener l = finishRun();
                    if (l != null) {
                        l.onDone();
                    }
                }

                @Override
                public void onEvent(int eventType, Bundle params) {
                }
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
            } catch (Throwable t) {
                Logger.printDebug(() -> "CaptionPlatformEngine startListening failed: " + t);
                if (isActive(runId)) {
                    Listener l = finishRun();
                    if (l != null) {
                        l.onError(safeMessage(t));
                    }
                }
            }
        });
    }

    @Override
    public void stop() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            stopInternal();
        } else {
            mainHandler.post(this::stopInternal);
        }
    }

    @Override
    public void close() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            closeInternal();
        } else {
            mainHandler.post(this::closeInternal);
        }
    }

    private void stopInternal() {
        final boolean wasActive = runActive;
        runSeq++;
        runActive = false;
        activeListener = null;
        if (wasActive && recognizer != null) {
            try {
                recognizer.cancel();
            } catch (Throwable t) {
                Logger.printDebug(() -> "CaptionPlatformEngine cancel failed: " + t);
            }
        }
        closeActiveReadFd();
    }

    private void closeInternal() {
        closed = true;
        stopInternal();
        destroyRecognizer();
    }

    private boolean isActive(int runId) {
        return !closed && runActive && runId == runSeq;
    }

    private Listener finishRun() {
        runSeq++;
        runActive = false;
        Listener listener = activeListener;
        activeListener = null;
        closeActiveReadFd();
        return listener;
    }

    private void closeActiveReadFd() {
        ParcelFileDescriptor fd = activeReadFd;
        activeReadFd = null;
        if (fd != null) {
            closeQuietly(fd);
        }
    }

    private SpeechRecognizer ensureRecognizer() {
        if (recognizer != null) {
            return recognizer;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return null;
        }
        try {
            if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
                return null;
            }
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext);
            return recognizer;
        } catch (Throwable t) {
            Logger.printDebug(() -> "CaptionPlatformEngine create recognizer failed: " + t);
            return null;
        }
    }

    private void destroyRecognizer() {
        SpeechRecognizer sr = recognizer;
        recognizer = null;
        if (sr != null) {
            try {
                sr.destroy();
            } catch (Throwable t) {
                Logger.printDebug(() -> "CaptionPlatformEngine destroy failed: " + t);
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

    private static String firstText(Bundle bundle) {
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

    private static boolean containsLanguage(List<String> languages, String normalizedTarget) {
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

    private static String normalizeLanguage(String language) {
        if (language == null) {
            return "";
        }
        return language.trim().replace('_', '-').toLowerCase(Locale.ROOT);
    }

    private static String formatError(int code) {
        String name;
        switch (code) {
            case SpeechRecognizer.ERROR_AUDIO:
                name = "ERROR_AUDIO";
                break;
            case SpeechRecognizer.ERROR_CLIENT:
                name = "ERROR_CLIENT";
                break;
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                name = "ERROR_INSUFFICIENT_PERMISSIONS";
                break;
            case SpeechRecognizer.ERROR_NETWORK:
                name = "ERROR_NETWORK";
                break;
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                name = "ERROR_NETWORK_TIMEOUT";
                break;
            case SpeechRecognizer.ERROR_NO_MATCH:
                name = "ERROR_NO_MATCH";
                break;
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                name = "ERROR_RECOGNIZER_BUSY";
                break;
            case SpeechRecognizer.ERROR_SERVER:
                name = "ERROR_SERVER";
                break;
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                name = "ERROR_SPEECH_TIMEOUT";
                break;
            case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED:
                name = "ERROR_LANGUAGE_NOT_SUPPORTED";
                break;
            case SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE:
                name = "ERROR_LANGUAGE_UNAVAILABLE";
                break;
            case SpeechRecognizer.ERROR_SERVER_DISCONNECTED:
                name = "ERROR_SERVER_DISCONNECTED";
                break;
            case SpeechRecognizer.ERROR_TOO_MANY_REQUESTS:
                name = "ERROR_TOO_MANY_REQUESTS";
                break;
            case SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT:
                name = "ERROR_CANNOT_CHECK_SUPPORT";
                break;
            default:
                name = "ERROR";
                break;
        }
        return name + " (" + code + ")";
    }

    private static void closeQuietly(ParcelFileDescriptor pfd) {
        try {
            pfd.close();
        } catch (Throwable ignored) {
        }
    }

    private static String safeMessage(Throwable t) {
        String msg = t.getMessage();
        return msg != null && !msg.isEmpty() ? msg : t.getClass().getSimpleName();
    }
}
