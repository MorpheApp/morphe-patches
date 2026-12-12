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

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.KeyEvent;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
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

    public interface BackgroundPlaybackSetting {
        /**
         * @return If the background playback setting of YouTube allows background playback now.
         */
        boolean patch_isBackgroundPlaybackAllowed();
    }

    private static boolean receiverRegistered;

    @Nullable
    private static volatile BackgroundPlaybackSetting backgroundPlaybackSetting;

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
            sendPause(context);
        } else {
            pendingAutoPause = true;
        }
    }

    private static void sendPause(Context context) {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            final long now = SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
        }
    }

    private static void onVideoStateChanged(VideoState state) {
        if (state == VideoState.PLAYING) {
            screenOffSincePlayback = false;
        }
        if (pendingAutoPause) {
            if (state == VideoState.PLAYING) {
                pendingAutoPause = false;
                sendPause(Utils.getContext());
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
        if (ShortsPlayerState.isOpen()) {
            return false;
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
