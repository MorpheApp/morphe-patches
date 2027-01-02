/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

import androidx.annotation.Nullable;

import app.morphe.extension.music.crossfade.plan.DeckAutomation;
import app.morphe.extension.music.crossfade.plan.TransitionPlan;
import app.morphe.extension.music.crossfade.plan.TransitionSettings;
import app.morphe.extension.music.patches.AdaptiveCrossfadePatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;

/**
 * single player transitions, the app's own player moves on to the next track at the transition
 * through the gapless switch it makes at a track end anyway
 */
public final class GaplessTransition {

    /** the player's gapless media source, the patch makes it implement this */
    public interface GaplessSource {
        boolean patch_clipCurrent(long endMs);

        Object patch_handler();
    }

    /** navigator of the app's queue */
    public interface Navigator {
        void patch_moveToNext();

        void patch_moveToPrevious();
    }

    /** the app's director, takes the user's seeks */
    public interface Director {
        boolean patch_seek(long positionMs, Object source);

        Class<?> patch_seekSources();
    }

    // closer than this the player may already have read past the clip
    static final long MIN_LEAD_MS = 5_000;
    private static final int CLIP_TRIES = 8;
    private static final long CLIP_RETRY_MS = 250;
    static final long UNPLANNED_SET_MS = 30_000;
    static final double END_MARGIN_SECONDS = 0.3;
    static final double MAX_ENTRY_SECONDS = 20.0;
    // sponsorblock skips up to 1.2 s early, from a position up to a sec old
    private static final long AUTOMATIC_SEEK_EARLY_MS = 2_200;
    static final long TAIL_WAIT_LEAD_MS = MIN_LEAD_MS + 3_000;
    static final long NOT_DOWNLOADED_RETRY_MS = 2_000;
    private static final long DOWNLOADING_MS = 2_500;
    // closer than this the player may be past it
    static final long UNCLIP_LEAD_MS = 1_500;
    private static final long SEEK_END_SLACK_MS = 3_000;
    static final long RETURN_LIMIT_MS = 6_000;
    private static final long JOIN_LEAD_MS = 2_000;
    private static final long RESTART_DROP_MS = 1_000;
    private static final long RESTART_CONFIRM_MS = 1_500;
    private static final long RESEEK_AFTER_MS = 1_000;
    private static final int MAX_RESEEKS = 3;
    private static final long SEEK_SETTLE_MS = 2_500;
    private static final long SEEK_LANDED_MS = 1_500;
    private static final long UNCLIP_SETTLE_MS = 250;
    private static final long LANDING_MS = 4_000, LANDING_RETRY_MS = 600;
    private static final long DEFERRED_SEEK_MS = 3_000;
    private static final long CLOCK_SLACK_MS = 2_500;

    private static final ExecutorService renderer = Threads.render("crossfade-tail");

    /** tail being rendered for a plan */
    static final class Render {
        final String outId;
        final TransitionPlan plan;
        final long startedAtMs = SystemClock.uptimeMillis();
        volatile TailRender tail;
        volatile boolean failed;
        volatile boolean notDownloaded;
        volatile long failedAtMs;
        int rate, channels;
        volatile int decodedRate, decodedChannels;

        Render(String outId, TransitionPlan plan) {
            this.outId = outId;
            this.plan = plan;
        }
    }

    private static final AtomicInteger rendering = new AtomicInteger();
    private static volatile TailRender lastTail;

    /** going back into the outgoing after a seek during its tail */
    private static final class Return {
        final String outId, inId;
        final long untilMs;
        volatile long toMs;
        final Object director, source;
        final AudioTap.Deck deck;
        int seeks, turnedDown;
        long seekAtMs;
        final long startedMs = SystemClock.uptimeMillis();
        int backs;
        long backFromMs, backAtMs;
        Object end;

        Return(String outId, String inId, long toMs, Object director, Object source, AudioTap.Deck deck) {
            this.outId = outId;
            this.inId = inId;
            this.toMs = toMs;
            this.director = director;
            this.source = source;
            this.deck = deck;
            this.untilMs = SystemClock.uptimeMillis() + RETURN_LIMIT_MS;
        }

        void open() {
            if (deck != null) deck.open();
            leave("the app came back elsewhere");
        }

        void leave(String why) {
            if (end != null) SkipBridge.leave(end, why);
            end = null;
        }
    }

    private static volatile Return returning;

    private static final long TURNED_DOWN_RETRY_MS = 300;

    /** seek past a clip too late to take back, made once the transition holds */
    private static final class DeferredSeek {
        final long toMs, untilMs;
        final Object director, source;

        DeferredSeek(long toMs, Object director, Object source) {
            this.toMs = toMs;
            this.director = director;
            this.source = source;
            this.untilMs = SystemClock.uptimeMillis() + DEFERRED_SEEK_MS;
        }
    }

    private static DeferredSeek deferredSeek;
    private static long seekToMs = -1, seekSettleUntilMs;
    private static long previousLengthMs = -1, lengthMs = -1;
    private static boolean clockOff;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile WeakReference<GaplessSource> source = new WeakReference<>(null);
    private static volatile Navigator navigator;
    static volatile String clippedId;
    static volatile long clippedAtMs = -1;
    private static volatile long appEndMs = -1;
    private static volatile String lastId;
    private static long lastStatusMs;
    private static volatile boolean active;
    private static final ThreadLocal<long[]> relativeSeek = new ThreadLocal<>();
    private static boolean reseeking;
    private static boolean moving;
    private static final double SILENT_SEEK_SECONDS = 0.3;
    private static final long NEXT_WAIT_MS = 3_000, NEXT_POLL_MS = 30;

