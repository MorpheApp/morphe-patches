/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.assistant.captions.CaptionEngine;
import app.morphe.extension.assistant.captions.CaptionEngines;
import app.morphe.extension.reddit.patches.AutoCaptionsPatch;
import app.morphe.extension.reddit.patches.AutoCaptionsPatch.CaptionEngineType;
import app.morphe.extension.reddit.patches.captions.LiveCaptionsSession.AudioChunk;
import app.morphe.extension.reddit.patches.captions.LiveCaptionsSession.TrackBuffer;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Decides which video gets captions, and connects the sound of the player, the caption engines and the views.
 */
public final class LiveCaptions {

    private record StartRequest(int gen, WeakReference<AudioTrack> trackRef, long queueMaxBytes) {
    }

    private interface EngineStatusCallback {
        void onStatus(CaptionEngine engine, CaptionEngine.Availability availability);
    }

    private static final String DEFAULT_LANGUAGE = "en-US";
    private static final int REQ_RECORD_AUDIO = 4104;

    private static final String MSG_DOWNLOADING = "morphe_auto_captions_downloading";
    private static final String MSG_NANO_UNAVAILABLE = "morphe_auto_captions_nano_unavailable";
    private static final String MSG_UNAVAILABLE = "morphe_auto_captions_unavailable";

    private static final long ACTIVE_TRACK_GRACE_MS = 500L;
    private static final long IDLE_STOP_MS = 1500L;
    private static final long HIDE_AFTER_IDLE_MS = 2000L;
    private static final long CHECK_STATUS_TIMEOUT_MS = 3000L;
    private static final long STATUS_BANNER_MS = 4000L;
    private static final long PRELOAD_MAX_MS = 1000L;
    private static final long QUEUE_MAX_MS = 5000L;
    private static final long OWN_CAPTIONS_COOLDOWN_MS = 10000L;
    private static final long BUTTON_NOTIFY_MIN_MS = 250L;
    private static final int PRELOAD_MAX_TRACKS = 4;
    private static final int MAX_SILENT_RESTARTS = 3;
    private static final long QUIET_RETRY_MIN_MS = 500L;
    private static final long ERROR_BACKOFF_MS = 5000L;
    private static final float SOUND_PEAK_THRESHOLD = 0.00316f; // ~ -50 dBFS

    private static final Map<String, String> NANO_LOCALES = createNanoLocales();
    private static final Set<String> UNAVAILABLE_NANO_LOCALES = new HashSet<>();

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Object STATE_LOCK = new Object();
    private static final Map<AudioTrack, TrackBuffer> PRELOAD_BUFFERS = new WeakHashMap<>();
    private static final LiveCaptionsOverlay OVERLAY = new LiveCaptionsOverlay();
    private static final LiveCaptionsButton BUTTON = new LiveCaptionsButton(LiveCaptions::onButtonTapped);
    private static final LiveCaptionsLines LINES = new LiveCaptionsLines(OVERLAY::measureText);
    private static final LiveCaptionsBurnedIn BURNED_IN = new LiveCaptionsBurnedIn(LiveCaptions::onBurnedInFound);
    private static final Set<CaptionEngineType> DOWNLOAD_STARTED_ENGINES = EnumSet.noneOf(CaptionEngineType.class);
    private static final Set<String> SHOWN_MESSAGES = new HashSet<>();

    private static volatile boolean settingsInitialized;
    private static volatile boolean enabled;
    private static volatile boolean buttonSetting;
    private static volatile boolean showing = true;
    private static volatile boolean pendingShowingTrue;
    private static volatile CaptionEngineType selectedEngine = CaptionEngineType.ANDROID;
    private static volatile boolean permissionRequested;
    /**
     * Updated when an activity resumes, which also happens after the permission dialog closes.
     */
    private static volatile boolean permissionGranted;

    // Guarded by STATE_LOCK.
    @Nullable
    private static WeakReference<AudioTrack> activeTrackRef;
    private static long activeTrackLastWriteMs;
    @Nullable
    private static WeakReference<AudioTrack> pendingStartTrackRef;
    @Nullable
    private static TrackBuffer pendingChunks;
    @Nullable
    private static WeakReference<AudioTrack> lastTrackRef;
    @Nullable
    private static WeakReference<AudioTrack> notReadyTrackRef;
    @Nullable
    private static WeakReference<AudioTrack> ownCaptionsTrackRef;
    @Nullable
    private static WeakReference<AudioTrack> burnedInTrackRef;
    @Nullable
    private static WeakReference<AudioTrack> lastButtonTrackRef;
    private static long ownCaptionsLastCueMs;
    private static long lastButtonNotifyMs;
    private static int engineFailedNoTextCount;
    private static volatile boolean waitingForSound;
    private static long lastSilentEndMs;
    private static long errorBackoffUntilMs;
    private static int sessionGen;
    @Nullable
    private static LiveCaptionsSession activeSession;

    // Main thread only.
    @Nullable
    private static LiveCaptionsSession drainingSession;
    private static final Map<CaptionEngineType, CaptionEngine> ENGINES = new EnumMap<>(CaptionEngineType.class);
    private static boolean nanoUnavailable;
    private static boolean usingNano;
    @Nullable
    private static LiveCaptionsLanguage langFilter;
    private static String nanoRawAccumulated = "";
    private static boolean segmentEndsSentence = true;
    private static boolean statusBannerActive;

