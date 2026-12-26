/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.voiceovertranslation;

import static app.morphe.extension.shared.StringRef.str;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.PlayerVolumePatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.VideoState;
import app.morphe.extension.youtube.yandex.TranslatedTrack;
import app.morphe.extension.youtube.yandex.YandexTranslationJob;
import app.morphe.extension.youtube.yandex.YandexTranslationJob.Failure;
import app.morphe.extension.youtube.yandex.YandexTranslationJob.Step;
import app.morphe.extension.youtube.yandex.YandexVoice;

/**
 * Speaks a video with a voice of Yandex, whose translation is one track of the whole video.
 * The text-to-speech voices speak until the track is ready, or if there is none.
 * Must be used on the main thread.
 */
final class YandexVoiceOver {

    enum Phase {
        OFF,
        WORKING,
        /**
         * Only the beginning of the video is translated yet.
         */
        PARTLY_READY,
        READY,
        FAILED,
    }

    private static final long TICK_MILLISECONDS = 150;
    private static final long STANDSTILL_MILLISECONDS = 600;
    private static final long MAX_SENTENCE_MILLISECONDS = 8_000;
    /**
     * The length of a video that starts in the background can stay unknown.
     */
    private static final long MAX_WAIT_FOR_LENGTH_MILLISECONDS = 5_000;
    private static final int MAX_TRACK_ERRORS = 3;

    private static String videoId = "";
    @Nullable
    private static Runnable textToSpeech;
    private static boolean textToSpeechStarted;
    private static long openTime;
    @Nullable
    private static YandexTranslationJob job;

    @Nullable
    private static TrackPlayer currentPlayer;
    @Nullable
    private static TrackPlayer nextPlayer;
    private static boolean nextPrepared;
    private static long nextPreparedTime;
    /**
     * Plays until the player that replaced it is heard.
     */
    @Nullable
    private static TrackPlayer replacedPlayer;
    private static int trackErrors;

    private static boolean ticking;
    private static long lastVideoTimeMs;
    private static long lastMoveTime;

    private static Phase phase = Phase.OFF;
    /**
     * If the user turned the voice off. The track is kept until the video changes.
     */
    private static boolean suspended;
    private static Step step = Step.CHECKING;
    private static long stepDone;
    private static long stepTotal;
    private static long estimateMs;
    private static long estimateEndTime;
    @Nullable
    private static Failure failure;
    private static YandexVoice trackVoice = YandexVoice.OFF;
    private static boolean signInRequested;

    private YandexVoiceOver() {
    }

    /**
     * @return The selected voice, or the regular voice if the live voice does not speak the language.
     */
    static YandexVoice resolveVoice() {
        String language = VoiceCatalog.getIso639(VoiceOverTranslationPatch.resolveTargetLang());
        YandexVoice voice = Settings.VOT_YANDEX_VOICE.get();
        if (voice == YandexVoice.LIVE && !voice.speaks(language)) {
            voice = YandexVoice.REGULAR;
        }
        return voice.speaks(language) ? voice : YandexVoice.OFF;
    }

    static boolean isSelected() {
        return resolveVoice() != YandexVoice.OFF;
    }

    static void open(String newVideoId, Runnable startTextToSpeech) {
        close();
        videoId = newVideoId;
        textToSpeech = startTextToSpeech;
        textToSpeechStarted = false;
        openTime = SystemClock.elapsedRealtime();
        trackErrors = 0;
        setStep(Step.CHECKING, 0, 0);
    }

    static void close() {
        Utils.verifyOnMainThread();
        if (phase == Phase.OFF) {
            return;
        }
        cancelJob();
        final boolean wasPlaying = currentPlayer != null;
        releasePlayers();
        videoId = "";
        textToSpeech = null;
        failure = null;
        phase = Phase.OFF;
        suspended = false;
        if (wasPlaying) {
            PlayerVolumePatch.clearDuckMultiplier();
        }
        VoiceOverTranslationPatch.notifyStateChanged();
    }

    /**
     * Keeps a translation that is ready, so it can speak again at once.
     */
    static void suspend() {
        if (phase != Phase.READY && phase != Phase.PARTLY_READY) {
            close();
            return;
        }
        suspended = true;
        for (TrackPlayer player : new TrackPlayer[]{currentPlayer, replacedPlayer}) {
            if (player != null) {
                player.pause();
            }
        }
        PlayerVolumePatch.clearDuckMultiplier();
        VoiceOverTranslationPatch.notifyStateChanged();
    }

