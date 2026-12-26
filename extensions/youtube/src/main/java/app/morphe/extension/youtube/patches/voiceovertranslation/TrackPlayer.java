/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.voiceovertranslation;

import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.media.audiofx.LoudnessEnhancer;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.yandex.TranslatedTrack;

/**
 * Plays the translated track of a video in sync with it. Must be used on the main thread.
 */
final class TrackPlayer {

    interface Listener {
        void onPrepared(TrackPlayer player);

        void onError(TrackPlayer player);
    }

    private static final float MIN_SPEED = 0.25f;
    private static final float MAX_SPEED = 8;

    /**
     * The tracks have about -20 LUFS, and videos -14 LUFS.
     */
    private static final int GAIN_MILLIBELS = 600;

    private enum State {
        PREPARING,
        PAUSED,
        SEEKING,
        PLAYING,
        RELEASED,
    }

    private final TranslatedTrack track;
    private final Listener listener;
    private final MediaPlayer player = new MediaPlayer();
    private final TrackClock clock = new TrackClock();
    @Nullable
    private LoudnessEnhancer enhancer;

    private State state = State.PREPARING;
    /**
     * Setting a speed starts a player that is paused or completed, so it is only set if it changes.
     */
    private float currentSpeed = 1;
    /**
     * The next seek goes to where the video will be when it completes.
     */
    private long seekDurationMs = 150;
    private long seekStartTime;

    TrackPlayer(TranslatedTrack track, float volume, Listener listener) {
        this.track = track;
        this.listener = listener;
        Utils.verifyOnMainThread();

        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());
        player.setVolume(volume, volume);
        try {
            enhancer = new LoudnessEnhancer(player.getAudioSessionId());
            enhancer.setTargetGain(GAIN_MILLIBELS);
            enhancer.setEnabled(true);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Playing the track without gain", ex);
        }

        player.setOnPreparedListener(prepared -> {
            if (state == State.PREPARING) {
                state = State.PAUSED;
                listener.onPrepared(this);
            }
        });
        player.setOnSeekCompleteListener(sought -> onSeekComplete());
        player.setOnCompletionListener(completed -> {
            if (state != State.RELEASED) {
                state = State.PAUSED;
            }
        });
        player.setOnErrorListener((failed, what, extra) -> {
            Logger.printInfo(() -> "Track player error: " + what + " " + extra);
            fail();
            return true;
        });
        player.setDataSource(track);
        player.prepareAsync();
    }

    TranslatedTrack getTrack() {
        return track;
    }

    boolean isPlaying() {
        return state == State.PLAYING;
    }

    boolean covers(long videoTimeMs) {
        return videoTimeMs < track.getDurationMs();
    }

    /**
     * Must be called regularly while the video plays.
     */
    void follow(long videoTimeMs, float videoSpeed) {
        if (!covers(videoTimeMs)) {
            pause();
            return;
        }
        try {
            switch (state) {
                case PAUSED -> seek(videoTimeMs, videoSpeed);
                case PLAYING -> {
                    if (clock.add(player.getCurrentPosition() - videoTimeMs)) {
                        seek(videoTimeMs, videoSpeed);
                    } else {
                        setSpeed(videoSpeed * clock.getAdjustment());
                    }
                }
                default -> {
                    // Called again after the player is ready.
                }
            }
        } catch (IllegalStateException ex) {
            Logger.printInfo(() -> "Track player failure", ex);
            fail();
        }
    }

    private void seek(long videoTimeMs, float videoSpeed) {
        clock.reset();
        if (state == State.PLAYING) {
            player.pause();
        }
        state = State.SEEKING;
        seekStartTime = SystemClock.elapsedRealtime();
        final long target = videoTimeMs + (long) (seekDurationMs * videoSpeed);
        player.seekTo(Math.min(target, track.getDurationMs() - 1), MediaPlayer.SEEK_CLOSEST);
    }

    private void onSeekComplete() {
        if (state != State.SEEKING) {
            return;
        }
        seekDurationMs = Math.min(TrackClock.SEEK_DISTANCE_MS, SystemClock.elapsedRealtime() - seekStartTime);
        try {
            player.start();
            state = State.PLAYING;
        } catch (IllegalStateException ex) {
            Logger.printInfo(() -> "Could not start the track", ex);
            fail();
        }
    }

    private void setSpeed(float speed) {
        final float limited = Math.max(MIN_SPEED, Math.min(MAX_SPEED, speed));
        if (limited == currentSpeed) {
            return;
        }
        currentSpeed = limited;
        try {
            player.setPlaybackParams(new PlaybackParams().setSpeed(limited));
        } catch (IllegalArgumentException ex) {
            Logger.printInfo(() -> "Speed is not supported: " + limited, ex);
        }
    }

    void pause() {
        if (state == State.PLAYING) {
            player.pause();
        }
        if (state == State.PLAYING || state == State.SEEKING) {
            state = State.PAUSED;
            clock.reset();
        }
    }

    void setVolume(float volume) {
        if (state != State.RELEASED) {
            player.setVolume(volume, volume);
        }
    }

    private void fail() {
        if (state != State.RELEASED) {
            release();
            listener.onError(this);
        }
    }

    void release() {
        if (state == State.RELEASED) {
            return;
        }
        state = State.RELEASED;
        player.setVolume(0, 0);
        if (enhancer != null) {
            enhancer.release();
        }
        // The player can wait for a download, which would block the main thread.
        Utils.runOnBackgroundThread(() -> {
            track.close();
            player.release();
        });
    }
}
