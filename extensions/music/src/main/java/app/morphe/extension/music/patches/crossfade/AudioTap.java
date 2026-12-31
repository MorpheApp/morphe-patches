/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.media.AudioTimestamp;
import android.media.AudioTrack;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Function;

import app.morphe.extension.music.crossfade.DeckProcessor;
import app.morphe.extension.music.crossfade.plan.DeckAutomation;
import app.morphe.extension.shared.Logger;

/** taps every DefaultAudioSink of the app ahead of its processors, so ahead of sonic */
@SuppressWarnings("unused")
public final class AudioTap {

    // media3 offsets the renderer timeline of a player's first period by this
    private static final long RENDERER_OFFSET_US = 1_000_000_000_000L;
    private static final long DISCONTINUITY_US = 2_000;
    // smaller gaps are timestamp jitter like on a decoder's trimmed first buffer, audio runs on
    private static final long ANALYSIS_GAP_US = 100_000;
    private static final int ENCODING_PCM_16BIT = 2;
    private static final int ENCODING_PCM_FLOAT = 4;
    // so gate and mute never click
    private static final int GATE_RAMP_FRAMES = 128;
    private static volatile long startMuteUntilMs;
    private static volatile boolean startMuteTracks;
    private static final List<Deck> startMuted = new ArrayList<>();
    private static final long START_MUTE_MS = 20_000;
    // held longer than this was forgotten, open rather than stall the player
    private static final long HOLD_LIMIT_MS = 60_000;
    private static final double MAX_DELAY_SECONDS = 2.0;
    private static volatile double outputLatencySeconds = 0.25;
    private static final double OUTPUT_LATENCY_GAIN = 0.5;
    // cue that didnt meet its first buffer by then was for a release that never came
    private static final long CUE_EXPIRY_NS = 3_000_000_000L;

    private static final double OUTPUT_KEPT_SECONDS = 2.0;

    /** what a deck wrote last, frames up to media time endMedia */
    static final class Output {
        final float[] pcm;
        final int frames;
        final double endMedia;

        Output(float[] pcm, int frames, double endMedia) {
            this.pcm = pcm;
            this.frames = frames;
            this.endMedia = endMedia;
        }

        double startMedia(int sampleRate) {
            return endMedia - (double) frames / sampleRate;
        }
    }

    /** after a skip the incoming fades in from its first frame */
    static final class SkipIn {
        final Deck from;
        final int fromEpoch, fromStreams, fromPlaybacks;
        final app.morphe.extension.music.crossfade.plan.Envelope fadeIn;
        final long armedNanos = System.nanoTime();
        volatile long heardAtNanos;
        volatile boolean taken;
        // went on mid song, the song's other version (audio or video) which the app switches to like a skip
        volatile boolean switched;
        final boolean seek;
        volatile boolean cut;
        // skip right after a seek, what the seek's new place still writes isnt the next song
        volatile boolean newStreamOnly;
        private double seconds = Double.NaN;
        private double startedAt;
        private volatile double songSeconds = Double.NaN;
        private volatile double[] hurry;
        private volatile double pace = 1;
        private volatile double[] left;
        private volatile long heldNanos;

        void outgoingLeft(double seconds, long nanos) {
            left = Double.isNaN(seconds) ? null : new double[]{seconds, nanos};
        }

        void outgoingHeld() {
            heldNanos = System.nanoTime();
        }

        void outgoingResumed(long held) {
            double[] l = left;
            if (l != null) left = new double[]{l[0], l[1] + held};
            heldNanos = 0;
        }

        void fitOutgoing(long nanos, double speed) {
            double[] l = left;
            if (l == null || Double.isNaN(seconds)) return;
            long held = heldNanos;
            double leaves = l[0] - ((held != 0 ? held : nanos) - l[1]) / 1e9 * speed;
            if (leaves > 0 && leaves < seconds) pace = seconds / Math.max(leaves, LEAST_FADE_SECONDS);
        }

        double along(double into) {
            double[] h = hurry;
            return h == null || into <= h[0] ? into * pace : h[0] * pace + (into - h[0]) * h[1];
        }

        double when(double along) {
            double[] h = hurry;
            return h == null || along <= h[0] * pace ? along / pace : h[0] + (along - h[0] * pace) / h[1];
        }

        boolean hurried() {
            return hurry != null;
        }

        void hurry(double fade, double song, double into) {
            double fits = GaplessTransition.fitted(fade, song), from = into + HURRY_LEAD_SECONDS, over = fade / pace;
            if (fits >= over || from >= over) return;
            double end = Math.max(fits, from + fits / 2);
            if (end < over) hurry = new double[]{from, (fade - from * pace) / (end - from)};
        }

        app.morphe.extension.music.crossfade.plan.Envelope shape() {
            if (hurry == null && pace == 1) return fadeIn;
            double end = when(fadeIn.endTime());
            app.morphe.extension.music.crossfade.plan.Envelope.Builder b =
                    app.morphe.extension.music.crossfade.plan.Envelope.startingAt(0, fadeIn.valueAt(0));
            for (int i = 1; i <= SHAPE_POINTS; i++) {
                double t = end * i / SHAPE_POINTS;
                b.to(t, fadeIn.valueAt(along(t)), app.morphe.extension.music.crossfade.plan.Shape.LINEAR);
            }
            return b.build();
        }

        SkipIn(Deck from, app.morphe.extension.music.crossfade.plan.Envelope fadeIn) {
            this(from, fadeIn, false);
        }

        SkipIn(Deck from, app.morphe.extension.music.crossfade.plan.Envelope fadeIn, boolean seek) {
            this.seek = seek;
            this.from = from;
            this.fromEpoch = from == null ? 0 : from.trackEpoch;
            this.fromStreams = from == null ? 0 : from.streams;
            this.fromPlaybacks = from == null ? 0 : from.playbacks;
            this.fadeIn = fadeIn;
        }
    }