    /**
     * @return If a translation of the video was kept by {@link #suspend()}.
     */
    static boolean resume(String currentVideoId) {
        if (!suspended || !videoId.equals(currentVideoId)) {
            return false;
        }
        suspended = false;
        if (phase == Phase.PARTLY_READY) {
            startTextToSpeech();
        }
        startTicking();
        VoiceOverTranslationPatch.notifyStateChanged();
        return true;
    }

    static void retry() {
        if (phase == Phase.FAILED) {
            trackErrors = 0;
            startJob();
        }
    }

    /**
     * @return If the text-to-speech voices must be silent at this time of the video.
     */
    static boolean onVideoTime(long timeMs) {
        if (phase == Phase.OFF) {
            return false;
        }
        if (phase == Phase.WORKING && job == null) {
            if (VideoInformation.isLiveStream()) {
                startTextToSpeech();
                close();
                return false;
            }
            if (VideoInformation.getVideoLength() > 0 && VideoInformation.getVideoId().equals(videoId)) {
                startJob();
            } else if (SystemClock.elapsedRealtime() - openTime > MAX_WAIT_FOR_LENGTH_MILLISECONDS) {
                startTextToSpeech();
            }
        }
        return (currentPlayer != null && currentPlayer.covers(timeMs))
                // The last sentence ends, and no other one starts.
                || (nextPrepared && nextPlayer != null && nextPlayer.covers(timeMs));
    }

    static void onVideoSeeked() {
        if (currentPlayer != null) {
            currentPlayer.pause();
        }
    }

    static void updateVolume() {
        final float volume = getVolume();
        for (TrackPlayer player : new TrackPlayer[]{currentPlayer, nextPlayer, replacedPlayer}) {
            if (player != null) {
                player.setVolume(volume);
            }
        }
    }

    private static float getVolume() {
        return Settings.VOT_TRANSLATION_VOLUME.get() / 100f;
    }

    private static void startJob() {
        cancelJob();
        failure = null;
        setStep(Step.CHECKING, 0, 0);

        job = new YandexTranslationJob(videoId, VideoInformation.getVideoLength(), VideoInformation.getVideoTitle(),
                VoiceCatalog.getIso639(VoiceOverTranslationPatch.resolveTargetLang()), resolveVoice(),
                new YandexTranslationJob.Listener() {
                    @Override
                    public void onStep(Step newStep, long done, long total) {
                        if (newStep != Step.CHECKING) {
                            startTextToSpeech();
                        }
                        setStep(newStep, done, total);
                    }

                    @Override
                    public void onTrack(TranslatedTrack track, YandexVoice voice) {
                        trackVoice = voice;
                        prepare(track);
                    }

                    @Override
                    public void onSignInRequired() {
                        if (!signInRequested) {
                            signInRequested = true;
                            Utils.showSnackbarLong(str("morphe_vot_yandex_sign_in_again"));
                        }
                    }

                    @Override
                    public void onFailure(Failure newFailure) {
                        fail(newFailure);
                    }
                });
        job.start();
    }

    private static void cancelJob() {
        if (job != null) {
            job.cancel();
            job = null;
        }
    }

    private static void startTextToSpeech() {
        if (!suspended && !textToSpeechStarted && textToSpeech != null) {
            textToSpeechStarted = true;
            textToSpeech.run();
        }
    }

    private static void fail(Failure newFailure) {
        if (suspended) {
            close();
            return;
        }
        failure = newFailure;
        phase = Phase.FAILED;
        if (newFailure != Failure.SAME_LANGUAGE) {
            startTextToSpeech();
            Utils.showSnackbarLong(getFailureText(newFailure));
        }
        VoiceOverTranslationPatch.notifyStateChanged();
    }

    private static void setStep(Step newStep, long done, long total) {
        final long now = SystemClock.elapsedRealtime();
        if (newStep == Step.TRANSLATING) {
            if (step != Step.TRANSLATING) {
                estimateMs = 0;
            }
            if (done > 0) {
                estimateEndTime = now + done * 1000;
                // The estimate shrinks with each answer, and the progress must not go back.
                estimateMs = Math.max(estimateMs, done * 1000);
            }
        }
        step = newStep;
        stepDone = done;
        stepTotal = total;
        final boolean changed = phase != Phase.WORKING;
        if (phase != Phase.PARTLY_READY) {
            phase = Phase.WORKING;
        }
        if (changed) {
            VoiceOverTranslationPatch.notifyStateChanged();
        }
    }

