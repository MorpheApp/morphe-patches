/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import android.os.SystemClock;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.StreamDownloader.CanceledException;
import app.morphe.extension.youtube.patches.captions.CaptionTrackRequest;
import app.morphe.extension.youtube.yandex.YandexProtocol.Availability;
import app.morphe.extension.youtube.yandex.YandexProtocol.Translation;
import app.morphe.extension.youtube.yandex.YandexProtocol.Video;

/**
 * Gets the translation of a video from Yandex. The audio of a video that was not translated before is downloaded
 * first, see {@link YandexTranslationClient#translate}.
 */
public final class YandexTranslationJob {

    private static final long MAX_VIDEO_MILLISECONDS = TimeUnit.HOURS.toMillis(4);
    private static final long MAX_WAIT_NANOS = TimeUnit.MINUTES.toNanos(30);

    private static final int MIN_POLL_SECONDS = 5;
    private static final int MAX_POLL_SECONDS = 45;
    private static final int POLL_SECONDS_WITHOUT_ESTIMATE = 15;
    private static final float POLL_FRACTION_OF_ESTIMATE = 0.7f;

    private static final int UPLOAD_ATTEMPTS = 5;
    private static final long UPLOAD_RETRY_MILLISECONDS = 2_000;
    private static final int MAX_CONNECTION_FAILURES = 4;

    /**
     * The urls of tracks work for two hours.
     */
    private static final long TRACK_URL_LIFETIME_NANOS = TimeUnit.MINUTES.toNanos(110);
    private static final int MAX_REMEMBERED_TRANSLATIONS = 50;

    public static final String LANGUAGE_AUTO = "auto";
    /**
     * Yandex has to recognize any other language.
     */
    private static final Set<String> SOURCE_LANGUAGES = Set.of(
            "ar", "de", "en", "es", "fr", "it", "ja", "ko", "ru", "zh");
    /**
     * The messages of the server are always in Russian.
     */
    private static final String MESSAGE_NO_SPEECH = "нет речи";

    public enum Failure {
        CONNECTION,
        NO_SPEECH,
        PRIVATE_VIDEO,
        SAME_LANGUAGE,
        SERVER_ADDRESS,
        SIGN_IN,
        SOURCE_AUDIO,
        TOO_LONG,
        TRANSLATION,
    }

    public enum Step {
        CHECKING,
        DOWNLOADING,
        UPLOADING,
        TRANSLATING,
    }

    /**
     * Called on the main thread, and not after {@link #cancel()}.
     */
    public interface Listener {
        /**
         * @param done  Finished part of the step, or the seconds that remain for {@link Step#TRANSLATING}.
         * @param total Size of the step, or 0 if it is not known.
         */
        void onStep(Step step, long done, long total);

        /**
         * The video does not have the selected source language, so the recognized one is used instead.
         */
        void onSourceLanguageMissing(String language);

        /**
         * A request failed, and is sent again after some seconds.
         */
        void onRetry();

        /**
         * Called again with the complete track, if the first one is not.
         */
        void onTrack(TranslatedTrack track, YandexVoice voice);

        /**
         * The regular voice is used instead of the live voice.
         */
        void onSignInRequired();

        void onFailure(Failure failure);
    }

    private static final class FailedException extends Exception {
        final Failure failure;

        FailedException(Failure failure, String message) {
            this(failure, message, null);
        }

        FailedException(Failure failure, String message, @Nullable Throwable cause) {
            super(message, cause);
            this.failure = failure;
        }
    }

    private record FinishedTrack(String url, long createdNanos) {
        boolean isExpired() {
            return System.nanoTime() - createdNanos > TRACK_URL_LIFETIME_NANOS;
        }
    }

    /**
     * The keys of the translations whose audio the server has or is receiving, see {@link #translationKey}.
     */
    private static final Set<String> uploadedAudio = Collections.synchronizedSet(Collections.newSetFromMap(
            Utils.createSizeRestrictedMap(MAX_REMEMBERED_TRANSLATIONS)));

