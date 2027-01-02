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

import java.util.Locale;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.OfflineVideoExporter;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.VideoState;
import app.morphe.extension.youtube.yandex.TranslatedTrack;
import app.morphe.extension.youtube.yandex.YandexServer;
import app.morphe.extension.youtube.yandex.YandexTranslationJob;
import app.morphe.extension.youtube.yandex.YandexTranslationJob.Failure;
import app.morphe.extension.youtube.yandex.YandexTranslationJob.Step;
import app.morphe.extension.youtube.yandex.YandexVoice;

/**
 * Speaks a video with a voice of Yandex, whose translation is one track of the whole video.
 * The text-to-speech voices speak until the track is ready, or if there is none, unless the user turned that off.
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
    /**
     * A video can stay paused for hours in the background, so its time is then read less often.
     */
    private static final long IDLE_TICK_MILLISECONDS = 1_000;
    private static final long IDLE_AFTER_MILLISECONDS = 10_000;
    /**
     * The time still moves by a few milliseconds after the video is paused.
     */
    private static final long MIN_MOVE_WHILE_STOPPED_MILLISECONDS = 20;
    private static final long MAX_SENTENCE_MILLISECONDS = 8_000;
    /**
     * The length of a video that starts in the background can stay unknown.
     */
    private static final long MAX_WAIT_FOR_LENGTH_MILLISECONDS = 5_000;
    private static final int MAX_TRACK_ERRORS = 3;

    // The part of the ring that is filled when each step begins.
    private static final float PROGRESS_CHECKING = 0.03f;
    private static final float PROGRESS_DOWNLOADING = 0.05f;
    private static final float PROGRESS_UPLOADING = 0.25f;
    /**
     * The server takes about as long as all steps before it.
     */
    private static final float PROGRESS_TRANSLATING = 0.5f;
    private static final float PROGRESS_ALMOST_READY = 0.95f;

    private static String videoId = "";
    @Nullable
    private static Runnable textToSpeech;
    private static boolean textToSpeechStarted;
    private static long openTime;
    @Nullable
    private static YandexTranslationJob job;
    private static String sourceLanguage = YandexTranslationJob.LANGUAGE_AUTO;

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
    /**
     * Only the last scheduled tick runs, so an idle one can be replaced when the video plays.
     */
    private static int lastTickId;
    private static long lastVideoTimeMs;
    private static long lastMoveTime;
    /**
     * When the video moved, paused or started, to know how long it stands still.
     */
    private static long lastActiveTime;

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
    private static boolean downloading;
    /**
     * If the user was told to sign in again. Shown once, and not for each video.
     */
    private static boolean signInRequested;

    private YandexVoiceOver() {
    }

    /**
     * @return If the voice speaks the language, and the server may receive the account that the live voice requires.
     */
    static boolean isAvailable(YandexVoice voice, String language) {
        return voice.speaks(language)
                && (voice != YandexVoice.LIVE || !YandexServer.selected().isPublicProxy());
    }

    /**
     * @return The selected voice, or the regular voice if the live voice is not available.
     */
    static YandexVoice resolveVoice() {
        String language = VoiceCatalog.getIso639(VoiceOverTranslationPatch.resolveTargetLang());
        YandexVoice voice = Settings.VOT_YANDEX_VOICE.get();
        if (voice == YandexVoice.LIVE && !isAvailable(voice, language)) {
            voice = YandexVoice.REGULAR;
        }
        return isAvailable(voice, language) ? voice : YandexVoice.OFF;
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
        setPhase(Phase.WORKING);
    }

    static void close() {
        Utils.verifyOnMainThread();
        if (phase == Phase.OFF) {
            return;
        }
        cancelJob();
        releasePlayers();
        videoId = "";
        textToSpeech = null;
        failure = null;
        suspended = false;
        setPhase(Phase.OFF);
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
        forEachPlayer(TrackPlayer::pause);
        restoreVideoVolume();
        VoiceOverTranslationPatch.notifyStateChanged();
    }

    /**
     * @return If a translation of the video was kept by {@link #suspend()}, and is of the selected source language.
     */
    static boolean resume(String currentVideoId) {
        if (!suspended || !videoId.equals(currentVideoId)) {
            return false;
        }
        if (!sourceLanguage.equals(Settings.VOT_YANDEX_SOURCE_LANGUAGE.get())) {
            close();
            return false;
        }
        suspended = false;
        if (phase == Phase.PARTLY_READY) {
            startFallback();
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
                // Yandex never translates live streams, so another voice is not a fallback here.
                startTextToSpeech();
                close();
                return false;
            }
            if (VideoInformation.getVideoLength() > 0 && VideoInformation.getVideoId().equals(videoId)) {
                startJob();
            } else if (SystemClock.elapsedRealtime() - openTime > MAX_WAIT_FOR_LENGTH_MILLISECONDS) {
                startFallback();
            }
        }
        return (currentPlayer != null && currentPlayer.covers(timeMs))
                // The last sentence ends, and no other one starts.
                || (nextPrepared && nextPlayer != null && nextPlayer.covers(timeMs));
    }

    static void onVideoSeeked() {
        forEachPlayer(TrackPlayer::pause);
    }

    /**
     * Pauses at once, since {@link #tick()} only notices a pause after the time stands still.
     */
    static void onVideoPaused() {
        forEachPlayer(TrackPlayer::pause);
        lastVideoTimeMs = VideoInformation.getVideoTime();
        lastMoveTime = 0;
        lastActiveTime = SystemClock.elapsedRealtime();
    }

    /**
     * Not called in the background, where {@link #tick()} notices that the time moves.
     */
    static void onVideoPlaying() {
        if (ticking) {
            lastActiveTime = SystemClock.elapsedRealtime();
            scheduleTick(TICK_MILLISECONDS);
        }
    }

    static void updateVolume() {
        final float volume = getVolume();
        forEachPlayer(player -> player.setVolume(volume));
    }

    private static void forEachPlayer(Consumer<TrackPlayer> action) {
        if (currentPlayer != null) {
            action.accept(currentPlayer);
        }
        if (nextPlayer != null) {
            action.accept(nextPlayer);
        }
        if (replacedPlayer != null) {
            action.accept(replacedPlayer);
        }
    }

    private static float getVolume() {
        return Settings.VOT_TRANSLATION_VOLUME.get() / 100f;
    }

    private static void startJob() {
        cancelJob();
        failure = null;
        setStep(Step.CHECKING, 0, 0);
        setPhase(Phase.WORKING);

        sourceLanguage = Settings.VOT_YANDEX_SOURCE_LANGUAGE.get();
        job = new YandexTranslationJob(videoId, VideoInformation.getVideoLength(), VideoInformation.getVideoTitle(),
                sourceLanguage, VoiceCatalog.getIso639(VoiceOverTranslationPatch.resolveTargetLang()), resolveVoice(),
                new YandexTranslationJob.Listener() {
                    @Override
                    public void onStep(Step newStep, long done, long total) {
                        if (newStep != Step.CHECKING) {
                            startFallback();
                        }
                        setStep(newStep, done, total);
                    }

                    @Override
                    public void onSourceLanguageMissing(String language) {
                        Utils.showSnackbarLong(str("morphe_vot_yandex_source_language_missing",
                                Locale.forLanguageTag(language).getDisplayLanguage(
                                        BaseSettings.MORPHE_LANGUAGE.get().getLocale())));
                    }

                    @Override
                    public void onRetry() {
                        startFallback();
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

    private static void startFallback() {
        if (Settings.VOT_YANDEX_FALLBACK.get()) {
            startTextToSpeech();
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
        setPhase(Phase.FAILED);
        if (newFailure != Failure.SAME_LANGUAGE) {
            startFallback();
            Utils.showSnackbarLong(getFailureText(newFailure));
        }
    }

    private static void setPhase(Phase newPhase) {
        if (phase != newPhase) {
            phase = newPhase;
            VoiceOverTranslationPatch.notifyStateChanged();
        }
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
    }

    private static void prepare(TranslatedTrack track) {
        if (nextPlayer != null) {
            nextPlayer.release();
            nextPlayer = null;
        }
        nextPrepared = false;
        setPhase(track.isComplete() ? Phase.READY : Phase.PARTLY_READY);
        if (!track.isComplete()) {
            // Speaks after the end of the track, until the rest is ready.
            startFallback();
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
            // The media service of Android can refuse another player.
            Logger.printInfo(() -> "Could not create the track player", ex);
            fail(Failure.TRANSLATION);
        }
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
        if (++trackErrors == MAX_TRACK_ERRORS) {
            cancelJob();
            fail(Failure.CONNECTION);
        } else {
            startJob();
        }
    }

    private static void releasePlayers() {
        forEachPlayer(TrackPlayer::release);
        currentPlayer = null;
        nextPlayer = null;
        replacedPlayer = null;
        nextPrepared = false;
        restoreVideoVolume();
    }

    private static void startTicking() {
        if (!ticking) {
            ticking = true;
            lastVideoTimeMs = VideoInformation.getVideoTime();
            lastMoveTime = 0;
            lastActiveTime = SystemClock.elapsedRealtime();
            scheduleTick(TICK_MILLISECONDS);
        }
    }

    private static void scheduleTick(long delayMs) {
        final int id = ++lastTickId;
        Utils.runOnMainThreadDelayed(() -> {
            if (id == lastTickId) {
                tick();
            }
        }, delayMs);
    }

    /**
     * The app reports the time of the video too seldom to follow it, and does not report every pause.
     */
    private static void tick() {
        if (suspended || (currentPlayer == null && nextPlayer == null)) {
            ticking = false;
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        final long timeMs = VideoInformation.getVideoTime();
        // The state is not updated in the background, so a video whose time moves is not paused.
        VideoState state = VideoState.getCurrent();
        final boolean stopped = state == VideoState.PAUSED || state == VideoState.ENDED;
        final boolean moved = Math.abs(timeMs - lastVideoTimeMs)
                > (stopped ? MIN_MOVE_WHILE_STOPPED_MILLISECONDS : 0);
        lastVideoTimeMs = timeMs;
        if (moved) {
            lastMoveTime = now;
            lastActiveTime = now;
        }
        scheduleTick(now - lastActiveTime < IDLE_AFTER_MILLISECONDS ? TICK_MILLISECONDS : IDLE_TICK_MILLISECONDS);
        final boolean playing = timeMs >= 0
                && now - lastMoveTime < (stopped ? 2 * TICK_MILLISECONDS : STANDSTILL_MILLISECONDS);

        if (playing && nextPrepared && nextPlayer != null && nextPlayer.covers(timeMs) && !isSentenceSpoken(now)) {
            useNextPlayer(nextPlayer);
        }
        TrackPlayer player = currentPlayer;
        if (player == null) {
            return;
        }
        if (!playing) {
            forEachPlayer(TrackPlayer::pause);
        } else if (moved) {
            player.follow(timeMs, VideoInformation.getPlaybackSpeed());
        }

        if (player.isPlaying()) {
            if (replacedPlayer != null) {
                replacedPlayer.release();
                replacedPlayer = null;
            }
            OriginalAudioDucker.onSpeech();
        } else if (playing) {
            OriginalAudioDucker.onSilence();
        } else {
            // Not restored for a pause or a seek, as the video would be loud until the track plays again.
            OriginalAudioDucker.restartSilence();
        }
    }

    /**
     * The text-to-speech voices also lower the volume, and can still speak.
     */
    private static void restoreVideoVolume() {
        if (!TTSEngine.INSTANCE.isSpeaking()) {
            OriginalAudioDucker.restore();
        }
    }

    private static boolean isSentenceSpoken(long now) {
        return currentPlayer == null && TTSEngine.INSTANCE.isSpeaking()
                && now - nextPreparedTime < MAX_SENTENCE_MILLISECONDS;
    }

    private static void useNextPlayer(TrackPlayer player) {
        replacedPlayer = currentPlayer;
        currentPlayer = player;
        nextPlayer = null;
        nextPrepared = false;
        if (player.getTrack().isComplete()) {
            // Started again if the track fails.
            textToSpeechStarted = false;
            VoiceOverTranslationPatch.releaseTextToSpeech();
        } else if (replacedPlayer == null) {
            VoiceOverTranslationPatch.interruptSpeech();
        }
        // Stopping the text-to-speech voice restored the volume.
        OriginalAudioDucker.onSpeech();
        VoiceOverTranslationPatch.notifyStateChanged();
    }

    static Phase getPhase() {
        return suspended ? Phase.OFF : phase;
    }

    /**
     * @return If all or the rest of the translation is still being prepared.
     */
    static boolean isWorking() {
        return !suspended && (phase == Phase.WORKING || phase == Phase.PARTLY_READY);
    }

    /**
     * @return If the voice of Yandex speaks this video.
     */
    static boolean isUsed() {
        return currentPlayer != null && !suspended;
    }

    /**
     * @return The track of the whole video, or null if it is not ready.
     */
    @Nullable
    private static TranslatedTrack getCompleteTrack() {
        for (TrackPlayer player : new TrackPlayer[]{nextPlayer, currentPlayer}) {
            if (player != null && player.getTrack().isComplete()) {
                return player.getTrack();
            }
        }
        return null;
    }

    static boolean canDownload() {
        return !downloading && phase == Phase.READY && getCompleteTrack() != null;
    }

    /**
     * Saves the translation as an audio file.
     */
    static void download() {
        Utils.verifyOnMainThread();
        TranslatedTrack track = getCompleteTrack();
        if (track == null || downloading) {
            return;
        }
        downloading = true;
        String title = VideoInformation.getVideoTitle() + " (" + getDetails() + ", "
                + VoiceCatalog.getIso639(VoiceOverTranslationPatch.resolveTargetLang()) + ")";
        Utils.runOnBackgroundThread(() -> {
            try (TranslatedTrack audio = track.copy()) {
                OfflineVideoExporter.exportAudio(audio, audio.getSize(), title, ".mp3", "audio/mpeg",
                        "morphe_vot_yandex_track_downloading", "morphe_native_playlist_queue_saved_to");
            } finally {
                Utils.runOnMainThread(() -> downloading = false);
            }
        });
    }

    static float getProgress() {
        return switch (phase) {
            case OFF, FAILED -> 0;
            case READY -> 1;
            case PARTLY_READY -> PROGRESS_ALMOST_READY;
            case WORKING -> progressOf(step, stepDone, stepTotal, estimateMs,
                    estimateEndTime - SystemClock.elapsedRealtime());
        };
    }

    static float progressOf(Step step, long done, long total, long estimateMs, long remainingMs) {
        return switch (step) {
            case CHECKING -> PROGRESS_CHECKING;
            case DOWNLOADING -> progressBetween(PROGRESS_DOWNLOADING, PROGRESS_UPLOADING, done, total);
            case UPLOADING -> progressBetween(PROGRESS_UPLOADING, PROGRESS_TRANSLATING, done, total);
            case TRANSLATING -> progressBetween(PROGRESS_TRANSLATING, PROGRESS_ALMOST_READY,
                    estimateMs - remainingMs, estimateMs);
        };
    }

    private static float progressBetween(float start, float end, long done, long total) {
        final float part = total > 0 ? Utils.clamp(done / (float) total, 0, 1) : 0;
        return start + (end - start) * part;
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
            case PRIVATE_VIDEO -> "morphe_vot_yandex_failed_private_video";
            case SAME_LANGUAGE -> "morphe_vot_yandex_failed_same_language";
            case SERVER_ADDRESS -> "morphe_vot_yandex_failed_server_address";
            case SOURCE_AUDIO -> "morphe_vot_yandex_failed_source_audio";
            case TOO_LONG -> "morphe_vot_yandex_failed_too_long";
            case SIGN_IN, TRANSLATION -> "morphe_vot_yandex_failed_translation";
        });
    }
}
