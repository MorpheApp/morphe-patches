/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaDataSource;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Process;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.music.crossfade.analysis.TrackAnalysis;
import app.morphe.extension.music.crossfade.analysis.TrackAnalyzer;
import app.morphe.extension.music.crossfade.analysis.TrackFeatures;
import app.morphe.extension.music.crossfade.plan.TransitionContext;
import app.morphe.extension.music.crossfade.plan.TransitionPlan;
import app.morphe.extension.music.crossfade.plan.TransitionPlanner;
import app.morphe.extension.music.patches.AdaptiveCrossfadePatch;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Utils;

/** analyzes the current track and the next in the background and plans the transition before the app gets asked to advance */
public final class TrackLibrary {
    private static final long REFRESH_MS = 5_000;
    private static final double PLAN_LEAD_SECONDS = 5.0;
    private static final long SETTLE_MS = 1500;
    private static final long RETRY_MS = 10 * 60_000;
    // so tracks skipped through dont get analyzed
    private static final long CURRENT_AFTER_MS = 10_000;
    // planner lookahead plus a margin past the frames the analysis still waits for at its end
    private static final double START_SECONDS = EngineDefaults.INCOMING_LOOKAHEAD_SECONDS + 2.0;
    private static final long TAP_STALL_MS = 20_000;
    // last bytes the player may never download, past the last audio like a trailing index
    static final long TRAILER_BYTES = 4 * 1024;
    private static final long START_STALL_MS = 8_000;
    private static final long TAP_SETTLE_MS = 2_000;
    private static final long PARTIAL_RETRY_MS = 20_000;
    // decoding takes seconds, longer means stuck
    private static final long DECODE_DEADLINE_MS = 120_000;
    private static final double END_CHECK_SECONDS = 5.0;
    private static final long BUSY_POLL_MS = 250;
    // measured on the phone
    private static volatile double decodeCost = 0.1;
    private static volatile double splitCost = 0.06;
    private static final long SEEK_JUMP_MS = 2_000;
    // this far off the player's duration is another version
    public static final double DURATION_TOLERANCE_SECONDS = 2.5;

    /** transition planned ahead from both tracks' full analyses */
    public static final class Prepared {
        public final String outId, inId;
        public final TrackAnalysis inAnalysis;
        public final TransitionPlan plan;
        final double outSeconds;
        final String skippedKey;
        final double entry;

        Prepared(String outId, String inId, TrackAnalysis inAnalysis, TransitionPlan plan,
                 double outSeconds, String skippedKey, double entry) {
            this.outId = outId;
            this.inId = inId;
            this.inAnalysis = inAnalysis;
            this.plan = plan;
            this.outSeconds = outSeconds;
            this.skippedKey = skippedKey;
            this.entry = entry;
        }

        boolean enters() {
            return plan.inStart - entry <= GaplessTransition.MAX_ENTRY_SECONDS;
        }

        public boolean fits(double outSeconds, double inSeconds) {
            return near(this.outSeconds, outSeconds)
                    && (Double.isNaN(inSeconds) || near(inAnalysis.durationSeconds + entry, inSeconds));
        }
    }

    private static final ExecutorService worker = Executors.newSingleThreadExecutor(Threads.background("crossfade-library"));
    private static final ExecutorService analysis = Executors.newSingleThreadExecutor(Threads.background("crossfade-analysis"));
    private static final ExecutorService hurriedAnalysis = Threads.single("crossfade-analysis-now");
    private static volatile String hurried;
    // just below the app's own threads
    private static final int HURRIED_PRIORITY = 4;
    private static final Map<String, Runnable> waiting = new ConcurrentHashMap<>();
    private static final Map<String, Double> decodedTo = new ConcurrentHashMap<>();
    private static volatile long lastPositionMs = -1, lastPositionAt;
    private static final AtomicBoolean started = new AtomicBoolean();
    private static final AtomicBoolean refreshQueued = new AtomicBoolean();
    private static final Map<String, Long> failedAt = new ConcurrentHashMap<>();
    private static final Map<String, Long> failedReadAt = new ConcurrentHashMap<>();
    private static final Map<String, Long> shortAt = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> underway = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> skipped = new ConcurrentHashMap<>();
    private static final Map<String, String> states = new ConcurrentHashMap<>();
    private static final long STATUS_MS = 15_000;
    private static volatile long lastStatusMs;
    private static final Map<String, Boolean> running = new ConcurrentHashMap<>();
    private static volatile String heldIncoming;

    private static volatile long lastRefreshMs;
    private static volatile String currentId, nextId, currentTitle, nextTitle;
    private static volatile String readFor;
    private static volatile Prepared prepared;
    private static volatile String nextStartKnown;
    private static volatile boolean preparing;
    private static volatile String unplannable;
    private static volatile String awaiting;
    private static volatile long awaitingUntilMs;

    private TrackLibrary() {
    }

    public static void start() {
        if (!started.compareAndSet(false, true)) return;
        MediaTap.enable();
        worker.execute(FeatureStore::removeLeftovers);
        VideoInformation.addVideoIdListener(id -> {
            CrossfadeLog.info("now playing " + id);
            refresh(SETTLE_MS);
        });
        refresh(0);
    }

    public static void tick() {
        if (!started.get()) start();
        long now = SystemClock.uptimeMillis();
        long at = VideoInformation.getVideoTime();
        // a seek may leave too little time to analyze the whole track, catch it right away
        boolean seeked = lastPositionMs >= 0 && (at - lastPositionMs > now - lastPositionAt + SEEK_JUMP_MS
                || at < lastPositionMs - SEEK_JUMP_MS);
        lastPositionMs = at;
        lastPositionAt = now;
        // another song plays, near the last one or not, read the queue for it right away
        String playing = VideoInformation.getVideoId();
        boolean changed = playing != null && !playing.isEmpty() && !playing.equals(readFor);
        // sponsorblock parts came or a setting changed, plan again with that
        boolean cut = SkippedParts.update(playing);
        cut |= SkippedParts.updateNext(nextOf(playing));
        if (cut || seeked || changed || now - lastRefreshMs > REFRESH_MS) refresh(0);
    }

    @Nullable
    public static Prepared preparedFrom(String outId, double outSeconds) {
        // adapt off, songs analyzed before dont get planned from
        if (!Engine.ENABLED) return null;
        Prepared p = prepared;
        if (p == null || outId == null || !p.outId.equals(outId) || !p.inId.equals(nextId)) return null;
        // planned before the skipped parts were known, plan again now
        if (outId.equals(VideoInformation.getVideoId()) && !plans(p, outId, p.inId)) return null;
        return p.fits(outSeconds, Double.NaN) ? p : null;
    }

    public static boolean working(String current, String next) {
        if (current == null || next == null) return false;
        if (preparing) return true;
        Prepared p = prepared;
        if (plans(p, current, next)) return false;
        return underway.containsKey(next)
                || (running.containsKey(current) || current.equals(awaiting)) && next.equals(nextStartKnown);
    }

