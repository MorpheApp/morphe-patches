/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5076
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import android.media.session.PlaybackState;

import app.morphe.extension.music.shared.VideoInformation;

/** Estimates playback position between coarse PlaybackState/VideoInformation samples. */
final class PlaybackClock {

    /** A far-ahead or late video sample is a seek, not drift. */
    private static final long SEEK_THRESHOLD_MS = 1000;
    /** A video time sample this far behind the estimate is a seek backwards. */
    private static final long BACKWARD_SEEK_THRESHOLD_MS = 500;
    /** While paused, a video time sample this far off replaces the estimate. */
    private static final long PAUSED_RESYNC_THRESHOLD_MS = 600;
    /** A playback state sample this far off the estimate is a seek. */
    private static final long PLAYBACK_STATE_SEEK_THRESHOLD_MS = 1200;
    /** Playback state samples older than this no longer vouch for the estimate. */
    private static final long PLAYBACK_STALE_MS = 500;
    /** A long sampling gap is not extrapolated over. */
    private static final long MAX_EXTRAPOLATION_MS = 500;
    /** Caps extrapolation when PlaybackState lags audio pause, avoiding word-sync overshoot. */
    private static final long MAX_STALE_EXTRAPOLATION_MS = 1600;
    /** Grace window for delayed coarse MediaSession STATE_PAUSED after MedialibPlayer.pauseVideo(). */
    private static final long PAUSE_STATE_GRACE_MS = 3500;
    /** Grace window for delayed coarse MediaSession STATE_PLAYING after MedialibPlayer.playVideo(). */
    private static final long PLAY_STATE_GRACE_MS = 2500;
    /** Tolerates coarse MediaSession lag behind the frozen pause position. */
    private static final long PAUSE_COARSE_LAG_TOLERANCE_MS = 1000;
    /** While playing, a video time sample this far ahead is jumped towards instead of caught up with. */
    private static final long VIDEO_TIME_CORRECTION_MS = 220;
    /** A playback-state sample this far ahead is jumped towards rather than caught up with. */
    private static final long PLAYBACK_STATE_CORRECTION_MS = 180;
    /** Drift within this is left alone. */
    private static final long DRIFT_DEADBAND_MS = 15;
    /** Window after an explicit seek during which stale pre-seek samples are ignored. */
    private static final long EXPLICIT_SEEK_GRACE_MS = 600;
    /** Before this, a sample that still follows the old position is always taken as stale. */
    private static final long EXPLICIT_SEEK_PRE_SETTLE_MS = 250;
    /** A sample this close to the seek target means the player has landed. */
    private static final long EXPLICIT_SEEK_LANDED_TOLERANCE_MS = 350;
    /** A sample this close to the old position, away from the target, is still from before the seek. */
    private static final long EXPLICIT_SEEK_PRE_SEEK_TOLERANCE_MS = 900;
    /** How far a backward seek's sample may lag the old position and still be from before the seek. */
    private static final long PRE_SEEK_BACKWARD_SLACK_MS = 100;
    /** How far a forward seek's sample may run past the old position and still be from before the seek. */
    private static final long PRE_SEEK_FORWARD_SLACK_MS = 250;
    /** How far a seek to the current position may run ahead and still be from before the seek. */
    private static final long PRE_SEEK_SAME_TARGET_SLACK_MS = 150;
    private static final float MIN_DRIFT_SPEED_FACTOR = 0.88f;
    private static final float MAX_DRIFT_SPEED_FACTOR = 1.18f;

    // Unrounded, so small extrapolation steps at non-1x speed do not accumulate rounding error.
    private double smoothPositionMs;
    private long lastSmoothUpdateUptimeMs;
    private long lastSampledPlaybackPosMs = -1;
    private long lastVideoTimeSample = -1;
    private long lastPlaybackSampleUptimeMs;
    private float playbackSpeed = 1f;
    private float driftSpeedFactor = 1f;
    private boolean awaitingPausedPlaybackState;
    private long pausedAtUptimeMs;
    private boolean awaitingResumedPlaybackState;
    private long resumedAtUptimeMs;
    private long pendingExplicitSeekTargetMs = -1;
    private long pendingExplicitSeekUptimeMs;
    private long preSeekPositionSample = -1;
    private boolean playing;

    private void clearExplicitSeek() {
        pendingExplicitSeekTargetMs = -1;
        preSeekPositionSample = -1;
    }

