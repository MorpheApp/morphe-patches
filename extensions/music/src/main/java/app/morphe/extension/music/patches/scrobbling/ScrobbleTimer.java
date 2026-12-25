/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.scrobbling;

import android.os.Handler;

import androidx.annotation.Nullable;

/**
 * Scrobbles the current song to one service after it was played for long enough.
 * All methods must be called on the thread of the handler.
 */
abstract class ScrobbleTimer {
    private final Handler handler;

    private long remainingMillis;

    /** When the timer was started or resumed, or 0 if it is not running. */
    private long startedAt;

    private boolean scrobbled;

    @Nullable
    private Runnable pendingScrobble;

    ScrobbleTimer(Handler handler) {
        this.handler = handler;
    }

    abstract boolean isEnabled();

    abstract void updateNowPlaying();

    abstract void sendScrobble();

    /**
     * @return If the current song was not scrobbled, and nothing is scheduled for it.
     */
    final boolean isUnused() {
        return !scrobbled && pendingScrobble == null && startedAt == 0;
    }

    /**
     * @param playMillis Milliseconds of playing until the song is scrobbled. If 0 or less it is scrobbled now.
     */
    final void start(long playMillis) {
        remainingMillis = playMillis;
        if (playMillis > 0) {
            run();
        } else {
            scrobble();
        }
    }

    final void resume() {
        if (!scrobbled && remainingMillis > 0) {
            run();
        }
    }

    final void pause() {
        cancelPendingScrobble();
        if (startedAt != 0) {
            remainingMillis = Math.max(0, remainingMillis - (System.currentTimeMillis() - startedAt));
            startedAt = 0;
        }
    }

    /**
     * Stops the timer of the last song, so the next song can be scrobbled.
     */
    final void reset() {
        cancelPendingScrobble();
        remainingMillis = 0;
        startedAt = 0;
        scrobbled = false;
    }

    private void cancelPendingScrobble() {
        if (pendingScrobble != null) {
            handler.removeCallbacks(pendingScrobble);
            pendingScrobble = null;
        }
    }

    private void run() {
        cancelPendingScrobble();
        startedAt = System.currentTimeMillis();
        pendingScrobble = () -> {
            scrobble();
            pendingScrobble = null;
        };
        handler.postDelayed(pendingScrobble, remainingMillis);
    }

    private void scrobble() {
        if (!scrobbled) {
            sendScrobble();
            scrobbled = true;
        }
    }
}