    static boolean busy(String current, String next) {
        return preparing || !planned(current, next)
                && (underway.containsKey(current) || underway.containsKey(next) && !next.equals(nextStartKnown));
    }

    static boolean planPossible(String current, String next) {
        return Engine.ENABLED && !planned(current, next) && !skipped.containsKey(current) && !failedRecently(current)
                && !pair(current, next).equals(unplannable) && !skipped.containsKey(next)
                && (next.equals(current) || startKnown(next) || running.containsKey(next) || CacheScan.mayAnalyze(next));
    }

    public static boolean planComing(String current, String next) {
        if (current == null || next == null || !next.equals(nextStartKnown) || !current.equals(currentId)) return false;
        Prepared p = prepared;
        if (plans(p, current, next)) return false;
        return !skipped.containsKey(current) && !failedRecently(current)
                && !pair(current, next).equals(unplannable);
    }

    static boolean planned(String current, String next) {
        return plans(prepared, current, next);
    }

    private static boolean plans(@Nullable Prepared p, String current, String next) {
        return p != null && p.outId.equals(current) && p.inId.equals(next) && p.skippedKey.equals(SkippedParts.key(current, next));
    }

    private static String pair(String current, String next) {
        return current + " " + next + " " + SkippedParts.key(current, next);
    }

    private static boolean startKnown(String videoId) {
        return FeatureStore.hasIncoming(videoId, SkippedParts.nextStart(videoId) / 1000.0);
    }

    private static boolean endKnown(String videoId) {
        return FeatureStore.has(videoId, true) || FeatureStore.hasRest(videoId) && !downloadedWhole(videoId);
    }

    private static boolean downloadedWhole(String videoId) {
        MediaTap.Stream tapped = MediaTap.get(videoId);
        if (tapped == null) return false;
        long length = StreamPackets.length(tapped);
        return length > 0 && tapped.contiguous() >= length - TRAILER_BYTES;
    }

    private static double startSeconds(String videoId) {
        return START_SECONDS + SkippedParts.nextStart(videoId) / 1000.0;
    }

    @Nullable
    public static String currentId() {
        return currentId;
    }

    @Nullable
    public static String nextId() {
        return nextId;
    }

    @Nullable
    public static String nextOf(String playing) {
        return queueReadFor(playing) ? nextId : null;
    }

    public static boolean queueReadFor(String playing) {
        return playing != null && playing.equals(readFor);
    }

    public static TrackAnalysis incoming(TrackFeatures features, double trackSeconds) {
        double look = EngineDefaults.INCOMING_LOOKAHEAD_SECONDS;
        TrackFeatures known = look > 0 ? TrackAnalyzer.truncate(features, (int) Math.round(look * features.frameRate)) : features;
        return TrackAnalysis.compute(known, trackSeconds);
    }

    private static void refresh(long delayMs) {
        lastRefreshMs = SystemClock.uptimeMillis();
        if (!refreshQueued.compareAndSet(false, true)) return;
        Runnable job = () -> worker.execute(() -> {
            refreshQueued.set(false);
            try {
                refreshNow();
            } catch (Throwable t) {
                CrossfadeLog.error("library refresh failed", t);
            }
        });
        if (delayMs > 0) Utils.runOnMainThreadDelayed(job, delayMs);
        else job.run();
    }

    @Nullable
    static String following(boolean repeats, String current, @Nullable String queued) {
        if (repeats) return current;
        return current.equals(queued) ? null : queued;
    }

    public static void repeatChanged() {
        refresh(0);
    }

    private static void refreshNow() throws Exception {
        String playing = VideoInformation.getVideoId();
        String[] queue = QueueReader.currentAndNext(playing);
        String current = queue != null && queue[0] != null ? queue[0] : playing;
        if (current == null || current.isEmpty()) return;
        if (queue != null && queue[0] != null && !playing.isEmpty() && !queue[0].equals(playing)) {
            CrossfadeLog.info(() -> "queue says " + queue[0] + ", player says " + playing);
        }
        String next = following(AdaptiveCrossfadePatch.repeatsSong() || QueueReader.wrapsOnto(current), current, queue == null ? null : queue[2]);
        boolean moved = !current.equals(currentId) || !Objects.equals(next, nextId);
        if (moved) {
            CrossfadeLog.info("queue: " + describe(current, queue == null ? null : queue[1])
                    + " -> " + (next == null ? "nothing" : current.equals(next) ? "itself, repeated" : describe(next, queue[3])));
        }
        currentId = current;
        currentTitle = queue == null ? null : queue[1];
        nextId = next;
        nextTitle = queue == null ? null : current.equals(next) ? queue[1] : queue[3];
        readFor = playing;
        if (queue != null) CacheScan.queueRead(QueueReader.upcoming());

        boolean sabr = PlaybackStreams.isSabr(current);
        if (current.equals(playing)) {
            long played = VideoInformation.getVideoTime();
            long length = VideoInformation.getVideoLength();
            if (played >= CURRENT_AFTER_MS && !current.equals(heldIncoming)) {
                awaiting = null;
                analyze(current, currentTitle, false);
                if (neededSoon(current, played, length)) hurry(current);
            } else {
                awaitAnalysis(current, played);
            }
            long now = SystemClock.uptimeMillis();
            if (CrossfadeLog.enabled() && (moved || now - lastStatusMs >= STATUS_MS)) {
                lastStatusMs = now;
                logStatus(current, next, played, length);
            }
        } else {
            awaiting = null;
            if (moved) {
                CrossfadeLog.info("not analyzing: the queue's current track is not the one playing");
            }
        }
        if (sabr && CrossfadeLog.enabled()) {
            long now = SystemClock.uptimeMillis();
            if (moved || now - lastStatusMs >= STATUS_MS) {
                lastStatusMs = now;
                CrossfadeLog.info("SABR tap: " + MediaTap.describe(current));
            }
        }
        prepareIfReady();
    }

    private static void logStatus(String current, @Nullable String next, long played, long length) {
        StringBuilder b = new StringBuilder("status: playing ")
                .append(clock(played / 1000.0)).append(" of ").append(clock(length / 1000.0))
                .append(" | current ").append(stateOf(current, played < CURRENT_AFTER_MS
                        ? "analyzed from " + clock(CURRENT_AFTER_MS / 1000.0) : null));
        if (next == null) {
            b.append(" | next unknown");
        } else {
            b.append(" | next ").append(shortTitle(next, nextTitle)).append(' ')
                    .append(stateOf(next, "analyzed once loaded"));
        }
        Prepared p = prepared;
        if (p != null && p.outId.equals(current) && p.inId.equals(next)) {
            b.append(String.format(Locale.US, " | plan %s at %s", p.plan.kind.toString().toLowerCase(Locale.US),
                    clock(p.plan.outStart)));
        }
        CrossfadeLog.info(b.toString());
    }