    private void advanceSmoothPosition(long now, long durationMs) {
        if (pendingExplicitSeekTargetMs >= 0) {
            if (now - pendingExplicitSeekUptimeMs <= EXPLICIT_SEEK_GRACE_MS) {
                lastSmoothUpdateUptimeMs = now;
                return;
            }
            clearExplicitSeek();
        }
        if (playing && lastSmoothUpdateUptimeMs > 0 && now > lastSmoothUpdateUptimeMs) {
            final long maxUntil = lastPlaybackSampleUptimeMs > 0
                    ? lastPlaybackSampleUptimeMs + MAX_STALE_EXTRAPOLATION_MS
                    : Long.MAX_VALUE;
            final long effectiveEnd = Math.min(now, maxUntil);
            final long elapsed = Math.min(MAX_EXTRAPOLATION_MS,
                    Math.max(0L, effectiveEnd - lastSmoothUpdateUptimeMs));
            if (elapsed > 0) {
                final float effectiveSpeed = Math.max(0.1f, playbackSpeed * driftSpeedFactor);
                double advanced = smoothPositionMs + elapsed * (double) effectiveSpeed;
                advanced = Math.min(advanced, durationMs);
                smoothPositionMs = advanced;
            }
        }
        lastSmoothUpdateUptimeMs = now;
    }

    static long correctSmoothEstimate(long currentSmoothMs, long reportedPositionMs) {
        final double error = reportedPositionMs - currentSmoothMs;
        final double absError = Math.abs(error);
        final double factor = absError > 250 ? 1.0 : absError > 120 ? 0.45 : 0.20;
        return Math.max(0L, Math.round(currentSmoothMs + error * factor));
    }

    static float calculateDriftSpeedFactor(long drift) {
        if (Math.abs(drift) <= DRIFT_DEADBAND_MS) {
            return 1.0f;
        }
        if (drift < 0L) {
            return Math.max(MIN_DRIFT_SPEED_FACTOR, 1.0f + (float) drift / 1000f);
        }
        return Math.min(MAX_DRIFT_SPEED_FACTOR, 1.0f + (float) drift / 800f);
    }

    private long smoothPosition() {
        return Math.round(smoothPositionMs);
    }

    void reset(long now) {
        smoothPositionMs = 0;
        lastSmoothUpdateUptimeMs = now;
        lastSampledPlaybackPosMs = -1;
        lastVideoTimeSample = -1;
        lastPlaybackSampleUptimeMs = 0;
        driftSpeedFactor = 1f;
        awaitingPausedPlaybackState = false;
        pausedAtUptimeMs = 0;
        awaitingResumedPlaybackState = false;
        resumedAtUptimeMs = 0;
        clearExplicitSeek();
        pendingExplicitSeekUptimeMs = 0;
    }

    void onSeek(long targetVideoTimeMs, long now, long durationMs) {
        final long clamped = Math.max(0L, Math.min(durationMs, targetVideoTimeMs));
        final long smoothNow = smoothPosition();
        preSeekPositionSample = (lastVideoTimeSample >= 0 && lastVideoTimeSample != clamped)
                ? Math.max(lastVideoTimeSample, smoothNow)
                : smoothNow;
        smoothPositionMs = clamped;
        lastSmoothUpdateUptimeMs = now;
        lastPlaybackSampleUptimeMs = now;
        // Match VideoInformation.seekTo()'s synchronous videoTime write so 0ms reads do not clear the seek guard.
        lastVideoTimeSample = clamped;
        lastSampledPlaybackPosMs = clamped;
        driftSpeedFactor = 1f;
        awaitingPausedPlaybackState = false;
        pausedAtUptimeMs = 0;
        awaitingResumedPlaybackState = false;
        resumedAtUptimeMs = 0;
        pendingExplicitSeekTargetMs = clamped;
        pendingExplicitSeekUptimeMs = now;
    }

    boolean isExplicitSeekSettling() {
        return pendingExplicitSeekTargetMs >= 0;
    }

    private boolean shouldIgnorePreSeekSample(long samplePosMs, long now) {
        if (pendingExplicitSeekTargetMs < 0) {
            return false;
        }
        final long elapsed = now - pendingExplicitSeekUptimeMs;
        if (elapsed > EXPLICIT_SEEK_GRACE_MS) {
            clearExplicitSeek();
            return false;
        }
        final long smoothMs = smoothPosition();
        // The sample still follows the old position, so it was taken before the seek.
        final boolean preSeekMomentum =
                (pendingExplicitSeekTargetMs < preSeekPositionSample
                        && samplePosMs >= preSeekPositionSample - PRE_SEEK_BACKWARD_SLACK_MS)
                || (pendingExplicitSeekTargetMs > preSeekPositionSample
                        && samplePosMs <= preSeekPositionSample + PRE_SEEK_FORWARD_SLACK_MS)
                || (pendingExplicitSeekTargetMs == preSeekPositionSample
                        && samplePosMs > smoothMs + PRE_SEEK_SAME_TARGET_SLACK_MS);
        if (preSeekMomentum && elapsed < EXPLICIT_SEEK_PRE_SETTLE_MS) {
            return true;
        }
        if (Math.abs(samplePosMs - smoothMs) <= EXPLICIT_SEEK_LANDED_TOLERANCE_MS && !preSeekMomentum) {
            clearExplicitSeek();
            return false;
        }
        if (Math.abs(samplePosMs - pendingExplicitSeekTargetMs) > EXPLICIT_SEEK_LANDED_TOLERANCE_MS
                && Math.abs(samplePosMs - preSeekPositionSample) <= EXPLICIT_SEEK_PRE_SEEK_TOLERANCE_MS) {
            return true;
        }
        clearExplicitSeek();
        return false;
    }