    static {
        OVERLAY.setWidthListener(width -> {
            LINES.setWidth(width);
            updateOverlayIfVisible();
        });
        OVERLAY.setFrameTickListener((video, visibleRect) -> {
            if (!isCapturing() || !isSessionActiveOnMain()) {
                return;
            }
            BURNED_IN.onFrameTick(video, visibleRect, LiveCaptionsMediaId.currentMediaId());
        });
    }

    private static final Runnable IDLE_RUNNABLE = LiveCaptions::onIdleCheck;
    private static final Runnable HIDE_RUNNABLE = LiveCaptions::onHideTimeout;
    private static final Runnable BANNER_TIMEOUT_RUNNABLE = LiveCaptions::onBannerTimeout;
    @Nullable
    private static Runnable checkStatusTimeoutRunnable;

    private LiveCaptions() {
    }

    private static boolean isButtonActive() {
        return enabled && buttonSetting;
    }

    private static boolean isCapturing() {
        return enabled && (!buttonSetting || showing);
    }

    private static Map<String, String> createNanoLocales() {
        Map<String, String> map = new HashMap<>();
        map.put("ar", "ar-SA");
        map.put("zh", "cmn-Hans-CN");
        map.put("da", "da-DK");
        map.put("de", "de-DE");
        map.put("es", "es-ES");
        map.put("fr", "fr-FR");
        map.put("hi", "hi-IN");
        map.put("id", "id-ID");
        map.put("it", "it-IT");
        map.put("ja", "ja-JP");
        map.put("ko", "ko-KR");
        map.put("nl", "nl-NL");
        map.put("pl", "pl-PL");
        map.put("pt", "pt-PT");
        map.put("ru", "ru-RU");
        map.put("sv", "sv-SE");
        map.put("th", "th-TH");
        map.put("tr", "tr-TR");
        map.put("vi", "vi-VN");
        return map;
    }

    /**
     * Applies setting changes. Settings have no change listener, so this is called
     * for each audio write and each resumed activity.
     */
    private static void refreshSettings() {
        final boolean nowEnabled = AutoCaptionsPatch.isEnabled();
        final boolean nowButton = Settings.AUTO_CAPTIONS_BUTTON.get();
        final boolean nowShowing = pendingShowingTrue || Settings.AUTO_CAPTIONS_SHOWN.get();
        final CaptionEngineType nowEngine = Settings.AUTO_CAPTIONS_ENGINE.get();

        if (!settingsInitialized) {
            enabled = nowEnabled;
            buttonSetting = nowButton;
            showing = nowShowing;
            selectedEngine = nowEngine;
            settingsInitialized = true;
            if (nowEnabled) {
                MAIN_HANDLER.post(LiveCaptions::syncStateOnMain);
            }
            return;
        }

        final boolean wasEnabled = enabled;
        final boolean enabledChanged = nowEnabled != wasEnabled;
        final boolean buttonChanged = nowButton != buttonSetting;
        final boolean showingChanged = nowShowing != showing;
        final boolean engineChanged = nowEngine != selectedEngine;

        if (!enabledChanged && !buttonChanged && !showingChanged && !engineChanged) {
            return;
        }

        enabled = nowEnabled;
        buttonSetting = nowButton;
        showing = nowShowing;
        selectedEngine = nowEngine;

        if (enabledChanged) {
            showing = true;
            saveShowing();
            if (nowEnabled) {
                synchronized (STATE_LOCK) {
                    resetRetryStateLocked();
                    notReadyTrackRef = null;
                }
            }
        }

        if (engineChanged) {
            MAIN_HANDLER.post(LiveCaptions::onEngineChoiceChanged);
        }
        if (enabledChanged || buttonChanged || showingChanged) {
            MAIN_HANDLER.post(LiveCaptions::syncStateOnMain);
        }
    }

    /**
     * Shows captions again after they are turned on in the settings. Settings are only saved on the main thread.
     */
    private static void saveShowing() {
        pendingShowingTrue = true;
        Utils.runOnMainThreadNowOrLater(() -> {
            if (pendingShowingTrue) {
                Settings.AUTO_CAPTIONS_SHOWN.save(true);
                pendingShowingTrue = false;
            }
        });
    }

    public static void onActivityResumed() {
        refreshSettings();
        syncStateOnMain();
    }

    public static void onActivityPaused() {
        OVERLAY.detach();
        BUTTON.detach();
        stopSession();
    }

    private static void syncStateOnMain() {
        BUTTON.setCaptionsEnabled(showing);
        Activity activity = AutoCaptionsPatch.getResumedActivity();
        if (activity != null) {
            permissionGranted = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED;
        }
        if (!isCapturing()) {
            stopSession();
            OVERLAY.detach();
        } else if (activity != null) {
            OVERLAY.onActivityResumed(activity);
        }
        if (!isButtonActive()) {
            BUTTON.detach();
        }
        if (!enabled && !AutoCaptionsPatch.isEnabled()) {
            closeEngines();
            BURNED_IN.release();
            AutoCaptionsPatch.onCaptionsStopped();
        }
    }

