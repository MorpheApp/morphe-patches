/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2719
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.PowerManager;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.MediaSessionPatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;
import app.morphe.extension.youtube.shared.VideoState;

@SuppressWarnings("unused")
public class BackgroundPlaybackPatch {

    public enum AutoPauseOnLockMode {
        OFF,
        ALWAYS,
        EXCEPT_WIRELESS_AUDIO
    }

    private static final boolean REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS
            = Settings.REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS.get();

    private static final boolean REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS_SHORTS
            = !Settings.DISABLE_SHORTS_BACKGROUND_PLAYBACK.get();

    private static final boolean KEEP_PLAYING_SHORTS
            = REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS && REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS_SHORTS;

    public interface BackgroundPlaybackSetting {
        /**
         * @return If the background playback setting of YouTube allows background playback now.
         */
        boolean patch_isBackgroundPlaybackAllowed();
    }

    /**
     * Fragment of the Shorts player.
     */
    public interface ReelWatchFragment {
        /**
         * Starts the transition of the playback to the background, as the watch player does when the app is closed.
         *
         * @return If the player is in the background.
         */
        boolean patch_moveToBackground();

        /**
         * Creates the object that updates the information of the media session (title, duration and playback state)
         * when the player plays a video. The app does not create it for Shorts, and the system does not show
         * the media controls of a media session without information.
         */
        void patch_createMediaSessionUpdater();

        /**
         * Sets the title and the channel name of the media session.
         */
        void patch_setMediaSessionTitle(CharSequence title, CharSequence channelName);

        /**
         * @return The transition of the player to the background.
         */
        FixMediaSessionStopPatch.BackgroundPlayback patch_getBackgroundPlayback();

        /**
         * Removes the listeners of the Shorts player, as the app does when the fragment pauses.
         */
        void patch_removeListeners();

        /**
         * Sets again if the player repeats the Short.
         */
        void patch_updateRepeat();
    }

    private static boolean receiverRegistered;

    @Nullable
    private static volatile BackgroundPlaybackSetting backgroundPlaybackSetting;

    /**
     * If the main activity is paused, or is pausing. Main thread only.
     */
    private static boolean mainActivityPaused;

    /**
     * If the app is in the background and the Shorts player is open.
     */
    private static volatile boolean shortsInBackground;

    /**
     * The Shorts player that kept its listeners when the main activity paused. Main thread only.
     */
    private static WeakReference<ReelWatchFragment> fragmentWithListeners = new WeakReference<>(null);

    /**
     * The Shorts player that is visible, or was visible last. Main thread only.
     */
    private static WeakReference<ReelWatchFragment> shortsFragment = new WeakReference<>(null);

    /**
     * If the object that updates the information of the media session of Shorts is being created. Main thread only.
     */
    private static boolean creatingShortsMediaSessionUpdater;

    /**
     * If the background player service is used for a Short that plays in the background, or is about to.
     */
    private static volatile boolean shortsBackgroundServiceUsed;

    private static boolean pendingAutoPause;

    /**
     * If the screen was turned off after the video last played.
     */
    private static volatile boolean screenOffSincePlayback;

    private static final WeakReference<Object> NO_REFERENCE = new WeakReference<>(null);

    /**
     * The request of the reload that recovers from a playback error.
     */
    private static volatile WeakReference<Object> playbackRecoveryRequest = NO_REFERENCE;

    /**
     * The player that reloads its video to recover from a playback error.
     */
    private static volatile WeakReference<Object> playbackRecoveryPlayer = NO_REFERENCE;