    void onPause(long now, long durationMs) {
        advanceSmoothPosition(now, durationMs);
        playing = false;
        driftSpeedFactor = 1f;
        awaitingPausedPlaybackState = true;
        pausedAtUptimeMs = now;
        awaitingResumedPlaybackState = false;
        resumedAtUptimeMs = 0;
    }

    void onPlay(long now, long durationMs) {
        advanceSmoothPosition(now, durationMs);
        playing = true;
        driftSpeedFactor = 1f;
        lastPlaybackSampleUptimeMs = now;
        awaitingResumedPlaybackState = true;
        resumedAtUptimeMs = now;
        awaitingPausedPlaybackState = false;
        pausedAtUptimeMs = 0;
    }

    void applyPlaybackState(int state, long newPosition, float speed, long videoTime,
                            long now, long durationMs) {
        final boolean wasPlaying = playing;
        final boolean nowPlaying = state == PlaybackState.STATE_PLAYING;
        advanceSmoothPosition(now, durationMs);

        final boolean pauseGraceActive = awaitingPausedPlaybackState
                && !nowPlaying
                && (now - pausedAtUptimeMs) <= PAUSE_STATE_GRACE_MS;
        final boolean resumeGraceActive = awaitingResumedPlaybackState
                && nowPlaying
                && (now - resumedAtUptimeMs) <= PLAY_STATE_GRACE_MS;
        final boolean transitioned = (wasPlaying != nowPlaying)
                || pauseGraceActive
                || resumeGraceActive;

        awaitingPausedPlaybackState = false;
        awaitingResumedPlaybackState = false;

        if (wasPlaying != nowPlaying) {
            driftSpeedFactor = 1f;
        }
        playing = nowPlaying;
        final boolean wasSettlingSeek = pendingExplicitSeekTargetMs >= 0;
        final boolean isBufferingSeek = wasSettlingSeek
                && (state == PlaybackState.STATE_BUFFERING || state == PlaybackState.STATE_CONNECTING);
        // A new state can report zero before it reports where the video really is, but an
        // explicit seek to the start makes zero authoritative even while videoTime is stale.
        final boolean isStaleZero = newPosition == 0 && videoTime > SEEK_THRESHOLD_MS
                && !VideoInformation.isRecentSeekToZero();
        if (newPosition >= 0 && !isStaleZero && !isBufferingSeek && !shouldIgnorePreSeekSample(newPosition, now)) {
            if (wasSettlingSeek) {
                smoothPositionMs = newPosition;
                driftSpeedFactor = 1f;
                lastSampledPlaybackPosMs = newPosition;
                lastPlaybackSampleUptimeMs = now;
            } else {
                final long smoothMs = smoothPosition();
                final long delta = newPosition - smoothMs;
                // Skip position/drift adjustments on lagging or repeated samples, while still
                // allowing playbackSpeed updates below to take effect.
                final boolean isRepeatedStaleSample = !transitioned
                        && nowPlaying
                        && lastSampledPlaybackPosMs >= 0
                        && newPosition == lastSampledPlaybackPosMs
                        && newPosition < smoothMs;
                final boolean videoTimeAheadOfMediaSession = !transitioned
                        && nowPlaying
                        && videoTime >= 0
                        && videoTime > newPosition + 300L
                        && delta >= -3000L
                        && Math.abs(videoTime - smoothMs) <= PLAYBACK_STATE_SEEK_THRESHOLD_MS;
                if (!isRepeatedStaleSample && !videoTimeAheadOfMediaSession) {
                    final boolean isGenuineTransitionSeek = !nowPlaying
                            ? (delta > PLAYBACK_STATE_SEEK_THRESHOLD_MS
                               || delta < -(PLAYBACK_STATE_SEEK_THRESHOLD_MS + PAUSE_COARSE_LAG_TOLERANCE_MS))
                            : Math.abs(delta) > PLAYBACK_STATE_SEEK_THRESHOLD_MS + PAUSE_COARSE_LAG_TOLERANCE_MS;
                    if (lastSampledPlaybackPosMs < 0
                            || (!transitioned && Math.abs(delta) > PLAYBACK_STATE_SEEK_THRESHOLD_MS)
                            || (transitioned && isGenuineTransitionSeek)) {
                        smoothPositionMs = newPosition;
                    } else if (transitioned) {
                        // A pause/resume sample is coarse; taking it would make the highlight jump.
                        if (!nowPlaying && videoTime >= 0 && Math.abs(videoTime - smoothMs)
                                <= PLAYBACK_STATE_SEEK_THRESHOLD_MS + PAUSE_COARSE_LAG_TOLERANCE_MS) {
                            // Consume it so the next tick does not re-trigger isPausedSeek.
                            lastVideoTimeSample = videoTime;
                        }
                    } else if (!nowPlaying && Math.abs(delta) > PAUSED_RESYNC_THRESHOLD_MS) {
                        smoothPositionMs = newPosition;
                    } else if (nowPlaying && newPosition != lastSampledPlaybackPosMs) {
                        // While playing, a coarse sample may only pull the estimate forward.
                        if (videoTime < 0 || delta > PLAYBACK_STATE_CORRECTION_MS) {
                            smoothPositionMs = correctSmoothEstimate(smoothMs, newPosition);
                        } else {
                            driftSpeedFactor = calculateDriftSpeedFactor(delta);
                        }
                    }
                    lastSampledPlaybackPosMs = newPosition;
                    lastPlaybackSampleUptimeMs = now;
                }
            }
        }

        // A paused state reports zero speed; keeping it would freeze later extrapolation.
        if (speed > 0) {
            playbackSpeed = speed;
        }
    }