    private static void onBurnedInFound() {
        synchronized (STATE_LOCK) {
            burnedInTrackRef = currentTrackRefLocked();
        }
        stopCurrentTrack();
    }

    /**
     * Stops captions of the current video, because it has its own.
     */
    private static void stopCurrentTrack() {
        final boolean isStarted;
        synchronized (STATE_LOCK) {
            isStarted = activeSession != null || pendingStartTrackRef != null;
        }
        if (isStarted) {
            stopSession();
        }
        if (isButtonActive()) {
            BUTTON.setHiddenByOwnCaptions(true);
        }
    }

    /**
     * Caller must hold {@link #STATE_LOCK}.
     *
     * @return Audio track of the video that captions are or would be made for.
     */
    @Nullable
    private static WeakReference<AudioTrack> currentTrackRefLocked() {
        if (activeSession != null) return activeSession.trackRef;
        if (pendingStartTrackRef != null) return pendingStartTrackRef;
        if (activeTrackRef != null) return activeTrackRef;
        return lastButtonTrackRef;
    }

    /**
     * Caller must hold {@link #STATE_LOCK}.
     */
    private static boolean hasSubtitlesInPictureLocked(AudioTrack track) {
        String mediaId = LiveCaptionsMediaId.currentMediaId();
        return mediaId != null
                ? BURNED_IN.isKnownBurnedIn(mediaId)
                : isSameTrack(burnedInTrackRef, track);
    }

    /**
     * Caller must hold {@link #STATE_LOCK}.
     */
    private static boolean hasOwnCaptionsLocked(AudioTrack track, long now) {
        if (!isSameTrack(ownCaptionsTrackRef, track)) {
            return false;
        }
        if (now - ownCaptionsLastCueMs < OWN_CAPTIONS_COOLDOWN_MS) {
            return true;
        }
        ownCaptionsTrackRef = null;
        return false;
    }

    private static boolean isSameTrack(@Nullable WeakReference<AudioTrack> trackRef, AudioTrack track) {
        return trackRef != null && trackRef.get() == track;
    }

    private static boolean isSessionActiveOnMain() {
        synchronized (STATE_LOCK) {
            return activeSession != null && !activeSession.aborted;
        }
    }

    public static void onVideoMediaState(@Nullable Object key, @Nullable Object state) {
        LiveCaptionsMediaId.onVideoState(key, state);
    }

    public static void onRedditCues(View view, @Nullable List<?> cues) {
        if (!enabled || cues == null || cues.isEmpty() || !view.isShown()) {
            return;
        }
        synchronized (STATE_LOCK) {
            WeakReference<AudioTrack> trackRef = currentTrackRefLocked();
            if (trackRef != null) {
                ownCaptionsTrackRef = trackRef;
            } else if (ownCaptionsTrackRef == null) {
                return;
            }
            ownCaptionsLastCueMs = SystemClock.elapsedRealtime();
        }
        MAIN_HANDLER.post(LiveCaptions::stopCurrentTrack);
    }

    /**
     * Called on the audio thread of the player, so it must not wait for anything.
     */
    public static void onAudioWritten(AudioTrack track, ByteBuffer buffer, int start, int written) {
        refreshSettings();
        if (isButtonActive()) {
            notifyButtonPlaying(track);
        }
        if (isCapturing()) {
            ByteBuffer sound = buffer.duplicate().order(buffer.order());
            sound.position(start).limit(start + written);
            captureWritten(track, sound);
        }
    }

    private static void notifyButtonPlaying(AudioTrack track) {
        if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING || !hasResumedActivity()) {
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        final boolean hasOwn;
        synchronized (STATE_LOCK) {
            if (now - lastButtonNotifyMs < BUTTON_NOTIFY_MIN_MS) {
                return;
            }
            lastButtonNotifyMs = now;
            if (!isSameTrack(lastButtonTrackRef, track)) {
                lastButtonTrackRef = new WeakReference<>(track);
            }
            hasOwn = hasSubtitlesInPictureLocked(track) || hasOwnCaptionsLocked(track, now);
        }
        MAIN_HANDLER.post(() -> {
            Activity activity = AutoCaptionsPatch.getResumedActivity();
            if (isButtonActive() && LiveCaptionsVideoView.isUsable(activity)) {
                BUTTON.setHiddenByOwnCaptions(hasOwn);
                BUTTON.onSoundPlaying(activity, now);
            }
        });
    }

