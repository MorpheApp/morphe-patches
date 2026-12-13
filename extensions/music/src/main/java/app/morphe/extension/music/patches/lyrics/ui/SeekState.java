/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5076
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

/** Position/highlight seeking state of the lyrics panel. */
final class SeekState {

    static final long BACKWARD_JUMP_MS = 600L;
    static final long RESTART_POSITION_MS = 200L;
    static final long FORWARD_JUMP_MS = 1000L;

    private static final long SEEK_SETTLE_MIN_MS = 150L;
    private static final long SEEK_SETTLE_MAX_MS = 1500L;
    private static final long SEEK_REACHED_BEFORE_MS = 200L;
    private static final long SEEK_REACHED_AFTER_MS = 2500L;
    private static final long PAUSED_PIN_TOLERANCE_MS = 400L;
    /** Keeps small pre-tap overlap lines suppressed after settle so they do not flash back on. */
    private static final long POST_TAP_OVERLAP_SUPPRESS_MS = 350L;

    private boolean seekPending;
    private long lastLivePosMs;
    private long pendingSeekPosMs = -1L;
    private long pendingSeekUptimeMs;
    private int pendingSeekMainIndex = -1;
    private int pinnedTappedMainIndex = -1;
    private long pinnedTappedPosMs = -1L;
    private int postTapSuppressAfterIndex = -1;
    private long postTapSuppressFromPosMs = -1L;
    private long postTapSuppressUntilPosMs = -1L;
    private int tappedSeekGeneration;

    private void clearPostTapSuppression() {
        postTapSuppressAfterIndex = -1;
        postTapSuppressFromPosMs = -1L;
        postTapSuppressUntilPosMs = -1L;
    }

    void reset() {
        lastLivePosMs = 0L;
        seekPending = false;
        pendingSeekPosMs = -1L;
        pendingSeekUptimeMs = 0L;
        pendingSeekMainIndex = -1;
        pinnedTappedMainIndex = -1;
        pinnedTappedPosMs = -1L;
        clearPostTapSuppression();
    }

    void markSeekPending() {
        seekPending = true;
    }

    boolean isSeekPending() {
        return seekPending;
    }

    boolean consumeSeekPending() {
        final boolean wasPending = seekPending;
        seekPending = false;
        return wasPending;
    }

    long livePosition() {
        return lastLivePosMs;
    }

    void noteLivePosition(long posMs) {
        lastLivePosMs = posMs;
    }

    void requestTappedSeek(long lyricSeekPosMs, long nowUptimeMs, int mainIndex) {
        seekPending = true;
        pendingSeekPosMs = Math.max(0L, lyricSeekPosMs);
        pendingSeekUptimeMs = nowUptimeMs;
        pendingSeekMainIndex = mainIndex;
        pinnedTappedMainIndex = mainIndex;
        pinnedTappedPosMs = pendingSeekPosMs;
        postTapSuppressAfterIndex = mainIndex;
        postTapSuppressFromPosMs = pendingSeekPosMs;
        postTapSuppressUntilPosMs = mainIndex >= 0 ? (pendingSeekPosMs + POST_TAP_OVERLAP_SUPPRESS_MS) : -1L;
        lastLivePosMs = pendingSeekPosMs;
        tappedSeekGeneration++;
    }

    int tappedSeekGeneration() {
        return tappedSeekGeneration;
    }

    /** {@return the tapped lead index while playback stays in its post-tap overlap tail} */
    int postTapSuppressAfterIndex(long resolvedPosMs) {
        if (postTapSuppressAfterIndex < 0) {
            return -1;
        }
        if (hasPendingSeek()) {
            return postTapSuppressAfterIndex;
        }
        if (resolvedPosMs >= postTapSuppressFromPosMs - PAUSED_PIN_TOLERANCE_MS
                && resolvedPosMs < postTapSuppressUntilPosMs) {
            return postTapSuppressAfterIndex;
        }
        clearPostTapSuppression();
        return -1;
    }