    private static final double SWITCH_START_SECONDS = 1.0;
    private static final long SKIP_IN_EXPIRY_NS = 60_000_000_000L;
    private static volatile SkipIn skipIn;
    private static volatile SkipIn lastIn;
    private static final double HURRY_LEAD_SECONDS = 0.5;
    private static final int SHAPE_POINTS = 64;
    private static final double LEAST_FADE_SECONDS = 0.25;

    /** track that says how many frames it got since start or flush, -1 when it cant */
    interface FrameCount {
        long framesWritten();

        // in the song's own frames, whatever speed the user plays at
        long songHead();

        boolean songTimestamp(AudioTimestamp timestamp);

        double songSpeed();
    }

    /** extension access to PlaybackParameters */
    public interface ParametersAccess {
        float patch_getSpeed();

        float patch_getPitch();
    }

    private static long headOf(AudioTrack track) {
        return track instanceof FrameCount ? ((FrameCount) track).songHead() : track.getPlaybackHeadPosition() & 0xffffffffL;
    }

    private static boolean timestampOf(AudioTrack track, AudioTimestamp ts) {
        return track instanceof FrameCount ? ((FrameCount) track).songTimestamp(ts) : track.getTimestamp(ts);
    }

    private static double speedOf(AudioTrack track) {
        return track instanceof FrameCount ? ((FrameCount) track).songSpeed() : 1;
    }

    private static final ThreadLocal<Deck> writing = new ThreadLocal<>();

    static SongFeed songFeed() {
        Deck deck = writing.get();
        return deck == null ? null : deck.feed;
    }

    public static final class Deck {
        private static int nextId = 1;

        public final int id;

        // audio thread only
        private int sampleRate, channels, encoding;
        private DeckProcessor processor;
        private long offsetUs = Long.MIN_VALUE;
        private long expectedUs = Long.MIN_VALUE;
        private ByteBuffer lastBuffer;
        private long lastPresentationUs = Long.MIN_VALUE;
        private ByteBuffer copiedFrom, copy;
        private long copiedUs = Long.MIN_VALUE;
        private float[] scratch = new float[0];
        private float gain;

        public volatile DeckAutomation automation = DeckAutomation.IDENTITY;
        public volatile boolean muted;
        public volatile boolean held;
        private volatile long heldSinceMs;
        // audio thread only
        private boolean startChecked;
        private long jumpHeldFromUs = Long.MIN_VALUE;
        // natural end's bridge takes over, output fades out from handOffAt over handOffSeconds and stays silent
        // for this track and up to handOffUntil
        private volatile double handOffAt = Double.NaN;
        private double handOffSeconds, handOffUntil;
        private int handOffEpoch;
        public volatile double gateFromSeconds = Double.NEGATIVE_INFINITY;
        public volatile double inputSeconds = Double.NaN;
        public volatile long lastBufferUptimeMs;
        public volatile boolean configured;
        public volatile int latencyFrames;
        volatile long pendingOffsetUs = Long.MIN_VALUE;
        private volatile long pendingShiftUs = Long.MIN_VALUE;
        private long sinkFrames;
        private volatile AudioTrack countedTrack;
        private long countedHead;
        private volatile float trackVolume = 1f;
        private AudioTrack volumeTrack;
        private volatile int audioSession;
        private volatile int performanceMode = -1;
        WeakReference<Object> sink;

        // a started or seeked player lands some hundred ms off, different each time
        private volatile double cueContent = Double.NaN;
        private volatile long cueAtNanos;
        private volatile double cueSpeed = 1.0;
        public volatile int delayFrames;
        // audio thread only
        private float[] ring = new float[0];
        private int ringPos;
        // set on the audio thread, measured on the controller's
        private volatile boolean cueMeasuring;
        private volatile long cueWriteNanos;
        private volatile double cueFirstContent, cueTarget, cueSetDelay;
        private volatile long cueTargetNanos;
        private volatile double cueMeasureSpeed;
        private AudioTrack cueTrack;
        // media second at frame 0 of the current track, as if the deck played at one speed since
        private volatile double trackContent0 = Double.NaN;
        private final java.util.ArrayDeque<double[]> contentShifts = new java.util.ArrayDeque<>();
        private volatile boolean offSpeed;
        private final SongFeed feed = new SongFeed();
        private float sinkSpeed = 1f, sinkPitch = 1f;
        private volatile int trackEpoch;
        private volatile int streams;
        private SkipIn starting;
        private volatile int playbacks;
        private DeckAutomation skipAutomation;
        private SkipIn skipped;
        private app.morphe.extension.music.crossfade.plan.Envelope seekIn;
        private double seekInFrom;
        private volatile app.morphe.extension.music.crossfade.plan.Envelope joinIn;
        private volatile double joinFrom;
        private volatile DeckAutomation endIncoming;
        private volatile double endIncomingEntry;
        private DeckAutomation endAutomation;
        private volatile double endGate = Double.NEGATIVE_INFINITY;
        private volatile boolean leaves;
        private final Object outputLock = new Object();
        private float[] output = new float[0];
        private int outputPos, outputFilled;
        private double outputEndMedia = Double.NaN;
        // controller thread
        private AudioTrack heardTrack;
        private int heardEpoch = -1;

        Deck() {
            synchronized (Deck.class) {
                id = nextId++;
            }
        }

        public void hold() {
            cueContent = Double.NaN;
            heldSinceMs = android.os.SystemClock.uptimeMillis();
            muted = true;
            held = true;
        }

        public void open() {
            held = false;
            muted = false;
        }

        void join(double at, long atNanos, double speed, app.morphe.extension.music.crossfade.plan.Envelope fadeIn) {
            joinFrom = at;
            joinIn = fadeIn;
            cue(at, atNanos, speed);
            open();
        }

        // next stream's first buffer takes these lanes, silent before entry
        // only from its start, one starting elsewhere plays unshaped
        void endIncoming(DeckAutomation lanes, double entry) {
            endIncomingEntry = entry;
            endIncoming = lanes;
        }

        void handOff(double at, double seconds, double until) {
            handOffEpoch = trackEpoch;
            handOffSeconds = seconds;
            handOffUntil = until;
            handOffAt = at;
        }

