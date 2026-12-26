/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3847
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.playback.speed;

import static app.morphe.extension.shared.StringRef.str;

import java.util.Collections;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.FloatSetting;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.utils.requests.GetMixPlaylistRequest;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.ShortsPlayerState;
import app.morphe.extension.youtube.whitelist.ChannelWhitelist;
import app.morphe.extension.youtube.whitelist.WhitelistType;

@SuppressWarnings("unused")
public final class RememberPlaybackSpeedPatch {

    private static final boolean DISABLE_PLAYBACK_SPEED_MUSIC = Settings.DISABLE_PLAYBACK_SPEED_MUSIC.get();

    private static final long TOAST_DELAY_MILLISECONDS = 750;

    private static volatile String lastFetchedVideoId = "";

    private static volatile boolean newVideoStarted;

    private static volatile boolean newAudioStarted = true; // Actually video, just a flag for audio pitch

    private static float reloadPlaybackSpeed = -2.0f;

    private static float reloadPlaybackAudioPitch = -2.0f;

    private static long lastTimeSpeedChanged;

    private static long lastTimePitchChanged;

    /**
     * The speed last set in the Shorts player.
     */
    private static volatile float shortsPlaybackSpeed = -2.0f;

    /**
     * If the app plays faster while the screen is held, until it sets another speed
     * when the screen is released.
     */
    private static volatile boolean speedmasterActive;

    /**
     * The speed the user selected in the Shorts player, or a negative value if none.
     * Used for every following Short until the Shorts player closes.
     */
    private static volatile float shortsSelectedPlaybackSpeed = -2.0f;

    /**
     * The regular video that was loaded when the Shorts player opened, or an empty string if none,
     * and the speed it played at.
     */
    private static String videoIdBeforeShorts = "";
    private static float playbackSpeedBeforeShorts;

    static {
        // The Shorts player does not set a playback speed when a Short starts,
        // so the Shorts speed is set once when the Shorts player opens.
        ShortsPlayerState.getOnChange().addObserver((Boolean isOpen) -> {
            speedmasterActive = false;
            if (isOpen) {
                // Before the Shorts speed replaces it.
                videoIdBeforeShorts = VideoInformation.getRegularPlayerVideoId();
                playbackSpeedBeforeShorts = VideoInformation.getPlaybackSpeed();
                applyShortsPlaybackSpeed(true);
            } else {
                shortsSelectedPlaybackSpeed = -2.0f;
                // A regular video that is resumed is not a new video, and would keep the speed of the last Short.
                // A video opened from a Short has its own speed.
                final float speed = playbackSpeedBeforeShorts;
                if (!videoIdBeforeShorts.isEmpty() && speed != VideoInformation.getPlaybackSpeed()
                        && videoIdBeforeShorts.equals(VideoInformation.getRegularPlayerVideoId())) {
                    Logger.printDebug(() -> "Shorts closed, restoring video speed " + speed);
                    VideoInformation.changePlaybackSpeed(speed);
                }
            }
        });

        // The app only sets the speed of a Short if it differs from the speed it uses,
        // so after a Short of a whitelisted channel the next Short would stay at 1.0x.
        // The speed is set again once the channel of the Short is known.
        VideoInformation.onChannelIdChange.addObserver((String channelId) -> {
            if (ShortsPlayerState.isOpen()) {
                applyShortsPlaybackSpeed(false);
            }
        });
    }

    /**
     * Called by {@link VideoInformation} when the user selects a speed in the Shorts player.
     */
    public static void setShortsSelectedPlaybackSpeed(float playbackSpeed) {
        shortsSelectedPlaybackSpeed = playbackSpeed;
        shortsPlaybackSpeed = playbackSpeed;
    }

    /**
     * @return The speed selected in the Shorts player, otherwise the Shorts default speed,
     *         or a negative value if neither is set.
     */
    private static float getShortsSessionSpeed() {
        final float selectedSpeed = shortsSelectedPlaybackSpeed;
        return selectedSpeed > 0
                ? selectedSpeed
                : Settings.SHORTS_PLAYBACK_SPEED_DEFAULT.get();
    }