    private GaplessTransition() {
    }

    /** Injection point. */
    public static void onSource(Object created) {
        if (!Engine.ENABLED || !(created instanceof GaplessSource)) return;
        source = new WeakReference<>((GaplessSource) created);
        // new source holds no clip, whatever the last one had
        clippedId = null;
        clippedAtMs = -1;
        appEndMs = -1;
        CrossfadeLog.info(() -> "gapless source @" + Integer.toHexString(System.identityHashCode(created)));
    }

    /** Injection point. */
    public static void onQueueNext(Object queuing, Object next, long endMs, long startMs) {
        if (!Engine.ENABLED) return;
        CrossfadeLog.info(() -> String.format(Locale.US, "queued next on @%s: current ends at %s, next starts at %s",
                Integer.toHexString(System.identityHashCode(queuing)), endMs < 0 ? "its end" : endMs + " ms",
                startMs < 0 ? "its default" : startMs + " ms"));
        if (queuing != source.get()) return;
        try {
            appEndMs = endMs;
            // queueing again like after a seek gives the current track the app's end back and drops the clip
            String id = clippedId;
            long at = clippedAtMs;
            if (id != null && at > 0 && (endMs < 0 || at < endMs) && id.equals(VideoInformation.getVideoId())) {
                CrossfadeLog.info("the player queued anew, " + id + " clipped again");
                clip((GaplessSource) queuing, id, at);
            }
        } catch (Exception e) {
            CrossfadeLog.error("onQueueNext failed", e);
        }
    }

    /** Injection point. */
    public static void onSegment(Object segment) {
        if (CrossfadeLog.enabled()) CrossfadeLog.info("director segment " + segment);
    }

    private static final ArrayDeque<Object[]> directors = new ArrayDeque<>();
    private static volatile WeakReference<Object> seekedDirector = new WeakReference<>(null);
    private static volatile Object seekSource;
    private static volatile long seekedDirectorAtMs;

    /** Injection point. */
    public static void onDirector(Object created) {
        if (!Engine.ENABLED) return;
        synchronized (directors) {
            directors.addFirst(new Object[]{new WeakReference<>(created), SystemClock.uptimeMillis()});
            while (directors.size() > 4) directors.removeLast();
        }
    }

    private static Object returnDirector(Return r) {
        List<Object> choices = new ArrayList<>();
        Object seeked = seekedDirector.get();
        if (seeked != null && seekedDirectorAtMs >= r.startedMs) choices.add(seeked);
        synchronized (directors) {
            for (Object[] d : directors) {
                Object o = ((WeakReference<?>) d[0]).get();
                if (o != null && (long) d[1] >= r.startedMs && !choices.contains(o)) choices.add(o);
            }
        }
        // a return that joins the song has no director of its own
        if (r.director != null && !choices.contains(r.director)) choices.add(r.director);
        return choices.isEmpty() ? null : choices.get(r.turnedDown % choices.size());
    }

    /** Injection point. */
    public static void onNavigator(Object created) {
        if (!Engine.ENABLED) return;
        navigator = (Navigator) created;
    }

    public static void tick() {
        step();
        String id = VideoInformation.getVideoId();
        long length = VideoInformation.getVideoLength();
        if (id != null && !id.isEmpty() && length > 0) EndSkip.tick(id, length, VideoInformation.getVideoTime());
        SeekBarMarks.update();
    }

    static boolean settled(long position) {
        if (landing != null || returning != null || deferredSeek != null) return false;
        return SystemClock.uptimeMillis() >= seekSettleUntilMs || Math.abs(position - seekToMs) <= SEEK_LANDED_MS;
    }

    private static void step() {
        active = true;
        SkipLookahead.ensureStarted();
        TrackLibrary.tick();
        String id = VideoInformation.getVideoId();
        if (id == null || id.isEmpty()) return;
        long position = VideoInformation.getVideoTime();
        EndNext.tick();
        AudioTap.Deck heard = AudioTap.latestDeck();
        if (heard != null && Math.abs(AdaptiveCrossfadePatch.playerLevel()[1] - 1f) > 1e-3) heard.playedOffSpeed();
        PlayerOverlay.check(id, position);
        if (!id.equals(lastId)) switched(id);
        tickReturn(id, position);
        tickLanding(id, position);
        tickDeferredSeek();

        long length = VideoInformation.getVideoLength();
        if (length <= 0) return;
        lengthMs = length;
        AudioTap.fitFadeIn(switchedNanos, heardSeconds(id, length));
        long now = SystemClock.uptimeMillis();
        if (now < seekSettleUntilMs && Math.abs(position - seekToMs) > SEEK_LANDED_MS) return;
        checkClock(id, position);
        String next = TrackLibrary.nextOf(id);
        if (next != null && !next.equals(id) && MediaTap.get(next) != null) TrackLibrary.analyzeIncoming(next);

        if (CrossfadeLog.enabled() && now - lastStatusMs >= 15_000) {
            lastStatusMs = now;
            CrossfadeLog.info("single player: " + TrackLibrary.clock(position / 1000.0) + " of "
                    + TrackLibrary.clock(length / 1000.0) + ", next " + (next == null ? "unknown" : MediaTap.describe(next)));
        }

        NaturalEnd.tick(source.get(), id, length, position);
    }