        void cancelHandOff() {
            handOffAt = Double.NaN;
        }

        double writtenTo() {
            synchronized (outputLock) {
                return outputEndMedia;
            }
        }

        // NaN when the deck no longer holds it, the sink still holds what it took and the track didnt, up to a sec
        double mediaAtSinkFrame(long frame) {
            synchronized (outputLock) {
                long ahead = sinkFrames - frame;
                if (Double.isNaN(outputEndMedia) || ahead < 0 || ahead > sampleRate || ahead > outputFilled) {
                    return Double.NaN;
                }
                return outputEndMedia - (double) ahead / sampleRate;
            }
        }

        AudioTrack sinkTrack() {
            Object s = sink == null ? null : sink.get();
            return s == null ? null : tracks.apply(s);
        }

        private double gate() {
            return Math.max(gateFromSeconds, endGate);
        }

        private void dropEndIncoming() {
            if (endAutomation != null && automation == endAutomation) automation = DeckAutomation.IDENTITY;
            endAutomation = null;
            endGate = Double.NEGATIVE_INFINITY;
        }

        void leaveTransition() {
            leaves = true;
        }

        private void leaveLanes(double at) {
            DeckAutomation from = automation;
            if (from != endAutomation && from != skipAutomation || from == DeckAutomation.IDENTITY) return;
            dropEndIncoming();
            skipped = null;
            automation = skipAutomation = DeckAutomation.builder()
                    .master(leave(from.master, at)).low(leave(from.low, at)).mid(leave(from.mid, at))
                    .high(leave(from.high, at)).transients(leave(from.transients, at))
                    .sustain(leave(from.sustain, at)).lead(leave(from.lead, at))
                    .vocals(from.vocals == null ? null : leave(from.vocals, at))
                    .highPass(leave(from.highPass, at)).build();
        }

        double entry() {
            return Math.max(0, endGate);
        }

        public void cue(double content, long atNanos, double speed) {
            cueSpeed = speed;
            cueAtNanos = atNanos;
            cueMeasuring = false;
            cueContent = content;
        }

        private void checkCue(double bufferOutStart, int frames) {
            if (cueTrack == null) {
                cueTrack = sinkTrack();
                if (cueTrack == null) return;
            }
            AudioTrack track = cueTrack;
            if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) return;
            // track is new since the cue's buffer, its frame 0 is that buffer's first
            long placed = track instanceof VirtualTrack ? ((VirtualTrack) track).heardAtNanos(0) : 0;
            long firstNanos;
            if (placed != 0) {
                firstNanos = placed;
            } else {
                AudioTimestamp ts = new AudioTimestamp();
                int rate = track.getSampleRate();
                if (rate <= 0 || !timestampOf(track, ts) || ts.framePosition < rate / 50) return;
                firstNanos = ts.nanoTime - Math.round(ts.framePosition * 1e9 / (rate * speedOf(track)));
            }
            cueMeasuring = false;
            cueTrack = null;
            double writeToOutput = (firstNanos - cueWriteNanos) / 1e9;
            if (writeToOutput < 0 || writeToOutput > 1.0) {
                CrossfadeLog.info(() -> "AudioTap: deck " + id + " cue timestamp off, " + Math.round(writeToOutput * 1000) + " ms");
                return;
            }
            outputLatencySeconds += OUTPUT_LATENCY_GAIN * (writeToOutput - outputLatencySeconds);
            // from frame 0 on, with any gap the decoder left since
            double error = trackContent0 - cueTarget + (cueTargetNanos - firstNanos) / 1e9 * cueMeasureSpeed;
            // ahead by the error so delay that much more from this buffer on
            double set = cueSetDelay + error;
            boolean silent = bufferOutStart - error + (double) frames / sampleRate < gate() - 0.02;
            boolean corrected = silent && set >= 0 && set <= MAX_DELAY_SECONDS;
            if (corrected) {
                int ringFrames = (int) Math.ceil(MAX_DELAY_SECONDS * sampleRate) + 1;
                if (ring.length < ringFrames * channels) {
                    ring = new float[ringFrames * channels];
                    ringPos = 0;
                }
                delayFrames = (int) Math.round(set * sampleRate);
                trackContent0 -= error;
            }
            CrossfadeLog.info(() -> String.format(java.util.Locale.US, "AudioTap: deck %d cue %.0f ms off%s, %s", id,
                    error * 1000, placed != 0 ? " (placed by the mixer)" : "",
                    corrected ? "delay now " + Math.round(set * 1000) + " ms" : "too late to correct"));
        }

        public double heardByOutput() {
            if (Double.isNaN(trackContent0)) return Double.NaN;
            int epoch = trackEpoch;
            AudioTrack track = heardTrack;
            if (track == null || epoch != heardEpoch || track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                track = sinkTrack();
                heardTrack = track;
                heardEpoch = epoch;
            }
            if (track == null || track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) return Double.NaN;
            return heardOn(track);
        }

        double heardDraining() {
            AudioTrack track = sinkTrack();
            if (!(track instanceof FrameCount) || track.getPlayState() != AudioTrack.PLAYSTATE_STOPPED) return Double.NaN;
            return heardOn(track);
        }

        private double heardOn(AudioTrack track) {
            int rate = track.getSampleRate();
            AudioTimestamp ts = new AudioTimestamp();
            if (rate <= 0 || !timestampOf(track, ts) || ts.framePosition <= 0) return Double.NaN;
            double frames = ts.framePosition + (System.nanoTime() - ts.nanoTime) * rate / 1e9 * speedOf(track);
            return contentAt(frames, rate);
        }

        public double heardByHead() {
            AudioTrack track = sinkTrack();
            if (track == null) return Double.NaN;
            int rate = track.getSampleRate();
            long head = headOf(track);
            return rate <= 0 ? Double.NaN : contentAt(head, rate);
        }

        public int audioSession() {
            AudioTrack track = sinkTrack();
            return track != null ? track.getAudioSessionId() : audioSession;
        }