    /**
     * The sound is only copied if it is used.
     */
    private static void captureWritten(AudioTrack track, ByteBuffer sound) {
        final int encoding = track.getAudioFormat();
        if (encoding != AudioFormat.ENCODING_PCM_16BIT && encoding != AudioFormat.ENCODING_PCM_FLOAT) {
            return;
        }
        final int sampleRate = track.getSampleRate();
        final int channelCount = track.getChannelCount();
        if (sampleRate <= 0 || channelCount <= 0) {
            return;
        }
        final boolean isPlaying = track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING;
        final long now = SystemClock.elapsedRealtime();
        final boolean hasSound = waitingForSound && PcmConverter.hasAudioAbove(
                sound.duplicate().order(sound.order()), sound.remaining(),
                channelCount, encoding, SOUND_PEAK_THRESHOLD);

        final StartRequest request;
        final LiveCaptionsSession previous;
        synchronized (STATE_LOCK) {
            previous = activeSession;
            if (!isCapturing()) {
                return;
            }
            if (isPlaying) {
                if (activeSession != null && isSameTrack(activeSession.trackRef, track)) {
                    activeSession.enqueue(new AudioChunk(sound, sampleRate, channelCount, encoding));
                    activeTrackLastWriteMs = now;
                    return;
                }
                final long queueMaxBytes = bytesForDuration(sampleRate, channelCount, encoding, QUEUE_MAX_MS);
                if (isSameTrack(pendingStartTrackRef, track)) {
                    pendingChunks.addDropNewest(
                            new AudioChunk(sound, sampleRate, channelCount, encoding), queueMaxBytes);
                    activeTrackLastWriteMs = now;
                    return;
                }
                if (!canStartLocked(track, now)) {
                    return;
                }
                if (!isSameTrack(lastTrackRef, track)) {
                    resetRetryStateLocked();
                    lastTrackRef = new WeakReference<>(track);
                    notReadyTrackRef = null;
                    ownCaptionsTrackRef = null;
                    burnedInTrackRef = null;
                }
                if (!isWaitingToRetryLocked(now, hasSound)) {
                    if (hasSubtitlesInPictureLocked(track) || hasOwnCaptionsLocked(track, now)) {
                        return;
                    }
                    pendingChunks = PRELOAD_BUFFERS.remove(track);
                    if (pendingChunks == null) {
                        pendingChunks = new TrackBuffer();
                    }
                    pendingChunks.addDropNewest(
                            new AudioChunk(sound, sampleRate, channelCount, encoding), queueMaxBytes);
                    pendingStartTrackRef = lastTrackRef;
                    activeTrackRef = lastTrackRef;
                    activeTrackLastWriteMs = now;
                    activeSession = null;
                    request = new StartRequest(++sessionGen, lastTrackRef, queueMaxBytes);
                } else {
                    request = null;
                }
            } else {
                request = null;
            }
            if (request == null) {
                // Keeps the last second, so the first words are not lost when the captions start.
                getOrCreatePreloadBufferLocked(track).addDropOldest(
                        new AudioChunk(sound, sampleRate, channelCount, encoding),
                        bytesForDuration(sampleRate, channelCount, encoding, PRELOAD_MAX_MS));
                return;
            }
        }

        MAIN_HANDLER.post(() -> beginSessionOnMain(request, previous));
        MAIN_HANDLER.removeCallbacks(IDLE_RUNNABLE);
        MAIN_HANDLER.postDelayed(IDLE_RUNNABLE, IDLE_STOP_MS);
    }

    /**
     * Caller must hold {@link #STATE_LOCK}.
     */
    private static boolean canStartLocked(AudioTrack track, long now) {
        if ((activeSession != null || pendingStartTrackRef != null)
                && now - activeTrackLastWriteMs < ACTIVE_TRACK_GRACE_MS) {
            return false;
        }
        if (!hasResumedActivity() || isSameTrack(notReadyTrackRef, track)) {
            return false;
        }
        if (!permissionGranted) {
            if (!permissionRequested) {
                permissionRequested = true;
                MAIN_HANDLER.post(LiveCaptions::requestPermissionOnMain);
            }
            return false;
        }
        return true;
    }

    /**
     * Caller must hold {@link #STATE_LOCK}.
     */
    private static boolean isWaitingToRetryLocked(long now, boolean hasSound) {
        if (now < errorBackoffUntilMs) {
            return true;
        }
        if (waitingForSound) {
            if (now - lastSilentEndMs < QUIET_RETRY_MIN_MS || !hasSound) {
                return true;
            }
            waitingForSound = false;
        }
        return false;
    }

    /**
     * Caller must hold {@link #STATE_LOCK}.
     */
    private static void resetRetryStateLocked() {
        engineFailedNoTextCount = 0;
        waitingForSound = false;
        lastSilentEndMs = 0L;
        errorBackoffUntilMs = 0L;
    }

    /**
     * Caller must hold {@link #STATE_LOCK}.
     *
     * @return If captions pause after too many failures in a row.
     */
    private static boolean onEngineFailedLocked() {
        engineFailedNoTextCount++;
        if (engineFailedNoTextCount < MAX_SILENT_RESTARTS) {
            return false;
        }
        engineFailedNoTextCount = 0;
        errorBackoffUntilMs = SystemClock.elapsedRealtime() + ERROR_BACKOFF_MS;
        return true;
    }

    private static void onButtonTapped() {
        final boolean next = !showing;
        pendingShowingTrue = false;
        showing = next;
        Settings.AUTO_CAPTIONS_SHOWN.save(next);
        refreshSettings();
        if (next) {
            // Ask again if the permission was denied before.
            permissionRequested = false;
            synchronized (STATE_LOCK) {
                resetRetryStateLocked();
                notReadyTrackRef = null;
            }
        }
        syncStateOnMain();
    }

    private static void onEngineChoiceChanged() {
        stopSession();
        synchronized (STATE_LOCK) {
            resetRetryStateLocked();
        }
        nanoUnavailable = false;
        closeEngines();
    }

