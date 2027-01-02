/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import java.util.Locale;

import app.morphe.extension.music.patches.AdaptiveCrossfadePatch;

/** song end with nothing set up, like after a seek near it or past its transition */
final class EndSkip {
    // skip's next song is heard about half a sec after
    private static final long SKIP_MIN_MS = 1_000;

    private static String forId;
    private static long firedAtMs = -1;
    private static AudioTap.SkipIn fadeIn;

    private EndSkip() {
    }

    static void tick(String id, long length, long position) {
        if (!id.equals(forId)) {
            forId = id;
            firedAtMs = -1;
        }
        double fade = GaplessTransition.simpleSeconds(id, length);
        length = SkippedParts.end(id, length);
        long start = length - Math.round((fade + GaplessTransition.END_MARGIN_SECONDS) * 1000);
        if (firedAtMs >= 0) {
            if (position < Math.min(start, firedAtMs) - SKIP_MIN_MS) firedAtMs = -1;
            return;
        }
        long left = length - position;
        if (position < start || left <= 0 || fade <= 0) return;
        if (id.equals(GaplessTransition.clippedId) || SkipBridge.naturalFor(id) || !GaplessTransition.settled(position)) return;
        String next = TrackLibrary.nextId();
        if (!id.equals(TrackLibrary.currentId()) || next == null || next.equals(id)) return;
        if (!AdaptiveCrossfadePatch.endSkipAllowed()) return;
        AudioTap.Deck deck = AudioTap.latestDeck();
        // paused or played at a speed the output doesnt follow, it just ends
        if (deck == null || Double.isNaN(deck.heardByOutput())) return;
        if (!SingleOutput.follows(AdaptiveCrossfadePatch.playerLevel()[1])) return;

        firedAtMs = position;
        if (left < SKIP_MIN_MS) {
            fadeIn = AudioTap.fadeInNext(fade, Engine.plainFade().fadeIn(fade));
            CrossfadeLog.info(String.format(Locale.US, "end of %s at %s, %d ms left: it ends as it is, %s fades in over %.1f s",
                    id, TrackLibrary.clock(position / 1000.0), left, next, fade));
            return;
        }
        CrossfadeLog.info(String.format(Locale.US, "end of %s at %s with nothing set up: a skip into %s, %.1f s fades",
                id, TrackLibrary.clock(position / 1000.0), next, fade));
        if (!AdaptiveCrossfadePatch.endSkip()) CrossfadeLog.info("end of " + id + ": the skip could not be sent, it ends on its own");
    }

    static void onUserSeek() {
        AudioTap.SkipIn k = fadeIn;
        fadeIn = null;
        if (k != null && k.heardAtNanos == 0) AudioTap.cancelFadeIn(k);
    }
}