        public int performanceMode() {
            AudioTrack track = sinkTrack();
            return track != null ? track.getPerformanceMode() : performanceMode;
        }

        public float outputVolume() {
            return trackVolume;
        }

        private void taken(SkipIn k) {
            k.taken = true;
            lastIn = k;
            starting = k;
            checkStarted();
        }

        private void checkStarted() {
            SkipIn k = starting;
            if (k == null || !heardOnceTaken(outputState())) return;
            starting = null;
            k.heardAtNanos = System.nanoTime() + Math.round(outputLatencySeconds * 1e9);
        }

        public int outputState() {
            AudioTrack track = sinkTrack();
            return track == null ? -1 : track.getPlayState();
        }

        int epoch() {
            return trackEpoch;
        }

        int streamCount() {
            return streams;
        }

        public int sampleRate() {
            return sampleRate;
        }

        public int channels() {
            return channels;
        }

        public double latencySeconds() {
            return sampleRate > 0 ? (double) (latencyFrames + delayFrames) / sampleRate : 0.0;
        }

        private void configure(int sampleRate, int channels, int encoding) {
            boolean same = processor != null && sampleRate == this.sampleRate && channels == this.channels;
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.encoding = encoding;
            configured = encoding == ENCODING_PCM_16BIT || encoding == ENCODING_PCM_FLOAT;
            if (!configured) {
                CrossfadeLog.info(() -> "AudioTap: deck " + id + " encoding " + encoding + " not supported, bypassed");
                return;
            }
            if (same) return;
            processor = DeckProcessor.forSettings(sampleRate, channels, Engine.settings());
            processor.setAutomation(automation);
            latencyFrames = processor.latencyFrames();
            offsetUs = Long.MIN_VALUE;
            expectedUs = Long.MIN_VALUE;
            startChecked = false;
            CrossfadeLog.info(() -> "AudioTap: deck " + id + " " + sampleRate + " Hz x" + channels
                    + " enc=" + encoding + " latency=" + latencyFrames + " frames");
        }

