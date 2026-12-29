/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.app.Activity;
import android.app.ActivityManager;
import android.os.Build;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * All players share one media session and one background playback. The player that starts the session
 * is its owner, and a session stop or a background playback stop from another player is ignored
 * (YouTube 21.42+ does it for the session stop with an A/B flag).
 * <p>
 * Android 17 mutes the audio of an app in the background, unless a foreground service of the app
 * was moved to the foreground while the app was visible. The background playback is prepared again
 * while the main activity pauses (background player service and media notification in the foreground),
 * because the app moves the service to the foreground after the activity stops.
 * <p>
 * The app does not start the session when the watch player takes over the playback of a feed video
 * that played inline (the playback keeps the inline parameters, that disable the session).
 * The session is started while the main activity pauses, if the watch player is playing a video.
 * <p>
 * With the media notification only in the background, the background playback is not prepared when the video
 * starts playing, but only while the main activity pauses, and it is stopped when the activity resumes.
 */
@SuppressWarnings("unused")
public final class FixMediaSessionStopPatch {

    /**
     * Transition of the playback to the background.
     */
    public interface BackgroundPlayback {
        /**
         * Removes the media notification, and unbinds and stops the background player service.
         */
        void patch_stop();

        /**
         * @return If the app has not started the transition of the playback to the background.
         */
        boolean patch_isIdle();

        /**
         * If the video can play in the background, binds the background player service and moves it
         * to the foreground with the media notification, as the app does when the video starts playing.
         */
        void patch_prepare();

        /**
         * Starts the transition of the playback to the background: binds the background player service,
         * and moves it to the foreground with the media notification if the video can play in the background
         * and the app is in the background.
         */
        void patch_moveToForeground();

        /**
         * @return If the video is playing.
         */
        boolean patch_isPlaying();

        /**
         * Sets the value of {@link #patch_isPlaying()}, that the app updates only when the video starts or stops playing.
         */
        void patch_setPlaying(boolean playing);
    }

    /**
     * Media session shared by all players.
     */
    public interface MediaSession {
        /**
         * Starts the media session without an owner, so any player can stop it.
         */
        void patch_start();

        /**
         * @return If the media session is active.
         */
        boolean patch_isActive();
    }

    private static final String BACKGROUND_PLAYER_SERVICE_CLASS =
            "com.google.android.libraries.youtube.player.background.service.BackgroundPlayerService";

    /**
     * Transitions of the playback to the background. The app has one for each player.
     */
    private static final List<WeakReference<BackgroundPlayback>> backgroundPlaybacks = new ArrayList<>();

    /**
     * Transitions prepared while the main activity paused, and the app has not gone to the background since.
     * Main thread only.
     */
    private static final List<BackgroundPlayback> preparedWhilePaused = new ArrayList<>();

    /**
     * If the transition of the playback to the background is started while the main activity pauses.
     * Main thread only.
     */
    private static boolean movingToForegroundWhilePaused;

    /**
     * If the background playback is prepared while the main activity pauses.
     */
    private static volatile boolean preparingBackgroundPlayback;

    /**
     * If the service was in the foreground when the first transition was prepared. Main thread only.
     */
    private static boolean serviceWasInForeground;

    /**
     * If the main activity is resumed. Main thread only.
     */
    private static boolean mainActivityResumed;

    private static volatile WeakReference<MediaSession> mediaSessionRef = new WeakReference<>(null);

    private static WeakReference<Object> ownerRef = new WeakReference<>(null);

    /**
     * Player that is calling the session stop, or null if the stop is not made by a player.
     */
    @Nullable
    private static Object stoppingPlayer;

    /**
     * Player that is calling the background playback stop, or null if the stop is not made by a player.
     */
    @Nullable
    private static Object backgroundStoppingPlayer;

    /**
     * Injection point.
     */
    public static void setMediaSession(MediaSession session) {
        mediaSessionRef = new WeakReference<>(session);
    }

    /**
     * Injection point.
     */
    public static void setMediaSessionOwner(Object player) {
        if (ownerRef.get() != player) {
            Logger.printDebug(() -> "Media session owner changed to: " + player);
            ownerRef = new WeakReference<>(player);
        }
    }

    /**
     * Injection point.
     */
    public static void setMediaSessionStoppingPlayer(Object player) {
        stoppingPlayer = player;
    }