    private static final Map<String, FinishedTrack> finishedTracks = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MAX_REMEMBERED_TRANSLATIONS));

    private final Video video;
    private final String selectedSourceLanguage;
    private final String targetLanguage;
    private final YandexVoice voice;
    private final Listener listener;

    private final Object lock = new Object();
    @GuardedBy("lock")
    private boolean canceled;

    @Nullable
    private File sourceAudio;

    /**
     * @param selectedSourceLanguage Language of the speech to translate, or {@link #LANGUAGE_AUTO}.
     */
    public YandexTranslationJob(String videoId, long videoDurationMs, String videoTitle,
                                String selectedSourceLanguage, String targetLanguage,
                                YandexVoice voice, Listener listener) {
        this.video = new Video(videoId, videoDurationMs, videoTitle);
        this.selectedSourceLanguage = selectedSourceLanguage;
        this.targetLanguage = targetLanguage;
        this.voice = voice;
        this.listener = listener;
    }

    public void start() {
        Utils.runOnBackgroundThread(this::run);
    }

    /**
     * Audio the server already waits for is still sent.
     */
    public void cancel() {
        synchronized (lock) {
            canceled = true;
            lock.notifyAll();
        }
    }

    private boolean isCanceled() {
        synchronized (lock) {
            return canceled;
        }
    }

    private void report(Runnable call) {
        Utils.runOnMainThread(() -> {
            if (!isCanceled()) {
                call.run();
            }
        });
    }

    private void reportStep(Step step, long done, long total) {
        report(() -> listener.onStep(step, done, total));
    }

    private void checkCanceled() throws CanceledException {
        if (isCanceled()) {
            throw new CanceledException();
        }
    }

    private void waitSeconds(int seconds) throws CanceledException {
        synchronized (lock) {
            final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
            for (long left; !canceled && (left = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime())) > 0; ) {
                try {
                    lock.wait(left);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new CanceledException();
                }
            }
        }
        checkCanceled();
    }

    private void run() {
        try {
            if (!YandexServer.selected().hasValidAddress()) {
                throw new FailedException(Failure.SERVER_ADDRESS, "Custom server has no valid address");
            }
            reportStep(Step.CHECKING, 0, 0);
            if (openFinishedTrack()) {
                return;
            }
            if (video.durationMs() > MAX_VIDEO_MILLISECONDS) {
                throw new FailedException(Failure.TOO_LONG, "Video is too long");
            }
            String videoLanguage = findSourceLanguage();
            if (videoLanguage.equals(targetLanguage)) {
                throw new FailedException(Failure.SAME_LANGUAGE, "Video already is in: " + targetLanguage);
            }
            String sourceLanguage = SOURCE_LANGUAGES.contains(videoLanguage) ? videoLanguage : LANGUAGE_AUTO;
            if (!selectedSourceLanguage.equals(LANGUAGE_AUTO) && !selectedSourceLanguage.equals(videoLanguage)) {
                report(() -> listener.onSourceLanguageMissing(selectedSourceLanguage));
            }

            if (voice == YandexVoice.LIVE) {
                try {
                    translate(sourceLanguage, YandexVoice.LIVE);
                    return;
                } catch (FailedException ex) {
                    if (ex.failure == Failure.NO_SPEECH || ex.failure == Failure.SOURCE_AUDIO
                            || ex.failure == Failure.PRIVATE_VIDEO) {
                        throw ex;
                    }
                    if (ex.failure == Failure.SIGN_IN) {
                        report(listener::onSignInRequired);
                    }
                    Logger.printInfo(() -> "Using the regular voice of Yandex instead of the live voice", ex);
                }
            }
            translate(sourceLanguage, YandexVoice.REGULAR);
        } catch (CanceledException ex) {
            Logger.printDebug(() -> "Yandex translation canceled: " + video.id());
        } catch (FailedException ex) {
            Logger.printInfo(() -> "Yandex did not translate: " + video.id(), ex);
            report(() -> listener.onFailure(ex.failure));
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not connect to Yandex", ex);
            report(() -> listener.onFailure(Failure.CONNECTION));
        } catch (Exception ex) {
            Logger.printException(() -> "Yandex translation failure", ex);
            report(() -> listener.onFailure(Failure.TRANSLATION));
        } finally {
            Utils.deleteQuietly(sourceAudio);
        }
    }

    private String findSourceLanguage() throws CanceledException {
        List<CaptionTrackRequest.Track> tracks = List.of();
        try {
            tracks = CaptionTrackRequest.fetchCaptions(video.id()).tracks();
        } catch (Exception ex) {
            Logger.printDebug(() -> "Captions are not available, the language is not known", ex);
        }
        checkCanceled();
        return sourceLanguage(selectedSourceLanguage, tracks);
    }

    /**
     * The server translates from any language it is told, even if nobody speaks it in the video,
     * so a selected language is only used if the video has captions in it.
     */
    static String sourceLanguage(String selected, List<CaptionTrackRequest.Track> tracks) {
        // YouTube recognizes one language of a video, others can only have uploaded captions.
        return tracks.stream().anyMatch(track -> track.language().equals(selected))
                ? selected
                : spokenLanguage(tracks);
    }

    /**
     * YouTube recognizes the language of the speech for the auto-generated captions.
     */
    static String spokenLanguage(List<CaptionTrackRequest.Track> tracks) {
        String spoken = null;
        for (CaptionTrackRequest.Track track : tracks) {
            if (!track.automatic()) {
                continue;
            }
            String language = track.language();
            if (spoken != null && !spoken.equals(language)) {
                // Each automatic dub has its own captions.
                return LANGUAGE_AUTO;
            }
            spoken = language;
        }
        return spoken == null ? LANGUAGE_AUTO : spoken;
    }

    private void translate(String sourceLanguage, YandexVoice voice) throws IOException, FailedException {
        String key = translationKey(sourceLanguage, voice);
        final boolean live = voice == YandexVoice.LIVE;
        String token = live ? YandexAccount.getToken() : null;
        if (live && token == null) {
            throw new FailedException(Failure.SIGN_IN, "Not signed in");
        }

        final long deadline = System.nanoTime() + MAX_WAIT_NANOS;
        int connectionFailures = 0;
        boolean prepared = false;
        boolean partOpened = false;
        boolean sessionReplaced = false;
        while (System.nanoTime() - deadline < 0) {
            checkCanceled();
            try {
                if (!prepared) {
                    prepare(sourceLanguage, voice, key);
                    prepared = true;
                }
                Translation translation = YandexTranslationClient.translate(
                        video, sourceLanguage, targetLanguage, token);
                switch (translation.progress()) {
                    case FINISHED -> {
                        openTrack(translation, true, voice);
                        return;
                    }
                    case PARTLY_FINISHED -> {
                        if (!partOpened) {
                            openTrack(translation, false, voice);
                            partOpened = true;
                        }
                        waitSeconds(pollSeconds(translation.remainingSeconds()));
                    }
                    case WAITING -> {
                        reportStep(Step.TRANSLATING, translation.remainingSeconds(), 0);
                        waitSeconds(pollSeconds(translation.remainingSeconds()));
                    }
                    case AUDIO_REQUIRED -> {
                        if (uploadedAudio.contains(key)) {
                            waitSeconds(MIN_POLL_SECONDS);
                        } else {
                            upload(translation.id(), key, getSourceAudio());
                        }
                    }
                    case SIGN_IN_REQUIRED -> {
                        if (!sessionReplaced) {
                            // The session can be the reason instead of the account.
                            sessionReplaced = true;
                            YandexTranslationClient.forgetSession();
                            continue;
                        }
                        if (live) {
                            YandexAccount.signOut();
                        }
                        throw new FailedException(Failure.SIGN_IN, "The server requires another sign in");
                    }
                    case FAILED -> throw new FailedException(
                            failureOf(translation.message()), translation.message());
                }
                connectionFailures = 0;
            } catch (CanceledException ex) {
                throw ex;
            } catch (IOException ex) {
                // The phone can lose the network for a moment during the minutes this takes.
                if (++connectionFailures == MAX_CONNECTION_FAILURES) {
                    throw ex;
                }
                Logger.printInfo(() -> "Asking for the translation again: " + video.id(), ex);
                report(listener::onRetry);
                waitSeconds(MIN_POLL_SECONDS * connectionFailures);
            }
        }
        throw new FailedException(Failure.TRANSLATION, "The server did not finish in time");
    }

    /**
     * Downloads the source audio if the server will ask for it.
     */
    private void prepare(String sourceLanguage, YandexVoice voice, String key) throws IOException, FailedException {
        Availability availability = YandexTranslationClient.getAvailability(
                video, sourceLanguage, targetLanguage, voice == YandexVoice.LIVE);
        Logger.printDebug(() -> "Yandex " + voice + " translation of " + video.id()
                + " from " + sourceLanguage + ": " + availability);
        checkCanceled();
        if (availability == Availability.FAILED) {
            throw new FailedException(Failure.TRANSLATION, "The server failed to translate the video before");
        }
        if (availability == Availability.NOT_TRANSLATED && !uploadedAudio.contains(key)) {
            getSourceAudio();
        }
    }

    static int pollSeconds(int estimate) {
        return estimate <= 0
                ? POLL_SECONDS_WITHOUT_ESTIMATE
                : Utils.clamp((int) (estimate * POLL_FRACTION_OF_ESTIMATE), MIN_POLL_SECONDS, MAX_POLL_SECONDS);
    }

    static Failure failureOf(String message) {
        return message.contains(MESSAGE_NO_SPEECH) ? Failure.NO_SPEECH : Failure.TRANSLATION;
    }

    private void openTrack(Translation translation, boolean complete, YandexVoice voice) throws IOException {
        openTrack(translation.audioUrl(), complete, voice);
        if (complete) {
            finishedTracks.put(translationKey(selectedSourceLanguage, voice),
                    new FinishedTrack(translation.audioUrl(), System.nanoTime()));
        }
    }

    /**
     * The player closes the track. An open track holds no connection, so one that is not reported needs no closing.
     */
    @SuppressWarnings("resource")
    private void openTrack(String url, boolean complete, YandexVoice voice) throws IOException {
        TranslatedTrack track = TranslatedTrack.open(url, complete);
        report(() -> listener.onTrack(track, voice));
    }

    private String translationKey(String sourceLanguage, YandexVoice voice) {
        return video.id() + " " + sourceLanguage + " " + targetLanguage + " " + voice;
    }

    private boolean openFinishedTrack() {
        String key = translationKey(selectedSourceLanguage, voice);
        FinishedTrack finished = finishedTracks.get(key);
        if (finished == null) {
            return false;
        }
        if (!finished.isExpired()) {
            try {
                openTrack(finished.url, true, voice);
                return true;
            } catch (IOException ex) {
                Logger.printInfo(() -> "Asking for the track again", ex);
            }
        }
        finishedTracks.remove(key);
        return false;
    }

    private File getSourceAudio() throws CanceledException, FailedException {
        if (sourceAudio != null) {
            return sourceAudio;
        }
        reportStep(Step.DOWNLOADING, 0, 0);
        try {
            long[] reportedPercent = {0};
            sourceAudio = SourceAudio.download(video.id(), (downloaded, total) -> {
                checkCanceled();
                final long percent = 100 * downloaded / total;
                if (percent != reportedPercent[0]) {
                    reportedPercent[0] = percent;
                    reportStep(Step.DOWNLOADING, percent, 100);
                }
            });
            return sourceAudio;
        } catch (CanceledException ex) {
            throw ex;
        } catch (SourceAudio.PrivateVideoException ex) {
            throw new FailedException(Failure.PRIVATE_VIDEO, "Private videos are not sent", ex);
        } catch (Exception ex) {
            throw new FailedException(Failure.SOURCE_AUDIO, "Could not download the source audio", ex);
        }
    }

    /**
     * Not canceled when the user leaves the video, as the server waits for the audio.
     */
    private void upload(String translationId, String key, File audio) throws IOException {
        String fileId = UUID.randomUUID().toString();
        uploadedAudio.add(key);
        boolean sent = false;
        try (RandomAccessFile file = new RandomAccessFile(audio, "r")) {
            final long length = file.length();
            final int partCount = (int) ((length + YandexBrowser.MAX_AUDIO_PART_BYTES - 1)
                    / YandexBrowser.MAX_AUDIO_PART_BYTES);
            for (int i = 0; i < partCount; i++) {
                reportStep(Step.UPLOADING, i, partCount);
                byte[] part = new byte[(int) Math.min(
                        YandexBrowser.MAX_AUDIO_PART_BYTES, length - file.getFilePointer())];
                file.readFully(part);
                uploadPart(translationId, fileId, i, partCount, part);
            }
            sent = true;
        } finally {
            if (!sent) {
                uploadedAudio.remove(key);
            }
        }
        reportStep(Step.TRANSLATING, 0, 0);
    }

    private void uploadPart(String translationId, String fileId, int index, int partCount,
                            byte[] part) throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                YandexTranslationClient.uploadAudio(video, translationId, fileId, index, partCount, part);
                return;
            } catch (IOException ex) {
                if (attempt == UPLOAD_ATTEMPTS) {
                    throw ex;
                }
                Logger.printInfo(() -> "Sending the audio part again: " + index, ex);
            }
            SystemClock.sleep(UPLOAD_RETRY_MILLISECONDS * attempt);
        }
    }
}