        // true refuses the buffer
        private boolean handle(ByteBuffer buffer, long presentationUs) {
            if (!configured || processor == null) return false;
            countSinkFrames();
            // sink calls again with the same buffer till it took all of it
            if (buffer == lastBuffer && presentationUs == lastPresentationUs) return false;

            int bytesPerSample = encoding == ENCODING_PCM_FLOAT ? 4 : 2;
            int frames = buffer.remaining() / (bytesPerSample * channels);
            if (frames <= 0) return false;
            syncCount();

            long shift = pendingShiftUs;
            if (shift != Long.MIN_VALUE) {
                pendingShiftUs = Long.MIN_VALUE;
                if (offsetUs != Long.MIN_VALUE) pendingOffsetUs = offsetUs + shift;
            }
            long pending = pendingOffsetUs;
            // new stream offset counts the outgoing at the length the app timeline still gives it past the clip
            // so its first buffers come before that offset, right where the player ended it
            long clip = GaplessTransition.clippedAtMs;
            if (pending != Long.MIN_VALUE && presentationUs < pending - DISCONTINUITY_US
                    && clip >= 0 && offsetUs != Long.MIN_VALUE
                    && presentationUs - offsetUs >= clip * 1000 - DISCONTINUITY_US) {
                long early = pending - presentationUs;
                CrossfadeLog.info(() -> String.format(java.util.Locale.US,
                        "AudioTap: deck %d new stream at the clip, %.3f s before its offset: counted from here", id, early / 1e6));
                pending = presentationUs;
            }
            if (pending != Long.MIN_VALUE && presentationUs >= pending - DISCONTINUITY_US) {
                pendingOffsetUs = Long.MIN_VALUE;
                if (offsetUs != Long.MIN_VALUE && pending != offsetUs) {
                    nextStream();
                    expectedUs = Long.MIN_VALUE;
                    startChecked = false;
                }
                offsetUs = pending;
            }
            if (offsetUs == Long.MIN_VALUE) {
                offsetUs = presentationUs >= RENDERER_OFFSET_US
                        ? presentationUs - presentationUs % RENDERER_OFFSET_US : 0;
            }
            long mediaUs = presentationUs - offsetUs;
            if (mediaUs < -DISCONTINUITY_US) {
                // later period of the same player, offset unknown
                offsetUs = presentationUs;
                mediaUs = 0;
            }
            long now = android.os.SystemClock.uptimeMillis();
            if (!startChecked && expectedUs == Long.MIN_VALUE) {
                startChecked = true;
                if (now < startMuteUntilMs) {
                    hold();
                    synchronized (startMuted) {
                        startMuted.add(this);
                    }
                }
            } else if (!held && startMuteTracks && now < startMuteUntilMs && expectedUs != Long.MIN_VALUE
                    && mediaUs < 1_000_000 && expectedUs - mediaUs >= ANALYSIS_GAP_US && jumpHeldFromUs != expectedUs) {
                jumpHeldFromUs = expectedUs;
                hold();
                synchronized (startMuted) {
                    startMuted.add(this);
                }
            }
            if (held && now - heldSinceMs > HOLD_LIMIT_MS) {
                CrossfadeLog.info(() -> "AudioTap: deck " + id + " held too long, opened");
                open();
            }
            if (held) {
                inputSeconds = mediaUs / 1e6;
                lastBufferUptimeMs = now;
                return true;
            }
            lastBuffer = buffer;
            lastPresentationUs = presentationUs;
            if (expectedUs == Long.MIN_VALUE || Math.abs(mediaUs - expectedUs) > DISCONTINUITY_US) {
                final long jumpTo = mediaUs;
                final long from = expectedUs;
                // held jump is taken, a later track ending at the same point
                jumpHeldFromUs = Long.MIN_VALUE;
                processor.setPositionSeconds(mediaUs / 1e6);
                CrossfadeLog.info(() -> "AudioTap: deck " + id + " at " + jumpTo / 1000 + " ms (was "
                        + (from == Long.MIN_VALUE ? "start" : from / 1000 + " ms") + ")");
                if (from == Long.MIN_VALUE || Math.abs(mediaUs - from) >= ANALYSIS_GAP_US) {
                    if (skipAutomation != null && automation == skipAutomation) automation = DeckAutomation.IDENTITY;
                    skipAutomation = null;
                    seekIn = null;
                    dropEndIncoming();
                    synchronized (outputLock) {
                        outputFilled = 0;
                    }
                    delayFrames = 0;
                    java.util.Arrays.fill(ring, 0f);
                    long before = from == Long.MIN_VALUE ? sinkFrames : 0;
                    boolean unknown = offSpeed && before > 0;
                    offSpeed = unknown;
                    startContent(unknown ? Double.NaN : mediaUs / 1e6 - (double) (before + latencyFrames) / sampleRate);
                    trackEpoch++;
                    SkipLookahead.wake();
                } else {
                    // frames go on without the gap, the media in them jumps by it
                    trackContent0 += (mediaUs - from) / 1e6;
                }
            }
            DeckAutomation lanes = endIncoming;
            if (lanes != null) {
                endIncoming = null;
                double at = mediaUs / 1e6;
                if (at < 1.0) {
                    automation = endAutomation = lanes;
                    double entry = endIncomingEntry;
                    endGate = entry > 0 ? entry : Double.NEGATIVE_INFINITY;
                    CrossfadeLog.info(() -> String.format(java.util.Locale.US,
                            "AudioTap: deck %d plays the plan's incoming from %.2f s, enters at %.2f s", id, at, entry));
                } else {
                    CrossfadeLog.info(() -> String.format(java.util.Locale.US,
                            "AudioTap: deck %d starts at %.2f s, not its start: the plan's incoming lanes are not taken", id, at));
                }
            }
            app.morphe.extension.music.crossfade.plan.Envelope join = joinIn;
            if (join != null) {
                joinIn = null;
                seekIn = join;
                // silent up to there so where its frames land can still be fixed
                seekInFrom = endGate = joinFrom;
            }
            double cued = cueContent;
            if (!Double.isNaN(cued)) {
                cueContent = Double.NaN;
                applyCue(cued, mediaUs);
            } else if (cueMeasuring) {
                checkCue(mediaUs / 1e6 - (double) (latencyFrames + delayFrames) / sampleRate, frames);
            }

            int samples = frames * channels;
            if (scratch.length < samples) scratch = new float[samples];
            float[] pcm = scratch;
            ByteBuffer in = buffer.duplicate().order(ByteOrder.nativeOrder());
            int base = in.position();
            if (encoding == ENCODING_PCM_FLOAT) {
                for (int i = 0; i < samples; i++) pcm[i] = in.getFloat(base + i * 4);
            } else {
                for (int i = 0; i < samples; i++) pcm[i] = in.getShort(base + i * 2) / 32768f;
            }

            SkipIn k = skipIn;
            if (k != null && (k.cut || k.from != this || streams != k.fromStreams
                    || (k.newStreamOnly ? playbacks != k.fromPlaybacks : trackEpoch != k.fromEpoch))) {
                skipIn = null;
                double at = mediaUs / 1e6;
                if (k.seek) {
                    seekIn = k.fadeIn;
                    seekInFrom = at;
                    taken(k);
                    CrossfadeLog.info(() -> String.format(java.util.Locale.US,
                            "AudioTap: deck %d: the seek fades in from %.2f s", id, at));
                } else if (System.nanoTime() - k.armedNanos < SKIP_IN_EXPIRY_NS && at >= SWITCH_START_SECONDS) {
                    k.switched = true;
                    taken(k);
                    CrossfadeLog.info(() -> String.format(java.util.Locale.US,
                            "AudioTap: deck %d: the skip's incoming goes on from %.2f s, a switch between song and video, not faded",
                            id, at));
                } else if (System.nanoTime() - k.armedNanos < SKIP_IN_EXPIRY_NS) {
                    k.fitOutgoing(System.nanoTime() + Math.round(outputLatencySeconds * 1e9), SingleOutput.speed());
                    automation = skipAutomation = DeckAutomation.builder()
                            .master(k.shape().shifted(at))
                            .build();
                    k.startedAt = at;
                    skipped = k;
                    taken(k);
                    CrossfadeLog.info(() -> String.format(java.util.Locale.US,
                            "AudioTap: deck %d: the skip's incoming fades in from %.2f s%s", id, at, k.pace == 1 ? ""
                                    : String.format(java.util.Locale.US, " over %.2f s, all the outgoing has left", k.when(k.seconds))));
                }
            }
            SkipIn s = skipped;
            if (s != null && !Double.isNaN(s.songSeconds)) {
                skipped = null;
                if (skipAutomation != null && automation == skipAutomation) {
                    s.hurry(s.seconds, s.songSeconds, mediaUs / 1e6 - s.startedAt);
                    if (s.hurried()) {
                        automation = skipAutomation = DeckAutomation.builder().master(s.shape().shifted(s.startedAt)).build();
                        CrossfadeLog.info(() -> String.format(java.util.Locale.US,
                                "AudioTap: deck %d: a song of %.1f s, faded in by %.1f s, not %.1f s", id, s.songSeconds,
                                s.when(s.seconds), s.seconds));
                    }
                }
            }
            if (leaves) {
                leaves = false;
                leaveLanes(mediaUs / 1e6);
            }
            DeckAutomation a = automation;
            if (a != processor.automation()) {
                processor.setAutomation(a);
                if (muted || gain == 0f) processor.setPositionSeconds(mediaUs / 1e6);
            }
            processor.process(pcm, 0, frames);
            if (delayFrames > 0) delay(pcm, frames);

            // gate and mute act on the output, which trails the input by the processor latency
            double outStart = (mediaUs / 1e6) - (double) (latencyFrames + delayFrames) / sampleRate;
            double gateFrom = gate();
            boolean mute = muted;
            float g = gain;
            float step = 1f / GATE_RAMP_FRAMES;
            for (int f = 0; f < frames; f++) {
                float target = mute || outStart + (double) f / sampleRate < gateFrom ? 0f : 1f;
                if (g != target) g = target > g ? Math.min(target, g + step) : Math.max(target, g - step);
                if (g != 1f) {
                    for (int c = 0; c < channels; c++) pcm[f * channels + c] *= g;
                }
            }
            gain = g;
            app.morphe.extension.music.crossfade.plan.Envelope si = seekIn;
            if (si != null) {
                double into = outStart - seekInFrom;
                for (int f = 0; f < frames; f++) {
                    double t = into + (double) f / sampleRate;
                    float in1 = t < 0 ? 0f : (float) si.valueAt(t);
                    for (int c = 0; c < channels; c++) pcm[f * channels + c] *= in1;
                }
                if (into + (double) frames / sampleRate >= si.endTime()) seekIn = null;
            }
            double ho = handOffAt;
            if (!Double.isNaN(ho)) {
                if (trackEpoch != handOffEpoch || outStart > handOffUntil) {
                    handOffAt = Double.NaN;
                    final boolean past = trackEpoch == handOffEpoch;
                    CrossfadeLog.info(() -> "AudioTap: deck " + id + " plays on, "
                            + (past ? "past the bridge's end" : "a jump ended the bridge's hand off"));
                } else if (outStart + (double) frames / sampleRate > ho) {
                    double span = handOffSeconds;
                    for (int f = 0; f < frames; f++) {
                        double t = outStart + (double) f / sampleRate - ho;
                        if (t <= 0) continue;
                        float down = t >= span ? 0f : (float) (1.0 - t / span);
                        for (int c = 0; c < channels; c++) pcm[f * channels + c] *= down;
                    }
                }
            }
            keepOutput(pcm, frames, outStart);
            feedSong(pcm, frames);

            if (encoding == ENCODING_PCM_FLOAT) {
                for (int i = 0; i < samples; i++) in.putFloat(base + i * 4, pcm[i]);
            } else {
                for (int i = 0; i < samples; i++) {
                    float v = pcm[i] * 32768f;
                    in.putShort(base + i * 2, (short) Math.max(-32768f, Math.min(32767f, v)));
                }
            }

            expectedUs = mediaUs + Math.round(frames * 1e6 / sampleRate);
            sinkFrames += frames;
            inputSeconds = expectedUs / 1e6;
            lastBufferUptimeMs = now;
            return false;
        }