    private static void prepare(TranslatedTrack track) {
        if (nextPlayer != null) {
            nextPlayer.release();
        }
        nextPrepared = false;
        phase = track.isComplete() ? Phase.READY : Phase.PARTLY_READY;
        if (!track.isComplete()) {
            // Speaks after the end of the track, until the rest is ready.
            startTextToSpeech();
        }
        try {
            nextPlayer = new TrackPlayer(track, getVolume(), new TrackPlayer.Listener() {
                @Override
                public void onPrepared(TrackPlayer player) {
                    if (player == nextPlayer) {
                        nextPrepared = true;
                        nextPreparedTime = SystemClock.elapsedRealtime();
                        startTicking();
                    }
                }

                @Override
                public void onError(TrackPlayer player) {
                    onTrackError(player);
                }
            });
        } catch (RuntimeException ex) {
            Logger.printInfo(() -> "Could not create the track player", ex);
            fail(Failure.TRANSLATION);
        }
        VoiceOverTranslationPatch.notifyStateChanged();
    }

    private static void onTrackError(TrackPlayer player) {
        if (player == replacedPlayer) {
            replacedPlayer = null;
            return;
        }
        if (player != currentPlayer && player != nextPlayer) {
            return;
        }
        if (suspended) {
            close();
            return;
        }
        releasePlayers();
        PlayerVolumePatch.clearDuckMultiplier();
        if (++trackErrors == MAX_TRACK_ERRORS) {
            cancelJob();
            fail(Failure.CONNECTION);
        } else {
            startJob();
        }
    }

    private static void releasePlayers() {
        for (TrackPlayer player : new TrackPlayer[]{currentPlayer, nextPlayer, replacedPlayer}) {
            if (player != null) {
                player.release();
            }
        }
        currentPlayer = null;
        nextPlayer = null;
        replacedPlayer = null;
        nextPrepared = false;
    }

    private static void startTicking() {
        if (!ticking) {
            ticking = true;
            lastVideoTimeMs = VideoInformation.getVideoTime();
            lastMoveTime = 0;
            Utils.runOnMainThreadDelayed(YandexVoiceOver::tick, TICK_MILLISECONDS);
        }
    }

    /**
     * The app reports the time of the video too seldom to follow it, and does not report every pause.
     */
    private static void tick() {
        if (suspended || (currentPlayer == null && nextPlayer == null)) {
            ticking = false;
            return;
        }
        Utils.runOnMainThreadDelayed(YandexVoiceOver::tick, TICK_MILLISECONDS);

        final long now = SystemClock.elapsedRealtime();
        final long timeMs = VideoInformation.getVideoTime();
        final boolean moved = timeMs != lastVideoTimeMs;
        lastVideoTimeMs = timeMs;
        if (moved) {
            lastMoveTime = now;
        }
        // The state is not updated in the background, so a video whose time moves is not paused.
        VideoState state = VideoState.getCurrent();
        final boolean stopped = state == VideoState.PAUSED || state == VideoState.ENDED;
        final boolean playing = timeMs >= 0
                && now - lastMoveTime < (stopped ? 2 * TICK_MILLISECONDS : STANDSTILL_MILLISECONDS);

        if (playing && nextPrepared && nextPlayer.covers(timeMs) && !isSentenceSpoken(now)) {
            useNextPlayer();
        }
        TrackPlayer player = currentPlayer;
        if (player == null) {
            return;
        }
        if (!playing) {
            player.pause();
            if (replacedPlayer != null) {
                replacedPlayer.pause();
            }
        } else if (moved) {
            player.follow(timeMs, VideoInformation.getPlaybackSpeed());
        }

        if (player.isPlaying()) {
            if (replacedPlayer != null) {
                replacedPlayer.release();
                replacedPlayer = null;
            }
            duckVideo();
        } else if (!playing || !player.covers(timeMs)) {
            if (!TTSEngine.INSTANCE.isSpeaking()) {
                PlayerVolumePatch.clearDuckMultiplier();
            }
        }
    }

