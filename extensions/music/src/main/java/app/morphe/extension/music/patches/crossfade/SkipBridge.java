/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

import app.morphe.extension.music.crossfade.plan.TransitionPlan;
import app.morphe.extension.music.patches.AdaptiveCrossfadePatch;
import app.morphe.extension.music.crossfade.plan.DeckAutomation;
import app.morphe.extension.music.crossfade.plan.Envelope;
import app.morphe.extension.music.crossfade.plan.TransitionSettings;
import app.morphe.extension.music.patches.SmartLoudnessPatch;
import app.morphe.extension.music.patches.SoundFxEngine;
import app.morphe.extension.music.shared.VideoInformation;

/**
 * crossfade on a skip, the skipped song plays on from where it stopped on its own track
 * from what its deck wrote last then its downloaded stream, fades out once the next song is heard
 */
public final class SkipBridge {
    private static final long CONFIRM_MS = 300;
    private static final long CUT_WAIT_MS = 1_500;
    private static final double CUT_JUMP_SECONDS = 0.05;
    // decoded on the pause before the skip is known, what the bridge needs first
    private static final double FIRST_DECODE_SECONDS = 2.0, NEXT_DECODE_SECONDS = 3.0;
    private static final double MAX_HEAD_AHEAD_SECONDS = 0.6;
    private static final double OVERLAP_SECONDS = 0.05;
    // decoder timestamps can be off what the player played by up to its preroll
    private static final double PLACE_WINDOW_SECONDS = 0.5, PLACE_SHIFT_SECONDS = 0.2, PLACE_MATCH = 0.99;
    private static final long WAIT_MS = 10_000;
    private static final double WAIT_FADE_SECONDS = 2.0;
    private static final long SEEK_WAIT_MS = 5_000;
    private static final double END_FADE_SECONDS = 0.25;
    private static final double QUICK_FADE_SECONDS = 0.15;
    private static final double MAX_ALIGN_SECONDS = 0.3;
    private static final double START_RAMP_SECONDS = 0.01;
    private static final double EFFECTS_WARM_SECONDS = 0.5;
    private static final long HOLD_MS = 500;
    private static final double HOLD_FOR_SECONDS = 0.5;
    // out of the way of the song's other version, which goes on right away
    private static final double SWITCH_FADE_SECONDS = 0.03;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService decoder = Threads.single("crossfade-bridge-decode");

    // before a natural end, a pause or skip this close to it is the end's own, player stopping and app moving on
    private static final long END_OWN_NS = 300_000_000L, END_SKIP_NS = 1_500_000_000L;
    private static final double END_FOLLOW_SECONDS = 0.15, END_PAST_SECONDS = 0.1;
    private static final long END_WRITTEN_MS = 200;
    private static final long END_SILENT_MS = 300;
    private static final double PLAYED_ON_SECONDS = 0.25;
    private static final double COMMIT_LEAD_SECONDS = 1.2, MIN_COMMIT_SECONDS = 0.6;
    // bridge takes over this long before the clip while the player output still runs and gives timestamps
    private static final double HANDOFF_LEAD_SECONDS = 1.0, HANDOFF_FADE_SECONDS = 0.05;
    // late handoff, this far past what the deck wrote and at least this long before its output ends, else the bridge goes on at the end
    private static final double LATE_CUE_MARGIN_SECONDS = 0.15, LEAST_SILENT_SECONDS = 1.0;
    private static final double LATE_HANDOFF_MARGIN_SECONDS = 0.05, LATE_HANDOFF_MIN_LEAD_SECONDS = 0.3;
    private static final double ALIGN_WINDOW_SECONDS = 0.25, ALIGN_BEFORE_SECONDS = 0.3, MAX_SHIFT_SECONDS = 0.03;
    private static final double ALIGN_MIN_MATCH = 0.95;
    // unmatched that close look this far apart, aac priming moves a decode by tens of ms
    private static final double WIDE_SHIFT_SECONDS = 0.12;
    private static final int WIDE_STEP = 4;
    private static final long FOLLOW_FRESH_NS = 100_000_000L;
    private static final long FOLLOW_STALE_MAX_NS = 1_500_000_000L;
    static final double MOST_LEAD_FACTOR = 3;
    private static final double TAIL_JOIN_SECONDS = 0.02;
    // silent this long first for the check where its frames land
    static final double JOIN_CHECK_SECONDS = 0.8;

    private static Bridge pending;
    private static volatile Bridge playing;
    private static volatile Bridge natural;
    private static final long PLAYED_ON_WINDOW_NS = 3_000_000_000L;

    private SkipBridge() {
    }

    // plays a song's natural end, the player ends it at endAt (its clip) and it plays on here from pcm
    // the next song the player loads comes in over it, main thread
    static boolean atEnd(AudioTap.Deck deck, String id, double endAt, float[] pcm, int frames, double from, int rate,
                         int channels, float volume, TailRender tail) {
        Bridge before = natural;
        if (before != null) before.end(0, "another end set up");
        if (deck == null || deck.sampleRate() != rate || deck.channels() != channels || channels > 2) return false;
        if (endAt - from < 0 || (endAt - from) * rate >= frames) return false;
        if (tail != null && (tail.sampleRate != rate || tail.channels != channels)) tail = null;
        Bridge b = new Bridge(deck, id, pcm, frames, from, endAt, volume, tail);
        // player stops with what the deck still holds unheard, as a cue delay
        double ahead = leadFactor();
        double handOff = endAt - deck.latencySeconds() - HANDOFF_LEAD_SECONDS * ahead;
        double written = deck.writtenTo();
        // set up late, deck wrote past it, hand off later where it hasnt written yet while still well before its output ends
        if (!Double.isNaN(written) && written >= handOff - ALIGN_BEFORE_SECONDS) {
            handOff = written + ALIGN_BEFORE_SECONDS + LATE_HANDOFF_MARGIN_SECONDS;
            if (handOff > endAt - deck.latencySeconds() - LATE_HANDOFF_MIN_LEAD_SECONDS * ahead) handOff = Double.NaN;
        }
        if (!Double.isNaN(handOff) && handOff - ALIGN_BEFORE_SECONDS - ALIGN_WINDOW_SECONDS - MAX_SHIFT_SECONDS >= from
                && !Double.isNaN(written) && written < handOff - ALIGN_BEFORE_SECONDS) {
            b.handOffAt = handOff;
            deck.handOff(handOff, HANDOFF_FADE_SECONDS, endAt + END_PAST_SECONDS);
        }
        natural = b;
        // screen keeps the song on till the handoff, like a transition on sabr
        PlayerOverlay.armEnd(b, id, tail != null ? tail.inId : TrackLibrary.nextId(), Math.round(endAt * 1000),
                VideoInformation.getVideoLength(), tail != null ? PlayerOverlay.handoffMs(tail) : b.simpleHandoffMs());
        // next song with a skipped start can come that much later, see lateFor
        if (tail != null) AudioTap.muteNewTracks(Math.round(b.skippedStart * 1000));
        Thread t = new Thread(b, "crossfade-bridge");
        t.setDaemon(true);
        t.start();
        CrossfadeLog.info(() -> String.format(Locale.US, "natural end: %s ends at %s, %s", id, TrackLibrary.clock(endAt),
                b.tail == null ? String.format(Locale.US, "a simple %.1f s crossfade into what comes", b.fadeSeconds)
                        : "the plan's tail cued under " + b.tail.inId));
        return true;
    }

    static boolean naturalFor(String id) {
        Bridge b = natural;
        return b != null && b.id.equals(id) && !b.done && Double.isNaN(b.endFade);
    }

    static Object ending() {
        Bridge b = natural;
        return b == null || b.done || !Double.isNaN(b.endFade) ? null : b;
    }

    static boolean awaitsNext(Object end) {
        Bridge b = (Bridge) end;
        AudioTap.SkipIn k = b.skipIn;
        return b.smart != 2 && (k == null || !k.taken);
    }

    static boolean reopen(Object end) {
        Bridge b = (Bridge) end;
        synchronized (b) {
            if (b.done || !Double.isNaN(b.endFade)) return false;
            if (b.smart != 2) return awaitsNext(b);
            b.smart = 0;
            b.leaveTail = true;
            b.skipIn = AudioTap.fadeInNext(b.fadeSeconds, b.fadeIn);
            return true;
        }
    }

    static boolean rejoin(Object end) {
        Bridge b = (Bridge) end;
        synchronized (b) {
            if (b.done || !b.endHeard || !Double.isNaN(b.endFade) || Double.isNaN(b.heardSeconds)) return false;
            if (b.smart == 2) b.leaveTail = true;
            b.smart = 0;
            if (b.skipIn != null) AudioTap.cancelFadeIn(b.skipIn);
            b.skipIn = new AudioTap.SkipIn(null, b.fadeIn);
        }
        natural = null;
        playing = b;
        return true;
    }

    static double rejoinAt(Object end) {
        Bridge b = (Bridge) end;
        return b.done || !Double.isNaN(b.endFade) ? Double.NaN
                : b.heardSeconds + songSeconds(System.nanoTime() - b.heardSecondsNanos);
    }

    static void join(Object end, AudioTap.Deck deck, double first) {
        Bridge b = (Bridge) end;
        double at = first + JOIN_CHECK_SECONDS;
        long nanos = System.nanoTime() + nanos(at - rejoinAt(end));
        synchronized (b) {
            b.setFades(TAIL_JOIN_SECONDS);
            AudioTap.SkipIn in = new AudioTap.SkipIn(null, b.fadeIn);
            in.taken = true;
            in.heardAtNanos = nanos;
            b.skipIn = in;
        }
        deck.join(at, nanos, SingleOutput.speed(), b.fadeIn);
    }

    static void leave(Object end, String why) {
        ((Bridge) end).end(QUICK_FADE_SECONDS, why);
    }

    static void moving(Object end, boolean on) {
        ((Bridge) end).moving = on;
    }

    static void holdTail(Object end) {
        Bridge b = (Bridge) end;
        b.swapClipAt = b.tail.clipAt;
    }

    static String endingId(Object end) {
        return ((Bridge) end).id;
    }

    @Nullable
    static String plannedNext(Object end) {
        Bridge b = (Bridge) end;
        return b.smart == 1 ? b.tail.inId : null;
    }

    static boolean plannedSmart(Object end) {
        Bridge b = (Bridge) end;
        return b.smart == 1 && b.tail.plan.kind != TransitionPlan.Kind.SIMPLE;
    }

    static long plannedSwapMs(Object end) {
        return GaplessTransition.swapMs(((Bridge) end).tail);
    }

    static void awaitTail(Object end, double clipAt) {
        ((Bridge) end).swapClipAt = clipAt;
    }

    static void swapTail(Object end, TailRender tail) {
        ((Bridge) end).swap = tail;
    }

    static void keepTail(Object end) {
        Bridge b = (Bridge) end;
        b.swapClipAt = Double.NaN;
        b.swap = null;
    }

    static void dropPlan(Object end, String why) {
        ((Bridge) end).giveUpPlan(why);
    }

    static void dropNatural(String id, String why) {
        Bridge b = natural;
        if (b == null || id != null && !b.id.equals(id) || b.endHeard) return;
        b.end(0, why);
        natural = null;
    }