        private void feedSong(float[] pcm, int frames) {
            if (SingleOutput.failed()) return;
            // before its first buffer the sink has no track, the one that comes is a stream's
            AudioTrack track = countedTrack;
            if (track != null && !(track instanceof VirtualTrack)) {
                feed.clear();
                return;
            }
            float speed = sinkSpeed, pitch = sinkPitch;
            boolean normal = Math.abs(speed - 1f) <= 1e-4f && Math.abs(pitch - 1f) <= 1e-4f;
            if (normal && (track == null || !((VirtualTrack) track).playsOwnSpeed())) return;
            feed.add(pcm, frames, channels, normal ? 1f : speed, normal ? 1f : pitch);
        }

        private void keepOutput(float[] pcm, int frames, double outStart) {
            synchronized (outputLock) {
                int capacity = (int) (OUTPUT_KEPT_SECONDS * sampleRate);
                if (output.length != capacity * channels) {
                    output = new float[capacity * channels];
                    outputPos = 0;
                    outputFilled = 0;
                }
                int from = Math.max(0, frames - capacity);
                for (int f = from; f < frames; f++) {
                    System.arraycopy(pcm, f * channels, output, outputPos * channels, channels);
                    outputPos = outputPos + 1 == capacity ? 0 : outputPos + 1;
                }
                outputFilled = Math.min(capacity, outputFilled + frames - from);
                outputEndMedia = outStart + (double) frames / sampleRate;
            }
        }

        Output lastOutput() {
            synchronized (outputLock) {
                if (outputFilled == 0 || channels == 0) return null;
                int capacity = output.length / channels;
                float[] copy = new float[outputFilled * channels];
                int start = (outputPos - outputFilled + capacity) % capacity;
                int first = Math.min(outputFilled, capacity - start);
                System.arraycopy(output, start * channels, copy, 0, first * channels);
                System.arraycopy(output, 0, copy, first * channels, (outputFilled - first) * channels);
                return new Output(copy, outputFilled, outputEndMedia);
            }
        }

        private void countSinkFrames() {
            AudioTrack track = countedTrack;
            // looked up again only once it stops playing, a flush or new track
            if (track == null || track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                track = sinkTrack();
            }
            long head = track == null ? 0 : headOf(track);
            if (countedTrack != null && (track != countedTrack || head < countedHead)) {
                sinkFrames = 0;
                // whatever the track before didnt take went with it
                feed.clear();
            }
            if (track != null && track != countedTrack) {
                audioSession = track.getAudioSessionId();
                performanceMode = track.getPerformanceMode();
            }
            countedTrack = track;
            countedHead = head;
        }

        private void startContent(double content0) {
            synchronized (contentShifts) {
                contentShifts.clear();
                trackContent0 = content0;
            }
        }

        private double contentAt(double frames, int rate) {
            synchronized (contentShifts) {
                double content0 = trackContent0;
                for (double[] shift : contentShifts) {
                    if (shift[0] > frames) content0 -= shift[1];
                }
                return content0 + frames / rate;
            }
        }

        private void syncCount() {
            if (offSpeed) trackContent0 = Double.NaN;
            if (!(countedTrack instanceof FrameCount)) return;
            long has = ((FrameCount) countedTrack).framesWritten();
            if (has < 0 || has == sinkFrames) return;
            double shift = (double) (sinkFrames - has) / sampleRate;
            synchronized (contentShifts) {
                double[] first;
                while ((first = contentShifts.peekFirst()) != null && first[0] <= countedHead) contentShifts.pollFirst();
                contentShifts.addLast(new double[]{has, shift});
                trackContent0 += shift;
            }
            sinkFrames = has;
        }