    private static void checkClock(String id, long position) {
        AudioTap.Deck deck = AudioTap.latestDeck();
        long previous = previousLengthMs;
        if (deck == null || previous <= 0 || returning != null || PlayerOverlay.current() != null) return;
        double input = deck.inputSeconds;
        if (Double.isNaN(input)) return;
        long off = Math.round(input * 1000) - position;
        boolean byPrevious = Math.abs(off - previous) < CLOCK_SLACK_MS && input * 1000 > previous;
        if (!byPrevious) {
            clockOff = false;
            return;
        }
        // twice in a row, not a seek read halfway
        if (!clockOff) {
            clockOff = true;
            return;
        }
        clockOff = false;
        CrossfadeLog.info(String.format(Locale.US, "deck %d counts %s %.1f s on from the last song, its stream went on into it: counts from its start",
                deck.id, id, previous / 1000.0));
        if (id.equals(clippedId)) unclip(source.get(), id, position, "the deck's clock was off");
        deck.continueAsNewTrack(previous * 1000);
    }

    private static long switchedNanos;

    private static void switched(String id) {
        previousLengthMs = lastId == null ? -1 : lengthMs;
        clockOff = false;
        deferredSeek = null;
        if (lastId != null && lastId.equals(clippedId)) {
            CrossfadeLog.info("switched " + lastId + " -> " + id + " (clipped at " + TrackLibrary.clock(clippedAtMs / 1000.0) + ")");
        }
        clippedId = null;
        clippedAtMs = -1;
        lastId = id;
        switchedNanos = System.nanoTime();
        TrackLibrary.releaseIncoming();
        NaturalEnd.reset();
    }

    public static void idle(String why) {
        if (!active) return;
        active = false;
        String id = VideoInformation.getVideoId();
        if (id != null && id.equals(clippedId)) unclip(source.get(), id, VideoInformation.getVideoTime(), why);
        NaturalEnd.idle(source.get(), id, why);
        Return r = returning;
        if (r != null) {
            returning = null;
            r.open();
        }
        SeekBarMarks.update();
        CrossfadeLog.info("single player idle: " + why);
    }

    static boolean waitsForDownload(Render r) {
        return r.notDownloaded;
    }

    static boolean retries(Render r) {
        return waitsForDownload(r) && SystemClock.uptimeMillis() - r.failedAtMs >= NOT_DOWNLOADED_RETRY_MS
                && MediaTap.grewAt(r.outId) >= r.startedAtMs || retriesInFormat(r);
    }

    static boolean retriesInFormat(Render r) {
        if (r.decodedRate == 0) return false;
        AudioTap.Deck deck = AudioTap.playingDeck();
        return deck != null && deck.sampleRate() == r.decodedRate
                && (deck.channels() == r.decodedChannels || r.decodedChannels == 1);
    }

    static boolean working(Render r, String id) {
        if (r == null || !id.equals(r.outId) || r.tail != null) return false;
        // sabr downloads at playback pace and the end only close to it, waiting costs nothing
        return !r.failed || waitsForDownload(r) && !PlaybackStreams.playingIsSabr() && downloading(id);
    }

    static boolean downloading(String id) {
        return SystemClock.uptimeMillis() - MediaTap.grewAt(id) < DOWNLOADING_MS;
    }

    static boolean settled(String id, String next, long length, long position) {
        return SkippedParts.end(id, length) - position <= UNPLANNED_SET_MS
                || SkippedParts.settled(id, next) && !(Engine.ENABLED && next != null
                && !TrackLibrary.planned(id, next) && CacheScan.mayAnalyze(next));
    }

    static boolean working(String id) {
        return NaturalEnd.working(id);
    }

    static long ms(double seconds) {
        return Math.round(seconds * 1000);
    }

    static double simpleSeconds(@Nullable String id, long lengthMs) {
        double set = Settings.CROSSFADE_DURATION.get().milliseconds / 1000.0;
        return id == null || lengthMs <= 0 ? set : fitted(set, heardSeconds(id, lengthMs));
    }

    private static double heardSeconds(String id, long lengthMs) {
        return (SkippedParts.end(id, lengthMs) - SkippedParts.start(id)) / 1000.0;
    }

    // song too short for a fade in and out gets a third each so it is still heard between
    static double fitted(double fade, double songSeconds) {
        return songSeconds <= 0 || songSeconds >= 2 * fade ? fade : songSeconds / 3;
    }

    static TransitionPlan simplePlan(double start, double fade, double entry) {
        TransitionSettings plain = Engine.plainFade();
        TransitionSettings.FadeCurve curve = plain.curve;
        DeckAutomation outgoing = DeckAutomation.builder()
                .master(plain.fadeOut(fade).shifted(start))
                .build();
        DeckAutomation incoming = DeckAutomation.builder()
                .master(plain.fadeIn(fade).shifted(entry))
                .build();
        List<String> notes = new ArrayList<>();
        notes.add(String.format(Locale.US, "Simple %s crossfade, %.1f s from %s", curve, fade, TrackLibrary.clock(start)));
        return TransitionPlan.plain(start, fade, entry, outgoing, incoming, notes);
    }

    public static boolean busy() {
        return rendering.get() > 0;
    }

    public static long endsAtMs(long durationMs) {
        long at = clippedAtMs;
        return at > 0 && (durationMs <= 0 || at < durationMs) ? at : durationMs;
    }