    /**
     * The last load request of each player.
     */
    private static final Map<Object, WeakReference<Object>> playerLoadRequests
            = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Injection point. Called during app initialization via onCreateHook.
     */
    public static void initialize(VideoInformation.PlaybackController controller) {
        if (receiverRegistered) {
            return;
        }
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            Utils.getContext().registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (intent != null) {
                        if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                            screenOffSincePlayback = true;
                            handleScreenOff(context);
                        } else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                            pendingAutoPause = false;
                        }
                    }
                }
            }, filter);

            VideoState.getOnChange().addObserver(BackgroundPlaybackPatch::onVideoStateChanged);

            if (KEEP_PLAYING_SHORTS) {
                VideoInformation.onVideoIdChange.addObserver(videoId ->
                        Utils.runOnMainThreadNowOrLater(BackgroundPlaybackPatch::onVideoIdChanged));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        } finally {
            receiverRegistered = true;
        }
    }

    private static void handleScreenOff(Context context) {
        AutoPauseOnLockMode mode = Settings.AUTO_PAUSE_ON_LOCK.get();
        if (mode == AutoPauseOnLockMode.OFF) {
            return;
        }

        if (mode == AutoPauseOnLockMode.EXCEPT_WIRELESS_AUDIO && isWirelessAudioConnected(context)) {
            return;
        }

        VideoState currentState = VideoState.getCurrent();
        if (currentState == VideoState.PLAYING) {
            MediaSessionPatch.pause();
        } else {
            pendingAutoPause = true;
        }
    }

    private static void onVideoStateChanged(VideoState state) {
        if (state == VideoState.PLAYING) {
            screenOffSincePlayback = false;
        }
        if (pendingAutoPause) {
            if (state == VideoState.PLAYING) {
                pendingAutoPause = false;
                MediaSessionPatch.pause();
            } else if (state != VideoState.NEW) {
                pendingAutoPause = false;
            }
        }
    }

    private static boolean isWirelessAudioConnected(Context context) {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return false;

        // noinspection WrongConstant // Suppress bogus IDE warning.
        AudioDeviceInfo[] devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
        for (AudioDeviceInfo device : devices) {
            final int type = device.getType();
            if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                    || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    || type == AudioDeviceInfo.TYPE_HEARING_AID) {
                return true;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (type == AudioDeviceInfo.TYPE_BLE_HEADSET
                        || type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                        || type == AudioDeviceInfo.TYPE_BLE_BROADCAST) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Injection point.
     */
    public static boolean isPatchEnabled() {
        return REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS;
    }

    /**
     * Injection point.
     */
    public static boolean enableFeatureFlag(boolean original) {
        if (REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS) return true;
        return original;
    }

    /**
     * Injection point.
     */
    public static boolean disableFeatureFlag(boolean original) {
        if (REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS) return false;
        return original;
    }

    /**
     * Injection point.
     */
    public static boolean isBackgroundPlaybackAllowed(boolean original) {
        if (!REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS) return original;

        if (original) return true;

        // Steps to verify most edge cases (with Shorts background playback set to off):
        // 1. Open a regular video
        // 2. Minimize app (PiP should appear)
        // 3. Reopen app
        // 4. Open a Short (without closing the regular video)
        //    (try opening both Shorts in the video player suggestions AND Shorts from the home feed)
        // 5. Minimize the app (PIP should not appear)
        // 6. Reopen app
        // 7. Close the Short
        // 8. Resume playing the regular video
        // 9. Minimize the app (PiP should appear)
        //
        // A Short can play in the background only after the app went to the background. While the Short is visible,
        // also in the PiP window, the app would replace the previous Short button of PiP with the background button.
        if (ShortsPlayerState.isOpen()) {
            return shortsInBackground
                    || (KEEP_PLAYING_SHORTS && FixMediaSessionStopPatch.isPreparingBackgroundPlayback());
        }

        // Check if the video player is opened and it's not playing in the feed.
        PlayerType current = PlayerType.getCurrent();
        return !current.isNoneOrHidden() && current != PlayerType.INLINE_MINIMAL;
    }

    /**
     * Injection point.
     */
    public static boolean isBackgroundShortsPlaybackAllowed(boolean original) {
        return REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS_SHORTS;
    }

    /**
     * Injection point.
     * In the PiP window the activity only starts again when the screen is unlocked, without resuming.
     */
    public static void onMainActivityStarted() {
        shortsInBackground = false;
    }

    /**
     * Injection point.
     */
    public static void onMainActivityPaused() {
        mainActivityPaused = true;
    }

    /**
     * Injection point.
     */
    public static void onMainActivityResumed() {
        mainActivityPaused = false;
        shortsInBackground = false;
        stopShortsBackgroundPlayback();
    }

    /**
     * Injection point.
     * Called before the fragments of the activity stop.
     */
    public static void onMainActivityStopped(Activity activity) {
        if (!KEEP_PLAYING_SHORTS) return;

        try {
            shortsInBackground = ShortsPlayerState.isOpen()
                    && !activity.isFinishing()
                    && !activity.isChangingConfigurations()
                    && isAppInBackground(activity);
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityStopped failure", ex);
        }
    }

    /**
     * @return False if another activity of the app is visible.
     */
    private static boolean isAppInBackground(Context context) {
        PowerManager powerManager = context.getSystemService(PowerManager.class);
        if (powerManager != null && !powerManager.isInteractive()) return true;

        ActivityManager.RunningAppProcessInfo process = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(process);
        return process.importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
    }

    /**
     * Injection point.
     */
    public static void onShortsPlayerPaused(ReelWatchFragment fragment) {
        if (!KEEP_PLAYING_SHORTS || !mainActivityPaused) return;

        fragmentWithListeners = new WeakReference<>(fragment);
    }

    /**
     * Injection point.
     */
    public static void onShortsPlayerStopped(ReelWatchFragment fragment) {
        if (!KEEP_PLAYING_SHORTS) return;

        try {
            if (shortsInBackground) {
                shortsBackgroundServiceUsed = true;
                setShortsMediaSessionTitle(fragment);
                shortsInBackground = fragment.patch_moveToBackground();
            }

            if (shortsInBackground) {
                // Shows the media notification.
                fragment.patch_getBackgroundPlayback().patch_moveToForeground();

                // Autoplay has a different setting in the background.
                fragment.patch_updateRepeat();
            } else {
                stopShortsBackgroundPlayback();
                removeListeners(fragment);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onShortsPlayerStopped failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onShortsPlayerResumed(ReelWatchFragment fragment) {
        if (!KEEP_PLAYING_SHORTS) return;

        shortsFragment = new WeakReference<>(fragment);
        try {
            // Before the Short starts playing.
            creatingShortsMediaSessionUpdater = true;
            try {
                fragment.patch_createMediaSessionUpdater();
            } finally {
                creatingShortsMediaSessionUpdater = false;
            }

            // The app adds the listeners again.
            if (removeListeners(fragment)) {
                fragment.patch_updateRepeat();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onShortsPlayerResumed failure", ex);
        }
    }

    /**
     * Allows the background player service for the visible Short, before its background playback is prepared.
     */
    static void prepareShortsBackgroundPlayback() {
        ReelWatchFragment fragment = shortsFragment.get();
        if (KEEP_PLAYING_SHORTS && ShortsPlayerState.isOpen() && fragment != null
                && fragment.patch_getBackgroundPlayback().patch_isPlaying()) {
            shortsBackgroundServiceUsed = true;
        }
    }

    /**
     * Removes the media notification, as the app does not show it for a visible Short.
     */
    private static void stopShortsBackgroundPlayback() {
        if (!shortsBackgroundServiceUsed) return;

        try {
            ReelWatchFragment fragment = shortsFragment.get();
            if (fragment != null) {
                FixMediaSessionStopPatch.stopBackgroundPlayback(fragment.patch_getBackgroundPlayback());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "stopShortsBackgroundPlayback failure", ex);
        } finally {
            shortsBackgroundServiceUsed = false;
        }
    }

    /**
     * The app does not always set the title of a Short, and never sets the channel name.
     */
    private static void setShortsMediaSessionTitle(ReelWatchFragment fragment) {
        String title = VideoInformation.getVideoTitle();
        if (Utils.isNotEmpty(title)) {
            fragment.patch_setMediaSessionTitle(title, VideoInformation.getChannelName());
        }
    }

    /**
     * Injection point.
     *
     * @return If the images of the media session are of a Short. The app always sets them for the watch player.
     */
    public static boolean isMediaSessionImageOfShort() {
        return KEEP_PLAYING_SHORTS && VideoInformation.isShortsPlayerInFront();
    }

    /**
     * The next Short can start in the background.
     */
    private static void onVideoIdChanged() {
        if (!shortsInBackground) return;

        try {
            ReelWatchFragment fragment = shortsFragment.get();
            if (fragment != null) setShortsMediaSessionTitle(fragment);
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoIdChanged failure", ex);
        }
    }

    /**
     * @return If the fragment kept its listeners when the main activity paused.
     */
    private static boolean removeListeners(ReelWatchFragment fragment) {
        if (fragmentWithListeners.get() != fragment) return false;

        fragmentWithListeners = new WeakReference<>(null);
        fragment.patch_removeListeners();
        return true;
    }

    /**
     * Injection point.
     *
     * @param original If the app keeps the listeners of the Shorts player when the fragment pauses.
     */
    public static boolean isShortsListenersKept(boolean original) {
        return original || fragmentWithListeners.get() != null;
    }

    /**
     * Injection point.
     *
     * @param original If the app adds the listeners of the Shorts player when the PiP window opens.
     */
    public static boolean isShortsListenersRemoved(boolean original) {
        return original && fragmentWithListeners.get() == null;
    }

    /**
     * Injection point.
     *
     * @param original If the app removes the listeners of the Shorts player when the fragment stops.
     */
    public static boolean isShortsListenersRemovalAllowed(boolean original) {
        return original && !shortsInBackground;
    }

    /**
     * Injection point.
     *
     * @param original If the background player service and the media notification are used for Shorts.
     *                 Some accounts have them turned off.
     */
    public static boolean isShortsBackgroundServiceAllowed(boolean original) {
        return original || shortsBackgroundServiceUsed;
    }

    /**
     * Injection point.
     *
     * @param original If the object that updates the information of a media session uses the events of its own player,
     *                 instead of the event bus of the app, that only has the events of the watch player.
     */
    public static boolean isMediaSessionUpdaterUsingPlayerEvents(boolean original) {
        return original || creatingShortsMediaSessionUpdater;
    }

    /**
     * Injection point.
     *
     * @param original If the controls of the media session, such as play and pause, work for Shorts.
     */
    public static boolean isShortsMediaSessionControlsAllowed(boolean original) {
        return original || KEEP_PLAYING_SHORTS;
    }

    /**
     * Injection point.
     *
     * @return If a Short is playing in the background without the PiP window.
     */
    public static boolean isShortPlayingInBackground() {
        return shortsInBackground;
    }

    /**
     * Injection point.
     */
    public static void setBackgroundPlaybackSetting(@Nullable BackgroundPlaybackSetting setting) {
        backgroundPlaybackSetting = setting;
    }

    /**
     * Injection point.
     */
    public static boolean isAutomaticForegroundPlaybackAllowed(boolean original) {
        if (!original || !REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS) return original;

        // When the background playback setting of YouTube does not allow background playback,
        // the app pauses the video when it goes to the background, and the original value
        // resumes the video if it was playing when the app returns to the foreground.
        // The value also decides if the app keeps the playing state when it goes to the background:
        // if the screen was turned off, such as when the device is locked, the video stays paused
        // when the device is unlocked.
        BackgroundPlaybackSetting setting = backgroundPlaybackSetting;
        try {
            PowerManager powerManager = Utils.getContext().getSystemService(PowerManager.class);
            return setting != null && !setting.patch_isBackgroundPlaybackAllowed()
                    && (powerManager == null || powerManager.isInteractive());
        } catch (Exception ex) {
            Logger.printException(() -> "isAutomaticForegroundPlaybackAllowed failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     * Called before the media library reloads the video to recover from a playback error,
     * such as the decoder that fails to start again after the screen is unlocked.
     *
     * @param request The load request of the reload.
     */
    public static void setPlaybackRecoveryRequest(Object request) {
        if (!REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS) return;

        playbackRecoveryRequest = new WeakReference<>(request);
    }

    /**
     * Injection point.
     * Called when the player starts to load a video.
     */
    public static void setPlayerLoadRequest(Object player, Object request) {
        if (!REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS) return;

        WeakReference<Object> previousRequest = playerLoadRequests.put(player, new WeakReference<>(request));

        // The reload keeps the playback state of the player only if the player has loaded
        // the same request before, otherwise the state is the one of another video.
        if (playbackRecoveryRequest.get() == request) {
            playbackRecoveryRequest = NO_REFERENCE;

            if (previousRequest != null && previousRequest.get() == request) {
                playbackRecoveryPlayer = new WeakReference<>(player);
                return;
            }
        }

        if (playbackRecoveryPlayer.get() == player) {
            playbackRecoveryPlayer = NO_REFERENCE;
        }
    }

    /**
     * Injection point.
     * Called when the load request of the player starts playback.
     *
     * @param player     The player that loads the video.
     * @param wasPlaying If the player was playing, or was going to resume playback, before the load.
     * @return If playback starts.
     */
    public static boolean isPlaybackStartAllowed(Object player, boolean wasPlaying) {
        if (playbackRecoveryPlayer.get() != player) return true;
        playbackRecoveryPlayer = NO_REFERENCE;

        // The media library always starts playback when it reloads the video to recover from an error,
        // even if the video was paused. Keep the video paused, as when the app returns to the foreground,
        // which does not resume the video if the screen was turned off.
        return wasPlaying || (!screenOffSincePlayback && isAutomaticForegroundPlaybackAllowed(true));
    }

    /**
     * Injection point.
     */
    public static boolean isAutomaticPlaybackPauseInFlyout(boolean original) {
        return original && !REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS;
    }
}