    private static void duckVideo() {
        PlayerVolumePatch.setDuckMultiplier(Settings.VOT_ORIGINAL_AUDIO_VOLUME.get() / 100f);
    }

    private static boolean isSentenceSpoken(long now) {
        return currentPlayer == null && TTSEngine.INSTANCE.isSpeaking()
                && now - nextPreparedTime < MAX_SENTENCE_MILLISECONDS;
    }

    private static void useNextPlayer() {
        if (currentPlayer == null) {
            VoiceOverTranslationPatch.interruptSpeech();
        }
        replacedPlayer = currentPlayer;
        currentPlayer = nextPlayer;
        nextPlayer = null;
        nextPrepared = false;
        if (currentPlayer.getTrack().isComplete()) {
            // Started again if the track fails.
            textToSpeechStarted = false;
            VoiceOverTranslationPatch.releaseTextToSpeech();
        }
        // Stopping the text-to-speech voice restored the volume.
        duckVideo();
        VoiceOverTranslationPatch.notifyStateChanged();
    }

    static Phase getPhase() {
        return suspended ? Phase.OFF : phase;
    }

    static boolean isUsed() {
        return currentPlayer != null && !suspended;
    }

    static float getProgress() {
        return switch (phase) {
            case OFF, FAILED -> 0;
            case READY -> 1;
            case PARTLY_READY -> 0.95f;
            case WORKING -> progressOf(step, stepDone, stepTotal, estimateMs,
                    estimateEndTime - SystemClock.elapsedRealtime());
        };
    }

    /**
     * The server takes about as long as all steps before it.
     */
    static float progressOf(Step step, long done, long total, long estimateMs, long remainingMs) {
        final float part = total > 0 ? Math.min(1, done / (float) total) : 0;
        return switch (step) {
            case CHECKING -> 0.03f;
            case DOWNLOADING -> 0.05f + 0.2f * part;
            case UPLOADING -> 0.25f + 0.25f * part;
            case TRANSLATING -> estimateMs <= 0
                    ? 0.5f
                    : 0.5f + 0.45f * Math.max(0, Math.min(1, 1 - remainingMs / (float) estimateMs));
        };
    }

    static String getTitle() {
        return switch (phase) {
            case OFF -> "";
            case READY -> str("morphe_vot_yandex_ready");
            case PARTLY_READY -> str("morphe_vot_yandex_partly_ready");
            case FAILED -> getFailureText(failure);
            case WORKING -> str(switch (step) {
                case CHECKING -> "morphe_vot_yandex_checking";
                case DOWNLOADING -> "morphe_vot_yandex_downloading";
                case UPLOADING -> "morphe_vot_yandex_uploading";
                case TRANSLATING -> "morphe_vot_yandex_translating";
            });
        };
    }

    static String getDetails() {
        switch (phase) {
            case READY, PARTLY_READY -> {
                return str(trackVoice == YandexVoice.LIVE
                        ? "morphe_vot_yandex_voice_live"
                        : "morphe_vot_yandex_voice_regular");
            }
            case WORKING -> {
                if (step == Step.DOWNLOADING && stepTotal > 0) {
                    return stepDone * 100 / stepTotal + "%";
                }
                if (step == Step.UPLOADING && stepTotal > 0) {
                    return str("morphe_vot_yandex_part", stepDone + 1, stepTotal);
                }
                if (step == Step.TRANSLATING && estimateMs > 0) {
                    final long seconds = (estimateEndTime - SystemClock.elapsedRealtime()) / 1000;
                    return seconds > 0
                            ? str("morphe_vot_yandex_remaining", seconds)
                            : str("morphe_vot_yandex_almost_ready");
                }
                return "";
            }
            default -> {
                return "";
            }
        }
    }

    private static String getFailureText(@Nullable Failure failure) {
        return str(failure == null ? "morphe_vot_yandex_failed_translation" : switch (failure) {
            case CONNECTION -> "morphe_vot_yandex_failed_connection";
            case NO_SPEECH -> "morphe_vot_yandex_failed_no_speech";
            case SAME_LANGUAGE -> "morphe_vot_yandex_failed_same_language";
            case SOURCE_AUDIO -> "morphe_vot_yandex_failed_source_audio";
            case TOO_LONG -> "morphe_vot_yandex_failed_too_long";
            case SIGN_IN, TRANSLATION -> "morphe_vot_yandex_failed_translation";
        });
    }
}