    private static void requestPermissionOnMain() {
        Activity activity = AutoCaptionsPatch.getResumedActivity();
        if (!LiveCaptionsVideoView.isUsable(activity)) {
            permissionRequested = false;
            return;
        }
        activity.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
    }

    private static void beginSessionOnMain(StartRequest request, @Nullable LiveCaptionsSession previous) {
        MAIN_HANDLER.removeCallbacks(HIDE_RUNNABLE);
        if (previous != null) {
            previous.abort(true);
        }
        abortDraining();
        if (!isCurrent(request)) {
            return;
        }

        if (selectedEngine == CaptionEngineType.GEMINI_NANO) {
            if (nanoUnavailable) {
                startAndroidFallback(request, MSG_NANO_UNAVAILABLE);
            } else {
                startNano(request);
            }
            return;
        }
        checkEngine(request, CaptionEngineType.ANDROID, (engine, availability) -> {
            switch (availability) {
                case READY -> launchSession(request, engine, CaptionEngineType.ANDROID, null);
                case NEEDS_DOWNLOAD -> {
                    markTrackNotReady(request);
                    startDownloadOnce(engine, CaptionEngineType.ANDROID);
                    showStatusOnce(MSG_DOWNLOADING);
                }
                case DOWNLOADING -> {
                    markTrackNotReady(request);
                    showStatusOnce(MSG_DOWNLOADING);
                }
                case UNAVAILABLE -> {
                    markTrackNotReady(request);
                    showStatusOnce(MSG_UNAVAILABLE);
                }
            }
        });
    }

    private static void startNano(StartRequest request) {
        checkEngine(request, CaptionEngineType.GEMINI_NANO, (engine, availability) -> {
            switch (availability) {
                case READY -> launchSession(request, engine, CaptionEngineType.GEMINI_NANO, null);
                case NEEDS_DOWNLOAD -> {
                    startDownloadOnce(engine, CaptionEngineType.GEMINI_NANO);
                    startAndroidFallback(request, MSG_DOWNLOADING);
                }
                case DOWNLOADING -> startAndroidFallback(request, MSG_DOWNLOADING);
                case UNAVAILABLE -> {
                    nanoUnavailable = true;
                    startAndroidFallback(request, MSG_NANO_UNAVAILABLE);
                }
            }
        });
    }

    /**
     * Uses Android while Gemini Nano is downloading or if it is not available.
     *
     * @param messageKey Tells why Gemini Nano is not used.
     */
    private static void startAndroidFallback(StartRequest request, String messageKey) {
        final boolean nanoIsDownloading = MSG_DOWNLOADING.equals(messageKey);
        checkEngine(request, CaptionEngineType.ANDROID, (engine, availability) -> {
            if (availability == CaptionEngine.Availability.READY) {
                launchSession(request, engine, CaptionEngineType.ANDROID, messageKey);
                return;
            }
            markTrackNotReady(request);
            if (nanoIsDownloading || availability == CaptionEngine.Availability.DOWNLOADING) {
                showStatusOnce(MSG_DOWNLOADING);
            } else if (availability == CaptionEngine.Availability.NEEDS_DOWNLOAD) {
                startDownloadOnce(engine, CaptionEngineType.ANDROID);
                showStatusOnce(MSG_DOWNLOADING);
            } else {
                showStatusOnce(MSG_UNAVAILABLE);
            }
        });
    }

    /**
     * Checks if an engine can be used. The callback is not called if the request is no longer current.
     */
    private static void checkEngine(StartRequest request, CaptionEngineType type, EngineStatusCallback callback) {
        cancelCheckStatusTimeout();
        final Runnable timeout = () -> {
            if (!isCurrent(request)) {
                return;
            }
            final boolean failedTooOften;
            synchronized (STATE_LOCK) {
                clearPendingLocked();
                failedTooOften = onEngineFailedLocked();
            }
            if (failedTooOften && type == CaptionEngineType.GEMINI_NANO) {
                nanoUnavailable = true;
            }
            closeEngine(type);
        };
        checkStatusTimeoutRunnable = timeout;
        MAIN_HANDLER.postDelayed(timeout, CHECK_STATUS_TIMEOUT_MS);

        CaptionEngine engine = ensureEngine(type);
        engine.checkStatus(DEFAULT_LANGUAGE, availability -> {
            if (!isCurrent(request)) {
                return;
            }
            cancelCheckStatusTimeout();
            callback.onStatus(engine, availability);
        });
    }

    /**
     * @return If captions of the request can still start. Anything that stops captions changes the generation.
     */
    private static boolean isCurrent(StartRequest request) {
        synchronized (STATE_LOCK) {
            return request.gen == sessionGen && pendingStartTrackRef != null;
        }
    }

    private static void markTrackNotReady(StartRequest request) {
        synchronized (STATE_LOCK) {
            clearPendingLocked();
            notReadyTrackRef = request.trackRef;
        }
    }

    /**
     * Caller must hold {@link #STATE_LOCK}.
     */
    private static void clearPendingLocked() {
        sessionGen++;
        pendingStartTrackRef = null;
        pendingChunks = null;
        activeTrackRef = null;
    }