    static void soughtAway(String id) {
        Bridge n = natural;
        if (n == null || !n.id.equals(id) || n.done || !awaitsNext(n)) return;
        natural = null;
        PlayerOverlay.endOver(n, GAVE_WAY);
        Bridge s = playing;
        n.giveWay(s != null && s.seek && s.waiting() && s.carry != CARRY_FAILED ? s : null);
        CrossfadeLog.info("natural end: " + id + " " + GAVE_WAY + (n.gaveWayNanos != 0 ? ", it fades out" : ", nothing of it was heard"));
    }

    private static final String GAVE_WAY = "gave way to a seek";

    static boolean hasSong(boolean heard, double handOffAt, double writtenTo) {
        return heard || writtenTo >= handOffAt;
    }

    static void endNatural(String id, String why) {
        Bridge b = natural;
        if (b == null || !b.id.equals(id)) return;
        natural = null;
        b.end(QUICK_FADE_SECONDS, why);
    }

    static void dropWait(String id, String why) {
        Bridge b = natural;
        if (b != null && b.id.equals(id)) b.giveUpPlan(why);
    }

    private static boolean naturalPause(boolean wasPlaying) {
        Bridge n = natural;
        if (n == null || n.done) return false;
        if (!n.endHeard) {
            long end = n.endNanos;
            // on the player's output it gets held with it and takes over as if nothing happened
            if (!wasPlaying || n.onVoice || end != 0 && end - System.nanoTime() <= END_OWN_NS) return true;
            n.end(0, "paused");
            natural = null;
            NaturalEnd.paused();
            return false;
        }
        if (!wasPlaying) return true;
        main.postDelayed(() -> {
            if (natural == n && !n.onVoice && n.lastSkipMs < SystemClock.uptimeMillis() - CONFIRM_MS) {
                natural = null;
                n.end(QUICK_FADE_SECONDS, "paused");
            }
        }, CONFIRM_MS);
        long heardIn = n.skipIn == null ? 0 : n.skipIn.heardAtNanos;
        return heardIn == 0 || System.nanoTime() < heardIn;
    }

    private static boolean naturalSkip() {
        Bridge n = natural;
        if (n == null || n.done) return false;
        if (onStopWhilePaused()) return false;
        long now = System.nanoTime();
        if (!n.endHeard) {
            long end = n.endNanos;
            if (end != 0 && end - now <= END_SKIP_NS) return true;
            n.end(0, "a skip");
            natural = null;
            return false;
        }
        long heardIn = n.skipIn == null ? 0 : n.skipIn.heardAtNanos;
        if (heardIn == 0 || now - heardIn < END_SKIP_NS) {
            n.lastSkipMs = SystemClock.uptimeMillis();
            return true;
        }
        natural = null;
        n.end(QUICK_FADE_SECONDS, "another skip");
        return false;
    }

    public static boolean onStopWhilePaused() {
        Bridge n = natural;
        if (n == null || n.done
                || !movedOnWhileHeld(n.paused, SystemClock.uptimeMillis(), n.heldAtMs)) return false;
        natural = null;
        n.end(0, "the user moved on");
        SingleOutput.userMovedOn();
        return true;
    }

    static boolean movedOnWhileHeld(boolean held, long nowMs, long heldAtMs) {
        return held && nowMs - heldAtMs > CONFIRM_MS;
    }

    /** Injection point. */
    public static void onPause(boolean wasPlaying, boolean bridge, float volume, float speed) {
        SingleOutput.userPaused();
        if (naturalPause(wasPlaying)) return;
        Bridge before = pending;
        pending = null;
        if (before != null) before.end(0, "another pause");
        Bridge b = null;
        if (bridge && SingleOutput.follows(speed)) {
            try {
                b = Bridge.start(volume, false);
            } catch (Throwable t) {
                CrossfadeLog.error("skip bridge: could not start", t);
            }
        }
        pending = b;
        Bridge heard = playing;
        Bridge started = b;
        main.postDelayed(() -> {
            if (started != null && pending == started) {
                pending = null;
                started.end(0, "no skip came");
            }
            if (heard != null && playing == heard && !heard.onVoice && heard.confirmedAt < SystemClock.uptimeMillis() - CONFIRM_MS
                    && heard.lastSkipMs < SystemClock.uptimeMillis() - CONFIRM_MS) {
                heard.end(QUICK_FADE_SECONDS, "paused");
            }
        }, CONFIRM_MS);
    }

    /** Injection point. */
    public static void onSkip(boolean allowed, float volume, float speed) {
        if (naturalSkip()) return;
        SingleOutput.userMovedOn();
        Bridge b = pending;
        pending = null;
        Bridge before = playing;
        if (b != null && b.confirm()) {
            playing = b;
            if (before != null) before.end(QUICK_FADE_SECONDS, "another skip");
            return;
        }
        // without its place in the song it cant play on, another one is made below
        if (b != null) b.end(0, "not confirmed");
        long now = SystemClock.uptimeMillis();
        // same skip seen by a second hook
        if (before != null && sameSkip(before.seek, now, before.confirmedAt, before.lastSkipMs)) return;
        boolean fades = allowed && SingleOutput.follows(speed);
        if (before != null && before.waiting()) {
            if (before.seek && fades && before.asSkip()) return;
            // skipped again before anything came, the skipped song waits for this one instead
            before.lastSkipMs = now;
            before.skipIn = AudioTap.fadeInNext(before.fadeSeconds, before.fadeIn);
            CrossfadeLog.info("skip bridge: skipped again, waits for that one");
            return;
        }
        if (!fades) return;
        Bridge n = null;
        try {
            n = Bridge.start(volume, false);
        } catch (Throwable t) {
            CrossfadeLog.error("skip bridge: could not start", t);
        }
        if (n == null) {
            // nothing of what plays was heard yet, right after a seek or another skip
            if (before == null || !before.asSkip()) {
                CrossfadeLog.info("skip bridge: nothing heard to play on, the skip cuts");
            }
            return;
        }
        n.confirmAtCut();
        playing = n;
        if (before != null) before.end(QUICK_FADE_SECONDS, "another skip");
    }

    static boolean sameSkip(boolean seek, long nowMs, long confirmedAtMs, long lastSkipMs) {
        return !seek && nowMs - Math.max(confirmedAtMs, lastSkipMs) <= CONFIRM_MS;
    }

    public static void onAccountChange() {
        Bridge b = pending;
        pending = null;
        if (b != null) b.end(0, "the account changed");
        b = playing;
        playing = null;
        if (b != null) b.end(QUICK_FADE_SECONDS, "the account changed");
        b = natural;
        natural = null;
        if (b != null) b.end(QUICK_FADE_SECONDS, "the account changed");
    }

    /** Injection point. */
    public static void onPlay() {
        SingleOutput.userPlays();
    }

    public static void onServicePause(int reason) {
        CrossfadeLog.info(() -> "SkipBridge: the playback service paused, reason " + reason);
        SingleOutput.servicePaused();
    }

    public static boolean seeking() {
        Bridge b = playing;
        return b != null && b.seek && b.waiting();
    }

    static boolean endHeard() {
        Bridge n = natural;
        return n != null && n.endHeard && !n.done;
    }

    public static boolean audible() {
        Bridge b = playing, n = natural;
        return b != null && !b.done || n != null && n.endHeard && !n.done;
    }

    public static void onUserSeek() {
        SingleOutput.userMovedOn();
        Bridge b = playing;
        if (b != null && b.skipIn.heardAtNanos != 0) b.end(QUICK_FADE_SECONDS, "a seek");
        // before its end a natural end goes once the seek moves the player, or stays if it doesnt
        Bridge n = natural;
        AudioTap.SkipIn k = n == null ? null : n.skipIn;
        if (n != null && n.endHeard && k != null && k.heardAtNanos != 0 && System.nanoTime() >= k.heardAtNanos) {
            natural = null;
            n.end(QUICK_FADE_SECONDS, "a seek");
        }
    }

    public static void onSeek(double fadeSeconds, float volume, float speed) {
        Bridge before = playing;
        if (before != null && before.waiting()) {
            // sought again before the first came, the old place waits for this one instead
            if (before.seek) before.seekAgain();
            return;
        }
        Bridge b = pending;
        pending = null;
        if (!SingleOutput.follows(speed)) {
            if (b != null) b.end(0, "a seek");
            return;
        }
        if (b != null) {
            b.asSeek(fadeSeconds);
            if (b.confirm()) {
                playing = b;
                return;
            }
            b.end(0, "a seek");
        }
        Bridge n = null;
        try {
            n = Bridge.start(volume, true);
        } catch (Throwable t) {
            CrossfadeLog.error("skip bridge: could not start for a seek", t);
        }
        if (n == null) {
            CrossfadeLog.info("skip bridge: nothing sent to play on, the seek cuts");
            return;
        }
        n.asSeek(fadeSeconds);
        n.confirmAtCut();
        playing = n;
    }

    // right after a seek nothing of the new place is heard yet, over bluetooth it takes half a sec to the speaker
    // the output has it up to its head by then and it will be heard, so play on from there
    static double playsOnFrom(double heard, double head, double start, double end) {
        if (heard >= start && heard <= end) return heard;
        return Double.isNaN(heard) && head > start && head <= end ? head : Double.NaN;
    }

    static float volumeFor(boolean voice, float current, float deck) {
        boolean started = !Float.isNaN(current);
        if (voice && started) return current;
        return deck > 0.001f ? deck : started ? current : 1f;
    }

    private static double songSeconds(long nanos) {
        return nanos / 1e9 * SingleOutput.speed();
    }

    private static long nanos(double seconds) {
        return Math.round(seconds * 1e9 / SingleOutput.speed());
    }

    static double leadFactor() {
        return Math.max(1, Math.min(MOST_LEAD_FACTOR, SingleOutput.speed()));
    }

    private static double fadeSeconds() {
        return GaplessTransition.simpleSeconds(VideoInformation.getVideoId(), VideoInformation.getVideoLength());
    }

    static double lateFor(double lead, double least, double skippedStart, double inStart) {
        if (lead >= least) return 0;
        double late = least + LATE_CUE_MARGIN_SECONDS - lead;
        return skippedStart > 0 && inStart - late >= LEAST_SILENT_SECONDS ? late : Double.NaN;
    }

    /** tells when the next song plays in a player not heard here, see AdaptiveCrossfadePatch.playsElsewhere */
    static final class OtherPlayer {
        private String id;
        private long at = -1;

        boolean plays(boolean elsewhere, @Nullable String current, long positionMs) {
            if (!elsewhere || current == null || current.isEmpty()) {
                at = -1;
                return false;
            }
            boolean moved = at >= 0 && current.equals(id) && positionMs > at;
            id = current;
            at = positionMs;
            return moved;
        }
    }

    private static final int CARRY_NONE = 0, CARRY_ARMED = 1, CARRY_ACCEPTED = 2, CARRY_DONE = 3, CARRY_FAILED = 4;