    static Render render(String outId, String inId, TransitionPlan plan) {
        Render r = new Render(outId, plan);
        AudioTap.Deck playing = AudioTap.playingDeck();
        AudioTap.Deck deck = playing != null ? playing : AudioTap.latestDeck();
        if (deck == null) {
            r.failed = true;
            return r;
        }
        int rate = deck.sampleRate(), channels = deck.channels();
        r.rate = rate;
        r.channels = channels;
        // incoming starts at its start, the outgoing ends early by the entry so both line up
        double clipAt = TailRender.clipAt(plan);
        double silentFrom = SkippedParts.silentFrom(outId, VideoInformation.getVideoLength());
        TailRender kept = lastTail;
        if (kept != null && kept.fits(outId, inId, plan, clipAt, rate, channels, silentFrom)) {
            r.tail = kept.forPlan(plan);
            CrossfadeLog.info("tail of " + outId + " kept from the last time it played, not rendered again");
            return r;
        }
        rendering.incrementAndGet();
        renderer.execute(() -> {
            long start = SystemClock.uptimeMillis();
            try {
                TailRender done = lastTail;
                if (done != null && done.fits(outId, inId, plan, clipAt, rate, channels, silentFrom)) {
                    r.tail = done.forPlan(plan);
                    return;
                }
                TailRender t = TailRender.render(outId, inId, plan, clipAt, rate, channels, silentFrom);
                // kept for a replay even when given up this time, like when it came late
                lastTail = t;
                r.tail = t;
                CrossfadeLog.info(String.format(Locale.US, "tail of %s rendered in %d ms: %.1f s from %s, the player ends at %s%s",
                        outId, SystemClock.uptimeMillis() - start, t.frames / (double) rate, TrackLibrary.clock(t.startMedia),
                        TrackLibrary.clock(clipAt), t.stretch != 1.0
                                ? String.format(Locale.US, ", stretched x%.4f to the incoming's tempo", t.stretch) : ""));
            } catch (Throwable e) {
                r.notDownloaded = e instanceof StreamPackets.NotDownloaded;
                r.failedAtMs = SystemClock.uptimeMillis();
                r.failed = true;
                // stream not fully downloaded or gone isnt a bug
                if (e instanceof StreamPackets.NotDownloaded) {
                    CrossfadeLog.info("tail of " + outId + " not rendered, its stream: " + e.getMessage());
                } else if (e instanceof TailRender.OtherFormat && playing == null) {
                    // rendered for the deck of the song before, held till its own deck plays
                    r.decodedRate = ((TailRender.OtherFormat) e).rate;
                    r.decodedChannels = ((TailRender.OtherFormat) e).channels;
                    CrossfadeLog.info("tail of " + outId + " not rendered, no deck played it yet and it "
                            + e.getMessage() + ": again once its deck plays");
                } else if (e instanceof TailRender.OtherFormat) {
                    CrossfadeLog.info("tail of " + outId + " not rendered, it " + e.getMessage());
                } else {
                    CrossfadeLog.error("tail of " + outId + " failed", e);
                }
            } finally {
                rendering.decrementAndGet();
            }
        });
        return r;
    }

    static double handoff(TransitionPlan plan) {
        if (!Double.isNaN(plan.handoffAt)) return plan.handoffAt;
        if (!Double.isNaN(plan.bassSwapAt)) return plan.bassSwapAt;
        return plan.duration / 2;
    }

    static void clip(GaplessSource s, String id, long endMs) {
        Object h = s.patch_handler();
        if (!(h instanceof Handler)) return;
        clippedId = id;
        clippedAtMs = endMs;
        ((Handler) h).post(() -> clip(s, (Handler) h, id, endMs, CLIP_TRIES));
    }

    // queueing the next song rebuilds the current period, the clip doesnt hold till then
    private static void clip(GaplessSource s, Handler h, String id, long endMs, int tries) {
        try {
            if (tries < CLIP_TRIES && (!id.equals(clippedId) || clippedAtMs != endMs || source.get() != s)) return;
            boolean took = s.patch_clipCurrent(endMs);
            CrossfadeLog.info("clip " + id + " at " + TrackLibrary.clock(endMs / 1000.0)
                    + (took ? "" : " (no period yet, timeline only)"));
            if (!took && tries > 1) h.postDelayed(() -> clip(s, h, id, endMs, tries - 1), CLIP_RETRY_MS);
        } catch (Throwable t) {
            CrossfadeLog.error("clip " + id + " failed", t);
        }
    }

    static void unclip(GaplessSource s, String id, long position, String why) {
        long at = clippedAtMs;
        Object h = s == null ? null : s.patch_handler();
        if (!(h instanceof Handler) || at - position < UNCLIP_LEAD_MS) return;
        clippedId = null;
        clippedAtMs = -1;
        long end = appEndMs;
        ((Handler) h).post(() -> {
            try {
                s.patch_clipCurrent(end);
                CrossfadeLog.info("clip of " + id + " at " + TrackLibrary.clock(at / 1000.0) + " taken back, " + why);
            } catch (Throwable t) {
                CrossfadeLog.error("unclip " + id + " failed", t);
            }
        });
    }

    /** Injection point. */
    public static void onRelativeSeek(long deltaMs) {
        if (!Engine.ENABLED) return;
        relativeSeek.set(new long[]{deltaMs});
    }