    private static void startDownloadOnce(CaptionEngine engine, CaptionEngineType type) {
        if (!DOWNLOAD_STARTED_ENGINES.add(type)) {
            return;
        }
        engine.download(DEFAULT_LANGUAGE, new CaptionEngine.DownloadCallback() {
            @Override
            public void onComplete() {
                // Start captions of the video that waited for the download.
                synchronized (STATE_LOCK) {
                    notReadyTrackRef = null;
                }
            }

            @Override
            public void onError() {
                Logger.printInfo(() -> "Caption model download failed: " + type);
                // Try again with the next video.
                DOWNLOAD_STARTED_ENGINES.remove(type);
            }
        });
    }

    private static void launchSession(
            StartRequest request,
            CaptionEngine engine,
            CaptionEngineType type,
            @Nullable String statusMessageKey) {
        ParcelFileDescriptor[] pipe = createPipe();
        if (pipe == null) {
            synchronized (STATE_LOCK) {
                clearPendingLocked();
                onEngineFailedLocked();
            }
            return;
        }
        ParcelFileDescriptor readFd = pipe[0];
        ParcelFileDescriptor writeFd = pipe[1];
        LiveCaptionsSession session = new LiveCaptionsSession(
                request.trackRef, engine, DEFAULT_LANGUAGE, writeFd, request.queueMaxBytes, MAIN_HANDLER);

        synchronized (STATE_LOCK) {
            if (!isCurrent(request) || !isCapturing()) {
                CaptionEngines.close(readFd);
                CaptionEngines.close(writeFd);
                return;
            }
            session.drainFrom(pendingChunks);
            pendingChunks = null;
            pendingStartTrackRef = null;
            activeSession = session;
        }

        MAIN_HANDLER.removeCallbacks(HIDE_RUNNABLE);
        MAIN_HANDLER.removeCallbacks(BANNER_TIMEOUT_RUNNABLE);
        statusBannerActive = false;
        closeLangFilter();
        BURNED_IN.onVideoChanged();
        usingNano = type == CaptionEngineType.GEMINI_NANO;
        nanoRawAccumulated = "";
        LINES.reset();
        segmentEndsSentence = true;
        if (usingNano) {
            langFilter = new LiveCaptionsLanguage(Utils.getContext(), new LiveCaptionsLanguage.Callback() {
                @Override
                public void onDecided(@Nullable String primaryTag, boolean confident) {
                    if (!isSessionLive(session)) {
                        return;
                    }
                    LINES.keepCurrentSegmentOnly();
                    updateOverlayIfVisible();
                    if (confident) {
                        maybeRestartForLanguage(session, primaryTag);
                    }
                }

                @Override
                public void onChecked(String text, boolean isFinal, boolean show, @Nullable String switchedToTag) {
                    if (!isSessionLive(session)) {
                        return;
                    }
                    if (show) {
                        applyFormattedText(text, isFinal);
                    } else {
                        LINES.clearPreviousPartial();
                    }
                    if (switchedToTag != null) {
                        maybeRestartForLanguage(session, switchedToTag);
                    }
                }
            });
        }
        Activity activity = AutoCaptionsPatch.getResumedActivity();
        if (activity != null) {
            OVERLAY.onActivityResumed(activity);
        }
        LINES.setWidth(OVERLAY.getCaptionAvailableWidth());
        OVERLAY.hide();
        if (statusMessageKey != null) {
            showStatusOnce(statusMessageKey);
        }

        session.startWorker();
        engine.start(readFd, DEFAULT_LANGUAGE, listenerForRun(session, ++session.engineRunId));
    }

    /**
     * @return Read and write end, or null if the app has too many open files.
     */
    @Nullable
    private static ParcelFileDescriptor[] createPipe() {
        try {
            return ParcelFileDescriptor.createPipe();
        } catch (IOException ex) {
            Logger.printException(() -> "createPipe failure", ex);
            return null;
        }
    }

    private static CaptionEngine.Listener listenerForRun(LiveCaptionsSession session, int runId) {
        return new CaptionEngine.Listener() {
            @Override
            public void onPartial(String text) {
                if (session.engineRunId == runId) {
                    handleText(session, text, false);
                }
            }

            @Override
            public void onFinal(String text) {
                if (session.engineRunId == runId) {
                    handleText(session, text, true);
                }
            }

            @Override
            public void onDone() {
                if (session.engineRunId == runId) {
                    handleEngineFinished(session, false);
                }
            }

            @Override
            public void onError(boolean noSpeech) {
                if (session.engineRunId == runId) {
                    handleEngineFinished(session, !noSpeech);
                }
            }
        };
    }

    private static void maybeRestartForLanguage(LiveCaptionsSession session, @Nullable String primaryTag) {
        if (!usingNano || session.restartedForLanguage || !isSessionLive(session)) {
            return;
        }
        if (primaryTag == null || primaryTag.isEmpty() || "en".equals(primaryTag)) {
            return;
        }
        String targetLocale = NANO_LOCALES.get(primaryTag);
        if (targetLocale == null
                || targetLocale.equals(session.locale)
                || UNAVAILABLE_NANO_LOCALES.contains(targetLocale)) {
            return;
        }
        session.restartedForLanguage = true;
        session.beginSwap();
        session.engine.stop();
        restartEngineWithLocale(session, targetLocale, true);
    }