    private static final class Bridge implements Runnable, VirtualTrack.Carrier, VirtualTrack.Holder {
        final AudioTap.Deck deck;
        private final VirtualTrack deckTrack;
        private int carry = CARRY_NONE;
        private volatile VirtualTrack voice;
        private volatile long voiceAhead;
        private volatile int underrunsBefore;
        private volatile SoundFxEngine.Voice takenEffects;
        final String id;
        final int rate, channels;
        final float volume;
        private final float sessionGain = SmartLoudnessPatch.sessionGain();
        private final double turn = SoundFxEngine.getLiveEightDAngleRad();
        private final double turnAt;
        private float trackVolume = Float.NaN;
        volatile double fadeSeconds;
        volatile Envelope fadeIn;
        volatile Envelope fadeOut;
        volatile boolean seek;
        private volatile boolean paused;
        private volatile long heldAtMs;
        final double base;
        final double heardAtPause;
        // mixer has it up to there, heard on after a stop
        final double headAtStart;
        volatile double anchorSeconds = Double.NaN;
        volatile long anchorNanos;
        // how far the mixer head ran ahead of the speaker at the cut, this track's output lags as much
        private volatile double outputLag = Double.NaN;
        // only what the deck wrote, under a transition its stream isnt what was heard
        final boolean outputOnly;
        final DeckAutomation automation;
        final long startedNanos = System.nanoTime();
        volatile boolean onVoice;

        private float[] pcm;
        private int validTo;
        private boolean complete;
        private boolean streamOver;
        private double fromGain = 1.0;
        private volatile double gainNow = 1.0;

        volatile boolean confirmed;
        final int epoch, streams;
        volatile long confirmedAt = Long.MAX_VALUE;
        volatile long confirmedNanos;
        volatile long lastSkipMs;
        volatile AudioTap.SkipIn skipIn;
        private volatile int playFrom = -1;
        private volatile double endFade = Double.NaN;
        private volatile String endWhy;
        private volatile boolean done;
        private volatile long cutNanos;
        private boolean holdLogged;

        final boolean atEnd;
        volatile TailRender tail;
        volatile double swapClipAt = Double.NaN;
        volatile TailRender swap;
        volatile boolean moving;
        private volatile boolean leaveTail;
        private volatile double heardSeconds = Double.NaN;
        private volatile long heardSecondsNanos;
        private static final double LEAVE_TAIL_SECONDS = 0.25;
        private int leftAt = -1, ownShift, ownValidTo;
        volatile double endAt;
        volatile long endNanos;
        volatile boolean endHeard;
        // plan incoming, 1 waited for and held, 2 cued under the tail, 0 neither or given up
        private volatile int smart;
        private AudioTap.SkipIn shownIn;
        private boolean shownHurried;
        private final double songEnd;
        private float[] tailPcm;
        private int tailFrom, tailOffset;
        private double followed = Double.NaN;
        private long followedNanos, silentSinceNanos;
        private double drainHead = Double.NaN;
        private boolean endRefined;
        private volatile double handOffAt = Double.NaN;
        private double handOffShift;
        private boolean aligned;
        private volatile boolean handOffMissed;
        private volatile long handedNanos;
        private volatile long gaveWayNanos;
        private volatile Bridge under;
        private volatile Bridge coveredBy;
        private int handOffRampFrom = -1;

        private Bridge(AudioTap.Deck deck, String id, AudioTap.Output o, double heardAtPause, double headAtStart, float volume) {
            this(deck, id, o, o.startMedia(deck.sampleRate()), heardAtPause, headAtStart, deck.automation, volume);
            int frames = o.frames + (int) Math.ceil((FIRST_DECODE_SECONDS + 1) * rate);
            pcm = new float[frames * channels];
            System.arraycopy(o.pcm, 0, pcm, 0, o.frames * channels);
            validTo = o.frames;
            complete = outputOnly;
        }

        private Bridge(AudioTap.Deck deck, String id, float[] pcm, int frames, double from, double endAt, float volume,
                       TailRender tail) {
            this(deck, id, null, from, Double.NaN, Double.NaN, DeckAutomation.IDENTITY, volume);
            this.pcm = pcm;
            this.validTo = frames;
            this.complete = true;
            this.tail = tail;
            this.endAt = endAt;
            this.smart = tail != null ? 1 : 0;
            this.skippedStart = tail == null ? 0 : SkippedParts.nextStart(tail.inId) / 1000.0;
        }

        private Bridge(AudioTap.Deck deck, String id, AudioTap.Output o, double base, double heardAtPause, double headAtStart,
                       DeckAutomation automation, float volume) {
            this.deck = deck;
            this.id = id;
            this.rate = deck.sampleRate();
            this.channels = deck.channels();
            AudioTrack t = deck.sinkTrack();
            this.deckTrack = t instanceof VirtualTrack ? (VirtualTrack) t : null;
            this.volume = volume > 0f && volume <= 1f ? volume : 1f;
            this.turnAt = deck.writtenTo();
            setFades(fadeSeconds());
            this.base = base;
            this.heardAtPause = heardAtPause;
            this.headAtStart = headAtStart;
            this.automation = automation;
            this.atEnd = o == null;
            long length = id.equals(VideoInformation.getVideoId()) ? VideoInformation.getVideoLength() : 0;
            this.songEnd = length <= 0 ? 0 : SkippedParts.end(id, length) / 1000.0;
            this.outputOnly = atEnd || outputOnly(deck, automation, o);
            this.epoch = deck.epoch();
            this.streams = deck.streamCount();
        }

        private void setFades(double seconds) {
            TransitionSettings fade = Engine.plainFade();
            fadeSeconds = seconds;
            fadeIn = fade.fadeIn(seconds);
            fadeOut = fade.fadeOut(seconds);
        }

        private volatile double skippedStart;
        private volatile double lateBy;

        private String followEnd() {
            if (!Double.isNaN(endFade)) return "never heard, " + endWhy;
            long now = System.nanoTime();
            long end = endNanos;
            boolean same = deck.epoch() == epoch && deck.streamCount() == streams;
            if (!same) {
                if (end != 0 && now >= end - END_OWN_NS) return null;
                return "never heard, the player moved on before its end";
            }
            double h = deck.heardByOutput();
            // stopped once the player wrote its end, sometimes a sec or more ahead
            boolean stopped = deck.outputState() == AudioTrack.PLAYSTATE_STOPPED;
            if (Double.isNaN(h) && stopped) {
                double drained = deck.heardDraining();
                if (!Double.isNaN(drained)) {
                    if (drained > drainHead) h = drained;
                    drainHead = drained;
                } else {
                    // plays out what it holds without timestamps, head going on a bit ahead of what is heard
                    double head = deck.heardByHead();
                    if (head > drainHead) h = head - AudioTap.outputLatency();
                    drainHead = head;
                }
            }
            if (Double.isNaN(h)) {
                if (outputGoesOn(now)) {
                    silentSinceNanos = 0;
                } else {
                    if (silentSinceNanos == 0) silentSinceNanos = now;
                    boolean nearEnd = end != 0 && end - now <= 2 * END_OWN_NS;
                    if (!nearEnd && now - silentSinceNanos > END_SILENT_MS * 1_000_000L) {
                        return "never heard, its output stopped before its end";
                    }
                }
            } else {
                silentSinceNanos = 0;
                boolean onCourse = !Double.isNaN(followed) && Math.abs(h - (followed + songSeconds(now - followedNanos))) < CUT_JUMP_SECONDS;
                if (!onCourse && !Double.isNaN(followed) && endAt - h < END_FOLLOW_SECONDS) {
                    // off course right at the end, the output stopping
                } else {
                    followed = h;
                    followedNanos = now;
                    if (end == 0 || endAt - h > END_FOLLOW_SECONDS) endNanos = now + nanos(endAt - h);
                }
            }
            end = endNanos;
            if (end == 0) {
                if ((now - startedNanos) / 1_000_000L > 2 * END_SILENT_MS + 1_000) return "never heard, no output to follow";
                return null;
            }
            double written = deck.writtenTo();
            if (end - now <= 2 * END_OWN_NS && written > endAt + END_PAST_SECONDS) {
                return "never heard, the player played on past its clip";
            }
            // whole end written, it ends where the deck output did
            if (!endRefined && end - now <= 4 * END_OWN_NS
                    && (stopped || SystemClock.uptimeMillis() - deck.lastBufferUptimeMs > END_WRITTEN_MS)
                    && written <= endAt + END_PAST_SECONDS && written >= endAt - 0.25 && !Double.isNaN(followed)) {
                endRefined = true;
                double was = endAt;
                endAt = written;
                endNanos = followedNanos + nanos(written - followed);
                CrossfadeLog.info(() -> String.format(Locale.US, "natural end: %s's output ends at %s, %+.0f ms from its clip",
                        id, TrackLibrary.clock(written), (written - was) * 1000));
            }
            return null;
        }

        private long handOffNanos() {
            double p = handOffAt;
            if (Double.isNaN(p) || handOffMissed || Double.isNaN(followed)) return 0;
            long at = followedNanos + nanos(p - followed);
            long now = System.nanoTime();
            if (now - followedNanos > FOLLOW_FRESH_NS && at - now < FOLLOW_FRESH_NS + AudioTap.outputLatency() * 1e9
                    && !outputGoesOn(now)) {
                handOffMissed = true;
                deck.cancelHandOff();
                final double f = followed, w = deck.writtenTo();
                final long age = (now - followedNanos) / 1_000_000L;
                final int state = deck.outputState();
                CrossfadeLog.info(() -> String.format(Locale.US,
                        "natural end: %s's output stopped before the hand off, the bridge goes on at the end"
                                + " (followed to %.2f s %d ms ago, written to %.2f s, clip %.2f s, state %d)",
                        id, f, age, w, endAt, state));
                return 0;
            }
            return at;
        }

        private boolean outputGoesOn(long now) {
            if (Double.isNaN(followed) || now - followedNanos > FOLLOW_STALE_MAX_NS) return false;
            int state = deck.outputState();
            if (state == AudioTrack.PLAYSTATE_PLAYING) return true;
            double written = deck.writtenTo();
            return state == AudioTrack.PLAYSTATE_STOPPED
                    && written >= endAt - deck.latencySeconds() - 0.25 && written <= endAt + END_PAST_SECONDS;
        }

        private void align() {
            aligned = true;
            AudioTap.Output o = deck.lastOutput();
            Match narrow = match(o, handOffAt - ALIGN_BEFORE_SECONDS);
            Match m = narrow.how.equals("taken as aligned") && narrow.match < ALIGN_MIN_MATCH
                    ? matchWide(o, handOffAt - ALIGN_BEFORE_SECONDS, narrow) : narrow;
            handOffShift = (double) m.best / rate;
            final double shift = handOffShift;
            CrossfadeLog.info(() -> String.format(Locale.US,
                    "natural end: %s's decoded end against its output: %s, %+.1f ms (match %.3f, %.3f unshifted)",
                    id, m.how, shift * 1000, m.match, m.unshifted));
        }

        private static final class Match {
            final String how;
            final int best;
            final double match, unshifted;

            Match(String how, int best, double match, double unshifted) {
                this.how = how;
                this.best = best;
                this.match = match;
                this.unshifted = unshifted;
            }
        }