        void playedOffSpeed() {
            // no track like for a moment at every seek, nothing played yet
            AudioTrack track = countedTrack;
            if (track != null && !(track instanceof FrameCount)) offSpeed = true;
        }

        private String hex(Object o) {
            return o == null ? "none" : Integer.toHexString(System.identityHashCode(o));
        }

        private int setVolume(AudioTrack track, float volume) {
            volumeTrack = track;
            trackVolume = volume;
            CrossfadeLog.info(() -> String.format(java.util.Locale.US, "AudioTap: deck %d volume %.3f", id, volume));
            return track.setVolume(volume);
        }

        // player went on into a new track inside the current stream, shiftUs into it, no new stream offset
        public void continueAsNewTrack(long shiftUs) {
            pendingShiftUs = shiftUs;
        }

        private void nextStream() {
            streams++;
            seekIn = null;
            if (skipAutomation != null && automation == skipAutomation) automation = DeckAutomation.IDENTITY;
            skipAutomation = null;
            dropEndIncoming();
        }

        private void applyCue(double content, long mediaUs) {
            long now = System.nanoTime();
            if (now - cueAtNanos > CUE_EXPIRY_NS) return;
            double speed = cueSpeed;
            double first = mediaUs / 1e6 - (double) latencyFrames / sampleRate;
            long firstOut = now + Math.round(outputLatencySeconds * 1e9);
            // heard at firstOut undelayed, so content to hear then is the cued one minus the time between
            double delay = first - content + (cueAtNanos - firstOut) / 1e9 * speed;
            double set = Math.max(0.0, Math.min(MAX_DELAY_SECONDS, delay));
            int ringFrames = (int) Math.ceil(MAX_DELAY_SECONDS * sampleRate) + 1;
            if (set > 0 && ring.length < ringFrames * channels) ring = new float[ringFrames * channels];
            java.util.Arrays.fill(ring, 0f);
            ringPos = 0;
            delayFrames = (int) Math.round(set * sampleRate);
            cueWriteNanos = now;
            cueFirstContent = first - (double) delayFrames / sampleRate;
            startContent(cueFirstContent);
            cueTarget = content;
            cueTargetNanos = cueAtNanos;
            cueMeasureSpeed = speed;
            cueSetDelay = (double) delayFrames / sampleRate;
            cueTrack = null;
            cueMeasuring = true;
        }