    public static boolean inTransition() {
        return Engine.ENABLED && playsOver();
    }

    public static boolean automaticSeekWaits() {
        return inTransition() || Engine.ENABLED && clippedId != null && clippedId.equals(VideoInformation.getVideoId())
                && endsSoon(clippedAtMs, VideoInformation.getVideoTime());
    }

    static boolean endsSoon(long clipMs, long positionMs) {
        return clipMs >= 0 && positionMs >= 0 && clipMs - positionMs <= AUTOMATIC_SEEK_EARLY_MS;
    }

    static boolean playsOver() {
        return PlayerOverlay.current() != null || returning != null || deferredSeek != null
                || SkipBridge.endHeard();
    }

    /** Injection point. */
    public static boolean onSeek(Object director, long positionMs, Object seekSource) {
        if (!Engine.ENABLED) return false;
        try {
            long[] relative = relativeSeek.get();
            relativeSeek.remove();
            if (seekSource != null) GaplessTransition.seekSource = seekSource;
            if (reseeking) return false;
            seekedDirector = new WeakReference<>(director);
            seekedDirectorAtMs = SystemClock.uptimeMillis();
            if (!userSeek(seekSource)) return false;
            AdaptiveCrossfadePatch.onUserSeek();
            SkipBridge.onUserSeek();
            EndSkip.onUserSeek();
            crossfadeSeek(relative == null ? positionMs : VideoInformation.getVideoTime() + relative[0]);
            SeekBarMarks.sought();
            if (!active) return false;
            String id = VideoInformation.getVideoId();
            long from = VideoInformation.getVideoTime();
            boolean clipped = id != null && id.equals(clippedId);
            PlayerOverlay.Hold h = PlayerOverlay.current();
            CrossfadeLog.info(String.format(Locale.US, "user seek, %s: the app aims at %s%s, %s is at %s%s%s",
                    seekSource instanceof Enum ? ((Enum<?>) seekSource).name() : String.valueOf(seekSource),
                    TrackLibrary.clock(positionMs / 1000.0),
                    relative == null ? "" : String.format(Locale.US, " (by %+d ms)", relative[0]),
                    id, TrackLibrary.clock(from / 1000.0),
                    clipped ? ", clipped at " + TrackLibrary.clock(clippedAtMs / 1000.0) : "",
                    h == null ? "" : ", holding " + h.outId + (h.returning ? " (going back)" : "")));
            boolean taken = seek(director, positionMs, relative == null ? null : relative[0], seekSource);
            if (!taken && h == null && relative != null && clipped) {
                // relative seek on a clipped song goes to the song start
                long target = Math.max(0, from + relative[0]);
                settleAt(target);
                main.post(() -> seekNow(director, target, seekSource));
                return true;
            }
            // seek the player makes itself, in the current song's time
            if (!taken && h == null) settleAt(relative == null ? positionMs : from + relative[0]);
            return taken;
        } catch (Throwable t) {
            CrossfadeLog.error("seek hook failed", t);
            return false;
        }
    }

    static boolean soughtNow() {
        return SystemClock.uptimeMillis() - seekedDirectorAtMs < 1_000;
    }

    private static void crossfadeSeek(long targetMs) {
        try {
            if (PlayerOverlay.current() != null || returning != null || deferredSeek != null) return;
            String id = VideoInformation.getVideoId();
            long from = VideoInformation.getVideoTime();
            if (id == null || id.equals(clippedId) && clippedAtMs - from < UNCLIP_LEAD_MS) return;
            AdaptiveCrossfadePatch.crossfadeSeek(from, targetMs);
        } catch (Throwable t) {
            CrossfadeLog.error("seek crossfade failed", t);
        }
    }

    private static void settleAt(long toMs) {
        seekToMs = Math.max(0, toMs);
        seekSettleUntilMs = SystemClock.uptimeMillis() + SEEK_SETTLE_MS;
    }

    private static boolean userSeek(Object seekSource) {
        if (!(seekSource instanceof Enum)) return true;
        String name = ((Enum<?>) seekSource).name();
        for (String internal : INTERNAL_SEEKS) if (name.contains(internal)) return false;
        return true;
    }

    private static final String[] INTERNAL_SEEKS = {
            "SABR", "NON_USER", "START_PLAYBACK", "SSDAI", "SSAP", "INTERNAL", "CLEAR_BUFFER", "AD_", "_AD",
            "ADS", "MIDROLL", "LOAD_VIDEO_FRAME", "AUTOMATIC", "IOS_", "H5_", "TVHTML5", "ONESIE", "PEG_TO_LIVE",
    };

    private static void seekOrGoBack(Return r, String id, long position) {
        if (id.equals(r.outId)) {
            CrossfadeLog.info(r.outId + " is still the app's song: seeking it");
        } else if (!goBack(r, position)) {
            CrossfadeLog.info("no way back to " + r.outId + ", " + r.inId + " plays on");
            returning = null;
            r.open();
            PlayerOverlay.release("no way back to " + r.outId);
        }
    }