    private static String stateOf(String videoId, @Nullable String waiting) {
        if (FeatureStore.has(videoId, true)) return "analyzed";
        if (FeatureStore.hasRest(videoId) && !running.containsKey(videoId)) return "analyzed past its skipped start";
        if (FeatureStore.has(videoId, false) && !running.containsKey(videoId)) return "start analyzed";
        String state = states.get(videoId);
        if (state != null) return state;
        return waiting != null ? waiting : "waiting";
    }

    public static void analyzeIncoming(String videoId) {
        if (videoId == null) return;
        heldIncoming = videoId;
        String title = videoId.equals(nextId) ? nextTitle : videoId.equals(currentId) ? currentTitle : null;
        analyze(videoId, title, true);
    }

    public static void releaseIncoming() {
        heldIncoming = null;
    }

    private static void awaitAnalysis(String current, long played) {
        boolean sure = Engine.ENABLED && !current.equals(heldIncoming) && !endKnown(current)
                && !skipped.containsKey(current) && !failedRecently(current);
        awaiting = sure ? current : null;
        if (!sure) return;
        long now = SystemClock.uptimeMillis(), until = now + CURRENT_AFTER_MS - played;
        // paused or seeked moves the time, read again once per move and when the position lagged
        if (now < awaitingUntilMs && Math.abs(until - awaitingUntilMs) < 250) return;
        awaitingUntilMs = until;
        Utils.runOnMainThreadDelayed(() -> refresh(0), Math.max(500, CURRENT_AFTER_MS - played + 50));
    }

    private static void analyze(String videoId, @Nullable String title, boolean isNext) {
        if (!Engine.ENABLED) return;
        if ((isNext ? startKnown(videoId) : endKnown(videoId)) || skipped.containsKey(videoId) || failedRecently(videoId)
                || running.putIfAbsent(videoId, Boolean.TRUE) != null) return;
        states.put(videoId, "queued");
        CrossfadeLog.info(() -> "queued " + (isNext ? "next " : "current ") + describe(videoId, title));
        waiting.put(videoId, () -> {
            try {
                pace(videoId);
                if (videoId.equals(currentId) || videoId.equals(nextId) || videoId.equals(heldIncoming)) {
                    ensure(videoId, title, isNext);
                } else {
                    states.remove(videoId);
                    CrossfadeLog.info("dropped " + describe(videoId, title) + ", the queue moved past it");
                }
            } finally {
                underway.remove(videoId);
                running.remove(videoId);
                if (videoId.equals(hurried)) hurried = null;
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                decodedTo.remove(videoId);
                worker.execute(TrackLibrary::prepareIfReady);
            }
        });
        analysis.execute(() -> runWaiting(videoId));
    }

    private static void runWaiting(String videoId) {
        Runnable job = waiting.remove(videoId);
        if (job != null) job.run();
    }

    private static void hurry(String videoId) {
        if (videoId.equals(hurried) || !running.containsKey(videoId)) return;
        hurried = videoId;
        CrossfadeLog.info(() -> "analysis of " + videoId + " hurries, its end is close");
        if (waiting.containsKey(videoId)) hurriedAnalysis.execute(() -> runWaiting(videoId));
    }

    private static boolean hurries(String videoId) {
        String h = hurried;
        return h != null && h.equals(currentId) && running.containsKey(h)
                && (videoId.equals(h) || videoId.equals(nextId) && !videoId.equals(nextStartKnown));
    }

    private static boolean yields(String videoId) {
        String h = hurried;
        return h != null && hurries(h) && !hurries(videoId);
    }

    private static void pace(String videoId) {
        int priority = hurries(videoId) ? HURRIED_PRIORITY : Process.THREAD_PRIORITY_BACKGROUND;
        if (Process.getThreadPriority(Process.myTid()) != priority) Process.setThreadPriority(priority);
    }

    private static void prepareIfReady() {
        String current = currentId, next = nextId;
        // adapt off, no plan waited for either
        if (current == null || next == null || !Engine.ENABLED) {
            nextStartKnown = null;
            return;
        }
        boolean known = startKnown(next);
        nextStartKnown = known ? next : null;
        Prepared p = prepared;
        if (plans(p, current, next)) return;
        if (pair(current, next).equals(unplannable)) return;
        if (!FeatureStore.has(current, true) && !FeatureStore.hasRest(current) || running.containsKey(current)) return;
        // next track analyzed past its start gets planned from the stored start already
        if (!known) return;
        preparing = true;
        try {
            prepare(current, next);
        } catch (Throwable t) {
            CrossfadeLog.error("preparing " + current + " -> " + next + " failed", t);
        } finally {
            preparing = false;
        }
    }