    long expectedPositionAt(long videoTime, long now, long durationMs) {
        advanceSmoothPosition(now, durationMs);

        final boolean wasSettlingSeek = pendingExplicitSeekTargetMs >= 0;
        if (videoTime >= 0 && videoTime != lastVideoTimeSample && !shouldIgnorePreSeekSample(videoTime, now)) {
            final boolean videoTimeDecreased = lastVideoTimeSample >= 0 && videoTime < lastVideoTimeSample;
            lastVideoTimeSample = videoTime;

            final long drift = videoTime - smoothPosition();
            final boolean isInitial = lastPlaybackSampleUptimeMs == 0 || smoothPositionMs == 0;
            // Only snap backward immediately when videoTime itself moved backward or drift is huge;
            // slight smooth-clock overrun while videoTime keeps advancing eases via driftSpeedFactor.
            final boolean isBackwardSeek = playing && smoothPositionMs > 0
                    && ((videoTimeDecreased && drift < -BACKWARD_SEEK_THRESHOLD_MS)
                        || drift < -SEEK_THRESHOLD_MS);
            final boolean isForwardSeek = drift > SEEK_THRESHOLD_MS;
            final boolean isStaleDrift = playing && Math.abs(drift) > SEEK_THRESHOLD_MS
                    && now - lastPlaybackSampleUptimeMs > PLAYBACK_STALE_MS;
            final boolean inPauseGrace = !playing && awaitingPausedPlaybackState
                    && (now - pausedAtUptimeMs) <= PAUSE_STATE_GRACE_MS;
            final boolean isPausedSeek = !playing && (inPauseGrace
                    ? (drift > PAUSED_RESYNC_THRESHOLD_MS
                       || drift < -(PLAYBACK_STATE_SEEK_THRESHOLD_MS + PAUSE_COARSE_LAG_TOLERANCE_MS))
                    : Math.abs(drift) > PAUSED_RESYNC_THRESHOLD_MS);

            if (wasSettlingSeek || isInitial || isBackwardSeek || isForwardSeek || isStaleDrift || isPausedSeek) {
                smoothPositionMs = videoTime;
                driftSpeedFactor = 1f;
                awaitingPausedPlaybackState = false;
                awaitingResumedPlaybackState = false;
            } else if (playing) {
                if (drift > VIDEO_TIME_CORRECTION_MS) {
                    final long corrected = correctSmoothEstimate(smoothPosition(), videoTime);
                    smoothPositionMs = corrected;
                    driftSpeedFactor = calculateDriftSpeedFactor(videoTime - corrected);
                } else {
                    driftSpeedFactor = calculateDriftSpeedFactor(drift);
                }
            }
            lastPlaybackSampleUptimeMs = now;
        }

        return Math.max(0L, smoothPosition());
    }

    boolean isPlaying() {
        return playing;
    }

    float getPlaybackSpeed() {
        return playbackSpeed > 0f ? playbackSpeed : 1f;
    }

}
