/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.os.Handler;
import android.os.Looper;
import android.os.Message;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.crossfade.CrossfadeLog;
import app.morphe.extension.music.patches.crossfade.Engine;

/**
 * holds back a pause between exoplayer and its playback thread while the pause fades out
 * exoplayer sends these on the main thread
 */
public final class PlayerPause {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long PLAY_WAIT_MS = 100;

    // exoplayer waits for an answer to each so every one gets sent in the end
    private static final List<Message> held = new ArrayList<>();
    private static final Runnable SEND = PlayerPause::send;

    private PlayerPause() {
    }

    /** Injection point. */
    public static void sendPlayWhenReady(Object player, Object message) {
        Message m = (Message) message;
        if (Engine.CHOSEN) {
            try {
                if (holds(player, m)) return;
            } catch (Exception ex) {
                CrossfadeLog.error("Pause fade: could not hold the player's pause", ex);
            }
            send();
        }
        m.sendToTarget();
    }

    private static boolean holds(Object player, Message m) {
        boolean play = m.arg1 != 0;
        if (play) {
            AdaptiveCrossfadePatch.onPlayerPlays(player);
            // never paused as far as the playback thread knows
            for (Message pause : held) {
                pause.arg1 = m.arg1;
                pause.arg2 = m.arg2;
            }
            return false;
        }
        if (!AdaptiveCrossfadePatch.holdsPlayer(player)) return false;

        held.add(m);
        CrossfadeLog.info("Pause fade: the app paused, the player plays on until the fade is over");
        return true;
    }

    static void send() {
        MAIN.removeCallbacks(SEND);
        for (Message m : held) m.sendToTarget();
        held.clear();
    }

    static void sendAfterThis() {
        if (!held.isEmpty()) MAIN.post(SEND);
    }

    static void awaitPlay() {
        MAIN.removeCallbacks(SEND);
        if (!held.isEmpty()) MAIN.postDelayed(SEND, PLAY_WAIT_MS);
    }
}