    private static void restartEngineWithLocale(LiveCaptionsSession session, String locale, boolean allowFallback) {
        final int runId = ++session.engineRunId;
        session.scheduleRestartTimeout(
                () -> handleRestartFailure(session, locale, allowFallback), CHECK_STATUS_TIMEOUT_MS);

        session.engine.checkStatus(locale, availability -> {
            if (!isSessionLive(session) || session.engineRunId != runId) {
                return;
            }
            session.cancelRestartTimeout();
            ParcelFileDescriptor[] pipe =
                    availability == CaptionEngine.Availability.READY ? createPipe() : null;
            if (pipe == null) {
                handleRestartFailure(session, locale, allowFallback);
                return;
            }
            LINES.clearPreviousPartial();
            LINES.endSegment();
            session.locale = locale;
            session.completeSwap(pipe[1]);
            session.engine.start(pipe[0], locale, listenerForRun(session, runId));
        });
    }

    private static void handleRestartFailure(
            LiveCaptionsSession session, String failedLocale, boolean allowFallback) {
        if (allowFallback) {
            UNAVAILABLE_NANO_LOCALES.add(failedLocale);
            restartEngineWithLocale(session, DEFAULT_LANGUAGE, false);
            return;
        }
        handleEngineFinished(session, true);
    }