        private Match match(AudioTap.Output o, double windowEnd) {
            int max = (int) Math.round(MAX_SHIFT_SECONDS * rate);
            int n = (int) Math.round(ALIGN_WINDOW_SECONDS * rate);
            String how;
            int best = 0;
            double bestMatch = Double.NaN, zeroMatch = Double.NaN;
            if (o == null) {
                how = "no output to match";
            } else {
                float[][] both = window(o, windowEnd, n, max);
                if (both == null) {
                    how = "too little of both to match";
                } else {
                    float[] a = both[0], b = both[1];
                    double ea = 0, eb = 0;
                    for (int i = 0; i < n; i++) {
                        ea += (double) a[i] * a[i];
                        eb += (double) b[i] * b[i];
                    }
                    double bestScore = -2;
                    boolean[] can = LagSearch.candidates(a, b, n, 2 * max + 1);
                    for (int lag = 0; lag <= 2 * max; lag++) {
                        if (lag > 0) {
                            float out = b[lag - 1], in = b[lag + n - 1];
                            eb += (double) in * in - (double) out * out;
                        }
                        if (!can[lag] && lag != max) continue;
                        double dot = 0;
                        for (int i = 0; i < n; i++) dot += (double) a[i] * b[i + lag];
                        double m = ea > 0 && eb > 0 ? dot / Math.sqrt(ea * eb) : 0;
                        if (lag == max) zeroMatch = m;
                        if (m > bestScore) {
                            bestScore = m;
                            best = lag - max;
                        }
                    }
                    bestMatch = bestScore;
                    if (ea / n < 1e-8) {
                        how = "too quiet to match";
                        best = 0;
                    } else if (bestMatch < ALIGN_MIN_MATCH || zeroMatch >= bestMatch - 0.005) {
                        how = "taken as aligned";
                        best = 0;
                    } else {
                        how = "aligned";
                    }
                }
            }
            return new Match(how, best, bestMatch, zeroMatch);
        }

        // like match out to WIDE_SHIFT_SECONDS, counts only as close as the narrow match asks, else narrow stays
        private Match matchWide(AudioTap.Output o, double windowEnd, Match narrow) {
            int max = (int) Math.round(WIDE_SHIFT_SECONDS * rate);
            int n = (int) Math.round(ALIGN_WINDOW_SECONDS * rate);
            float[][] both = window(o, windowEnd, n, max);
            if (both == null) return narrow;
            float[] a = both[0], b = both[1];
            double ea = 0;
            for (int i = 0; i < n; i++) ea += (double) a[i] * a[i];
            if (ea <= 0) return narrow;
            int coarse = 0;
            double coarseScore = -2;
            boolean[] can = LagSearch.candidates(every(a, WIDE_STEP), every(b, WIDE_STEP), (n + WIDE_STEP - 1) / WIDE_STEP,
                    2 * max / WIDE_STEP + 1);
            for (int lag = 0; lag <= 2 * max; lag += WIDE_STEP) {
                if (!can[lag / WIDE_STEP]) continue;
                double m = correlation(a, b, lag, n, ea, WIDE_STEP);
                if (m > coarseScore) {
                    coarseScore = m;
                    coarse = lag;
                }
            }
            int best = coarse;
            double bestScore = -2;
            for (int lag = Math.max(0, coarse - WIDE_STEP); lag <= Math.min(2 * max, coarse + WIDE_STEP); lag++) {
                double m = correlation(a, b, lag, n, ea, 1);
                if (m > bestScore) {
                    bestScore = m;
                    best = lag;
                }
            }
            if (bestScore < ALIGN_MIN_MATCH) return narrow;
            return new Match("aligned further apart", best - max, bestScore, narrow.unshifted);
        }

        private float[][] window(AudioTap.Output o, double windowEnd, int n, int max) {
            int o0 = (int) Math.round((windowEnd - o.startMedia(rate)) * rate) - n;
            int d0 = (int) Math.round((windowEnd - base) * rate) - n;
            synchronized (this) {
                if (pcm == null || o0 < 0 || o0 + n > o.frames || d0 - max < 0 || d0 + n + max > validTo) return null;
                return new float[][]{mono(o.pcm, o0, n), mono(pcm, d0 - max, n + 2 * max)};
            }
        }

        private static float[] every(float[] x, int step) {
            float[] y = new float[(x.length + step - 1) / step];
            for (int i = 0; i < y.length; i++) y[i] = x[i * step];
            return y;
        }

        private static double correlation(float[] a, float[] b, int lag, int n, double ea, int step) {
            double dot = 0, eb = 0, ea2 = step == 1 ? ea : 0;
            for (int i = 0; i < n; i += step) {
                double y = b[i + lag];
                dot += a[i] * y;
                eb += y * y;
                if (step != 1) ea2 += (double) a[i] * a[i];
            }
            return ea2 > 0 && eb > 0 ? dot / Math.sqrt(ea2 * eb) : 0;
        }

        private float[] mono(float[] src, int from, int frames) {
            float[] m = new float[frames];
            for (int f = 0; f < frames; f++) {
                float v = 0;
                for (int c = 0; c < channels; c++) v += src[(from + f) * channels + c];
                m[f] = v;
            }
            return m;
        }

        private void endHeard(int at, long heardNanos) {
            boolean gaveWay;
            synchronized (this) {
                // given up right now, never heard, leaves the fades to what comes
                if (!Double.isNaN(endFade)) return;
                Bridge s = under;
                gaveWay = s != null;
                skipIn = gaveWay ? s.skipIn : AudioTap.fadeInNext(fadeSeconds, fadeIn);
                confirmedAt = SystemClock.uptimeMillis();
                confirmedNanos = endNanos;
                cutNanos = System.nanoTime();
                playFrom = at;
                confirmed = true;
                endHeard = true;
            }
            if (gaveWay) {
                CrossfadeLog.info(() -> "natural end: " + id + " heard on from " + TrackLibrary.clock(base + (double) at / rate)
                        + " under a seek");
                return;
            }
            PlayerOverlay.endHeard(this, Math.round((base + (double) at / rate) * 1000), heardNanos);
            CrossfadeLog.info(() -> String.format(Locale.US, "natural end: %s heard on from %s, %s", id,
                    TrackLibrary.clock(base + (double) at / rate), smart == 1 ? "the next song is held for the plan"
                            : String.format(Locale.US, "the next song fades in over %.1f s", fadeSeconds)));
        }

        long simpleHandoffMs() {
            AudioTap.SkipIn k = skipIn;
            double half = fadeSeconds / 2;
            return Math.round((k == null ? half : k.when(half)) * 1000);
        }

        private final OtherPlayer other = new OtherPlayer();

        // next song can come in a player none of whose audio passes here
        private void watchOtherPlayer(long heardNanos) {
            if (!confirmed || !Double.isNaN(endFade) || gaveWayNanos != 0) return;
            AudioTap.SkipIn k = skipIn;
            if (k == null || k.heardAtNanos != 0 && smart != 2) return;
            if (!other.plays(AdaptiveCrossfadePatch.playsElsewhere(), VideoInformation.getVideoId(), VideoInformation.getVideoTime())) return;
            String why = "the next song plays outside ExoPlayer";
            if (smart == 2) {
                // cued then loaded again in the other player, tail is timed for one thats gone
                end(fadeSeconds, why);
                return;
            }
            giveUpPlan(why);
            AudioTap.cancelFadeIn(k);
            k.taken = true;
            k.heardAtNanos = heardNanos;
            CrossfadeLog.info("skip bridge: " + id + " fades out, " + why);
        }

        private void giveUpPlan(String why) {
            synchronized (this) {
                if (smart != 1) return;
                smart = 0;
            }
            AudioTap.endStartMute(null);
            CrossfadeLog.info("natural end: " + id + " plays a simple crossfade, " + why);
        }

        private void cueIncoming(AudioTap.Deck in, long t0, int at, double late) {
            TailRender t = tail;
            int join = Math.max(1, (int) (TAIL_JOIN_SECONDS * rate));
            synchronized (this) {
                if (smart != 1 || pcm == null) return;
                int offset = (int) Math.round((base - t.startMedia) * rate);
                int from = Math.max(at + 1, -offset);
                if (from + join > validTo || from + offset + join > t.frames) {
                    smart = 0;
                } else {
                    tailPcm = t.pcm;
                    tailFrom = from;
                    tailOffset = offset;
                    ownValidTo = validTo;
                    validTo = t.frames - offset;
                    complete = true;
                    smart = 2;
                }
            }
            if (smart != 2) {
                AudioTap.endStartMute(null);
                CrossfadeLog.info("natural end: " + id + " plays a simple crossfade, the tail does not reach where it is");
                return;
            }
            AudioTap.SkipIn k = skipIn;
            if (k != null) AudioTap.cancelFadeIn(k);
            lateBy = late;
            in.endIncoming(t.plan.incoming.shifted(-late), t.plan.inStart - late);
            if (late > 0) CrossfadeLog.info(() -> String.format(Locale.US, "natural end: %s came %.1f s late, silent up to %.1f s instead of %.1f s",
                    t.inId, late, t.plan.inStart - late, t.plan.inStart));
            in.cue(0, t0, SingleOutput.speed());
            AudioTap.endStartMute(in);
            in.open();
            // heard then as the plan has it, the tail's own fades take the outgoing out
            AudioTap.SkipIn cued = new AudioTap.SkipIn(null, fadeIn);
            cued.heardAtNanos = t0;
            skipIn = cued;
            long in0 = t0 - System.nanoTime();
            CrossfadeLog.info(() -> String.format(Locale.US, "natural end: %s cued on deck %d, heard in %.0f ms, the tail of %s takes over at %s",
                    t.inId, in.id, in0 / 1e6, id, TrackLibrary.clock(base + (double) tailFrom / rate)));
        }

        private void leaveTailAt(int at) {
            leaveTail = false;
            if (tailPcm == null) return;
            double tailed = Math.max(0, at - (tail.clipAt - base) * rate);
            ownShift = (int) Math.round(tailed * (1.0 / tail.stretch - 1.0));
            validTo = ownValidTo - ownShift;
            if (at <= tailFrom) tailPcm = null;
            else leftAt = at;
        }

        private void copy(float[] out, int at, int n) {
            if (tailPcm == null || at + n <= tailFrom) {
                System.arraycopy(pcm, (at + ownShift) * channels, out, 0, n * channels);
                return;
            }
            int leave = Math.max(1, (int) (LEAVE_TAIL_SECONDS * rate));
            if (leftAt >= 0 && at >= leftAt + leave) {
                tailPcm = null;
                copy(out, at, n);
                return;
            }
            int join = Math.max(1, (int) (TAIL_JOIN_SECONDS * rate));
            for (int f = 0; f < n; f++) {
                int i = at + f;
                if (i < tailFrom) {
                    System.arraycopy(pcm, i * channels, out, f * channels, channels);
                    continue;
                }
                int j = (i + tailOffset) * channels;
                float w = i - tailFrom < join ? (i - tailFrom + 0.5f) / join : 1f;
                for (int c = 0; c < channels; c++) {
                    float v = j + c < tailPcm.length ? tailPcm[j + c] * w : 0f;
                    if (w < 1f) v += pcm[i * channels + c] * (1f - w);
                    if (leftAt >= 0 && i >= leftAt) {
                        float u = Math.min(1f, (i - leftAt + 0.5f) / leave);
                        v = v * (1f - u) + pcm[(i + ownShift) * channels + c] * u;
                    }
                    out[f * channels + c] = v;
                }
            }
        }