    private static void ensure(String videoId, String title, boolean isNext) {
        if ((isNext ? startKnown(videoId) : endKnown(videoId)) || failedRecently(videoId)) return;
        long start = SystemClock.uptimeMillis();
        final String label = shortTitle(videoId, title);
        long readAt = start;
        try {
            Audio audio;
            // length from the download when nothing else says it
            long expectedMs = 0;
            boolean onward = false;
            if (!isNext) MediaTap.fillStart(videoId);
            if (!isNext && restDownloaded(videoId)) {
                analyzeRest(videoId, describe(videoId, title));
                return;
            }
            MediaTap.Stream tapped = MediaTap.get(videoId);
            // on the app's own streams there's no request of ours to read from
            TrackStream stream = !PlaybackStreams.isSabr(videoId)
                    ? TrackStream.fromAppRequest(videoId, tapped == null ? 0 : tapped.itag,
                    tapped == null ? 0 : tapped.lastModified)
                    : fromPlayerDownload(videoId);
            if (stream.fromBytes) {
                expectedMs = stream.durationMs;
                if (tooShort(stream.length, streamLength(videoId, stream), expectedMs / 1000.0, isNext, startSeconds(videoId))) {
                    heldShort(videoId, label, stream.length, "");
                    return;
                }
            }
            readAt = SystemClock.uptimeMillis();
            if (isNext && stream.fromBytes) {
                audio = preloaded(stream);
                onward = Double.isInfinite(audio.seconds);
            } else {
                audio = isNext ? startOf(stream) : whole(stream);
                if (audio == null) {
                    analyzeRest(videoId, describe(videoId, title));
                    return;
                }
            }
            long fetched = SystemClock.uptimeMillis();
            states.put(videoId, "analyzing");
            underway.put(videoId, Boolean.TRUE);
            Checkpoint startReady = !onward ? null : (features, trackSeconds) -> {
                FeatureStore.putIncoming(videoId, features, trackSeconds, startSeconds(videoId) - START_SECONDS);
                CrossfadeLog.info(String.format(Locale.US, "analyzed start of %s: %.1f of %.1f s in %.1f s, on through the rest",
                        describe(videoId, title), features.durationSeconds(), trackSeconds,
                        (SystemClock.uptimeMillis() - start) / 1000.0));
                worker.execute(TrackLibrary::prepareIfReady);
            };
            Decoded d = decode(audio, videoId, label, startReady, onward && audio.bytes.length >= stream.length);
            if (onward && (d.abandoned || d.seconds < expectedMs / 1000.0 - 2.0)) {
                states.remove(videoId);
                CrossfadeLog.info(String.format(Locale.US, "%s: %s at %.1f of %.1f s, the rest when it plays", label,
                        d.abandoned ? "the queue moved past it" : "the player preloaded it only", d.seconds, expectedMs / 1000.0));
                if (!d.abandoned && !startKnown(videoId)) {
                    heldShort(videoId, label, stream.length, String.format(Locale.US, ", %.1f s", d.seconds));
                }
                return;
            }
            if (d.complete && expectedMs > 0 && d.seconds < expectedMs / 1000.0 - 2.0) {
                // player stopped downloading early, takes the rest when it gets there
                failedReadAt.remove(videoId);
                failedAt.put(videoId, SystemClock.uptimeMillis() - RETRY_MS + PARTIAL_RETRY_MS);
                if (stream.fromBytes) shortAt.put(videoId, stream.length);
                states.put(videoId, "partly downloaded by the player");
                CrossfadeLog.info(String.format(Locale.US, "%s: the player downloaded %.1f of %.1f s, later",
                        label, d.seconds, expectedMs / 1000.0));
                return;
            }
            String source = audio.description;
            audio = null;
            long done = SystemClock.uptimeMillis();
            long storeStart = System.nanoTime();
            if (d.complete) {
                if (d.paused == 0 && d.seconds > 30) {
                    double cost = (done - fetched) / 1000.0 / d.seconds;
                    decodeCost = 0.7 * decodeCost + 0.3 * cost;
                    if (d.parts > 1) splitCost = cost;
                }
                FeatureStore.put(videoId, d.features, d.seconds);
            } else {
                if (d.features.durationSeconds() < EngineDefaults.INCOMING_LOOKAHEAD_SECONDS
                        && d.features.durationSeconds() < d.seconds - 1.0) {
                    throw new IllegalStateException(String.format(Locale.US, "only %.1f s decoded of the start",
                            d.features.durationSeconds()));
                }
                FeatureStore.putIncoming(videoId, d.features, d.seconds, startSeconds(videoId) - START_SECONDS);
            }
            CrossfadeLog.info(String.format(Locale.US, "analyzed %s %s: %s, %d Hz x%d, %.1f of %.1f s, fetch %.1f s, decode+analyze %.1f s",
                    d.complete ? "whole" : "start of", describe(videoId, title), source, d.sampleRate, d.channels,
                    d.features.durationSeconds(), d.seconds, (fetched - start) / 1000.0, (done - fetched) / 1000.0));
            if (CrossfadeLog.enabled()) {
                boolean split = d.parts > 1;
                double wall = split ? d.slowestNanos / 1e9 : (done - fetched) / 1000.0;
                double feed = (split ? d.slowestFeedNanos : d.feedNanos) / 1e9, wait = d.slowestWaitNanos / 1e9, pausedSeconds = d.paused / 1000.0;
                CrossfadeLog.info(String.format(Locale.US, "analysis timing %s: %d part%s, feed %.2f s in all (%.0fx real time), store %.2f s; %s %.2f s = feed %.2f s, %spaused %.2f s, rest %.2f s",
                        videoId, d.parts, split ? "s" : "", d.feedNanos / 1e9, d.features.durationSeconds() / Math.max(1e-9, d.feedNanos / 1e9),
                        (System.nanoTime() - storeStart) / 1e9, split ? "slowest part" : "all", wall, feed,
                        split ? String.format(Locale.US, "waiting for the decoder %.2f s, ", wait) : "", pausedSeconds, wall - feed - wait - pausedSeconds));
            }
            forgetTrouble(videoId);
        } catch (TrackStream.Skipped t) {
            skipped.put(videoId, Boolean.TRUE);
            states.put(videoId, "skipped, " + t.getMessage());
            CrossfadeLog.info("not analyzing " + describe(videoId, title) + ": " + t.getMessage());
        } catch (Throwable t) {
            failedReadAt.put(videoId, readAt);
            failedAt.put(videoId, SystemClock.uptimeMillis());
            states.put(videoId, "failed (" + t.getMessage() + "), retry in " + RETRY_MS / 60_000
                    + " min or once more of it is downloaded");
            CrossfadeLog.warn("analysis of " + describe(videoId, title) + " failed", t);
        }
    }

    private static boolean neededSoon(String videoId, long playedMs, long lengthMs) {
        if (lengthMs <= 0 || !running.containsKey(videoId)) return false;
        // over the next song's skipped start the current one plays from what is prepared, set up earlier
        double length = SkippedParts.end(videoId, lengthMs) / 1000.0 - SkippedParts.nextStart(nextId) / 1000.0;
        double eta = (length - decodedTo.getOrDefault(videoId, 0.0)) * decodeCost;
        String next = nextId;
        if (next != null && running.containsKey(next) && !startKnown(next)) eta += startSeconds(next) * decodeCost;
        return playedMs / 1000.0 + eta > length - TransitionPlanner.OUTGOING_KEEP_SECONDS;
    }

    static boolean tooShort(long have, long total, double seconds, boolean isNext) {
        return tooShort(have, total, seconds, isNext, START_SECONDS);
    }

    private static boolean tooShort(long have, long total, double seconds, boolean isNext, double startSeconds) {
        if (total <= 0 || total == Long.MAX_VALUE || seconds <= 0) return false;
        double held = seconds * have / total;
        return held < (isNext ? 0.5 * Math.min(startSeconds, seconds) : seconds - Math.max(10.0, 0.1 * seconds));
    }

    private static long streamLength(String videoId, TrackStream stream) {
        MediaTap.Stream tapped = MediaTap.get(videoId, stream.itag, stream.lastModified);
        return tapped == null ? Long.MAX_VALUE : WebmReader.streamLength(tapped::readAt);
    }

    static void heldShort(String videoId, String label, long have, String decoded) {
        shortAt.put(videoId, have);
        states.put(videoId, "too little of it downloaded, a simple crossfade unless more comes");
        CrossfadeLog.info(String.format(Locale.US, "%s: too little of it from the start on, %d KB%s, again once the player has more",
                label, have / 1024, decoded));
    }

    static boolean stillShort(String videoId) {
        Long had = shortAt.get(videoId);
        if (had == null) return false;
        MediaTap.Stream tapped = MediaTap.get(videoId);
        return tapped == null || tapped.contiguous() <= had && !restDownloaded(videoId);
    }

    private static boolean failedRecently(String videoId) {
        if (stillShort(videoId)) return true;
        Long failed = failedAt.get(videoId), read = failedReadAt.get(videoId);
        return failed != null && stillFailed(failed, read == null ? Long.MAX_VALUE : read,
                read == null ? -1 : MediaTap.grewAt(videoId), SystemClock.uptimeMillis());
    }