        private void delay(float[] pcm, int frames) {
            int ringFrames = ring.length / channels;
            int d = Math.min(delayFrames, ringFrames - 1);
            for (int f = 0; f < frames; f++) {
                int write = ringPos;
                int read = write - d;
                if (read < 0) read += ringFrames;
                for (int c = 0; c < channels; c++) {
                    float v = pcm[f * channels + c];
                    pcm[f * channels + c] = ring[read * channels + c];
                    ring[write * channels + c] = v;
                }
                ringPos = write + 1 == ringFrames ? 0 : write + 1;
            }
        }
    }

    @Nullable
    @SuppressWarnings("SameReturnValue")
    public static AudioTrack trackOf(Object sink) {
        return null; // Modified during patching.
    }

    // other than trackOf only in tests, whose sinks arent the app's
    static Function<Object, AudioTrack> tracks = AudioTap::trackOf;

    // so a cut short transition doesnt click
    private static final double LEAVE_SECONDS = 0.06;

    private static final Map<Object, Deck> decks = new WeakHashMap<>();

    private AudioTap() {
    }

    static app.morphe.extension.music.crossfade.plan.Envelope leave(app.morphe.extension.music.crossfade.plan.Envelope lane, double at) {
        return app.morphe.extension.music.crossfade.plan.Envelope.startingAt(at, lane.valueAt(at))
                .to(at + LEAVE_SECONDS, 1.0, app.morphe.extension.music.crossfade.plan.Shape.LINEAR).build();
    }

    public static void muteNewStreams() {
        startMuteTracks = false;
        startMuteUntilMs = android.os.SystemClock.uptimeMillis() + START_MUTE_MS;
    }

    public static void muteNewTracks(long moreMs) {
        muteNewStreams();
        startMuteUntilMs += moreMs;
        startMuteTracks = true;
    }

    static Deck heldIncoming() {
        synchronized (startMuted) {
            for (int i = startMuted.size() - 1; i >= 0; i--) {
                Deck d = startMuted.get(i);
                if (d.held) return d;
            }
        }
        return null;
    }

    public static void endStartMute(Deck keep) {
        startMuteUntilMs = 0;
        startMuteTracks = false;
        synchronized (startMuted) {
            for (Deck d : startMuted) if (d != keep) d.open();
            startMuted.clear();
        }
    }

    static String decksNow() {
        StringBuilder b = new StringBuilder();
        long now = android.os.SystemClock.uptimeMillis();
        synchronized (decks) {
            for (Deck d : decks.values()) {
                b.append(" [").append(d.id).append(" cfg=").append(d.configured).append(' ').append(d.sampleRate).append(" Hz x").append(d.channels)
                        .append(" held=").append(d.held).append(" state=").append(d.outputState())
                        .append(" in=").append(d.inputSeconds).append(" age=").append(now - d.lastBufferUptimeMs).append("]");
            }
        }
        return b.toString();
    }

    public static Deck latestDeck() {
        synchronized (decks) {
            Deck best = null;
            for (Deck d : decks.values()) {
                if (d.configured && (best == null || d.lastBufferUptimeMs > best.lastBufferUptimeMs)) best = d;
            }
            return best;
        }
    }

    public static Deck playingDeck() {
        synchronized (decks) {
            Deck best = null;
            for (Deck d : decks.values()) {
                if (!d.configured || d.held || d.outputState() != AudioTrack.PLAYSTATE_PLAYING) continue;
                if (best == null || d.lastBufferUptimeMs > best.lastBufferUptimeMs) best = d;
            }
            return best;
        }
    }

    static SkipIn fadeInNext(double fadeSeconds, app.morphe.extension.music.crossfade.plan.Envelope fadeIn) {
        return fadeInNext(fadeSeconds, fadeIn, false);
    }

    static SkipIn fadeInNext(double fadeSeconds, app.morphe.extension.music.crossfade.plan.Envelope fadeIn,
                             boolean newStreamOnly) {
        SkipIn k = new SkipIn(latestDeck(), fadeIn);
        k.newStreamOnly = newStreamOnly;
        k.seconds = fadeSeconds;
        skipIn = k;
        return k;
    }

    static void fitFadeIn(long sinceNanos, double songSeconds) {
        SkipIn k = lastIn;
        if (k == null || k.armedNanos > sinceNanos) return;
        lastIn = null;
        k.songSeconds = songSeconds;
    }

    static SkipIn fadeInSeek(double fadeSeconds, app.morphe.extension.music.crossfade.plan.Envelope fadeIn, boolean cut) {
        SkipIn k = new SkipIn(latestDeck(), fadeIn, true);
        k.cut = cut;
        skipIn = k;
        return k;
    }

    static boolean heardOnceTaken(int state) {
        return state == AudioTrack.PLAYSTATE_PLAYING;
    }

    static double outputLatency() {
        return outputLatencySeconds;
    }

    static void cancelFadeIn(SkipIn k) {
        if (skipIn == k) skipIn = null;
    }

    static void restoreFadeIn(SkipIn k) {
        if (!k.taken) skipIn = k;
    }

    public static void onSinkCreated(Object sink) {
        if (!Engine.ENABLED) return;
        try {
            Deck deck = new Deck();
            deck.sink = new WeakReference<>(sink);
            synchronized (decks) {
                decks.put(sink, deck);
            }
        } catch (Throwable t) {
            Logger.printException(() -> "AudioTap: sink not tapped", t);
        }
    }

    /** Injection point. */
    public static void onSinkConfigure(Object sink, Object format, int pcmEncoding) {
        Deck deck = deckOf(sink);
        if (deck == null) return;
        try {
            String text = String.valueOf(format);
            int open = text.lastIndexOf('[');
            String[] parts = text.substring(open + 1, text.lastIndexOf(']')).split(",\\s*");
            int channels = Integer.parseInt(parts[0].trim());
            int sampleRate = -1;
            for (int i = 1; i < parts.length && sampleRate < 0; i++) {
                int v = Integer.parseInt(parts[i].trim());
                if (v >= 8000) sampleRate = v;
            }
            if (channels <= 0 || sampleRate <= 0) throw new IllegalArgumentException("no channels or sample rate");
            deck.configure(sampleRate, channels, pcmEncoding);
        } catch (Throwable e) {
            deck.configured = false;
            CrossfadeLog.info(() -> "AudioTap: unreadable format " + format + ": " + e);
        }
    }

    /** Injection point. */
    public static int onTrackVolume(AudioTrack track, float volume) {
        Deck deck = deckOfTrack(track);
        if (deck == null || !deck.configured) return track.setVolume(volume);
        try {
            return deck.setVolume(track, volume);
        } catch (Throwable e) {
            Logger.printException(() -> "AudioTap: deck " + deck.id + " volume failed", e);
            return track.setVolume(volume);
        }
    }

    public static void onSinkStreamOffset(Object sink, long offsetUs) {
        Deck deck = deckOf(sink);
        if (deck == null) return;
        deck.pendingOffsetUs = offsetUs;
        deck.playbacks++;
    }

    public static ByteBuffer writable(Object sink, ByteBuffer buffer, long presentationTimeUs) {
        if (buffer == null) return null;
        Deck deck = deckOf(sink);
        if (deck == null) return buffer;
        if (buffer == deck.copiedFrom && presentationTimeUs == deck.copiedUs) return deck.copy;
        if (!buffer.isReadOnly() || !deck.configured) return buffer;
        try {
            int size = buffer.remaining();
            ByteBuffer c = deck.copy;
            if (c == null) CrossfadeLog.info(() -> "AudioTap: deck " + deck.id + " gets read-only buffers, it plays writable copies");
            if (c == null || c.capacity() < size) c = ByteBuffer.allocateDirect(Math.max(size, 16_384));
            c.clear();
            c.order(buffer.order());
            c.put(buffer.duplicate());
            c.flip();
            deck.copy = c;
            deck.copiedFrom = buffer;
            deck.copiedUs = presentationTimeUs;
            return c;
        } catch (Throwable e) {
            deck.copiedFrom = null;
            Logger.printException(() -> "AudioTap: deck " + deck.id + " buffer not copied", e);
            return buffer;
        }
    }

    public static void onSinkParameters(Object sink, Object parameters) {
        Deck deck = deckOf(sink);
        if (deck == null || !(parameters instanceof ParametersAccess)) return;
        ParametersAccess p = (ParametersAccess) parameters;
        deck.sinkSpeed = p.patch_getSpeed();
        deck.sinkPitch = p.patch_getPitch();
    }

    public static boolean onHandleBuffer(Object sink, ByteBuffer buffer, long presentationTimeUs) {
        Deck deck = deckOf(sink);
        if (deck == null) return false;
        try {
            deck.checkStarted();
            writing.set(deck);
            return deck.handle(buffer, presentationTimeUs);
        } catch (Throwable e) {
            // an error here would end playback, the deck plays untouched from now on instead
            deck.configured = false;
            Logger.printException(() -> "AudioTap: deck " + deck.id + " failed, bypassed", e);
            return false;
        }
    }

    // the sink's own method has no register left for itself
    private static Deck deckOfTrack(AudioTrack track) {
        synchronized (decks) {
            for (Deck d : decks.values()) {
                if (d.volumeTrack == track) return d;
            }
            for (java.util.Map.Entry<Object, Deck> e : decks.entrySet()) {
                if (e.getKey() != null && tracks.apply(e.getKey()) == track) return e.getValue();
            }
        }
        return null;
    }

    private static Deck deckOf(Object sink) {
        synchronized (decks) {
            return decks.get(sink);
        }
    }
}