    private static boolean seek(Object director, long positionMs, Long delta, Object seekSource) {
        String id = VideoInformation.getVideoId();
        if (id == null) return false;
        long position = VideoInformation.getVideoTime();
        PlayerOverlay.Hold h = PlayerOverlay.current();
        if (h != null && !h.returning) {
            long shown = h.outgoing();
            long target = Math.max(0, delta != null ? shown + delta : positionMs);
            if (target >= h.outLengthMs - SEEK_END_SLACK_MS) {
                CrossfadeLog.info("seek to " + TrackLibrary.clock(target / 1000.0) + " of " + h.outId
                        + ", its end: the transition gives way, " + h.inId + " plays on");
                SkipBridge.endNatural(h.outId, "a seek");
                PlayerOverlay.release("a seek to the end of " + h.outId);
                return true;
            }
            CrossfadeLog.info("seek to " + TrackLibrary.clock(target / 1000.0) + " of " + h.outId
                    + " during its natural end: back to it, the transition gives way");
            Return r = goesBack(h, target, director, seekSource);
            // before the bridge ends, its end must not let go of the screen
            PlayerOverlay.returning(h, target, false);
            SkipBridge.endNatural(h.outId, "a seek back into it");
            // right after the clip the outgoing may still be the app's song
            seekOrGoBack(r, id, position);
            return true;
        }
        if (h != null) {
            // again while going back, to the new place in the outgoing time
            if (delta != null) positionMs = h.returnToMs + delta;
            Return r = returning;
            if (r != null) {
                r.leave("a seek");
                r.toMs = Math.max(0, positionMs);
                r.seeks = 0;
                PlayerOverlay.returning(h, r.toMs, false);
            }
            return true;
        }
        Return r = returning;
        if (r != null && id.equals(r.outId)) {
            returning = null;
            r.open();
            PlayerOverlay.returned(r.outId);
            CrossfadeLog.info("back to " + r.outId + ": the user seeks it, heard from there");
        }
        if (!id.equals(clippedId)) return false;
        long target = Math.max(0, delta != null ? position + delta : positionMs);
        if (leavesEnd(target, position, clippedAtMs)) NaturalEnd.sought(id);
        // clip stands till its last moments, the seek plays up to it
        if (target < clippedAtMs - UNCLIP_LEAD_MS) return false;
        if (clippedAtMs - position < UNCLIP_LEAD_MS) {
            if (target < clippedAtMs) return false;
            CrossfadeLog.info("seek to " + TrackLibrary.clock(target / 1000.0) + ", past the transition at "
                    + TrackLibrary.clock(clippedAtMs / 1000.0) + " as it starts: made once it holds");
            deferredSeek = new DeferredSeek(target, director, seekSource);
            return true;
        }
        CrossfadeLog.info("seek to " + TrackLibrary.clock(target / 1000.0) + ", past the transition at "
                + TrackLibrary.clock(clippedAtMs / 1000.0) + ": it gives way");
        unclip(source.get(), id, position, "a seek past it");
        reseek(director, target, seekSource);
        landing = new Landing(id, target, director, seekSource);
        return true;
    }

    private static Return goesBack(PlayerOverlay.Hold h, long target, Object director, Object seekSource) {
        AudioTap.Deck deck = AudioTap.latestDeck();
        if (deck != null) {
            deck.endIncoming(null, 0);
            deck.hold();
        }
        AudioTap.endStartMute(deck);
        return returning = new Return(h.outId, h.inId, target, director, seekSource, deck);
    }

    static boolean rejoin(Object end) {
        PlayerOverlay.Hold h = PlayerOverlay.current();
        Object source = seekSource;
        if (h == null || h.returning || h.bridge != end || source == null || navigator == null
                || h.outgoing() + JOIN_LEAD_MS + ms(SkipBridge.JOIN_CHECK_SECONDS) + SEEK_END_SLACK_MS >= h.outLengthMs || !SkipBridge.rejoin(end)) return false;
        String id = VideoInformation.getVideoId();
        CrossfadeLog.info("natural end: " + h.outId + " repeats now, not " + id + " next: back into it, where it is heard");
        Return r = goesBack(h, h.outgoing() + JOIN_LEAD_MS, null, source);
        r.end = end;
        PlayerOverlay.returning(h, r.toMs, true);
        SeekBarMarks.sought();
        seekOrGoBack(r, id, VideoInformation.getVideoTime());
        return true;
    }

    private static boolean joins(Return r, AudioTap.Deck deck) {
        double first = deck.inputSeconds, ahead = first - SkipBridge.rejoinAt(r.end);
        double least = AudioTap.outputLatency() + deck.latencySeconds() + 0.1;
        // not that soon, the deck would stay delayed by that much
        if (ahead > least + 0.25 && ahead < 5) return false;
        if (ahead >= least && ahead < 5) {
            SkipBridge.join(r.end, deck, first);
            r.end = null;
            CrossfadeLog.info(String.format(Locale.US, "back in %s: joined at %.2f s, %.0f ms ahead", r.outId, first, ahead * 1000));
        } else {
            CrossfadeLog.info(String.format(Locale.US, "back in %s at %.2f s, %.0f ms ahead: not joined", r.outId, first, ahead * 1000));
            r.open();
        }
        return true;
    }

    static boolean leavesEnd(long target, long position, long clipAt) {
        return target < clipAt || clipAt - position >= UNCLIP_LEAD_MS;
    }

    static long seekLimitMs(String id) {
        if (!active || id == null) return -1;
        long at = clippedAtMs;
        if (at >= 0 && id.equals(clippedId)) return at - UNCLIP_LEAD_MS;
        return -1;
    }

    static boolean smart(String id) {
        TailRender t = setUp(id);
        return t != null && (t.plan.kind == TransitionPlan.Kind.BLEND || t.plan.kind == TransitionPlan.Kind.BASS_SWAP);
    }