    /**
     * @return The speed of the current Short: 1.0x if its channel is whitelisted,
     *         otherwise the speed of the Shorts session.
     */
    private static float getShortsPlaybackSpeed(float sessionSpeed) {
        return ChannelWhitelist.isCurrentChannelWhitelisted(WhitelistType.PLAYBACK_SPEED)
                ? 1.0f
                : sessionSpeed;
    }

    /**
     * Sets the Shorts speed on the player.
     * The Shorts player has no playback speed menu interface, so
     * {@link VideoInformation#changePlaybackSpeed(float)} cannot be used.
     * The speed set here is kept for every following Short.
     *
     * @param playerOpened If the Shorts player just opened. The channel is then still the one
     *                     of the last Short played, so the default speed is used, and the
     *                     speed is set again once the channel of the Short is known.
     */
    private static void applyShortsPlaybackSpeed(boolean playerOpened) {
        try {
            final float speed;
            if (playerOpened) {
                final float shortsDefaultSpeed = Settings.SHORTS_PLAYBACK_SPEED_DEFAULT.get();
                if (shortsDefaultSpeed > 0) {
                    speed = shortsDefaultSpeed;
                } else if (shortsPlaybackSpeed > 0 && shortsPlaybackSpeed != 1.0f) {
                    // The player keeps the speed it last played at, such as a speed the user
                    // selected the last time, which is not used anymore.
                    speed = 1.0f;
                } else {
                    return;
                }
            } else {
                final float sessionSpeed = getShortsSessionSpeed();
                if (sessionSpeed <= 0) {
                    return;
                }
                speed = getShortsPlaybackSpeed(sessionSpeed);
                if (speed == shortsPlaybackSpeed) {
                    return;
                }
            }

            // A speed held or locked with the Shorts speed lock is kept.
            if (VideoInformation.isLiveStream() || ShortsSpeedLockPatch.getHeldSpeed() > 0) {
                return;
            }
            shortsPlaybackSpeed = speed;

            Utils.runOnMainThreadNowOrLater(() -> {
                Logger.printDebug(() -> "Shorts speed: applying " + speed);
                VideoInformation.setShortsPlaybackSpeed(speed);
            });
        } catch (Exception ex) {
            Logger.printException(() -> "applyShortsPlaybackSpeed failure", ex);
        }
    }

    /**
     * Called by {@link VideoInformation} when the live stream state of the current video changes.
     * Live streams in the Shorts player are played at 1.0x.
     */
    public static void onLiveStreamChanged(boolean isLive) {
        try {
            if (!isLive || !ShortsPlayerState.isOpen()
                    || (getShortsSessionSpeed() <= 0 && ShortsSpeedLockPatch.getHeldSpeed() <= 0)) {
                return;
            }

            shortsPlaybackSpeed = 1.0f;

            Utils.runOnMainThreadNowOrLater(() -> {
                Logger.printDebug(() -> "Shorts speed: live stream detected, restoring 1.0x");
                VideoInformation.setPlaybackParameters(
                        1.0f, VideoInformation.getPlaybackAudioPitch());
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onLiveStreamChanged failure", ex);
        }
    }

    /**
     * Called when the channel of the playing video is added to or removed from the playback
     * speed whitelist, so the video plays at the speed the whitelist gives right away
     * instead of from the next video.
     */
    public static void onCurrentChannelWhitelistChanged(boolean isWhitelisted) {
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                if (ShortsPlayerState.isOpen()) {
                    applyShortsPlaybackSpeed(false);
                    return;
                }

                if (isWhitelisted) {
                    Logger.printDebug(() -> "Channel whitelisted, changing video speed to 1.0x");
                    VideoInformation.changePlaybackSpeed(1.0f);
                    return;
                }

                // Restore the default speed, unless the user changed the speed
                // after the channel was added.
                final float defaultSpeed = Settings.PLAYBACK_SPEED_DEFAULT.get();
                if (defaultSpeed > 0 && VideoInformation.getPlaybackSpeed() == 1.0f
                        && !isMusicVideo(VideoInformation.getVideoId())) {
                    Logger.printDebug(() -> "Channel removed from whitelist, restoring video speed " + defaultSpeed);
                    VideoInformation.changePlaybackSpeed(defaultSpeed);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onCurrentChannelWhitelistChanged failure", ex);
            }
        });
    }