    private static void handleText(LiveCaptionsSession session, String text, boolean isFinal) {
        if (!isSessionLive(session)) {
            return;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        if (!session.gotAnyText) {
            session.gotAnyText = true;
            synchronized (STATE_LOCK) {
                if (activeSession == session) {
                    resetRetryStateLocked();
                }
            }
        }

        if (LiveCaptionsText.isFillerOnly(trimmed)) {
            if (isFinal) {
                LINES.clearPreviousPartial();
            }
            return;
        }
        BURNED_IN.onSpokenText(trimmed);

        if (usingNano && langFilter != null && !langFilter.isBypass()) {
            if (!langFilter.isDecided()) {
                feedFormattedText(trimmed, isFinal);
                String combined;
                if (isFinal) {
                    nanoRawAccumulated = nanoRawAccumulated.isEmpty()
                            ? trimmed
                            : nanoRawAccumulated + " " + trimmed;
                    combined = nanoRawAccumulated;
                } else {
                    combined = nanoRawAccumulated.isEmpty()
                            ? trimmed
                            : nanoRawAccumulated + " " + trimmed;
                }
                langFilter.onTextForDecision(combined);
                return;
            }
            langFilter.checkPostDecision(trimmed, isFinal);
            return;
        }

        applyFormattedText(trimmed, isFinal);
    }

    private static void feedFormattedText(String trimmed, boolean isFinal) {
        LINES.setWidth(OVERLAY.getCaptionAvailableWidth());
        final long now = SystemClock.elapsedRealtime();
        if (isFinal) {
            String formatted = LiveCaptionsText.formatFinal(trimmed);
            segmentEndsSentence = endsSentence(formatted);
            LINES.onFinal(formatted, now);
        } else {
            String formatted = LiveCaptionsText.formatPartial(trimmed, segmentEndsSentence);
            LINES.onPartial(formatted, now);
        }
    }

    private static void applyFormattedText(String trimmed, boolean isFinal) {
        feedFormattedText(trimmed, isFinal);
        updateOverlayIfVisible();
    }

    private static void updateOverlayIfVisible() {
        if (!statusBannerActive && isCapturing() && hasResumedActivity()) {
            if (usingNano && langFilter != null && !langFilter.isBypass() && !langFilter.isDecided()) {
                return;
            }
            OVERLAY.setCaption(LINES.getLine1(), LINES.getLine2());
        }
    }

    private static boolean endsSentence(String text) {
        if (text.isEmpty()) {
            return true;
        }
        final char last = text.charAt(text.length() - 1);
        return last == '.' || last == '!' || last == '?';
    }

    private static boolean isSessionLive(LiveCaptionsSession session) {
        return !session.aborted && (session == drainingSession || isActiveSession(session));
    }

    private static void closeLangFilter() {
        LiveCaptionsLanguage old = langFilter;
        langFilter = null;
        if (old != null) {
            old.close();
        }
    }

    private static void handleEngineFinished(LiveCaptionsSession session, boolean isError) {
        final boolean wasActive;
        final boolean wasDraining = drainingSession == session;
        synchronized (STATE_LOCK) {
            wasActive = activeSession == session;
            if (wasActive) {
                activeSession = null;
                if (session.gotAnyText) {
                    resetRetryStateLocked();
                } else if (!isError) {
                    waitingForSound = true;
                    lastSilentEndMs = SystemClock.elapsedRealtime();
                } else {
                    onEngineFailedLocked();
                }
            }
        }
        if (wasDraining) {
            drainingSession = null;
        }
        if (wasActive || wasDraining) {
            closeLangFilter();
            session.abort(false);
        }
    }

    private static void onIdleCheck() {
        LiveCaptionsSession sessionToDrain;
        final long now = SystemClock.elapsedRealtime();
        boolean clearedPending = false;
        synchronized (STATE_LOCK) {
            if (activeSession == null && pendingStartTrackRef == null) {
                return;
            }
            final long elapsed = now - activeTrackLastWriteMs;
            if (elapsed < IDLE_STOP_MS) {
                MAIN_HANDLER.postDelayed(IDLE_RUNNABLE, IDLE_STOP_MS - elapsed);
                return;
            }
            if (activeSession == null) {
                clearPendingLocked();
                clearedPending = true;
                sessionToDrain = null;
            } else {
                sessionToDrain = activeSession;
                activeSession = null;
                activeTrackRef = null;
            }
        }
        if (clearedPending) {
            cancelCheckStatusTimeout();
            return;
        }
        abortDraining();
        drainingSession = sessionToDrain;
        sessionToDrain.finishInput();
        MAIN_HANDLER.removeCallbacks(HIDE_RUNNABLE);
        MAIN_HANDLER.postDelayed(HIDE_RUNNABLE, HIDE_AFTER_IDLE_MS);
    }

    private static void abortDraining() {
        LiveCaptionsSession draining = drainingSession;
        drainingSession = null;
        if (draining != null) {
            draining.abort(true);
        }
    }

    private static void onHideTimeout() {
        abortDraining();
        closeLangFilter();
        nanoRawAccumulated = "";
        LINES.reset();
        segmentEndsSentence = true;
        if (!statusBannerActive) {
            OVERLAY.hide();
        }
    }

    private static void onBannerTimeout() {
        statusBannerActive = false;
        if (isSessionActiveOnMain() && isCapturing() && hasResumedActivity()) {
            updateOverlayIfVisible();
        } else {
            OVERLAY.hide();
        }
    }

    /**
     * Stops captions and removes them from the video.
     */
    private static void stopSession() {
        MAIN_HANDLER.removeCallbacks(IDLE_RUNNABLE);
        MAIN_HANDLER.removeCallbacks(HIDE_RUNNABLE);
        MAIN_HANDLER.removeCallbacks(BANNER_TIMEOUT_RUNNABLE);
        cancelCheckStatusTimeout();
        LiveCaptionsSession session;
        synchronized (STATE_LOCK) {
            session = activeSession;
            activeSession = null;
            clearPendingLocked();
            PRELOAD_BUFFERS.clear();
            notReadyTrackRef = null;
        }
        if (session != null) {
            session.abort(true);
        }
        abortDraining();
        closeLangFilter();
        nanoRawAccumulated = "";
        statusBannerActive = false;
        LINES.reset();
        segmentEndsSentence = true;
        OVERLAY.hide();
    }

    private static void showStatusOnce(String stringKey) {
        if (!SHOWN_MESSAGES.add(stringKey)) {
            return;
        }
        statusBannerActive = true;
        OVERLAY.showStatus(str(stringKey));
        MAIN_HANDLER.removeCallbacks(BANNER_TIMEOUT_RUNNABLE);
        MAIN_HANDLER.postDelayed(BANNER_TIMEOUT_RUNNABLE, STATUS_BANNER_MS);
    }

    private static CaptionEngine ensureEngine(CaptionEngineType type) {
        CaptionEngine engine = ENGINES.get(type);
        if (engine == null) {
            Context context = Utils.getContext();
            engine = type == CaptionEngineType.GEMINI_NANO
                    ? CaptionEngines.createNanoEngine(context)
                    : new CaptionPlatformEngine(context);
            ENGINES.put(type, engine);
        }
        return engine;
    }

    private static void closeEngine(CaptionEngineType type) {
        CaptionEngine engine = ENGINES.remove(type);
        if (engine != null) {
            engine.close();
            // Closing can cancel the download.
            DOWNLOAD_STARTED_ENGINES.remove(type);
        }
    }

    private static void closeEngines() {
        for (CaptionEngineType type : CaptionEngineType.values()) {
            closeEngine(type);
        }
    }

    private static void cancelCheckStatusTimeout() {
        Runnable r = checkStatusTimeoutRunnable;
        checkStatusTimeoutRunnable = null;
        if (r != null) {
            MAIN_HANDLER.removeCallbacks(r);
        }
    }

    private static boolean isActiveSession(LiveCaptionsSession session) {
        synchronized (STATE_LOCK) {
            return activeSession == session;
        }
    }

    private static boolean hasResumedActivity() {
        return LiveCaptionsVideoView.isUsable(AutoCaptionsPatch.getResumedActivity());
    }

    /**
     * Caller must hold {@link #STATE_LOCK}.
     */
    private static TrackBuffer getOrCreatePreloadBufferLocked(AudioTrack track) {
        TrackBuffer buffer = PRELOAD_BUFFERS.get(track);
        if (buffer != null) {
            return buffer;
        }
        while (PRELOAD_BUFFERS.size() >= PRELOAD_MAX_TRACKS) {
            Iterator<AudioTrack> it = PRELOAD_BUFFERS.keySet().iterator();
            if (!it.hasNext()) {
                break;
            }
            it.next();
            it.remove();
        }
        buffer = new TrackBuffer();
        PRELOAD_BUFFERS.put(track, buffer);
        return buffer;
    }

    private static long bytesForDuration(int sampleRate, int channels, int encoding, long durationMs) {
        final int bytesPerSample = encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : 2;
        final long bytesPerSec = (long) sampleRate * channels * bytesPerSample;
        return Math.max(1L, (bytesPerSec * durationMs) / 1000L);
    }
}