    static long swapMs(String id) {
        return swapMs(setUp(id));
    }

    static long swapMs(TailRender t) {
        return t == null ? -1 : swapMs(t.plan);
    }

    static long swapMs(TransitionPlan plan) {
        if (plan == null || plan.kind == TransitionPlan.Kind.SIMPLE) return -1;
        // plan wall time is the outgoing media time, the plan stretches the incoming
        double at = Double.isNaN(plan.bassSwapAt) ? handoff(plan) : plan.bassSwapAt;
        return Math.round((plan.outStart + at) * 1000);
    }

    private static TailRender setUp(String id) {
        if (seekLimitMs(id) < 0) return null;
        TailRender t = NaturalEnd.clipped(id) ? NaturalEnd.clippedTail() : null;
        return t == null || !id.equals(t.outId) || t.plan == null ? null : t;
    }

    static boolean active() {
        return active;
    }

    private static final class Landing {
        final String id;
        final long toMs, sinceMs = SystemClock.uptimeMillis();
        final Object director, source;
        int tries;
        long lastMs = SystemClock.uptimeMillis();

        Landing(String id, long toMs, Object director, Object source) {
            this.id = id;
            this.toMs = toMs;
            this.director = director;
            this.source = source;
        }
    }

    private static Landing landing;

    // player may take a seek past a just unclipped clip before it knows the song end and go to the start, so seek again till it lands
    private static void tickLanding(String id, long position) {
        Landing l = landing;
        if (l == null) return;
        long now = SystemClock.uptimeMillis();
        if (!id.equals(l.id) || now - l.sinceMs > LANDING_MS) {
            landing = null;
            return;
        }
        if (Math.abs(position - l.toMs) < SEEK_LANDED_MS) {
            landing = null;
            if (l.tries > 0) CrossfadeLog.info("seek to " + TrackLibrary.clock(l.toMs / 1000.0) + " landed");
            return;
        }
        if (now - l.lastMs < LANDING_RETRY_MS || l.tries >= MAX_RESEEKS) return;
        l.tries++;
        l.lastMs = now;
        CrossfadeLog.info("seek to " + TrackLibrary.clock(l.toMs / 1000.0) + " landed at "
                + TrackLibrary.clock(position / 1000.0) + ", again");
        settleAt(l.toMs);
        seekNow(l.director, l.toMs, l.source);
    }

    private static void tickDeferredSeek() {
        DeferredSeek d = deferredSeek;
        if (d == null) return;
        if (SystemClock.uptimeMillis() > d.untilMs) {
            deferredSeek = null;
            CrossfadeLog.info("seek to " + TrackLibrary.clock(d.toMs / 1000.0) + " dropped, no transition held");
            return;
        }
        PlayerOverlay.Hold h = PlayerOverlay.current();
        if (h == null || h.returning) return;
        deferredSeek = null;
        try {
            seek(d.director, d.toMs, null, d.source);
        } catch (Throwable t) {
            CrossfadeLog.error("deferred seek failed", t);
        }
    }

    private static void seekNow(Object director, long positionMs, Object seekSource) {
        if (!(director instanceof Director)) return;
        Object source = barSource((Director) director, seekSource);
        reseeking = true;
        try {
            boolean went = ((Director) director).patch_seek(positionMs, source);
            CrossfadeLog.info("seek to " + TrackLibrary.clock(positionMs / 1000.0) + " made"
                    + (went ? "" : ", the app turned it down"));
            Return r = returning;
            if (!went && r != null && r.seeks > 0) {
                // song gone back to still loading, not a try, again shortly
                r.seeks--;
                r.turnedDown++;
                r.seekAtMs = SystemClock.uptimeMillis() - RESEEK_AFTER_MS + TURNED_DOWN_RETRY_MS;
            }
        } catch (Throwable t) {
            CrossfadeLog.error("seek to " + positionMs + " ms failed", t);
        } finally {
            reseeking = false;
        }
    }

    private static Object barSource(Director director, Object seekSource) {
        try {
            @SuppressWarnings({"unchecked", "rawtypes"})
            Object bar = Enum.valueOf((Class) director.patch_seekSources(), "SEEK_SOURCE_SLIDE_ON_SCRUBBER_BAR");
            return bar;
        } catch (Exception e) {
            CrossfadeLog.warn("seek source not found", e);
            return seekSource;
        }
    }

    private static void reseek(Object director, long positionMs, Object seekSource) {
        settleAt(positionMs);
        Runnable go = () -> seekNow(director, positionMs, seekSource);
        // after the unclip posted on the source handler, which posts back here
        GaplessSource s = source.get();
        Object h = s == null ? null : s.patch_handler();
        // republished timeline reaches the player thread later still
        if (h instanceof Handler) ((Handler) h).post(() -> main.postDelayed(go, UNCLIP_SETTLE_MS));
        else main.postDelayed(go, UNCLIP_SETTLE_MS);
    }