        private static boolean outputOnly(AudioTap.Deck deck, DeckAutomation automation, AudioTap.Output o) {
            return automation.usesSplit() && automation.splitFrom <= o.endMedia
                    && automation.splitUntil >= o.endMedia - OVERLAP_SECONDS;
        }

        static Bridge start(float volume, boolean sent) {
            AudioTap.Deck deck = AudioTap.latestDeck();
            String id = VideoInformation.getVideoId();
            if (deck == null || id == null || deck.sampleRate() <= 0 || deck.channels() <= 0 || deck.channels() > 2) return null;
            AudioTap.Output o = deck.lastOutput();
            if (o == null || o.frames < deck.sampleRate() / 10) return null;
            double head = deck.heardByHead();
            double heard = playsOnFrom(deck.heardByOutput(), sent ? head : Double.NaN, o.startMedia(deck.sampleRate()), o.endMedia);
            if (Double.isNaN(heard)) return null;
            Bridge b = new Bridge(deck, id, o, heard, head, volume);
            if (!b.outputOnly) b.takeAhead();
            Thread t = new Thread(b, "crossfade-bridge");
            t.setDaemon(true);
            t.start();
            if (!b.outputOnly) decoder.execute(() -> b.decode(FIRST_DECODE_SECONDS, false));
            return b;
        }

        private void tellLeft(AudioTap.SkipIn k, double heard, long nanos, double stream) {
            // under a transition a skip only has what the deck wrote, thats not the song end
            if (seek || smart != 0 || outputOnly && !atEnd) stream = Double.NaN;
            else if (songEnd > heard) stream = Math.min(stream, songEnd - heard);
            k.outgoingLeft(Double.isInfinite(stream) ? Double.NaN : stream, nanos);
        }

        void asSeek(double seconds) {
            setFades(seconds);
            seek = true;
        }

        void seekAgain() {
            lastSkipMs = SystemClock.uptimeMillis();
            // where it went before may still be written unheard, thats not the new place
            skipIn = AudioTap.fadeInSeek(fadeIn, playFrom >= 0 && !skipIn.taken);
            CrossfadeLog.info("skip bridge: sought again, waits for that one");
        }

        // skip came while this still plays, before anything of where it led was heard, so it is the skipped song now
        boolean asSkip() {
            double seconds = fadeSeconds();
            synchronized (this) {
                if (!confirmed || done || !Double.isNaN(endFade)) return false;
                boolean unheard = seek && skipIn.heardAtNanos == 0;
                fromGain = gainNow;
                setFades(seconds);
                seek = false;
                skipIn = AudioTap.fadeInNext(seconds, fadeIn, unheard);
                lastSkipMs = SystemClock.uptimeMillis();
                // heard longer than it was decoded for
                if (!outputOnly && !streamOver) complete = false;
            }
            if (!outputOnly) decoder.execute(this::decodeRest);
            CrossfadeLog.info(() -> String.format(Locale.US,
                    "skip bridge: %s, still heard at %.2f, is the skipped song now, %.1f s fades", id, fromGain, seconds));
            return true;
        }

        private AudioTap.SkipIn awaitIncoming(boolean cut) {
            return seek ? AudioTap.fadeInSeek(fadeIn, cut) : AudioTap.fadeInNext(fadeSeconds, fadeIn);
        }

        boolean confirm() {
            if (done || !Double.isNaN(endFade)) return false;
            double stop = deck.heardByHead();
            if (Double.isNaN(stop) || stop < heardAtPause - 0.05 || stop > heardAtPause + 0.6) stop = heardAtPause;
            int from;
            synchronized (this) {
                from = (int) Math.round((stop - base) * rate);
                if (from < 0 || from >= validTo) return false;
            }
            double at = stop;
            skipIn = awaitIncoming(false);
            tellLeft(skipIn, heardAtPause, startedNanos, Double.POSITIVE_INFINITY);
            confirmedAt = SystemClock.uptimeMillis();
            confirmedNanos = System.nanoTime();
            cutNanos = confirmedNanos;
            playFrom = from;
            armCarry();
            confirmed = true;
            CrossfadeLog.info(() -> String.format(Locale.US,
                    "skip bridge: %s plays on from %s, %.0f ms after its pause, %.1f s fades, %s",
                    id, TrackLibrary.clock(at), (confirmedNanos - startedNanos) / 1e6, fadeSeconds,
                    outputOnly ? "what the deck wrote only, under a transition" : "then its stream"));
            if (!outputOnly) decoder.execute(this::decodeRest);
            return true;
        }

        void confirmAtCut() {
            skipIn = awaitIncoming(false);
            tellLeft(skipIn, heardAtPause, startedNanos, Double.POSITIVE_INFINITY);
            confirmedAt = SystemClock.uptimeMillis();
            confirmedNanos = System.nanoTime();
            armCarry();
            confirmed = true;
            if (!outputOnly) decoder.execute(this::decodeRest);
        }

        // on the single output the deck stream is carried on past the player stop, nothing flushed
        // and the bridge goes on in it from the player's last frame
        private void armCarry() {
            VirtualTrack t = deckTrack;
            if (t == null || atEnd) return;
            boolean armed = t.sampleRate() == rate && t.channels() == channels && t.carryOn(this);
            synchronized (this) {
                carry = armed ? CARRY_ARMED : CARRY_FAILED;
            }
            if (!armed) CrossfadeLog.info(() -> "skip bridge: " + id + " can't carry the player's stream on, "
                    + (t.sampleRate() != rate || t.channels() != channels ? "another format" : "it was flushed")
                    + ": a track of its own");
        }

        @Override
        public boolean accept(long written) {
            double at = deck.mediaAtSinkFrame(written);
            String why = null;
            int from = -1;
            synchronized (this) {
                if (carry != CARRY_ARMED) return false;
                if (done || !Double.isNaN(endFade)) why = "it ended";
                else if (Double.isNaN(at)) why = "the deck doesn't hold its frame " + written;
                else if (pcm == null) why = "released";
                else {
                    from = (int) Math.round((at - base) * rate);
                    if (from < 0 || from >= validTo) why = "nothing of it at " + TrackLibrary.clock(at);
                }
                carry = why == null ? CARRY_ACCEPTED : CARRY_FAILED;
            }
            if (why != null) {
                String w = why;
                CrossfadeLog.info(() -> "skip bridge: " + id + " doesn't carry the player's stream on, " + w);
                return false;
            }
            playFrom = from;
            cutNanos = System.nanoTime();
            // on the player's thread before its next buffer
            skipIn.cut = seek;
            double a = at;
            CrossfadeLog.info(() -> String.format(Locale.US,
                    "skip bridge: %s carried on from %s, %.0f ms after the skip, nothing flushed",
                    id, TrackLibrary.clock(a), (cutNanos - confirmedNanos) / 1e6));
            return true;
        }

        @Override
        public void carried(VirtualTrack voice, long ahead) {
            synchronized (this) {
                if (voice != null) {
                    takenEffects = deckTrack.takeEffects();
                    this.voice = voice;
                    voiceAhead = ahead;
                    underrunsBefore = voice.getUnderrunCount();
                }
                carry = voice != null ? CARRY_DONE : CARRY_FAILED;
            }
        }

        private static float[] decimate(float[] x, int by) {
            float[] y = new float[x.length / by];
            for (int i = 0; i < y.length; i++) {
                float v = 0;
                for (int k = 0; k < by; k++) v += x[i * by + k];
                y[i] = v;
            }
            return y;
        }

        private static double ncc(float[] a, int ai, float[] b, int bi, int n) {
            double dot = 0, ea = 0, eb = 0;
            for (int i = 0; i < n; i++) {
                double x = a[ai + i], y = b[bi + i];
                dot += x * y;
                ea += x * x;
                eb += y * y;
            }
            return ea > 0 && eb > 0 ? dot / Math.sqrt(ea * eb) : 0;
        }

        private String awaitCarry() throws InterruptedException {
            while (true) {
                int c;
                synchronized (this) {
                    c = carry;
                    if (c == CARRY_ARMED && confirmed && SystemClock.uptimeMillis() - confirmedAt > CUT_WAIT_MS) {
                        carry = c = CARRY_FAILED;
                        deckTrack.disarm(this);
                        return "never heard, it played on";
                    }
                }
                if (c == CARRY_DONE || c == CARRY_FAILED) return null;
                if (c == CARRY_NONE && confirmed) return null;
                if (!Double.isNaN(endFade)) {
                    deckTrack.disarm(this);
                    synchronized (this) {
                        if (carry == CARRY_NONE || carry == CARRY_ARMED) {
                            carry = CARRY_FAILED;
                            return "never heard, " + endWhy;
                        }
                    }
                }
                Thread.sleep(5);
            }
        }

        private void decodeRest() {
            // a bit first, all at once can take longer than the decoded part plays
            if (restSeconds() > 2 * NEXT_DECODE_SECONDS) decode(NEXT_DECODE_SECONDS, false);
            synchronized (this) {
                if (complete) return;
            }
            decode(restSeconds(), true);
        }

        private double restSeconds() {
            double next;
            synchronized (this) {
                if (pcm == null) return 0;
                next = base + (double) validTo / rate - OVERLAP_SECONDS;
            }
            return Math.max(1.0, waitMs() / 1000.0 + fadeSeconds + 1.0 + CUT_WAIT_MS / 1000.0
                    - (next - heardAtPause - songSeconds(System.nanoTime() - startedNanos)));
        }

        private void takeAhead() {
            double from = decodeFrom();
            double[] at = {Double.NaN};
            float[] d = SkipLookahead.since(id, deck, from, at);
            if (d == null) {
                CrossfadeLog.info(() -> String.format(Locale.US, "skip bridge: %s has nothing decoded ahead of %s",
                        id, TrackLibrary.clock(from)));
                return;
            }
            double end = join(d, at[0], d.length / channels, "lookahead");
            if (!Double.isNaN(end)) {
                CrossfadeLog.info(() -> String.format(Locale.US, "skip bridge: %s decoded ahead to %s", id,
                        TrackLibrary.clock(end)));
            }
        }

        private double decodeFrom() {
            synchronized (this) {
                int lead = (int) Math.round((OVERLAP_SECONDS + PLACE_WINDOW_SECONDS + PLACE_SHIFT_SECONDS) * rate) + rate / 100;
                return base + (double) Math.max(0, validTo - lead) / rate;
            }
        }