    /**
     * @return If music videos play at 1.0x and the video is known to be music.
     *         Does not wait for a fetch that is not done.
     */
    private static boolean isMusicVideo(String videoId) {
        if (!DISABLE_PLAYBACK_SPEED_MUSIC) {
            return false;
        }
        GetMixPlaylistRequest request = GetMixPlaylistRequest.getRequestForVideoId(videoId);
        return request != null && Boolean.TRUE.equals(request.getResult());
    }

    /**
     * Injection point.
     */
    public static void newVideoStarted(VideoInformation.PlaybackController ignoredPlayerController) {
        Logger.printDebug(() -> "newVideoStarted");
        newVideoStarted = true;
        newAudioStarted = true;
    }

    public static void preservePlaybackParametersForReload() {
        reloadPlaybackSpeed = VideoInformation.getPlaybackSpeed();
        reloadPlaybackAudioPitch = VideoInformation.getPlaybackAudioPitch();
    }

    /**
     * Injection point.
     * Called when user selects a playback speed.
     *
     * @param playbackSpeed The playback speed the user selected
     */
    public static void userSelectedPlaybackSpeed(float playbackSpeed) {
        try {
            // Speed changes in the Shorts player are remembered separately.
            final boolean isShorts = ShortsPlayerState.isOpen();
            BooleanSetting rememberSetting = isShorts
                    ? Settings.SHORTS_REMEMBER_PLAYBACK_SPEED
                    : Settings.REMEMBER_PLAYBACK_SPEED_LAST_SELECTED;
            if (!rememberSetting.get()) {
                return;
            }
            // With the 0.05x menu, if the speed is set by a patch to higher than 2.0x
            // then the menu will allow increasing without bounds but the max speed is
            // still capped to 8.0x.
            playbackSpeed = Math.min(playbackSpeed, VideoInformation.PLAYBACK_SPEED_MAXIMUM);

            FloatSetting defaultSpeedSetting = isShorts
                    ? Settings.SHORTS_PLAYBACK_SPEED_DEFAULT
                    : Settings.PLAYBACK_SPEED_DEFAULT;

            // Prevent message spamming if using the 0.05x adjustments.
            // Show exactly one message after the user stops interacting with the speed menu.
            final long now = System.currentTimeMillis();
            lastTimeSpeedChanged = now;

            final float finalPlaybackSpeed = playbackSpeed;
            Utils.runOnMainThreadDelayed(() -> {
                if (lastTimeSpeedChanged != now) {
                    // The user made additional speed adjustments and this call is outdated.
                    return;
                }

                if (defaultSpeedSetting.get() == finalPlaybackSpeed) {
                    // User changed to a different speed and immediately changed back.
                    // Or the user is going past 8.0x in the glitched out 0.05x menu.
                    return;
                }
                defaultSpeedSetting.save(finalPlaybackSpeed);

                if (Settings.REMEMBER_PLAYBACK_SPEED_LAST_SELECTED_TOAST.get())
                    Utils.showSnackbarShort(str("morphe_remember_playback_speed_toast",
                            (String.format(Locale.US, "%.2fx", finalPlaybackSpeed))));
            }, TOAST_DELAY_MILLISECONDS);
        } catch (Exception ex) {
            Logger.printException(() -> "userSelectedPlaybackSpeed failure", ex);
        }
    }