    /**
     * {@return the tapped lead line while the seek is settling, or while paused at the seek target}
     * Retiming extends the preceding line up to the tapped line's start, so staying paused at
     * the seek target would otherwise reactivate the finished preceding line once pending clears.
     */
    int pinnedTappedMainIndex(long resolvedPosMs, boolean isPlaying) {
        if (pinnedTappedMainIndex < 0) {
            return -1;
        }
        if (hasPendingSeek()) {
            return pinnedTappedMainIndex;
        }
        if (Math.abs(resolvedPosMs - pinnedTappedPosMs) <= PAUSED_PIN_TOLERANCE_MS
                && (!isPlaying || resolvedPosMs < pinnedTappedPosMs)) {
            return pinnedTappedMainIndex;
        }
        pinnedTappedMainIndex = -1;
        pinnedTappedPosMs = -1L;
        return -1;
    }

    boolean hasPendingSeek() {
        return pendingSeekPosMs >= 0;
    }

    int pendingSeekMainIndex() {
        return pendingSeekMainIndex;
    }

    private boolean hasSeekSettled(long rawPosMs, long elapsed, boolean isPlaying, boolean clockSettling) {
        if (elapsed > SEEK_SETTLE_MAX_MS) {
            return true;
        }
        if (clockSettling) {
            return false;
        }
        // While playing, hold the tap seek until playback reaches targetStartMs to prevent preceding-line flash.
        final long minReached = isPlaying ? pendingSeekPosMs : (pendingSeekPosMs - SEEK_REACHED_BEFORE_MS);
        return elapsed >= SEEK_SETTLE_MIN_MS
                && rawPosMs >= minReached
                && rawPosMs <= pendingSeekPosMs + SEEK_REACHED_AFTER_MS;
    }

    long resolvePosition(long rawPosMs, long nowUptimeMs) {
        return resolvePosition(rawPosMs, nowUptimeMs, false, false);
    }

    long resolvePosition(long rawPosMs, long nowUptimeMs, boolean isPlaying) {
        return resolvePosition(rawPosMs, nowUptimeMs, isPlaying, false);
    }

    long resolvePosition(long rawPosMs, long nowUptimeMs, boolean isPlaying, boolean clockSettling) {
        if (!hasPendingSeek()) {
            return rawPosMs;
        }
        final long elapsed = nowUptimeMs - pendingSeekUptimeMs;
        if (hasSeekSettled(rawPosMs, elapsed, isPlaying, clockSettling)) {
            pendingSeekPosMs = -1L;
            pendingSeekMainIndex = -1;
            return rawPosMs;
        }
        return pendingSeekPosMs;
    }

    /** Non-mutating counterpart used on draw frames so pre-seek clock samples stay pinned. */
    long resolveDrawPosition(long rawPosMs, long nowUptimeMs, boolean isPlaying) {
        return resolveDrawPosition(rawPosMs, nowUptimeMs, isPlaying, false);
    }

    long resolveDrawPosition(long rawPosMs, long nowUptimeMs, boolean isPlaying, boolean clockSettling) {
        if (!hasPendingSeek()) {
            return rawPosMs;
        }
        final long elapsed = nowUptimeMs - pendingSeekUptimeMs;
        return hasSeekSettled(rawPosMs, elapsed, isPlaying, clockSettling) ? rawPosMs : pendingSeekPosMs;
    }

    static boolean isInitialJump(long prevPosMs, long posMs) {
        return prevPosMs == 0 && posMs > 0;
    }

    static boolean isBackwardJump(long prevPosMs, long posMs) {
        return prevPosMs > 0 && (posMs < prevPosMs - BACKWARD_JUMP_MS
                || (posMs < RESTART_POSITION_MS && prevPosMs >= BACKWARD_JUMP_MS));
    }

    static boolean isForceJump(long prevPosMs, long posMs) {
        return prevPosMs > 0 && Math.abs(posMs - prevPosMs) > FORWARD_JUMP_MS;
    }

    static boolean crossedForwardJump(long prevPosMs, long posMs) {
        return posMs >= prevPosMs - FORWARD_JUMP_MS;
    }
}
