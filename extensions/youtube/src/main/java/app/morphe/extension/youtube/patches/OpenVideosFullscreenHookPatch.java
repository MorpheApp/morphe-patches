/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.VideoInformation.PlaybackController;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

@SuppressWarnings("unused")
public class OpenVideosFullscreenHookPatch {

    public enum OpenFullscreenMode {
        DISABLED,
        PORTRAIT,
        LANDSCAPE,
    }

    public interface FullscreenInterface {
        void patch_exitFullscreen();
        void patch_enterFullscreen();
    }

    private static volatile WeakReference<FullscreenInterface> fullscreenInterfaceRef = new WeakReference<>(null);

    @Nullable
    private static volatile Boolean openNextVideoFullscreen;

    public static void setFullscreenInterface(FullscreenInterface fullscreenInterface) {
        fullscreenInterfaceRef = new WeakReference<>(fullscreenInterface);
    }

    private static final int MINIMIZED_START_TIMEOUT_MILLISECONDS = 10_000;

    private record MinimizedStart(String videoId) {}

    @Nullable
    private static MinimizedStart videoToKeepMinimized;

    /** Explicit queue starts preserve browsing even with automatic fullscreen enabled. */
    public static void keepVideoMinimized(@Nullable String videoId) {
        MinimizedStart start = videoId == null ? null : new MinimizedStart(videoId);
        videoToKeepMinimized = start;

        // The fullscreen patch can be absent, so its playback callback may never
        // consume this request. Bound its lifetime without expiring a newer start.
        if (start != null) {
            Utils.runOnMainThreadDelayed(() -> {
                if (videoToKeepMinimized == start) videoToKeepMinimized = null;
            }, MINIMIZED_START_TIMEOUT_MILLISECONDS);
        }
    }

    private static boolean keepCurrentVideoMinimized() {
        return videoToKeepMinimized != null && videoToKeepMinimized.videoId().equals(VideoInformation.getVideoId());
    }

    public static void setOpenNextVideoFullscreen(@Nullable Boolean forceFullScreen) {
        openNextVideoFullscreen = forceFullScreen;
    }

    public static void exitFullscreenMode() {
        FullscreenInterface screenInterface = fullscreenInterfaceRef.get();
        if (screenInterface == null) {
            Logger.printException(() -> "Cannot exit fullscreen mode (interface is null)");
            return;
        }

        Logger.printDebug(() -> "Exiting fullscreen mode");
        screenInterface.patch_exitFullscreen();
    }

    public static void enterFullscreenMode() {
        FullscreenInterface screenInterface = fullscreenInterfaceRef.get();
        if (screenInterface == null) {
            Logger.printException(() -> "Cannot enter fullscreen mode (interface is null)");
            return;
        }

        Logger.printDebug(() -> "Entering fullscreen mode");
        screenInterface.patch_enterFullscreen();
    }

    /**
     * Changed during patching since this class is also
     * used by {@link OpenVideosFullscreenHookPatch}.
     */
    @SuppressWarnings("SameReturnValue")
    private static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point.
     * <p>
     * Returns negated value.
     */
    public static boolean doNotOpenVideoFullscreenPortrait(boolean original) {
        if (keepCurrentVideoMinimized()) return true;
        Boolean openFullscreen = openNextVideoFullscreen;
        if (openFullscreen != null) {
            openNextVideoFullscreen = null;
            return !openFullscreen;
        }

        if (!isPatchIncluded()) {
            return original;
        }

        return Settings.OPEN_VIDEOS_FULLSCREEN.get() != OpenFullscreenMode.PORTRAIT;
    }

    private static boolean shouldEnterFullscreen;

    /**
     * Injection point.
     */
    public static void initialize(PlaybackController playerController) {
        shouldEnterFullscreen = Settings.OPEN_VIDEOS_FULLSCREEN.get() == OpenFullscreenMode.LANDSCAPE;
    }

    /**
     * Injection point.
     */
    public static void playerStatusChanged(Enum<?> status) {
        try {
            if (status == null || !"VIDEO_PLAYING".equals(status.name())) return;
            if (keepCurrentVideoMinimized()) {
                shouldEnterFullscreen = false;
                videoToKeepMinimized = null;
                return;
            }
            videoToKeepMinimized = null;
            if (!shouldEnterFullscreen) return;

            final PlayerType playerType = PlayerType.getCurrent();
            final boolean shortsPlayerOpen = ShortsPlayerState.isOpen();
            final boolean lastVideoIdIsShort = VideoInformation.lastVideoIdIsShort();
            if (shortsPlayerOpen
                    || lastVideoIdIsShort
                    || playerType.isNoneHiddenOrSlidingMinimized()
                    || playerType == PlayerType.INLINE_MINIMAL) {
                shouldEnterFullscreen = false;
                Logger.printDebug(() -> "Not opening video fullscreen (PlayerType: " + playerType
                        + ", ShortsPlayerState: " + shortsPlayerOpen
                        + ", lastVideoIdIsShort: " + lastVideoIdIsShort + ')');
                return;
            }

            if (playerType == PlayerType.WATCH_WHILE_FULLSCREEN) {
                shouldEnterFullscreen = false;
                return;
            }
            shouldEnterFullscreen = false;

            FullscreenInterface screenInterface = fullscreenInterfaceRef.get();
            if (screenInterface == null) {
                Logger.printException(() -> "Cannot enter fullscreen (interface is null)");
                return;
            }

            Logger.printDebug(() -> "Opening video fullscreen");
            Utils.verifyOnMainThread();
            screenInterface.patch_enterFullscreen();
        } catch (Exception ex) {
            Logger.printException(() -> "playerStatusChanged failure", ex);
        }
    }
}