    static boolean stillFailed(long failedAt, long readAt, long grewAt, long now) {
        return now - failedAt < RETRY_MS && grewAt <= readAt;
    }

    private static TrackStream fromPlayerDownload(String videoId) throws Exception {
        long lastGrowth = SystemClock.uptimeMillis(), seen = -1;
        while (true) {
            MediaTap.Stream tapped = MediaTap.get(videoId);
            long have = tapped == null ? 0 : tapped.contiguous();
            long now = SystemClock.uptimeMillis();
            boolean all = have > 0 && have >= WebmReader.streamLength(tapped::readAt);
            if (have != seen && !all) {
                seen = have;
                lastGrowth = now;
            } else if (all || have > 0 && now - lastGrowth >= TAP_SETTLE_MS) {
                byte[] data = new byte[(int) have];
                tapped.copy(0, data, 0, (int) have);
                long durationUs = headerDurationUs(data);
                if (durationUs <= 0) throw new IllegalStateException("the download does not say the track's length");
                return TrackStream.fromPlayerDownload(videoId, tapped.itag, tapped.lastModified, have,
                        durationUs / 1000);
            } else if (now - lastGrowth > START_STALL_MS) {
                throw new IllegalStateException("the player downloaded nothing of it");
            }
            Thread.sleep(200);
        }
    }