    private static void tickReturn(String id, long position) {
        Return r = returning;
        if (r == null) return;
        long now = SystemClock.uptimeMillis();
        if (now > r.untilMs) {
            returning = null;
            r.open();
            CrossfadeLog.info("back to " + r.outId + ": not at " + TrackLibrary.clock(r.toMs / 1000.0) + " in time, plays on");
            return;
        }
        // repeated song is on both sides, only needs the seek
        if (id.equals(r.inId) && !r.inId.equals(r.outId)) {
            // app moved on from the outgoing after all, like a natural end's player right after the clip
            boolean restarted = r.backs == 1 && now - r.backAtMs > RESTART_CONFIRM_MS
                    && position > 0 && position + RESTART_DROP_MS < r.backFromMs;
            if (r.backs == 0 || restarted) {
                if (restarted) CrossfadeLog.info("back to " + r.outId + ": the app started " + r.inId + " over, back again");
                if (!goBack(r, position)) {
                    returning = null;
                    r.open();
                    PlayerOverlay.release("no way back to " + r.outId);
                    CrossfadeLog.info("no way back to " + r.outId + ", " + r.inId + " plays on");
                }
            }
            return;
        }
        if (!id.equals(r.outId)) {
            if (r.end != null) {
                CrossfadeLog.info("not back to " + r.outId + ", " + id + " plays instead");
                returning = null;
                r.open();
            }
            return;
        }
        boolean needsSeek = r.toMs >= 1_500;
        AudioTap.Deck on = AudioTap.latestDeck();
        if (on == null) on = r.deck;
        double heard = on == null ? Double.NaN : on.inputSeconds * 1000;
        boolean there = Math.abs(position - r.toMs) < 2_000 && (Double.isNaN(heard) || Math.abs(heard - r.toMs) < 2_500);
        if (there && (!needsSeek || r.seeks > 0)) {
            if (r.end != null && on != null) {
                if (!joins(r, on)) return;
                // joined, it opened itself
                if (r.deck != null && r.deck != on) r.deck.open();
            } else {
                r.open();
            }
            returning = null;
            // no queue move, like when the outgoing was still the app's song
            PlayerOverlay.returned(r.outId);
            CrossfadeLog.info(String.format(Locale.US, "back to %s at %s", r.outId, TrackLibrary.clock(position / 1000.0)));
            return;
        }
        if (needsSeek && r.seeks < MAX_RESEEKS && (r.seeks == 0 || now - r.seekAtMs > RESEEK_AFTER_MS)) {
            Object d = returnDirector(r);
            if (d == null) return;
            r.seeks++;
            r.seekAtMs = now;
            if (r.end != null) {
                double heardNow = SkipBridge.rejoinAt(r.end);
                if (!Double.isNaN(heardNow)) r.toMs = ms(heardNow) + JOIN_LEAD_MS;
            }
            if (d != r.director) CrossfadeLog.info("back to " + r.outId + ": through its playback's own director");
            reseek(d, r.toMs, r.source);
        }
    }

    private static boolean goBack(Return r, long positionMs) {
        r.backs++;
        r.backFromMs = positionMs;
        r.backAtMs = SystemClock.uptimeMillis();
        return move(false);
    }

    /** Injection point. */
    public static boolean onNext() {
        if (moving || !Engine.ENABLED || Looper.myLooper() != Looper.getMainLooper()) return false;
        try {
            PlayerOverlay.Hold h = PlayerOverlay.current();
            // song repeating into itself, next leaves it like the app does
            if (h == null || !h.heard || h.returning || h.frozen || h.outId.equals(h.inId)
                    || AdaptiveCrossfadePatch.movesOnByItself()) return false;
            String id = VideoInformation.getVideoId();
            CrossfadeLog.info("next during the transition: " + h.outId + " ends, on to " + h.inId + ", the app is in " + id);
            SkipBridge.dropWait(h.outId, "next");
            PlayerOverlay.release("next");
            switchOver(h.outId, h.inId, SystemClock.uptimeMillis() + NEXT_WAIT_MS);
            return true;
        } catch (Throwable t) {
            CrossfadeLog.error("next during a transition failed", t);
            return false;
        }
    }

    private static void switchOver(String outId, String inId, long untilMs) {
        String id = VideoInformation.getVideoId();
        AudioTap.Deck in = AudioTap.latestDeck();
        double heard = in == null || in.held || !inId.equals(id) ? Double.NaN : in.heardByOutput();
        if (Double.isNaN(heard) && SystemClock.uptimeMillis() < untilMs && (inId.equals(id) || outId.equals(id))) {
            main.postDelayed(() -> switchOver(outId, inId, untilMs), NEXT_POLL_MS);
            return;
        }
        if (!Double.isNaN(heard)) {
            double silent = in.entry() - heard;
            CrossfadeLog.info(String.format(Locale.US, "next: %s is heard at %.1f s, it comes in at %.1f s", inId, heard, in.entry()));
            Object director = silent > SILENT_SEEK_SECONDS ? newestDirector() : null;
            if (director != null) seekNow(director, ms(in.entry()), seekSource);
            in.leaveTransition();
        }
        SkipBridge.endNatural(outId, "next");
    }

    @Nullable
    private static Object newestDirector() {
        synchronized (directors) {
            for (Object[] d : directors) {
                Object o = ((WeakReference<?>) d[0]).get();
                if (o != null) return o;
            }
        }
        return null;
    }

    static boolean move(boolean forward) {
        Navigator n = navigator;
        if (n == null) {
            CrossfadeLog.info("no queue navigator was made");
            return false;
        }
        moving = true;
        try {
            if (forward) {
                n.patch_moveToNext();
            } else {
                // does nothing when there is no way back
                n.patch_moveToPrevious();
            }
            return true;
        } catch (Throwable t) {
            CrossfadeLog.error("moving in the queue failed", t);
            return false;
        } finally {
            moving = false;
        }
    }
}