    /**
     * Injection point.
     */
    public static void setBackgroundPlaybackStoppingPlayer(Object player) {
        backgroundStoppingPlayer = player;
    }

    /**
     * @return False if the stop is made by a player that is not the owner of the session.
     */
    private static boolean isOwnerOrUnknown(@Nullable Object player, String stop) {
        if (player == null) {
            return true;
        }

        Object owner = ownerRef.get();
        if (owner != null && owner != player) {
            Logger.printDebug(() -> "Ignoring " + stop + " of player: " + player
                    + " that is not the owner: " + owner);
            return false;
        }
        return true;
    }

    /**
     * Injection point.
     *
     * @return If the media session can be stopped.
     */
    public static boolean isMediaSessionStopAllowed(boolean playbackDestroyed) {
        Object player = stoppingPlayer;
        stoppingPlayer = null;
        if (!isOwnerOrUnknown(player, "media session stop")) {
            return false;
        }

        if (player != null && playbackDestroyed) {
            ownerRef = new WeakReference<>(null);
        }
        return true;
    }

    /**
     * Injection point.
     *
     * @return If the background playback can be stopped (media notification and background player service).
     */
    public static boolean isBackgroundPlaybackStopAllowed() {
        Object player = backgroundStoppingPlayer;
        backgroundStoppingPlayer = null;
        return isOwnerOrUnknown(player, "background playback stop");
    }

    /**
     * Injection point.
     */
    public static void setBackgroundPlayback(BackgroundPlayback playback) {
        synchronized (backgroundPlaybacks) {
            backgroundPlaybacks.removeIf(ref -> ref.get() == null);
            backgroundPlaybacks.add(new WeakReference<>(playback));
        }
    }

    /**
     * Injection point.
     *
     * @param original If the app is in the background.
     */
    public static boolean isAppInBackground(boolean original) {
        return original || movingToForegroundWhilePaused;
    }

    /**
     * Injection point.
     * <p>
     * The media notification of the app takes the place of the notification of a music app, also while the video
     * plays in the foreground (<a href="https://github.com/MorpheApp/morphe-patches/issues/4206">issue 4206</a>).
     *
     * @return If the background playback can be prepared, which shows the media notification.
     */
    public static boolean isBackgroundPlaybackPrepareAllowed() {
        return !mainActivityResumed || !Settings.MEDIA_NOTIFICATION_ONLY_IN_BACKGROUND.get();
    }

    /**
     * @return If the background playback is prepared while the main activity pauses,
     *         for a video that continues in the background after the activity stops.
     */
    public static boolean isPreparingBackgroundPlayback() {
        return preparingBackgroundPlayback;
    }