        // joins d onto what the bridge has where both are the same audio
        private double join(float[] d, double from, int count, String what) {
            int at = (int) Math.round((from - base) * rate);
            at += shiftOf(d, at, count, what);
            applyMaster(d, base + (double) at / rate, count);
            synchronized (this) {
                if (pcm == null) return Double.NaN;
                int skip = Math.max(0, validTo - (int) Math.round(OVERLAP_SECONDS * rate) - at);
                int start = at + skip, n = count - skip;
                if (n <= 0 || start < 0 || start > validTo) return Double.NaN;
                int end = start + n;
                if (end * channels > pcm.length) pcm = Arrays.copyOf(pcm, end * channels);
                int overlap = Math.min(validTo - start, n);
                for (int f = 0; f < n; f++) {
                    float w = f < overlap ? (f + 0.5f) / overlap : 1f;
                    for (int c = 0; c < channels; c++) {
                        int i = (start + f) * channels + c;
                        float v = d[(skip + f) * channels + c];
                        pcm[i] = f < overlap ? pcm[i] * (1f - w) + v * w : v;
                    }
                }
                validTo = Math.max(validTo, end);
                return base + (double) end / rate;
            }
        }

        private int shiftOf(float[] d, int at, int count, String what) {
            int n = (int) Math.round(PLACE_WINDOW_SECONDS * rate), max = (int) Math.round(PLACE_SHIFT_SECONDS * rate);
            float[] ref, dec;
            int refAt;
            synchronized (this) {
                if (pcm == null) return 0;
                refAt = validTo - (int) Math.round(OVERLAP_SECONDS * rate) - n;
                if (refAt < 0 || refAt - at - max < 0 || refAt - at + max + n > count) {
                    CrossfadeLog.info(() -> String.format(Locale.US,
                            "skip bridge: %s %s placed by its time stamps, too little of it to check", id, what));
                    return 0;
                }
                ref = mono(pcm, refAt, n);
            }
            // decode at shift s against ref, dec from index max minus s
            dec = mono(d, refAt - at - max, n + 2 * max);
            int by = 8, nd = n / by, md = max / by;
            float[] refD = decimate(ref, by), decD = decimate(dec, by);
            int coarse = 0;
            double bestD = -2;
            for (int s = -md; s <= md; s++) {
                double m = ncc(refD, 0, decD, md - s, nd);
                if (m > bestD + 1e-4 || m > bestD - 1e-4 && Math.abs(s) < Math.abs(coarse / by)) {
                    bestD = Math.max(bestD, m);
                    coarse = s * by;
                }
            }
            int best = 0;
            double match = -2;
            for (int s = Math.max(-max, coarse - 2 * by); s <= Math.min(max, coarse + 2 * by); s++) {
                double m = ncc(ref, 0, dec, max - s, n);
                if (m > match) {
                    match = m;
                    best = s;
                }
            }
            int shift = best;
            double found = match;
            boolean same = match >= PLACE_MATCH;
            CrossfadeLog.info(() -> String.format(Locale.US, same
                            ? "skip bridge: %s %s placed %+.2f ms from its time stamps, the same audio (match %.4f)"
                            : "skip bridge: %s %s placed by its time stamps, nothing the same within %.2f ms (best %.4f)",
                    id, what, (same ? shift : max) * 1000.0 / rate, found));
            return same ? shift : 0;
        }

        private void applyMaster(float[] d, double from, int count) {
            if (automation.master.isConstant() && automation.master.valueAt(from) == 1.0) return;
            for (int f = 0; f < count; f++) {
                float g = (float) automation.master.valueAt(from + (double) f / rate);
                for (int c = 0; c < channels; c++) d[f * channels + c] *= g;
            }
        }

        private boolean heldBack() {
            if (!Double.isNaN(endFade) || SystemClock.uptimeMillis() - confirmedAt > CUT_WAIT_MS + HOLD_MS) return false;
            long since = (System.nanoTime() - cutNanos) / 1_000_000;
            if (since > HOLD_MS) return false;
            AudioTap.SkipIn k = skipIn;
            if (k != null && k.switched) return false;
            synchronized (this) {
                if (complete) return false;
                if (validTo - playFrom >= HOLD_FOR_SECONDS * rate) return false;
            }
            if (!holdLogged) {
                holdLogged = true;
                CrossfadeLog.info(() -> "skip bridge: " + id + " waits for its stream to decode");
            }
            return true;
        }

        private long waitMs() {
            return seek ? SEEK_WAIT_MS : WAIT_MS;
        }

        boolean waiting() {
            return confirmed && !done && Double.isNaN(endFade) && skipIn.heardAtNanos == 0;
        }

        @Override
        public void held() {
            heldAtMs = SystemClock.uptimeMillis();
            paused = true;
            AudioTap.SkipIn k = skipIn;
            if (k != null) k.outgoingHeld();
            if (atEnd) PlayerOverlay.held(this, true, 0);
        }

        // whatever was timed by the clock comes that much later, like the music
        @Override
        public void resumed(long heldNanos) {
            long ms = heldNanos / 1_000_000L;
            if (confirmedAt != Long.MAX_VALUE) confirmedAt += ms;
            if (lastSkipMs != 0) lastSkipMs += ms;
            if (confirmedNanos != 0) confirmedNanos += heldNanos;
            if (endNanos != 0) endNanos += heldNanos;
            if (!endHeard) {
                followedNanos += heldNanos;
                silentSinceNanos = 0;
            }
            if (handedNanos != 0) handedNanos += heldNanos;
            if (gaveWayNanos != 0) gaveWayNanos += heldNanos;
            if (anchorNanos != 0) anchorNanos += heldNanos;
            if (cutNanos != 0) cutNanos += heldNanos;
            AudioTap.SkipIn k = skipIn;
            if (k != null && k.heardAtNanos != 0) k.heardAtNanos += heldNanos;
            if (k != null) k.outgoingResumed(heldNanos);
            if (atEnd) PlayerOverlay.held(this, false, ms);
            paused = false;
        }

        private synchronized void giveWay(Bridge seek) {
            if (smart == 1) {
                smart = 0;
                AudioTap.endStartMute(null);
            }
            if (!hasSong(endHeard, handOffMissed ? Double.NaN : handOffAt, deck.writtenTo()) || !endHeard && seek == null) {
                if (!Double.isNaN(handOffAt)) deck.cancelHandOff();
                end(0, GAVE_WAY);
                return;
            }
            if (seek != null) {
                seek.coveredBy = this;
                under = seek;
                // end heard just now put its own fade in instead of the seek's
                AudioTap.restoreFadeIn(seek.skipIn);
            } else if (skipIn != null) {
                AudioTap.cancelFadeIn(skipIn);
            }
            gaveWayNanos = System.nanoTime();
        }

        private double wayGain() {
            Bridge s = under;
            if (s != null) return s.done ? 0 : s.gainNow;
            return Math.max(0, 1 - (System.nanoTime() - gaveWayNanos) / 1e9 / QUICK_FADE_SECONDS);
        }

        void end(double fade, String why) {
            if (done || !Double.isNaN(endFade)) return;
            endWhy = why;
            endFade = fade;
        }

        private void decode(double seconds, boolean last) {
            if (done || !Double.isNaN(endFade) && !confirmed) return;
            StreamPackets packets = null;
            try {
                double from, next;
                synchronized (this) {
                    if (pcm == null) return;
                    next = base + (double) validTo / rate - OVERLAP_SECONDS;
                }
                from = decodeFrom();
                packets = StreamPackets.open(id);
                int frames = (int) Math.ceil((seconds + next - from) * rate);
                TailRender.Decoded d = TailRender.decode(packets, from, frames, rate, channels);
                int count = d.frames;
                boolean ended = count < frames;
                double end = join(d.pcm, from, count, "decode");
                synchronized (this) {
                    streamOver |= ended;
                    if (ended || last) complete = true;
                }
                if (Double.isNaN(end)) return;
                CrossfadeLog.info(() -> String.format(Locale.US, "skip bridge: decoded %s %s to %s%s", id,
                        TrackLibrary.clock(next), TrackLibrary.clock(end),
                        !ended ? "" : d.ended ? ", all there is of it" : ", all that was downloaded"));
            } catch (Throwable t) {
                synchronized (this) {
                    streamOver = true;
                    complete = true;
                }
                if (t instanceof StreamPackets.NotDownloaded) {
                    CrossfadeLog.info(() -> "skip bridge: no stream to play on, " + t.getMessage());
                } else {
                    CrossfadeLog.warn("skip bridge: no stream to play on", t);
                }
            } finally {
                if (packets != null) packets.release();
            }
        }

        private String watchCut(double[] last) {
            if (!Double.isNaN(endFade)) return "never heard, " + endWhy;
            long now = System.nanoTime();
            boolean same = deck.epoch() == epoch && deck.streamCount() == streams;
            double h = same ? deck.heardByOutput() : Double.NaN;
            boolean onCourse = !Double.isNaN(h) && (Double.isNaN(last[0])
                    || Math.abs(h - (last[0] + songSeconds(now - (long) last[1]))) < CUT_JUMP_SECONDS);
            if (onCourse) {
                last[0] = h;
                last[1] = now;
                last[2] = deck.heardByHead();
                if (SystemClock.uptimeMillis() - confirmedAt > CUT_WAIT_MS) return "never heard, it played on";
                return null;
            }
            double heardAt = Double.isNaN(last[0]) ? heardAtPause : last[0];
            double headAt = Double.isNaN(last[0]) ? headAtStart : last[2];
            if (Double.isNaN(headAt) || headAt < heardAt || headAt > heardAt + MAX_HEAD_AHEAD_SECONDS) headAt = heardAt;
            double stop = headAt + (now - (Double.isNaN(last[0]) ? startedNanos : (long) last[1])) / 2e9;
            double latency = headAt - heardAt;
            anchorSeconds = heardAt;
            anchorNanos = Double.isNaN(last[0]) ? startedNanos : (long) last[1];
            outputLag = latency > 0 ? latency : AudioTap.outputLatency();
            int from;
            boolean complete;
            synchronized (this) {
                from = (int) Math.round((stop - base) * rate);
                complete = this.complete;
                if (from >= 0 && from < validTo - rate / 20) {
                    this.cutNanos = now;
                    playFrom = from;
                    skipIn.cut = seek;
                } else if (from < 0 || complete || SystemClock.uptimeMillis() - confirmedAt > CUT_WAIT_MS) {
                    return "never heard, nothing of it past " + TrackLibrary.clock(stop);
                } else {
                    // stream still decoding past the stop
                    return null;
                }
            }
            long cutNanos = now;
            CrossfadeLog.info(() -> String.format(Locale.US,
                    "skip bridge: %s plays on from %s, its output stopped %.0f ms after the skip, %.0f ms of it still heard, %.1f s fades, %s",
                    id, TrackLibrary.clock(stop), (cutNanos - confirmedNanos) / 1e6, latency * 1000, fadeSeconds,
                    outputOnly ? "what the deck wrote only, under a transition" : "then its stream"));
            return null;
        }