    /**
     * only VideoInformation calls this, when user sets audio pitch.
     *
     * @param playbackAudioPitch The playback speed the user selected
     */
    public static void userSelectedPlaybackAudioPitch(float playbackAudioPitch) {
        try {
            if (!Settings.REMEMBER_PLAYBACK_SPEED_LAST_SELECTED.get()) {
                return;
            }
            // Will already be in range, below line is just a fail-safe.
            playbackAudioPitch = Math.min(playbackAudioPitch, VideoInformation.PLAYBACK_AUDIO_PITCH_MAXIMUM);

            // Prevent message spamming if using the 0.05x adjustments.
            // Show exactly one message after the user stops interacting with the pitch menu.
            final long now = System.currentTimeMillis();
            lastTimePitchChanged = now;

            final float finalPlaybackAudioPitch = playbackAudioPitch;
            Utils.runOnMainThreadDelayed(() -> {
                if (lastTimePitchChanged != now) {
                    // The user made additional pitch adjustments and this call is outdated.
                    return;
                }

                if (Settings.PLAYBACK_AUDIO_PITCH_DEFAULT.get() == finalPlaybackAudioPitch) {
                    // User changed to a different pitch and immediately changed back.
                    // Or the user is going past 8.0x in the glitched out 0.05x menu.
                    return;
                }
                Settings.PLAYBACK_AUDIO_PITCH_DEFAULT.save(finalPlaybackAudioPitch);

                // Sharing message with video speed
                if (Settings.REMEMBER_PLAYBACK_SPEED_LAST_SELECTED_TOAST.get()) {
                    Utils.showSnackbarShort(str("morphe_remember_playback_audio_pitch_toast",
                            (String.format(Locale.US, "%.2fx", finalPlaybackAudioPitch))));
                }
            }, TOAST_DELAY_MILLISECONDS);
        } catch (Exception ex) {
            Logger.printException(() -> "userSelectedPlaybackAudioPitch failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Called right before the app plays faster while the screen is held, so the Shorts speed
     * does not replace that speed (<a href="https://github.com/MorpheApp/morphe-patches/issues/3482">...</a>).
     */
    public static void onSpeedmasterStarted() {
        speedmasterActive = true;
    }

    /**
     * Called by {@link VideoInformation} for every playback speed the app sets,
     * including when a new Short loads. Forces the Shorts default speed in the Shorts player.
     *
     * @param playbackSpeed The playback speed the app is setting.
     * @return The playback speed to use.
     */
    public static float getPlaybackSpeedInShorts(float playbackSpeed) {
        try {
            if (!ShortsPlayerState.isOpen() || VideoInformation.isLiveStream()) {
                return playbackSpeed;
            }
            // The side of the Short is held, or the speed of the hold is locked.
            final float heldSpeed = ShortsSpeedLockPatch.getHeldSpeed();
            if (heldSpeed > 0) {
                // The player keeps this speed if it closes, and it is then replaced when it opens again.
                shortsPlaybackSpeed = heldSpeed;
                return heldSpeed;
            }
            if (speedmasterActive) {
                // 2.0x, or the custom tap and hold speed.
                if (playbackSpeed == CustomPlaybackSpeedPatch.getTapAndHoldSpeed()) {
                    return playbackSpeed;
                }
                // The screen was released, and the app restores the speed it played at before.
                speedmasterActive = false;
            }
            final float sessionSpeed = getShortsSessionSpeed();
            if (sessionSpeed <= 0) {
                return playbackSpeed;
            }

            final float speed = getShortsPlaybackSpeed(sessionSpeed);
            shortsPlaybackSpeed = speed;

            Logger.printDebug(() -> "Shorts speed: overriding " + playbackSpeed + " to " + speed);
            return speed;
        } catch (Exception ex) {
            Logger.printException(() -> "getPlaybackSpeedInShorts failure", ex);
            return playbackSpeed;
        }
    }

    /**
     * Injection point.
     * Overrides the video speed.  Called after video loads,
     * and immediately after the user selects a different playback speed.
     */
    public static void setDefaultPlaybackSpeed(VideoInformation.PlaybackSpeedMenuInterface menu) {
        if (newVideoStarted) {
            newVideoStarted = false;

            VideoInformation.setPlaybackSpeedMenu(menu);

            final boolean useReloadPlaybackSpeed = reloadPlaybackSpeed > 0;
            float defaultSpeed = useReloadPlaybackSpeed
                    ? reloadPlaybackSpeed
                    : Settings.PLAYBACK_SPEED_DEFAULT.get();
            reloadPlaybackSpeed = -2.0f;

            // Shorts use their own default speed.
            // Avoid leaking the regular player's remembered speed when returning to Shorts.
            if (ShortsPlayerState.isOpen()) {
                return;
            }

            if (!useReloadPlaybackSpeed && defaultSpeed != 1.0f) {
                if (ChannelWhitelist.isCurrentChannelWhitelisted(WhitelistType.PLAYBACK_SPEED)) {
                    Logger.printDebug(() -> "Overriding whitelisted channel video speed to 1.0x");
                    defaultSpeed = 1.0f;
                } else if (DISABLE_PLAYBACK_SPEED_MUSIC) {
                    String videoId = VideoInformation.getVideoId();
                    GetMixPlaylistRequest request = GetMixPlaylistRequest.getRequestForVideoId(videoId);
                    // Null if the prefetch is not done, because the main thread does not wait for it.
                    Boolean isMusic = request != null ? request.getResult() : null;
                    if (Boolean.TRUE.equals(isMusic)) {
                        Logger.printDebug(() -> "Overriding music video speed to 1.0x: " + videoId);
                        defaultSpeed = 1.0f;
                    } else if (isMusic == null && (request != null || !VideoInformation.lastPlayerResponseIsShort())) {
                        // A downloaded video plays without a player request, so it was not prefetched.
                        setMusicVideoSpeedOnceFetched(videoId, defaultSpeed);
                    }
                }
            }

            if (defaultSpeed > 0) {
                VideoInformation.changePlaybackSpeed(defaultSpeed);
            }
        }
    }

    /**
     * Fetches if the video is music, and sets 1.0x once it is known,
     * if the video still plays at the default speed.
     */
    private static void setMusicVideoSpeedOnceFetched(String videoId, float defaultSpeed) {
        Logger.printDebug(() -> "Setting the music video speed once its status is fetched: " + videoId);
        GetMixPlaylistRequest request = GetMixPlaylistRequest.fetchRequestIfNeeded(
                videoId, Collections.emptyMap());
        Utils.runOnBackgroundThread(() -> {
            if (!Boolean.TRUE.equals(request.getResult())) {
                return;
            }
            Utils.runOnMainThread(() -> {
                if (videoId.equals(VideoInformation.getVideoId())
                        && VideoInformation.getPlaybackSpeed() == defaultSpeed) {
                    Logger.printDebug(() -> "Overriding music video speed to 1.0x: " + videoId);
                    VideoInformation.changePlaybackSpeed(1.0f);
                }
            });
        });
    }

    /**
     * audio pitch state is managed only by VideoInformation
     */
    public static float getPlaybackAudioPitchOverride() {
        if (newAudioStarted) {
            newAudioStarted = false;
            
            final boolean useReloadAudioPitch = reloadPlaybackAudioPitch > 0;
            final float defaultAudioPitch = useReloadAudioPitch
                    ? reloadPlaybackAudioPitch
                    : Settings.PLAYBACK_AUDIO_PITCH_DEFAULT.get();
            reloadPlaybackAudioPitch = -2.0f;
            if (!useReloadAudioPitch && defaultAudioPitch != 1.0f) {
                if (ChannelWhitelist.isCurrentChannelWhitelisted(WhitelistType.PLAYBACK_SPEED)) {
                    Logger.printDebug(() -> "Overriding whitelisted channel audio pitch to 1.0x");
                    return 1.0f;
                }
                String videoId = VideoInformation.getVideoId();
                if (isMusicVideo(videoId)) {
                    Logger.printDebug(() -> "Overriding music audio pitch to 1.0x: " + videoId);
                    return 1.0f;
                }
            }

            if (defaultAudioPitch > 0) {
                return defaultAudioPitch;
            }
        }

        return -2.0f;
    }

    public static void preloadMusicVideoFetch(String videoId, boolean isShortAndOpeningOrPlaying) {
        if (DISABLE_PLAYBACK_SPEED_MUSIC && !VideoInformation.lastPlayerResponseIsShort() &&
                !lastFetchedVideoId.equals(videoId) && Settings.PLAYBACK_SPEED_DEFAULT.get() != 1.0f) {
            Logger.printDebug(() -> "Prefetching music video status: " + videoId);
            lastFetchedVideoId = videoId;
            GetMixPlaylistRequest request = GetMixPlaylistRequest.fetchRequestIfNeeded(
                    videoId, Collections.emptyMap());
            // Must block here off the main thread until fetch is finished,
            // because the speed override happens on main thread after playback has started.
            request.getResult();
        }
    }
}