    static int audioTrack(MediaExtractor extractor) {
        for (int i = 0; i < extractor.getTrackCount(); i++) {
            String mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) return i;
        }
        return -1;
    }

    private static long headerDurationUs(byte[] data) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(new MemorySource(data));
            int track = audioTrack(extractor);
            if (track < 0) return 0;
            MediaFormat format = extractor.getTrackFormat(track);
            return format.containsKey(MediaFormat.KEY_DURATION) ? format.getLong(MediaFormat.KEY_DURATION) : 0;
        } finally {
            extractor.release();
        }
    }

    @Nullable
    private static Audio whole(TrackStream stream) throws Exception {
        String id = stream.videoId;
        long lastGrowth = SystemClock.uptimeMillis(), seen = -1, lastLog = 0;
        while (true) {
            MediaTap.Stream tapped = MediaTap.get(id, stream.itag, stream.lastModified);
            long have = tapped == null ? 0 : stream.length - missingBytes(tapped.missing(stream.length));
            if (have >= stream.length) break;
            if (restDownloaded(id)) return null;
            long audioEnd = trailerAt(tapped, stream.length);
            if (audioEnd > 0 && SystemClock.uptimeMillis() - lastGrowth > TAP_STALL_MS / 4 && have == seen) {
                CrossfadeLog.info(String.format(Locale.US, "%s: the player has all but the last %d bytes, past its audio",
                        id, stream.length - audioEnd));
                return assemble(stream, audioEnd, true);
            }
            long now = SystemClock.uptimeMillis();
            if (have != seen) {
                seen = have;
                lastGrowth = now;
            }
            boolean stillPlaying = id.equals(VideoInformation.getVideoId());
            if (!stillPlaying || now - lastGrowth > TAP_STALL_MS) {
                CrossfadeLog.info(() -> String.format(Locale.US, "%s: the player has %d of %d KB, %s",
                        id, have / 1024, stream.length / 1024, !stillPlaying ? "it moved on"
                                : "it stopped downloading"));
                break;
            }
            states.put(id, String.format(Locale.US, "player downloading %d%%", have * 100 / stream.length));
            if (now - lastLog >= 5000) {
                lastLog = now;
                CrossfadeLog.info(() -> String.format(Locale.US, "%s: waiting for the player, %d of %d KB",
                        id, have / 1024, stream.length / 1024));
            }
            Thread.sleep(1000);
        }
        return assemble(stream, stream.length, true);
    }

    private static long trailerAt(@Nullable MediaTap.Stream tapped, long length) {
        if (tapped == null) return 0;
        List<long[]> missing = tapped.missing(length);
        if (missing.size() != 1 || missing.get(0)[1] != length) return 0;
        long at = missing.get(0)[0];
        return at > 0 && length - at <= TRAILER_BYTES ? at : 0;
    }

    private static Audio startOf(TrackStream stream) throws Exception {
        double seconds = stream.durationMs / 1000.0;
        // opus and aac are near constant bitrate, a fifth more covers swings at the start
        long bytes = (long) (stream.length * Math.min(1.0, (startSeconds(stream.videoId) + 3.0) / seconds * 1.2)) + 64 * 1024;
        long upTo = Math.min(stream.length, bytes);
        awaitStart(stream, upTo);
        return assemble(stream, upTo, false);
    }

    private static Audio preloaded(TrackStream stream) throws Exception {
        Audio start = startOf(stream);
        MediaTap.Stream tapped = MediaTap.get(stream.videoId, stream.itag, stream.lastModified);
        if (tapped == null) return start;
        List<long[]> missing = tapped.missing(stream.length);
        long held = missing.isEmpty() ? stream.length : missing.get(0)[0];
        if (held <= start.bytes.length) return start;
        Audio more = assemble(stream, held, false);
        return new Audio(more.bytes, Double.POSITIVE_INFINITY, more.description, false);
    }

    private static void awaitStart(TrackStream stream, long upTo) throws InterruptedException {
        long lastGrowth = SystemClock.uptimeMillis(), seen = -1;
        while (true) {
            MediaTap.Stream tapped = MediaTap.get(stream.videoId, stream.itag, stream.lastModified);
            long have = tapped == null ? 0 : upTo - missingBytes(tapped.missing(upTo));
            if (have >= upTo) return;
            long now = SystemClock.uptimeMillis();
            if (have != seen) {
                seen = have;
                lastGrowth = now;
            }
            if (now - lastGrowth > START_STALL_MS || !stream.videoId.equals(heldIncoming)) return;
            states.put(stream.videoId, String.format(Locale.US, "player downloading the start %d%%", have * 100 / upTo));
            Thread.sleep(200);
        }
    }

    private static Audio assemble(TrackStream stream, long upTo, boolean whole) {
        MediaTap.Stream tapped = MediaTap.get(stream.videoId, stream.itag, stream.lastModified);
        long missing = tapped == null ? upTo : missingBytes(tapped.missing(upTo));
        if (missing > 0) {
            throw new IllegalStateException(String.format(Locale.US, "the player did not download %d of %d KB",
                    missing / 1024, upTo / 1024));
        }
        byte[] data = new byte[(int) upTo];
        tapped.copy(0, data, 0, (int) upTo);
        return new Audio(data, whole ? Double.POSITIVE_INFINITY : startSeconds(stream.videoId),
                String.format(Locale.US, "itag %d, %s%d KB from the player", stream.itag, whole ? "" : "start ", upTo / 1024), false);
    }

    private static long missingBytes(List<long[]> missing) {
        long n = 0;
        for (long[] gap : missing) n += gap[1] - gap[0];
        return n;
    }

    private static void prepare(String outId, String inId) {
        long start = SystemClock.uptimeMillis();
        // made with other skipped parts, doesnt fit anymore
        prepared = null;
        String pair = pair(outId, inId), key = SkippedParts.key(outId, inId);
        double length = FeatureStore.trackSeconds(outId);
        long lengthMs = Math.round(length * 1000), end = SkippedParts.end(outId, lengthMs);
        boolean cut = end < lengthMs;
        FeatureStore.Part out = FeatureStore.outgoing(outId, SkippedParts.start(outId) / 1000.0, cut ? end / 1000.0 : 0);
        if (out == null) {
            unplannable = pair;
            CrossfadeLog.info("no plan out of " + outId + ": its end is skipped, and what was stored of it can't be cut to that");
            return;
        }
        double entry = SkippedParts.entry(outId, lengthMs, inId);
        FeatureStore.Part in = FeatureStore.incoming(inId, entry);
        if (in == null) {
            unplannable = pair;
            CrossfadeLog.info(String.format(Locale.US, "no plan into %s: what was stored of it does not tell it from %s on", inId, clock(entry)));
            return;
        }
        // both count from where their part begins, then mapped onto the whole songs
        TransitionPlan plan = TransitionPlanner.plan(out.analysis, in.analysis,
                Engine.settings(), TransitionContext.AUTO_ADVANCE).shifted(out.from, in.from);
        double from = TailRender.clipAt(plan);
        if (SkippedParts.within(outId, Math.round((from - PLAN_LEAD_SECONDS) * 1000),
                cut ? end : Math.round(plan.outEnd() * 1000))) {
            unplannable = pair;
            CrossfadeLog.info("no plan out of " + outId + ": a part of it is skipped where it would play, " + clock(plan.outStart));
            return;
        }
        if (entry > 0 && !PlayerOverlay.tellsApart(plan, from)) {
            unplannable = pair;
            CrossfadeLog.info(String.format(Locale.US, "no plan out of %s: %s of %s would run under it, too much of it",
                    outId, clock(plan.inStart), inId));
            return;
        }
        unplannable = null;
        prepared = new Prepared(outId, inId, in.analysis, plan, length, key, entry);
        if (cut) CrossfadeLog.info(String.format(Locale.US, "%s ends at %s of %s, the rest is skipped", outId,
                clock(end / 1000.0), clock(length)));
        if (entry > 0) CrossfadeLog.info(String.format(Locale.US, "%s is heard from %s on, silent under %s before", inId, clock(entry), outId));
        CrossfadeLog.info(String.format(Locale.US, "prepared %s -> %s in %d ms: %s out %.2f+%.2f in %.2f tempo %.4f%s",
                outId, inId, SystemClock.uptimeMillis() - start, plan.kind, plan.outStart, plan.duration,
                plan.inStart, plan.tempoRatio, plan.notes.isEmpty() ? "" : " | " + String.join(" | ", plan.notes)));
        if (!prepared.enters()) CrossfadeLog.info(() -> String.format(Locale.US, "plan not used: it enters %s %.1f s in, over %.0f s, a simple crossfade instead",
                inId, plan.inStart - entry, GaplessTransition.MAX_ENTRY_SECONDS));
        CrossfadeLog.info(String.format(Locale.US, "next: %s at %s for %.0f s, into %s",
                plan.kind.toString().toLowerCase(Locale.US), clock(plan.outStart), plan.duration,
                clock(plan.inStart)));
    }

    private static final double REST_CHUNK_SECONDS = 20.0;

    static boolean restDownloaded(String videoId) {
        if (SkippedParts.start(videoId) == 0) return false;
        MediaTap.Stream tapped = MediaTap.get(videoId);
        return tapped != null && onlyStartMissing(tapped, StreamPackets.length(tapped));
    }

    static boolean onlyStartMissing(MediaTap.Stream tapped, long length) {
        if (length <= 0 || length == Long.MAX_VALUE) return false;
        List<long[]> missing = tapped.missing(length);
        int n = missing.size();
        // very end can be missing for good, see TRAILER_BYTES
        if (n > 0 && missing.get(n - 1)[1] == length && length - missing.get(n - 1)[0] <= TRAILER_BYTES) n--;
        return n == 1 && missing.get(0)[1] < length;
    }

    private static void analyzeRest(String videoId, String label) throws Exception {
        if (FeatureStore.hasRest(videoId)) return;
        double from = SkippedParts.start(videoId) / 1000.0;
        long start = SystemClock.uptimeMillis();
        states.put(videoId, "analyzing past its skipped start");
        underway.put(videoId, Boolean.TRUE);
        StreamPackets packets = StreamPackets.open(videoId);
        try {
            if (from <= 0 || !packets.format.containsKey(MediaFormat.KEY_DURATION)) {
                throw new IllegalStateException("the player's part of it does not say its length");
            }
            double seconds = packets.format.getLong(MediaFormat.KEY_DURATION) / 1e6;
            if (seconds * 1000 > TrackStream.MAX_DURATION_MS) throw new IllegalStateException("longer than a song");
            int rate = packets.format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int channels = packets.format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            FixedRateAnalyzer analyzer = null;
            double at = from;
            while (at < seconds) {
                pace(videoId);
                while (yields(videoId) || GaplessTransition.busy()) Thread.sleep(BUSY_POLL_MS);
                if (!videoId.equals(currentId)) throw new IllegalStateException("the queue moved past it");
                TailRender.Decoded d;
                int frames = (int) Math.ceil(Math.min(REST_CHUNK_SECONDS, seconds - at) * rate);
                try {
                    d = TailRender.decode(packets, at, frames, rate, channels);
                } catch (TailRender.OtherFormat e) {
                    // decoder's own format, known once it gave something
                    if (analyzer != null || e.rate == rate && e.channels == channels) throw e;
                    rate = e.rate;
                    channels = e.channels;
                    continue;
                }
                double reached = at + (double) d.frames / rate;
                if (d.frames < frames && !d.ended && reached < seconds - 2.0) {
                    throw new StreamPackets.NotDownloaded(String.format(Locale.US, "not downloaded from %.1f s", reached));
                }
                if (analyzer == null) analyzer = new FixedRateAnalyzer(rate, channels);
                analyzer.feed(d.pcm, 0, d.frames);
                decodedTo.put(videoId, reached);
                if (d.frames < frames) break;
                at = reached;
            }
            if (analyzer == null) throw new IllegalStateException("nothing of it is left");
            analyzer.finish();
            FeatureStore.putRest(videoId, analyzer.snapshot(), from, seconds);
            CrossfadeLog.info(String.format(Locale.US, "analyzed %s from %s on in %.1f s, its start was skipped and never downloaded",
                    label, clock(from), (SystemClock.uptimeMillis() - start) / 1000.0));
            forgetTrouble(videoId);
        } finally {
            packets.release();
        }
    }

    @Nullable
    static String busyReason() {
        if (!running.isEmpty()) return "a song in the queue is analyzed";
        if (preparing) return "a transition is planned";
        if (GaplessTransition.busy()) return "a transition renders or plays";
        return null;
    }

    static boolean needsNoScan(String videoId) {
        return running.containsKey(videoId) || skipped.containsKey(videoId) || FeatureStore.isCurrent(videoId);
    }

    @Nullable
    static String analyzeCached(String videoId, byte[] bytes, String description) throws Exception {
        double declared = headerDurationUs(bytes) / 1e6;
        if (declared <= 0) throw new IllegalStateException("no duration, a live stream");
        if (declared * 1000 > TrackStream.MAX_DURATION_MS) {
            skipped.put(videoId, Boolean.TRUE);
            throw new IllegalStateException(String.format(Locale.US, "%s long, longer than a song", clock(declared)));
        }
        if (!endCached(bytes, declared)) {
            throw new CacheScan.PartlyCached(String.format(Locale.US, "its last %.0f s are not cached of %s",
                    END_CHECK_SECONDS, clock(declared)));
        }
        long start = SystemClock.uptimeMillis();
        Decoded d;
        underway.put(videoId, Boolean.TRUE);
        try {
            d = decode(new Audio(bytes, Double.POSITIVE_INFINITY, description, true), videoId, videoId, null, false);
        } finally {
            if (!running.containsKey(videoId)) {
                underway.remove(videoId);
                states.remove(videoId);
                decodedTo.remove(videoId);
            }
        }
        if (d.abandoned || needsNoScan(videoId)) return null;
        if (d.seconds < declared - 2.0) {
            throw new CacheScan.PartlyCached(String.format(Locale.US, "only %.1f of %.1f s cached", d.seconds, declared));
        }
        FeatureStore.put(videoId, d.features, d.seconds);
        worker.execute(TrackLibrary::prepareIfReady);
        return String.format(Locale.US, "%s, %d Hz x%d, decode+analyze %.1f s (paused %.1f s)", clock(d.seconds),
                d.sampleRate, d.channels, (SystemClock.uptimeMillis() - start - d.paused) / 1000.0, d.paused / 1000.0);
    }

    // by its index, a seek past what the app cached finds no packet
    private static boolean endCached(byte[] bytes, double declared) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(new MemorySource(bytes));
            int track = audioTrack(extractor);
            if (track < 0) return true;
            extractor.selectTrack(track);
            long origin = extractor.getSampleTime();
            if (origin < 0) return true;
            extractor.seekTo(origin + (long) ((declared - END_CHECK_SECONDS) * 1e6), MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            return extractor.getSampleTime() >= 0;
        } finally {
            extractor.release();
        }
    }

    /** audio to decode, whole track or its start */
    private static final class Audio {
        final byte[] bytes;
        final double seconds;
        final String description;
        // analyzed by CacheScan, only while there is room, gives way to anything else
        final boolean background;

        Audio(byte[] bytes, double seconds, String description, boolean background) {
            this.bytes = bytes;
            this.seconds = seconds;
            this.description = description;
            this.background = background;
        }
    }

    private interface Checkpoint {
        void reached(TrackFeatures start, double trackSeconds);
    }

    static final class Decoded {
        TrackFeatures features;
        int sampleRate, channels;
        double seconds;
        boolean complete;
        boolean abandoned;
        long paused;
        long feedNanos;
        long slowestNanos, slowestFeedNanos, slowestWaitNanos;
        int parts = 1;
    }

    private static Decoded decode(Audio audio, String videoId, String label,
                                  @Nullable Checkpoint checkpoint, boolean whole) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(new MemorySource(audio.bytes));
            int track = audioTrack(extractor);
            if (track < 0) throw new IllegalStateException("no audio track");
            MediaFormat input = extractor.getTrackFormat(track);
            if (Double.isInfinite(audio.seconds) && checkpoint == null && SplitDecode.suits(input)) {
                try {
                    return decodeSplit(audio, track, input, videoId, label);
                } catch (InterruptedException e) {
                    throw e;
                } catch (Exception e) {
                    CrossfadeLog.info(String.format(Locale.US, "%s%s: decoding in one pass, not in parts: %s",
                            audio.background ? "cache scan: " : "", label, e));
                }
            }
            extractor.selectTrack(track);
            codec = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME));
            codec.configure(input, null, null, 0);
            codec.start();

            Decoded d = new Decoded();
            final long durationUs = input.containsKey(MediaFormat.KEY_DURATION) ? input.getLong(MediaFormat.KEY_DURATION) : 0;
            final boolean partial = !Double.isInfinite(audio.seconds);
            final long decodeStart = SystemClock.uptimeMillis();
            d.sampleRate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            d.channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            int encoding = AudioFormat.ENCODING_PCM_16BIT;
            FixedRateAnalyzer analyzer = null;
            long frames = 0;
            float[] samples = new float[0];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            long deadline = SystemClock.uptimeMillis() + DECODE_DEADLINE_MS;
            boolean pastStart = false, maySplit = whole && SplitDecode.suits(input);
            while (true) {
                if (maySplit && pastStart && videoId.equals(currentId) && !GaplessTransition.busy()) {
                    // playing now, split from here if that finishes sooner than one pass
                    maySplit = false;
                    long from = SystemClock.uptimeMillis();
                    double length = durationUs / 1e6, done = frames / (double) d.sampleRate;
                    if (splitIsSooner(length, done, (from - decodeStart - d.paused) / 1000.0, splitCost)) {
                        try {
                            Decoded split = decodeSplit(audio, track, input, videoId, label);
                            // not a cost to learn from, part got decoded twice
                            split.paused += from - decodeStart;
                            return split;
                        } catch (InterruptedException e) {
                            throw e;
                        } catch (Exception e) {
                            CrossfadeLog.info(label + ": on in one pass, not in parts: " + e);
                            deadline += SystemClock.uptimeMillis() - from;
                        }
                    }
                }
                if (audio.background) {
                    long paused = CacheScan.pauseForRoom(videoId);
                    deadline += paused;
                    d.paused += paused;
                    if (paused > 0 && (FeatureStore.isCurrent(videoId) || running.containsKey(videoId))) {
                        d.abandoned = true;
                        return d;
                    }
                }
                pace(videoId);
                long waited = giveWay(videoId);
                deadline += waited;
                d.paused += waited;
                if (pastStart) {
                    // on through the rest, never while a transition renders or plays, not for a track the queue moved past
                    long paused = SystemClock.uptimeMillis();
                    while (GaplessTransition.busy()) Thread.sleep(BUSY_POLL_MS);
                    deadline += SystemClock.uptimeMillis() - paused;
                    d.paused += SystemClock.uptimeMillis() - paused;
                    if (!videoId.equals(currentId) && !videoId.equals(nextId) && !videoId.equals(heldIncoming)) {
                        d.abandoned = true;
                        d.seconds = frames / (double) d.sampleRate;
                        return d;
                    }
                }
                if (SystemClock.uptimeMillis() > deadline) throw new IllegalStateException("decode timed out");
                if (partial && analyzer != null && frames >= audio.seconds * d.sampleRate) break;
                // fill every free input buffer so it decodes ahead while this analyzes
                while (!inputDone) {
                    int index = codec.dequeueInputBuffer(0);
                    if (index < 0) break;
                    ByteBuffer buffer = codec.getInputBuffer(index);
                    int size = -1;
                    try {
                        if (buffer != null) size = extractor.readSampleData(buffer, 0);
                    } catch (RuntimeException e) {
                        if (!partial && checkpoint == null) throw e;
                        CrossfadeLog.info(() -> label + ": what was downloaded of it ends here, " + e);
                    }
                    if (size < 0) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inputDone = true;
                    } else {
                        codec.queueInputBuffer(index, 0, size, extractor.getSampleTime(), 0);
                        extractor.advance();
                    }
                }
                int index = codec.dequeueOutputBuffer(info, 10_000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat output = codec.getOutputFormat();
                    d.sampleRate = output.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    d.channels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (output.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        encoding = output.getInteger(MediaFormat.KEY_PCM_ENCODING);
                    }
                    continue;
                }
                if (index < 0) continue;
                if (info.size > 0) {
                    ByteBuffer buffer = codec.getOutputBuffer(index);
                    if (buffer != null) {
                        if (analyzer == null) analyzer = new FixedRateAnalyzer(d.sampleRate, d.channels);
                        int count = info.size / (encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : 2);
                        samples = TailRender.toFloats(buffer, info, encoding, samples);
                        int n = count / d.channels;
                        long feedStart = System.nanoTime();
                        analyzer.feed(samples, 0, n);
                        d.feedNanos += System.nanoTime() - feedStart;
                        frames += n;
                        if (checkpoint != null && !pastStart && frames >= startSeconds(videoId) * d.sampleRate) {
                            pastStart = true;
                            if (durationUs <= 0) throw new IllegalStateException("the start does not say the track's length");
                            checkpoint.reached(analyzer.snapshot(), durationUs / 1e6);
                        }
                        decodedTo.put(videoId, frames / (double) d.sampleRate);
                        progress(audio, videoId, label, durationUs, frames / (double) d.sampleRate, decodeStart,
                                audio.background ? d.paused : 0, 0);
                    }
                }
                codec.releaseOutputBuffer(index, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
            if (analyzer == null || frames == 0) throw new IllegalStateException("no audio decoded");
            analyzer.finish();
            d.features = analyzer.snapshot();
            d.complete = !partial;
            if (partial) {
                if (durationUs <= 0) throw new IllegalStateException("the start does not say the track's length");
                d.seconds = durationUs / 1e6;
            } else {
                d.seconds = frames / (double) d.sampleRate;
            }
            return d;
        } finally {
            TailRender.release(codec);
            extractor.release();
        }
    }

    static boolean splitIsSooner(double length, double done, double took, double cost) {
        return done > 0 && (length - done) * took / done > length * cost;
    }

    private static Decoded decodeSplit(Audio audio, int track, MediaFormat input, String videoId,
                                       String label) throws Exception {
        final long durationUs = input.getLong(MediaFormat.KEY_DURATION);
        final int rate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        final long decodeStart = SystemClock.uptimeMillis();
        return SplitDecode.run(() -> {
            MediaExtractor e = new MediaExtractor();
            try {
                e.setDataSource(new MemorySource(audio.bytes));
                e.selectTrack(track);
                return e;
            } catch (Exception failure) {
                e.release();
                throw failure;
            }
        }, input, new SplitDecode.Hooks() {
            @Override
            public long pause() throws InterruptedException {
                pace(videoId);
                if (audio.background) return CacheScan.pauseParts();
                return giveWay(videoId);
            }

            @Override
            public void decoded(long frames) {
                // all parts together so how much is left, not where
                final double done = frames / (double) rate;
                decodedTo.put(videoId, done);
                progress(audio, videoId, label, durationUs, done, decodeStart, 0, SplitDecode.PARTS);
            }
        });
    }

    /** fetched audio for the extractor, read from memory */
    static final class MemorySource extends MediaDataSource {
        private final byte[] data;

        MemorySource(byte[] data) {
            this.data = data;
        }

        @Override
        public int readAt(long position, byte[] buffer, int offset, int size) {
            if (position >= data.length) return -1;
            int count = (int) Math.min(size, data.length - position);
            System.arraycopy(data, (int) position, buffer, offset, count);
            return count;
        }

        @Override
        public long getSize() {
            return data.length;
        }

        @Override
        public void close() {
        }
    }

    static boolean near(double a, double b) {
        return Math.abs(a - b) <= DURATION_TOLERANCE_SECONDS;
    }

    public static String clock(double seconds) {
        int s = (int) Math.max(0, Math.round(seconds));
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private static void forgetTrouble(String videoId) {
        states.remove(videoId);
        failedAt.remove(videoId);
        failedReadAt.remove(videoId);
        shortAt.remove(videoId);
    }

    private static long giveWay(String videoId) throws InterruptedException {
        if (!yields(videoId)) return 0;
        long from = SystemClock.uptimeMillis();
        while (yields(videoId)) Thread.sleep(BUSY_POLL_MS);
        return SystemClock.uptimeMillis() - from;
    }

    private static void progress(Audio audio, String videoId, String label, long durationUs, double done, long startMs,
                                 long pausedMs, int parts) {
        if (durationUs <= 0 || !CrossfadeLog.enabled()) return;
        int percent = (int) Math.min(100, done * 1e8 / durationUs);
        if (!audio.background) states.put(videoId, "analyzing " + percent + "%");
        CrossfadeLog.progress((audio.background ? "cache scan " : "analyze ") + videoId, audio.background ? 2000 : 1000,
                () -> String.format(Locale.US, "%s %3d%%, %s of %s at %.0fx real time%s",
                        audio.background ? "cache scan: " + videoId : "analyze " + label + ":", percent, clock(done),
                        clock(durationUs / 1e6), done * 1000 / Math.max(1, SystemClock.uptimeMillis() - startMs - pausedMs),
                        parts > 0 ? " in " + parts + " parts"
                                : audio.background ? String.format(Locale.US, ", paused %.1f s", pausedMs / 1000.0) : ""));
    }

    private static String describe(String videoId, @Nullable String title) {
        return CrossfadeLog.song(videoId, title);
    }

    private static String shortTitle(String videoId, @Nullable String title) {
        if (!CrossfadeLog.TITLES || title == null || title.isEmpty()) return videoId;
        return title.length() > 28 ? title.substring(0, 27) + "…" : title;
    }
}