        @Override
        public void run() {
            AudioTrack track = null;
            String outcome = "ended";
            try {
                if (deckTrack != null && !atEnd) {
                    String gone = awaitCarry();
                    if (gone != null) {
                        outcome = gone;
                        return;
                    }
                }
                VirtualTrack v = voice;
                if (v != null) {
                    track = v;
                    // frames play at the gain the player wrote them for, the bridge's after them
                    trackVolume = v.gain() > 0.001f ? v.gain() : 1f;
                    v.holder(this);
                    onVoice = true;
                    track.play();
                    outcome = seek ? playSeek(v) : play(track, voiceAhead);
                    return;
                }
                if (deckTrack != null && atEnd) {
                    try {
                        track = deckTrack.voice(rate, channels, rate / 4);
                    } catch (RuntimeException e) {
                        CrossfadeLog.info("natural end: " + id + " has no voice on the player's output, " + e.getMessage()
                                + ": a track of its own");
                    }
                    if (track != null) {
                        ((VirtualTrack) track).holder(this);
                        onVoice = true;
                        followVolume(track);
                        track.play();
                        outcome = play(track, 0);
                        return;
                    }
                }
                int mask = channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
                int min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_FLOAT);
                AudioTrack.Builder builder = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                                .setSampleRate(rate)
                                .setChannelMask(mask)
                                .build())
                        .setBufferSizeInBytes(Math.max(min, rate * channels * 4 / 20))
                        .setTransferMode(AudioTrack.MODE_STREAM);
                // in the player's session the user's effects (eq, bass boost) shape the tail like the player
                // in its own session it sounds without them and the next song comes in louder or brighter
                int session = deck.audioSession();
                if (session > 0) builder.setSessionId(session);
                // session effects sit on one output and move to the one its newest track opens on, the other plays without them, louder
                int mode = deck.performanceMode();
                if (mode >= 0) builder.setPerformanceMode(mode);
                track = builder.build();
                int got = CrossfadeLog.enabled() ? track.getPerformanceMode() : mode;
                if (mode >= 0 && got != mode) {
                    CrossfadeLog.info(() -> "skip bridge: " + id + " plays in performance mode " + got
                            + ", the player's is " + mode + ": the effects may sound on one of them only");
                }
                followVolume(track);
                track.play();
                outcome = play(track, 0);
            } catch (Throwable t) {
                outcome = "failed: " + t;
                CrossfadeLog.error("skip bridge: " + id + " failed", t);
            } finally {
                done = true;
                if (playing == this) playing = null;
                if (natural == this) natural = null;
                if (atEnd) PlayerOverlay.endOver(this, outcome);
                // past the handoff the deck track is over or the bridge gave way, it plays on
                if (!Double.isNaN(handOffAt) && (gaveWayNanos == 0 || deck.epoch() == epoch)) deck.cancelHandOff();
                if (smart == 1) {
                    smart = 0;
                    AudioTap.endStartMute(null);
                }
                AudioTap.SkipIn k = skipIn;
                if (k != null && under == null && k.heardAtNanos == 0 && (atEnd || !confirmed || playFrom < 0)) AudioTap.cancelFadeIn(k);
                if (track instanceof VirtualTrack) {
                    close((VirtualTrack) track, outcome);
                } else if (track != null) {
                    try {
                        track.pause();
                        track.flush();
                    } catch (Exception e) {
                        CrossfadeLog.warn("skip bridge: track not stopped", e);
                    }
                    track.release();
                }
                synchronized (this) {
                    pcm = null;
                }
                if (confirmed && playFrom >= 0) {
                    String o = outcome;
                    long heardAt = k == null ? 0 : k.heardAtNanos;
                    CrossfadeLog.info(() -> String.format(Locale.US, "skip bridge: %s %s, the next song %s", id, o,
                            heardAt == 0 ? "never came" : String.format(Locale.US, "came %.0f ms after the skip",
                                    (heardAt - confirmedNanos) / 1e6)));
                }
            }
        }

        private static long placed(AudioTrack track, long frame) {
            return track instanceof VirtualTrack ? ((VirtualTrack) track).heardAtNanos(frame) : 0;
        }

        private long heardAt(AudioTrack track, AudioTimestamp ts, long written) {
            if (track.getTimestamp(ts) && ts.framePosition > 0) {
                return ts.nanoTime + nanos((double) (written - ts.framePosition) / rate);
            }
            long placed = placed(track, written);
            if (placed != 0) return placed;
            return System.nanoTime() + nanos((double) (written - (track.getPlaybackHeadPosition() & 0xffffffffL)) / rate)
                    + Math.round(AudioTap.outputLatency() * 1e9);
        }

        private void watchIncoming(long heardNanos, int at) {
            long now = System.nanoTime();
            TailRender other = swap;
            if (other != null) {
                if (other.sampleRate != rate || other.channels != channels) {
                    giveUpPlan("the tail into " + other.inId + " has another format");
                    return;
                }
                tail = other;
                skippedStart = SkippedParts.nextStart(other.inId) / 1000.0;
                swap = null;
                swapClipAt = Double.NaN;
                CrossfadeLog.info(() -> "natural end: the tail of " + id + " leads into " + other.inId + " now");
            }
            double awaited = swapClipAt;
            boolean swapping = !Double.isNaN(awaited);
            if (moving) return;
            int clipFrame = (int) Math.round(((swapping ? awaited : tail.clipAt) - base) * rate);
            long t0 = heardNanos + nanos((double) (clipFrame - at) / rate);
            AudioTap.SkipIn k = skipIn;
            if (k != null && (k.taken || k.heardAtNanos != 0)) {
                giveUpPlan("the next song came in without waiting");
                return;
            }
            double lead = (t0 - now) / 1e9;
            double late = lateFor(lead, Math.max(MIN_COMMIT_SECONDS, AudioTap.outputLatency() + 0.35), skippedStart, tail.plan.inStart);
            if (Double.isNaN(late)) {
                giveUpPlan(String.format(Locale.US, "the next song came too late for it, %.0f ms before its start", lead * 1000));
                return;
            }
            // under a pause fading out the player doesnt play anymore, cue once it does
            if (lead > COMMIT_LEAD_SECONDS || swapping || AdaptiveCrossfadePatch.voiceFadesOut()) return;
            AudioTap.Deck in = AudioTap.heldIncoming();
            String current = VideoInformation.getVideoId();
            if (in != null && in.sampleRate() == rate && in.channels() == channels && tail.inId.equals(current)) {
                cueIncoming(in, t0 + nanos(late), at, late);
            } else if (current != null && !current.isEmpty() && (in != null || !current.equals(id)) && !current.equals(tail.inId)) {
                giveUpPlan("another song came next, " + current);
            }
        }

        // bridge track gets the deck track's volume, the outgoing's own volume goes on its frames as volume / trackVolume
        // a volume effect in the session like eqs plays every track at the last volume set, both ask the same so each is heard at its own
        private void followVolume(AudioTrack track) {
            // deck volume is the next song's by now
            if (track == voice) return;
            float v = volumeFor(track instanceof VirtualTrack, trackVolume, deck.outputVolume());
            if (v == trackVolume) return;
            trackVolume = v;
            track.setVolume(v);
        }

        private SoundFxEngine.Voice effectsAt(int at) {
            SoundFxEngine.Voice taken = takenEffects;
            if (taken != null) return taken;
            SoundFxEngine.Voice effects = SoundFxEngine.voice(rate, channels);
            if (effects == null) return null;
            int frames = Math.min(at, (int) (EFFECTS_WARM_SECONDS * rate));
            if (frames <= 0) return effects;
            float[] before = new float[frames * channels];
            synchronized (this) {
                if (pcm == null) return effects;
                copy(before, at - frames, frames);
            }
            effects.warmUp(before, frames, turn, Double.isNaN(turnAt) ? 0 : base + (double) at / rate - turnAt);
            return effects;
        }

        // keeps the song at the gain smart loudness raised it by
        private float keptGain() {
            float now = SmartLoudnessPatch.sessionGain();
            return now > 0f ? sessionGain / now : 1f;
        }

        private void close(VirtualTrack track, String outcome) {
            try {
                boolean faded = !(endFade == 0) && !outcome.startsWith("failed") && !outcome.equals("ran out")
                        && !outcome.equals("released");
                if (!faded) track.setVolume(0f);
                int u = track.getUnderrunCount() - (track == voice ? underrunsBefore : 0);
                if (u > 0) CrossfadeLog.info(() -> "skip bridge: " + id + " underran " + u + (u == 1 ? " time" : " times"));
                track.stop();
                long until = SystemClock.uptimeMillis() + (faded ? 1000 : 50);
                while (!track.drained() && SystemClock.uptimeMillis() < until) Thread.sleep(5);
            } catch (Exception e) {
                CrossfadeLog.warn("skip bridge: track not played out", e);
            } finally {
                track.release();
            }
        }

        private String playSeek(VirtualTrack track) throws InterruptedException {
            SoundFxEngine.Voice effects = effectsAt(playFrom);
            int chunk = Math.max(64, rate / 100);
            float[] out = new float[chunk * channels];
            int at = playFrom;
            int ready = 0, taken = 0;
            long endingNanos = 0;
            boolean stopped = false;
            while (true) {
                if (track.gone()) return "dropped, the user moved on";
                if (paused) {
                    Thread.sleep(5);
                    continue;
                }
                long now = System.nanoTime();
                watchOtherPlayer(now);
                long heardIn;
                double gain, fade;
                Envelope down;
                AudioTap.SkipIn in;
                synchronized (this) {
                    in = skipIn;
                    heardIn = in.heardAtNanos;
                    gain = fromGain;
                    fade = fadeSeconds;
                    down = fadeOut;
                }
                if (heardIn != 0) {
                    double into = songSeconds(now - heardIn) + AudioTap.outputLatency() * SingleOutput.speed();
                    into = in.along(into);
                    if (into >= fade) return "faded out under the " + (seek ? "new place" : "next song");
                    if (into > 0) gain *= down.valueAt(into);
                } else if (SystemClock.uptimeMillis() - Math.max(confirmedAt, lastSkipMs) > waitMs()) {
                    end(END_FADE_SECONDS, "faded out, nothing came");
                }
                double ending = endFade;
                if (!Double.isNaN(ending)) {
                    if (endingNanos == 0) endingNanos = now;
                    double left = ending <= 0 ? 0 : 1.0 - (now - endingNanos) / 1e9 / ending;
                    if (left <= 0) return endWhy;
                    gain *= left;
                }
                gainNow = gain;
                track.setVolume((float) (trackVolume * gain));
                int n = 0;
                boolean over = false;
                if (taken == ready) {
                    synchronized (this) {
                        if (pcm == null) return "released";
                        n = Math.min(chunk, validTo - at);
                        over = complete && n <= 0;
                        if (n > 0) copy(out, at, n);
                    }
                    ready = taken = 0;
                }
                if (over) {
                    // what was carried on still plays out
                    if (!stopped) track.stop();
                    stopped = true;
                    if (track.drained()) return "ran out";
                }
                int wrote = 0;
                if (n > 0) {
                    Bridge end = coveredBy;
                    if (end != null && !end.done) Arrays.fill(out, 0, n * channels, 0f);
                    if (effects != null) effects.process(out, n);
                    // bridge frames at the outgoing's own volume, the voice at the deck's
                    float level = volume / trackVolume * keptGain();
                    ready = n * channels;
                    for (int i = 0; i < ready; i++) out[i] *= level;
                    at += n;
                }
                if (taken < ready) {
                    wrote = track.write(out, taken, ready - taken, AudioTrack.WRITE_NON_BLOCKING);
                    if (wrote < 0) return "failed to write, " + wrote;
                    taken += wrote;
                }
                if (wrote < chunk * channels) Thread.sleep(5);
            }
        }

        private int silence(AudioTrack track, float[] out, int frames) {
            Arrays.fill(out, 0f);
            track.write(out, 0, frames * channels, AudioTrack.WRITE_BLOCKING);
            return frames;
        }

        private String play(AudioTrack track, long written) throws InterruptedException {
            int chunk = Math.max(64, rate / 100);
            float[] out = new float[chunk * channels];
            AudioTimestamp ts = new AudioTimestamp();
            // carried on it goes on from the player's last frame, nothing to ramp in
            int ramp = track == voice ? 1 : Math.max(1, (int) (START_RAMP_SECONDS * rate));
            int endFrom = -1, endFrames = 0;
            int at = -1, first = -1;
            String why = null;
            SoundFxEngine.Voice effects = null;
            double[] lastHeard = {Double.NaN, 0, Double.NaN};
            while (true) {
                if (track instanceof VirtualTrack && ((VirtualTrack) track).gone()) return "dropped, the user moved on";
                if (atEnd && !confirmed) {
                    if (paused && Double.isNaN(endFade)) {
                        // nothing followed while the output stands
                        Thread.sleep(5);
                        continue;
                    }
                    // once it gives way the deck is the new place's, hand off comes as last followed
                    String gone = gaveWayNanos == 0 ? followEnd() : null;
                    if (gaveWayNanos != 0) gone = handedNanos == 0 || wayGain() <= 0 ? "never heard, " + GAVE_WAY : null;
                    if (gone != null) {
                        CrossfadeLog.info("natural end: " + id + " " + gone);
                        return gone;
                    }
                    if (gaveWayNanos != 0) aligned = true;
                    if (!aligned && !Double.isNaN(handOffAt) && deck.writtenTo() >= handOffAt - ALIGN_BEFORE_SECONDS) align();
                    long hand = gaveWayNanos == 0 ? handOffNanos() : handedNanos;
                    handedNanos = hand;
                    if (hand != 0 && !aligned && hand - System.nanoTime() < 2 * FOLLOW_FRESH_NS + AudioTap.outputLatency() * 1e9) {
                        // right before the handoff and not matched yet, match with what there is
                        align();
                    }
                    long end = hand != 0 ? hand : endNanos;
                    int frames = chunk;
                    if (end != 0) {
                        long heard = heardAt(track, ts, written);
                        long gap = end - heard;
                        if (gap <= 500_000L) {
                            // a voice can lag the output by more than the trigger above, never hand off unmatched
                            if (hand != 0 && !aligned) align();
                            int late = (int) Math.max(0, Math.round(songSeconds(heard - end) * rate));
                            int from = (int) Math.round(((hand != 0 ? handOffAt + handOffShift : endAt) - base) * rate) + late;
                            int valid;
                            synchronized (this) {
                                valid = validTo;
                            }
                            if (from < 0 || from >= valid - rate / 20) return "never heard, nothing of it past its end";
                            if (hand != 0) {
                                handOffRampFrom = from - late;
                                final int l = late;
                                CrossfadeLog.info(() -> String.format(Locale.US,
                                        "natural end: %s handed off at %s, %.1f s before its clip, %d frames late",
                                        id, TrackLibrary.clock(handOffAt), endAt - handOffAt, l));
                            }
                            endHeard(from, heard);
                            continue;
                        }
                        frames = (int) Math.max(1, Math.min(chunk, Math.round(songSeconds(gap) * rate)));
                    }
                    written += silence(track, out, frames);
                    continue;
                }
                if (!confirmed) {
                    if (!Double.isNaN(endFade)) return "never heard, " + endWhy;
                    written += silence(track, out, chunk);
                    continue;
                }
                if (playFrom < 0) {
                    String gone = watchCut(lastHeard);
                    if (gone != null) {
                        CrossfadeLog.info("skip bridge: " + id + " " + gone);
                        return gone;
                    }
                    if (playFrom < 0) {
                        written += silence(track, out, chunk);
                        continue;
                    }
                }
                // young track has no timestamp yet, a voice gets placed by the mixer on the output timestamp
                boolean stamped = track.getTimestamp(ts) && ts.framePosition > 0;
                long placed = stamped ? 0 : placed(track, written);
                double lag = Double.isNaN(outputLag) ? AudioTap.outputLatency() : outputLag;
                long heardNanos = stamped
                        ? ts.nanoTime + nanos((double) (written - ts.framePosition) / rate)
                        : placed != 0 ? placed
                        : System.nanoTime() + nanos((double) (written - (track.getPlaybackHeadPosition() & 0xffffffffL)) / rate)
                                + Math.round(lag * 1e9);
                if (at < 0 && heldBack()) {
                    if (track == voice) {
                        // what was carried on plays meanwhile, no silence after it
                        Thread.sleep(5);
                        continue;
                    }
                    written += silence(track, out, chunk);
                    continue;
                }
                if (at < 0) {
                    // what the player's mixer had up to its head still reaches the speaker after the stop
                    int start = playFrom;
                    if (!Double.isNaN(anchorSeconds)) {
                        int due = (int) Math.round((anchorSeconds + songSeconds(heardNanos - anchorNanos) - base) * rate);
                        synchronized (this) {
                            if (due > start && due - start < MAX_ALIGN_SECONDS * rate && due < validTo - rate / 20) {
                                start = due;
                            }
                        }
                    }
                    int moved = start - playFrom;
                    long ahead = heardNanos - System.nanoTime();
                    CrossfadeLog.info(() -> String.format(Locale.US,
                            "skip bridge: %s heard from %s, %+.0f ms from the player's head, first frame heard in %.0f ms (%s)",
                            id, TrackLibrary.clock(base + (double) (playFrom + moved) / rate), moved * 1000.0 / rate,
                            ahead / 1e6, stamped ? "timestamped" : placed != 0 ? "placed by the mixer"
                                    : String.format(Locale.US, "head + %.0f ms lag", lag * 1000)));
                    at = first = start;
                    if (handOffRampFrom >= 0 && handOffRampFrom <= start) {
                        first = handOffRampFrom;
                        ramp = Math.max(1, (int) Math.round(HANDOFF_FADE_SECONDS * rate));
                    }
                    effects = effectsAt(at);
                }
                if (atEnd) {
                    if (Double.isNaN(endFade) && System.nanoTime() - endNanos < PLAYED_ON_WINDOW_NS
                            && deck.epoch() == epoch && deck.streamCount() == streams
                            && deck.heardByOutput() > endAt + PLAYED_ON_SECONDS) {
                        end(QUICK_FADE_SECONDS, "played on past its clip");
                    }
                    if (smart == 1) watchIncoming(heardNanos, at);
                }
                watchOtherPlayer(heardNanos);
                AudioTap.SkipIn k;
                double base0;
                Envelope down;
                synchronized (this) {
                    k = skipIn;
                    base0 = fromGain;
                    down = fadeOut;
                }
                long heardIn = gaveWayNanos != 0 ? 0 : k.heardAtNanos;
                if (atEnd && heardIn != 0 && (k != shownIn || k.hurried() != shownHurried) && smart != 1) {
                    shownIn = k;
                    shownHurried = k.hurried();
                    if (smart == 2) {
                        PlayerOverlay.incomingHeard(this, heardIn, PlayerOverlay.handoffMs(tail) - Math.round(lateBy * 1000),
                                Math.round((tail.clipAt + lateBy / tail.stretch) * 1000), 1.0 / tail.stretch);
                    } else {
                        PlayerOverlay.incomingHeard(this, heardIn, simpleHandoffMs(), -1, 1.0);
                    }
                }
                int available;
                boolean complete, over;
                synchronized (this) {
                    if (leaveTail) leaveTailAt(at);
                    available = validTo - at;
                    complete = this.complete;
                    over = atEnd || complete && streamOver;
                }
                heardSeconds = base + (double) (at + ownShift) / rate;
                heardSecondsNanos = heardNanos;
                if (!k.taken) tellLeft(k, heardSeconds, heardNanos, over ? (double) available / rate : Double.POSITIVE_INFINITY);
                if (endFrom < 0) {
                    double asked = endFade;
                    int fade = -1;
                    if (!Double.isNaN(asked)) {
                        fade = (int) (asked * rate);
                        why = endWhy;
                    } else if (k.switched && heardIn != 0 && heardNanos >= heardIn) {
                        fade = (int) (SWITCH_FADE_SECONDS * rate);
                        why = "gave way to its other version";
                    } else if (!atEnd && heardIn == 0 && SystemClock.uptimeMillis() - confirmedAt > waitMs()
                            && SystemClock.uptimeMillis() - Math.max(confirmedAt, lastSkipMs) > waitMs()) {
                        fade = (int) ((seek ? END_FADE_SECONDS : WAIT_FADE_SECONDS) * rate);
                        why = "faded out, nothing came";
                    } else if (complete && available <= END_FADE_SECONDS * rate) {
                        fade = (int) (END_FADE_SECONDS * rate);
                        why = "ran out";
                    } else if (!complete && available < QUICK_FADE_SECONDS * rate) {
                        fade = (int) (QUICK_FADE_SECONDS * rate);
                        why = "ran out before its stream decoded";
                    }
                    if (fade >= 0) {
                        endFrom = at;
                        endFrames = Math.max(1, Math.min(fade, available));
                    }
                }
                if (endFrom >= 0 && at >= endFrom + endFrames) return why;
                int n = Math.min(chunk, available);
                if (n <= 0) return "ran out";
                // under the plan the tail has the outgoing's fades in it
                boolean faded = heardIn != 0 && smart != 2;
                double o0 = base0 * (!faded ? 1.0 : down.valueAt(k.along(songSeconds(heardNanos - heardIn))));
                double o1 = base0 * (!faded ? 1.0 : down.valueAt(k.along(songSeconds(heardNanos - heardIn) + (double) n / rate)));
                gainNow = o1;
                if (faded && o0 <= 0.0) return "faded out under the next song";
                synchronized (this) {
                    if (pcm == null) return "released";
                    copy(out, at, n);
                }
                followVolume(track);
                if (gaveWayNanos != 0) {
                    double way = wayGain();
                    if (way <= 0) {
                        end(0, GAVE_WAY);
                        return GAVE_WAY;
                    }
                    track.setVolume((float) (trackVolume * way));
                }
                // before the fades so a limiter or drive keeps its tone as the song goes out
                if (effects != null) effects.process(out, n);
                float kept = keptGain();
                for (int f = 0; f < n; f++) {
                    int frame = at + f;
                    double g = kept * volume / trackVolume * (o0 + (o1 - o0) * f / n);
                    if (frame - first < ramp) g *= (double) (frame - first) / ramp;
                    if (endFrom >= 0) g *= Math.max(0.0, 1.0 - (double) (frame - endFrom) / endFrames);
                    for (int c = 0; c < channels; c++) out[f * channels + c] *= (float) g;
                }
                int wrote = track.write(out, 0, n * channels, AudioTrack.WRITE_BLOCKING);
                if (wrote < 0) return "failed to write, " + wrote;
                written += n;
                at += n;
            }
        }
    }
}