    /**
     * Injection point.
     */
    public static void onMainActivityResumed() {
        mainActivityResumed = true;
        if (!Settings.MEDIA_NOTIFICATION_ONLY_IN_BACKGROUND.get()) return;

        try {
            preparedWhilePaused.clear();
            // Also if the video was paused in the background.
            for (BackgroundPlayback playback : getBackgroundPlaybacks(false)) {
                if (playback.patch_isIdle()) playback.patch_stop();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityResumed failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onMainActivityPaused(Activity activity) {
        mainActivityResumed = false;
        try {
            // The app closes.
            if (activity.isFinishing()) {
                return;
            }

            // A video plays inline in a feed: the app keeps the media session inactive for it,
            // and stops it when the app goes to the background. Moving it to the background
            // would keep it playing without a media session, media notification and headset buttons.
            PlayerType playerType = PlayerType.getCurrent();
            if (playerType == PlayerType.INLINE_MINIMAL) {
                return;
            }

            startMediaSessionOfWatchPlayer(playerType);

            // The activity stays visible if the video plays in the picture in picture window. A Short is prepared
            // also then, because the background playback of Shorts is not prepared when the Short starts playing.
            if (!Settings.MEDIA_NOTIFICATION_ONLY_IN_BACKGROUND.get()
                    && (Build.VERSION.SDK_INT <= Build.VERSION_CODES.BAKLAVA
                    || (activity.isInPictureInPictureMode()
                    && !BackgroundPlaybackPatch.isShortAllowedInBackground()))) {
                return;
            }

            BackgroundPlaybackPatch.prepareShortsBackgroundPlayback();

            // The service can be in the foreground already: some app versions or A/B tests move it
            // when the video starts playing, and it stays in the foreground when the app returns from the background.
            // It is prepared again, because it gets while-in-use only if it was moved while the app was visible.
            if (preparedWhilePaused.isEmpty()) {
                serviceWasInForeground = isBackgroundPlayerServiceInForeground(activity);
            }

            // A transition is prepared again at every pause, also if it was prepared at an earlier pause
            // and the app has not gone to the background since (another activity of the app was opened,
            // or the main activity resumed without stopping): the app can have stopped the service since then.
            boolean prepared = false;
            for (BackgroundPlayback playback : getBackgroundPlaybacks(true)) {
                if (playback.patch_isIdle()) {
                    // The app decides if the video can play in the background.
                    // Binds the service and shows the media notification, as when the video starts playing.
                    preparingBackgroundPlayback = true;
                    try {
                        playback.patch_prepare();

                        // Moves the service to the foreground, as when the app goes to the background.
                        movingToForegroundWhilePaused = true;
                        playback.patch_moveToForeground();
                    } finally {
                        movingToForegroundWhilePaused = false;
                        preparingBackgroundPlayback = false;
                    }
                    if (!preparedWhilePaused.contains(playback)) {
                        preparedWhilePaused.add(playback);
                    }
                    prepared = true;
                }
            }

            if (prepared) {
                Logger.printDebug(() -> "Background playback prepared while the main activity pauses");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityPaused failure", ex);
        }
    }

    /**
     * Starts the media session if the watch player is playing a video and no player started the session.
     */
    private static void startMediaSessionOfWatchPlayer(PlayerType playerType) {
        if (playerType.isNoneHiddenOrSlidingMinimized()) {
            return;
        }

        MediaSession session = mediaSessionRef.get();
        if (session == null || session.patch_isActive() || getBackgroundPlaybacks(true).isEmpty()) {
            return;
        }

        Logger.printDebug(() -> "Starting the inactive media session of the watch player: " + playerType);
        ownerRef = new WeakReference<>(null);
        session.patch_start();
    }

    /**
     * Removes the media notification of a player that is visible again and keeps playing.
     */
    static void stopBackgroundPlayback(BackgroundPlayback playback) {
        final boolean playing = playback.patch_isPlaying();
        playback.patch_stop();
        playback.patch_setPlaying(playing);
        preparedWhilePaused.remove(playback);
    }

    private static List<BackgroundPlayback> getBackgroundPlaybacks(boolean onlyPlaying) {
        List<BackgroundPlayback> playbacks = new ArrayList<>();
        synchronized (backgroundPlaybacks) {
            for (WeakReference<BackgroundPlayback> ref : backgroundPlaybacks) {
                BackgroundPlayback playback = ref.get();
                if (playback != null && (!onlyPlaying || playback.patch_isPlaying())) {
                    playbacks.add(playback);
                }
            }
        }
        return playbacks;
    }

    @SuppressWarnings("deprecation")
    private static boolean isBackgroundPlayerServiceInForeground(Activity activity) {
        ActivityManager manager = activity.getSystemService(ActivityManager.class);
        if (manager == null) return false;

        // Only the services of the app are listed.
        for (ActivityManager.RunningServiceInfo service : manager.getRunningServices(Integer.MAX_VALUE)) {
            if (service.foreground && BACKGROUND_PLAYER_SERVICE_CLASS.equals(service.service.getClassName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Injection point.
     */
    public static void onMainActivityStopped() {
        if (preparedWhilePaused.isEmpty()) return;

        try {
            // Another activity of the app is visible.
            if (isAppVisible()) return;

            List<BackgroundPlayback> playbacks = new ArrayList<>(preparedWhilePaused);
            preparedWhilePaused.clear();

            // The service was in the foreground for the app, before it was prepared again.
            if (serviceWasInForeground) return;

            // The app starts the transition to the background while the activity stops,
            // if the video continues in the background.
            for (BackgroundPlayback playback : playbacks) {
                if (!playback.patch_isIdle()) return;
            }

            Logger.printDebug(() -> "Video does not play in the background, stopping the background playback");
            for (BackgroundPlayback playback : playbacks) {
                playback.patch_stop();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityStopped failure", ex);
        }
    }

    /**
     * @return If an activity of the app is visible. Use only after the main activity stopped.
     */
    static boolean isAppVisible() {
        ActivityManager.RunningAppProcessInfo process = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(process);
        return process.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
    }
}
