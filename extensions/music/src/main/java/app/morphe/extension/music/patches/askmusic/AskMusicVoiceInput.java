/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.shared.StringRef.str;

import android.Manifest;
import android.app.Activity;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Speech recognition inside the chat, which shows the words while they are said.
 * Only used on the main thread.
 */
final class AskMusicVoiceInput {

    interface Listener {
        /** Loudness of the voice, about -2 to 10 dB. */
        void onVolume(float rmsDb);

        void onPartialText(String text);

        void onText(String text);

        /** Listening stopped without any text. */
        void onError(@Nullable String message);
    }

    private final Context context;
    @Nullable
    private SpeechRecognizer recognizer;
    @Nullable
    private Listener listener;

    AskMusicVoiceInput(Context context) {
        this.context = context;
    }

    /**
     * @return If a speech recognition service can be used. Can be false while one is installed
     *         if the app cannot see it, such as with the original manifest of a root installation.
     */
    static boolean isAvailable(Context context) {
        try {
            return SpeechRecognizer.isRecognitionAvailable(context);
        } catch (Exception ex) {
            Logger.printException(() -> "isRecognitionAvailable failure", ex);
            return false;
        }
    }

    boolean isListening() {
        return listener != null;
    }

    /**
     * Asks for the microphone permission if needed, and starts listening.
     */
    void start(Listener listener) {
        stop();
        this.listener = listener;
        PermissionFragment.request(context, granted -> {
            if (this.listener != listener) return;
            if (granted) {
                startRecognizer(listener);
            } else {
                finish(str("morphe_music_ask_music_voice_permission"));
            }
        });
    }

    void stop() {
        listener = null;
        release();
    }

    private void startRecognizer(Listener listener) {
        try {
            SpeechRecognizer speech = SpeechRecognizer.createSpeechRecognizer(context);
            recognizer = speech;
            speech.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onRmsChanged(float rmsDb) {
                    if (AskMusicVoiceInput.this.listener == listener) listener.onVolume(rmsDb);
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    String text = bestResult(partialResults);
                    if (AskMusicVoiceInput.this.listener == listener && !text.isEmpty()) {
                        listener.onPartialText(text);
                    }
                }

                @Override
                public void onResults(Bundle results) {
                    if (AskMusicVoiceInput.this.listener != listener) return;
                    String text = bestResult(results);
                    if (text.isEmpty()) {
                        finish(str("morphe_music_ask_music_voice_no_match"));
                    } else {
                        stop();
                        listener.onText(text);
                    }
                }

                @Override
                public void onError(int error) {
                    if (AskMusicVoiceInput.this.listener != listener) return;
                    Logger.printDebug(() -> "Speech recognition error: " + error);
                    finish(switch (error) {
                        case SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                                str("morphe_music_ask_music_voice_no_match");
                        case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                                str("morphe_music_ask_music_voice_permission");
                        default -> str("morphe_music_ask_music_voice_unavailable");
                    });
                }

                @Override public void onReadyForSpeech(Bundle params) {}
                @Override public void onBeginningOfSpeech() {}
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onEvent(int eventType, Bundle params) {}
            });

            speech.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.getPackageName())
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1));
        } catch (Exception ex) {
            Logger.printException(() -> "startRecognizer failure", ex);
            finish(str("morphe_music_ask_music_voice_unavailable"));
        }
    }

    private void finish(@Nullable String message) {
        Listener current = listener;
        stop();
        if (current != null) current.onError(message);
    }

    private void release() {
        SpeechRecognizer speech = recognizer;
        if (speech == null) return;
        recognizer = null;
        try {
            speech.destroy();
        } catch (Exception ex) {
            Logger.printException(() -> "Could not release the speech recognizer", ex);
        }
    }

    private static String bestResult(@Nullable Bundle bundle) {
        if (bundle == null) return "";
        ArrayList<String> matches = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (matches == null || matches.isEmpty() || matches.get(0) == null) return "";
        return matches.get(0).trim();
    }

    /**
     * Asks for the microphone permission from code that has no activity of its own.
     */
    @SuppressWarnings("deprecation")
    public static final class PermissionFragment extends Fragment {
        private static final String TAG = "MorpheAskMusicVoicePermission";
        private static final int REQUEST_CODE = 0x4D56;

        @Nullable
        private Consumer<Boolean> callback;

        /**
         * The system recreates the fragment with this constructor, without the callback.
         */
        public PermissionFragment() {
        }

        static void request(Context context, Consumer<Boolean> callback) {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                callback.accept(true);
                return;
            }

            Activity activity = context instanceof Activity a ? a : Utils.getActivity();
            if (activity == null || activity.isFinishing()) {
                callback.accept(false);
                return;
            }
            PermissionFragment fragment = new PermissionFragment();
            fragment.callback = callback;
            activity.getFragmentManager().beginTransaction().add(fragment, TAG).commitAllowingStateLoss();
        }

        @Override
        public void onCreate(@Nullable Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            if (callback == null) {
                removeSelf();
                return;
            }
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_CODE);
        }

        @Override
        public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
            if (requestCode != REQUEST_CODE) return;
            Consumer<Boolean> result = callback;
            callback = null;
            removeSelf();
            if (result != null) {
                result.accept(grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED);
            }
        }

        private void removeSelf() {
            FragmentManager manager = getFragmentManager();
            if (manager != null) manager.beginTransaction().remove(this).commitAllowingStateLoss();
        }
    }
}
