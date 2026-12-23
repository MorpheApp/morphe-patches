/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4080
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 * 
 * Niconico-style live/replay comments implementation is adapted from
 * https://github.com/david419kr/niconico-yt-morphe-patches (GPLv3)
 * Feature design is based on david419kr/niconico-yt (MIT License)
 */

package app.morphe.extension.youtube.niconicocomments;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.youtube.patches.LiveChatTranslatePatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.VideoState;

/**
 * Connects the player hooks, the chat source and the overlay view.
 */
@SuppressWarnings("unused")
public final class NiconicoCommentsController {

    public enum CommentFilter {
        ALL,
        TEXT_ONLY,
        EMOJI_ONLY,
    }

    private static final long SEEK_THRESHOLD_MS = 12_000;
    private static final Object SOURCE_LOCK = new Object();
    private static final Object VIDEO_CLOCK_LOCK = new Object();
    /**
     * Layout that YouTube keeps above the player overlays. Unlike the controls overlay,
     * it stays in the player while in picture-in-picture.
     */
    private static final int PIP_OVERLAY_ROOT_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "player_overlays_custom_views_container");

    private static WeakReference<ViewGroup> overlayRootRef = new WeakReference<>(null);
    private static WeakReference<NiconicoCommentsOverlayView> overlayViewRef = new WeakReference<>(null);

    /** Increased when the comments are cleared, so comments still being filtered or translated are dropped. */
    private static final AtomicInteger commentGeneration = new AtomicInteger();
    private static volatile String currentVideoId = "";
    private static volatile PlayerType playerType = PlayerType.NONE;
    private static volatile boolean portrait;
    private static volatile boolean videoPlaying;
    // Main thread only.
    private static boolean observersRegistered;
    /** Settings that change the comments the chat source loads, or null before the first view update. */
    @Nullable
    private static Integer sourceConfigHash;

    // Guarded by VIDEO_CLOCK_LOCK.
    private static long sampledVideoTimeMs = -1;
    private static long sampleElapsedRealtimeMs;
    private static double playbackRate = 1.0;

    // Guarded by SOURCE_LOCK.
    @Nullable
    private static YouTubeChatSource activeSource;
    @Nullable
    private static Thread activeSourceThread;
    private static String completedSourceVideoId = "";

    private static final YouTubeChatSource.Listener CHAT_LISTENER = new YouTubeChatSource.Listener() {
        @Override
        public long getVideoTimeMs() {
            return getVideoTime();
        }

        @Override
        public void onComments(String videoId, List<NiconicoComment> comments, long liveSpreadWindowMs) {
            NiconicoCommentsOverlayView view = overlayViewRef.get();
            if (view == null || !isAcceptingComments(videoId, liveSpreadWindowMs)) {
                return;
            }
            List<NiconicoComment> filtered = NiconicoCommentFilter.filter(
                    comments, Settings.NICONICO_COMMENTS_FILTER.get());
            List<NiconicoComment> shownComments = removeLongComments(filtered,
                    SeekBarPreference.clampToRange(Settings.NICONICO_COMMENTS_MAX_LENGTH));
            if (shownComments.isEmpty()) {
                return;
            }

            // Comments of an earlier generation were loaded before the comments were cleared.
            final int generation = commentGeneration.get();
            Consumer<List<NiconicoComment>> addComments = readyComments -> view.post(() -> {
                if (generation == commentGeneration.get() && isAcceptingComments(videoId, liveSpreadWindowMs)) {
                    view.addComments(readyComments, liveSpreadWindowMs);
                }
            });
            if (Settings.NICONICO_COMMENTS_TRANSLATE.get()) {
                NiconicoCommentTranslator.translateBatchAsync(shownComments, addComments);
            } else {
                addComments.accept(shownComments);
            }
        }

        @Override
        public void onReplayReset(String videoId) {
            NiconicoCommentsOverlayView view = overlayViewRef.get();
            if (view != null && videoId.equals(currentVideoId)) {
                commentGeneration.incrementAndGet();
                view.post(view::clearComments);
            }
        }
    };

    private NiconicoCommentsController() {
    }

    private static boolean isAcceptingComments(String videoId, long liveSpreadWindowMs) {
        return Settings.NICONICO_COMMENTS_SHOWN.get() && videoId.equals(currentVideoId)
                && shouldAcceptComments(liveSpreadWindowMs, videoPlaying, isPlayerShowingComments());
    }

    static boolean shouldAcceptComments(long liveSpreadWindowMs, boolean playing, boolean visible) {
        // Replay uses zero and must keep its lookahead even while paused or minimized.
        return liveSpreadWindowMs <= 0 || (playing && visible);
    }

    static List<NiconicoComment> removeLongComments(List<NiconicoComment> comments, int maxLength) {
        if (maxLength >= Settings.NICONICO_COMMENTS_MAX_LENGTH_NO_LIMIT) {
            return comments;
        }
        List<NiconicoComment> shortComments = new ArrayList<>(comments.size());
        for (NiconicoComment comment : comments) {
            if (comment.length() <= maxLength) {
                shortComments.add(comment);
            }
        }
        return shortComments;
    }

    /**
     * Injection point.
     */
    public static void initialize(ViewGroup overlayRoot) {
        if (!Settings.NICONICO_COMMENTS.get()) return;

        try {
            if (!observersRegistered) {
                observersRegistered = true;
                PlayerType.getOnChange().addObserver(NiconicoCommentsController::setPlayerType);
                VideoState.getOnChange().addObserver(NiconicoCommentsController::setVideoState);
                VideoInformation.onPlaybackSpeedChange.addObserver(NiconicoCommentsController::setPlaybackRate);
                setPlaybackRate(VideoInformation.getPlaybackSpeed());
            }

            portrait = isPortrait(overlayRoot.getResources().getConfiguration());
            NiconicoCommentsOverlayView view = new NiconicoCommentsOverlayView(overlayRoot.getContext());
            view.setVideoId(currentVideoId);
            view.setClickable(false);
            view.setFocusable(false);
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            overlayRoot.addView(view, 0, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            overlayRootRef = new WeakReference<>(overlayRoot);
            overlayViewRef = new WeakReference<>(view);

            setPlayerType(PlayerType.getCurrent());
            setVideoState(VideoState.getCurrent());
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void newVideoLoaded(String videoId) {
        if (!Settings.NICONICO_COMMENTS.get()) return;

        try {
            if (videoId.equals(currentVideoId)) return;

            currentVideoId = videoId;
            commentGeneration.incrementAndGet();
            synchronized (VIDEO_CLOCK_LOCK) {
                sampledVideoTimeMs = -1;
                sampleElapsedRealtimeMs = SystemClock.elapsedRealtime();
            }
            synchronized (SOURCE_LOCK) {
                completedSourceVideoId = "";
                stopChatSourceLocked();
            }

            NiconicoCommentsOverlayView view = overlayViewRef.get();
            if (view != null) {
                view.post(() -> {
                    view.setVideoId(videoId);
                    applyViewState(view);
                    maybeStartChatSource();
                });
            }
        } catch (Exception ex) {
            Logger.printException(() -> "newVideoLoaded failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void setVideoTime(long videoTimeMs) {
        if (!Settings.NICONICO_COMMENTS.get()) return;

        try {
            final long nowMs = SystemClock.elapsedRealtime();
            final boolean seeked;
            final boolean startedPlaying;
            synchronized (VIDEO_CLOCK_LOCK) {
                final long predictedVideoTimeMs = getVideoTimeLocked(nowMs);
                seeked = predictedVideoTimeMs >= 0
                        && Math.abs(videoTimeMs - predictedVideoTimeMs) > SEEK_THRESHOLD_MS;
                // The video state is first reported when it changes, so it is unknown while
                // the first video plays. Until then, a video time that moves forward means playing.
                startedPlaying = !videoPlaying && VideoState.getCurrent() == null
                        && sampledVideoTimeMs >= 0 && videoTimeMs > sampledVideoTimeMs;
                if (startedPlaying) {
                    videoPlaying = true;
                }
                sampledVideoTimeMs = videoTimeMs;
                sampleElapsedRealtimeMs = nowMs;
            }
            if (startedPlaying) {
                updateViewState();
            }

            NiconicoCommentsOverlayView view = overlayViewRef.get();
            if (view != null) {
                if (seeked) {
                    commentGeneration.incrementAndGet();
                    view.post(view::clearComments);
                } else {
                    view.postInvalidateOnAnimation();
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setVideoTime failure", ex);
        }
    }

    private static boolean isPortrait(Configuration configuration) {
        return configuration.orientation == Configuration.ORIENTATION_PORTRAIT;
    }

    /**
     * Called by the overlay when the configuration changes, such as when the screen is rotated.
     */
    static void onConfigurationChanged(Configuration configuration) {
        final boolean nextPortrait = isPortrait(configuration);
        if (portrait == nextPortrait) {
            return;
        }
        portrait = nextPortrait;
        if (Settings.NICONICO_COMMENTS_SEPARATE_PORTRAIT.get()) {
            // Its sliders change the values of the previous orientation.
            NiconicoCommentsToggleButton.dismissQuickSettings();
        }
        updateViewState();
        maybeStartChatSource();
    }

    /**
     * @return If the player is in picture-in-picture and comments are shown there, or the full size
     *         player is open and comments are shown in the current orientation.
     */
    private static boolean isPlayerShowingComments() {
        PlayerType type = playerType;
        if (type == PlayerType.WATCH_WHILE_PICTURE_IN_PICTURE) {
            return Settings.NICONICO_COMMENTS_PIP.get();
        }
        return type.isMaximizedOrFullscreen() && (!portrait || Settings.NICONICO_COMMENTS_PORTRAIT.get());
    }

    /**
     * @return If the portrait font size, travel duration and display area are used.
     */
    static boolean usesPortraitSettings() {
        return portrait && Settings.NICONICO_COMMENTS_SEPARATE_PORTRAIT.get();
    }

    static IntegerSetting getFontSizeSetting() {
        return usesPortraitSettings()
                ? Settings.NICONICO_COMMENTS_PORTRAIT_FONT_SIZE
                : Settings.NICONICO_COMMENTS_FONT_SIZE;
    }

    static IntegerSetting getTravelDurationSetting() {
        return usesPortraitSettings()
                ? Settings.NICONICO_COMMENTS_PORTRAIT_TRAVEL_DURATION
                : Settings.NICONICO_COMMENTS_TRAVEL_DURATION;
    }

    static IntegerSetting getDisplayAreaSetting() {
        return usesPortraitSettings()
                ? Settings.NICONICO_COMMENTS_PORTRAIT_DISPLAY_AREA
                : Settings.NICONICO_COMMENTS_DISPLAY_AREA;
    }

    private static void setPlayerType(PlayerType type) {
        playerType = type;
        updateViewState();
        maybeStartChatSource();
    }

    private static void setVideoState(@Nullable VideoState state) {
        final boolean nextPlaying = state == VideoState.PLAYING;
        final long nowMs = SystemClock.elapsedRealtime();
        synchronized (VIDEO_CLOCK_LOCK) {
            if (videoPlaying && !nextPlaying) {
                sampledVideoTimeMs = getVideoTimeLocked(nowMs);
            }
            sampleElapsedRealtimeMs = nowMs;
            videoPlaying = nextPlaying;
        }
        updateViewState();
    }

    private static void setPlaybackRate(float rate) {
        final long nowMs = SystemClock.elapsedRealtime();
        synchronized (VIDEO_CLOCK_LOCK) {
            // Keep the position reached at the old rate.
            if (sampledVideoTimeMs >= 0 && videoPlaying) {
                sampledVideoTimeMs = getVideoTimeLocked(nowMs);
            }
            sampleElapsedRealtimeMs = nowMs;
            playbackRate = sanitizePlaybackRate(rate);
        }

        NiconicoCommentsOverlayView view = overlayViewRef.get();
        if (view != null) {
            view.postInvalidateOnAnimation();
        }
    }

    /**
     * @return The interpolated video time, or -1 if no time is known for the current video.
     */
    static long getVideoTime() {
        final long nowMs = SystemClock.elapsedRealtime();
        synchronized (VIDEO_CLOCK_LOCK) {
            return getVideoTimeLocked(nowMs);
        }
    }

    private static long getVideoTimeLocked(long nowMs) {
        if (sampledVideoTimeMs < 0 || !videoPlaying) {
            return sampledVideoTimeMs;
        }
        return interpolateVideoTime(sampledVideoTimeMs,
                Math.max(0, nowMs - sampleElapsedRealtimeMs), playbackRate);
    }

    static long interpolateVideoTime(long sampledTimeMs, long elapsedRealtimeMs, double rate) {
        if (elapsedRealtimeMs <= 0) {
            return sampledTimeMs;
        }

        final double advancedVideoTimeMs = elapsedRealtimeMs * sanitizePlaybackRate(rate);
        if (advancedVideoTimeMs >= Long.MAX_VALUE - sampledTimeMs) {
            return Long.MAX_VALUE;
        }
        return sampledTimeMs + Math.round(advancedVideoTimeMs);
    }

    static double sanitizePlaybackRate(double rate) {
        return rate > 0.0 && !Double.isInfinite(rate) ? rate : 1.0;
    }

    /**
     * Shows or hides the comments.
     */
    static void toggleCommentsShown() {
        final boolean shown = !Settings.NICONICO_COMMENTS_SHOWN.get();
        Settings.NICONICO_COMMENTS_SHOWN.save(shown);

        synchronized (SOURCE_LOCK) {
            if (shown) {
                // Retry a video whose source ended, such as after a network error.
                completedSourceVideoId = "";
            } else {
                stopChatSourceLocked();
            }
        }

        NiconicoCommentsOverlayView view = overlayViewRef.get();
        if (view != null && !shown) {
            commentGeneration.incrementAndGet();
            view.clearComments();
        }
        updateViewState();
        maybeStartChatSource();
    }

    /**
     * Applies the current settings and player state to the overlay.
     * Can be called from any thread.
     */
    static void updateViewState() {
        NiconicoCommentsOverlayView view = overlayViewRef.get();
        if (view != null) {
            Utils.runOnMainThread(() -> applyViewState(view));
        }
    }

    private static void applyViewState(NiconicoCommentsOverlayView view) {
        final boolean pictureInPicture = playerType == PlayerType.WATCH_WHILE_PICTURE_IN_PICTURE
                && Settings.NICONICO_COMMENTS_PIP.get();
        moveOverlay(view, pictureInPicture);
        view.setPictureInPicture(pictureInPicture);
        view.setCommentFontSizeSp(SeekBarPreference.clampToRange(getFontSizeSetting()));
        view.setCommentFontColor(getFontColor());
        view.setTranslationColor(getTranslationColor());
        view.setCommentOpacityPercent(SeekBarPreference.clampToRange(Settings.NICONICO_COMMENTS_OPACITY));
        view.setTravelDurationSeconds(SeekBarPreference.clampToRange(getTravelDurationSetting()));
        view.setDisplayAreaPercent(SeekBarPreference.clampToRange(getDisplayAreaSetting()));
        view.setHideCrowdedComments(Settings.NICONICO_COMMENTS_HIDE_CROWDED.get());
        view.setMaxRefreshRate(SeekBarPreference.clampToRange(Settings.NICONICO_COMMENTS_MAX_REFRESH_RATE));
        view.setOverlayActive(Settings.NICONICO_COMMENTS_SHOWN.get()
                && isPlayerShowingComments() && !currentVideoId.isEmpty());
        view.setVideoPlaying(videoPlaying);

        // Loaded comments have the previous filter and translation, so the chat is loaded again.
        final int nextSourceConfigHash = getSourceConfigHash();
        final boolean sourceConfigChanged = sourceConfigHash != null && sourceConfigHash != nextSourceConfigHash;
        sourceConfigHash = nextSourceConfigHash;
        if (sourceConfigChanged) {
            restartChatSource(view);
        }
    }

    private static int getFontColor() {
        try {
            // Opacity has its own setting.
            return Color.parseColor(Settings.NICONICO_COMMENTS_FONT_COLOR.get()) | 0xFF000000;
        } catch (IllegalArgumentException ex) {
            Logger.printException(() -> "Invalid comment font color", ex);
            Settings.NICONICO_COMMENTS_FONT_COLOR.resetToDefault();
            return Color.parseColor(Settings.NICONICO_COMMENTS_FONT_COLOR.defaultValue);
        }
    }

    /**
     * @return Transparent if translations have the color of their comment.
     */
    private static int getTranslationColor() {
        String textColor = Settings.NICONICO_COMMENTS_TRANSLATE_TEXT_COLOR.get();
        if (LiveChatTranslatePatch.TEXT_COLOR_MESSAGE.equals(textColor)) {
            return Color.TRANSPARENT;
        }
        StringSetting setting = LiveChatTranslatePatch.TEXT_COLOR_CUSTOM.equals(textColor)
                ? Settings.NICONICO_COMMENTS_TRANSLATE_COLOR
                : Settings.NICONICO_COMMENTS_TRANSLATE_TEXT_COLOR;
        try {
            // Opacity has its own setting.
            return Color.parseColor(setting.get()) | 0xFF000000;
        } catch (IllegalArgumentException ex) {
            Logger.printException(() -> "Invalid comment translation color", ex);
            setting.resetToDefault();
            return Color.TRANSPARENT;
        }
    }

    private static int getSourceConfigHash() {
        return Objects.hash(
                Settings.NICONICO_COMMENTS_FILTER.get(),
                Settings.NICONICO_COMMENTS_TRANSLATE.get(),
                Settings.TRANSLATE_LANGUAGE.get(),
                Settings.TRANSLATE_EXCLUDE.get(),
                Settings.TRANSLATE_PROVIDER.get(),
                Settings.NICONICO_COMMENTS_TRANSLATE_STYLE.get()
        );
    }

    private static void restartChatSource(NiconicoCommentsOverlayView view) {
        commentGeneration.incrementAndGet();
        synchronized (SOURCE_LOCK) {
            completedSourceVideoId = "";
            stopChatSourceLocked();
        }
        view.clearComments();
        maybeStartChatSource();
    }

    /**
     * YouTube removes the controls overlay, which holds the comments, from the player while in
     * picture-in-picture. The comments move to a layout that stays in the player, and back afterward.
     */
    private static void moveOverlay(NiconicoCommentsOverlayView view, boolean pictureInPicture) {
        ViewGroup parent = pictureInPicture ? findPictureInPictureOverlayRoot() : overlayRootRef.get();
        if (parent == null || parent == view.getParent()) {
            return;
        }
        if (view.getParent() instanceof ViewGroup currentParent) {
            currentParent.removeView(view);
        }
        parent.addView(view, 0, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    @Nullable
    private static ViewGroup findPictureInPictureOverlayRoot() {
        Activity activity = Utils.getActivity();
        return activity == null ? null : activity.findViewById(PIP_OVERLAY_ROOT_ID);
    }

    /**
     * Starts loading the chat of the current video, if the player shows comments.
     */
    private static void maybeStartChatSource() {
        String videoId = currentVideoId;
        if (!Settings.NICONICO_COMMENTS_SHOWN.get() || !isPlayerShowingComments()
                || videoId.isEmpty() || overlayViewRef.get() == null) {
            return;
        }

        synchronized (SOURCE_LOCK) {
            if (videoId.equals(completedSourceVideoId) || activeSource != null) {
                return;
            }

            YouTubeChatSource source = new YouTubeChatSource(videoId, CHAT_LISTENER);
            Thread thread = createSourceThread(source, videoId);
            activeSource = source;
            activeSourceThread = thread;
            thread.start();
        }
    }

    /**
     * @return A thread that runs the source, and marks the chat of the video as loaded once it ends.
     */
    private static Thread createSourceThread(YouTubeChatSource source, String videoId) {
        Thread thread = new Thread(() -> {
            try {
                source.run();
            } finally {
                synchronized (SOURCE_LOCK) {
                    if (activeSource == source) {
                        activeSource = null;
                        activeSourceThread = null;
                        completedSourceVideoId = videoId;
                    }
                }
            }
        }, "NiconicoYouTubeChat");
        thread.setDaemon(true);
        return thread;
    }

    private static void stopChatSourceLocked() {
        if (activeSource != null) {
            activeSource.stop();
            activeSource = null;
        }
        if (activeSourceThread != null) {
            activeSourceThread.interrupt();
            activeSourceThread = null;
        }
    }
}
