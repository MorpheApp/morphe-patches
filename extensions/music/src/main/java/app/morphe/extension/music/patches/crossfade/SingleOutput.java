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
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.patches.AdaptiveCrossfadePatch;
import app.morphe.extension.music.crossfade.output.OutputMixer;
import app.morphe.extension.music.crossfade.output.RenderPacer;

@SuppressWarnings("unused")
public final class SingleOutput {
    // output buffer, what plays on after a stream starts and covers a late write
    private static final int BUFFER_MS = 150;
    // left to play while waiting for a late stream, some phones take 40 ms at once
    private static final int SPARE_MS = 80;
    private static final long LATE_POLL_MS = 3;
    private static final long GRACE_MS = 3000;
    private static final long HOLD_ASK_MS = 1000;
    private static final long RESUME_WAIT_MS = 500;
    private static final Handler main = new Handler(Looper.getMainLooper());

    // mixing failed once, every track after that is the app's own
    private static volatile boolean failed;

    static boolean failed() {
        return failed;
    }

    private static Output current;
    private static float level = 1f;

    private SingleOutput() {
    }

    /** Injection point. */
    public static AudioTrack build(AudioTrack.Builder builder) {
        AudioTrack track = builder.build();
        if (failed || !Engine.ENABLED) return track;
        VirtualTrack virtual;
        try {
            if (track.getState() != AudioTrack.STATE_INITIALIZED) return track;
            String why = unsupported(track);
            if (why != null) {
                CrossfadeLog.info(() -> "SingleOutput: the player's own track, " + why);
                return track;
            }
            virtual = open(track);
        } catch (Throwable e) {
            fail("build", e);
            return track;
        }
        try {
            track.release();
        } catch (Exception e) {
            CrossfadeLog.warn("unused track not released", e);
        }
        return virtual;
    }

    static AudioAttributes attributes(AudioTrack track) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return track.getAudioAttributes();
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }

    private static String unsupported(AudioTrack track) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && track.isOffloadedPlayback()) return "offloaded";
        int encoding = track.getAudioFormat();
        if (encoding != AudioFormat.ENCODING_PCM_16BIT && encoding != AudioFormat.ENCODING_PCM_FLOAT) {
            return "encoding " + encoding;
        }
        if (!OutputMixer.mixable(track.getSampleRate(), track.getChannelCount())) {
            return track.getChannelCount() + " channels";
        }
        if ((attributes(track).getFlags() & AudioAttributes.FLAG_HW_AV_SYNC) != 0) return "tunneled";
        return null;
    }

    private static synchronized VirtualTrack open(AudioTrack track) {
        int rate = track.getSampleRate();
        int session = track.getAudioSessionId();
        int mode = track.getPerformanceMode();
        AudioAttributes attributes = attributes(track);
        Output out = current;
        boolean joins = out != null && !out.closed && !out.dead && out.session == session && out.mode == mode
                && out.attributes.equals(attributes)
                // another rate gets resampled while something plays, else the output follows it
                && (out.mixer.rate() == rate || out.mixer.active());
        if (!joins) {
            out = new Output(rate, session, mode, attributes);
            current = out;
            out.applyLevel();
        }
        VirtualTrack v = new VirtualTrack(track, out);
        out.attach(v);
        Output o = out;
        CrossfadeLog.info(() -> String.format(Locale.US,
                "SingleOutput: stream %d Hz x%d, %d frames, on %s output %d Hz, session %d, mode %d",
                rate, track.getChannelCount(), track.getBufferSizeInFrames(), joins ? "the" : "a new",
                o.mixer.rate(), session, mode));
        return v;
    }

    static double speed() {
        Output out = output();
        return out == null || out.closed || out.dead ? 1 : out.stage.speed();
    }

    static boolean follows(float speed) {
        if (Math.abs(speed - 1f) <= 1e-3 && Math.abs(AdaptiveCrossfadePatch.playerPitch() - 1f) <= 1e-3) return true;
        // not the player's track, it has none for a moment at every seek
        Output out = output();
        return !failed && out != null && !out.closed && !out.dead;
    }

    static void fail(String where, Throwable e) {
        failed = true;
        CrossfadeLog.error("SingleOutput: " + where + " failed, the player's own tracks from now on", e);
    }

    private static synchronized void forget(Output out) {
        if (current == out) current = null;
    }

    private static synchronized Output output() {
        return current;
    }

    // user paused, whatever the crossfade plays on the output pauses in the same mix as the player's stream, or right away if that isnt playing
    static void userPaused() {
        Output o = output();
        if (o != null) o.holdWithPlayer(false);
    }

    // the app's service pauses for every pause, also between two songs where the player isnt asked
    static void servicePaused() {
        Output o = output();
        if (o != null) o.holdWithPlayer(true);
    }

    static boolean userHolds() {
        if (AdaptiveCrossfadePatch.pauseFadesOut()) return true;
        Output o = output();
        return o != null && o.userHolds();
    }

    public static boolean voicesAlone() {
        Output o = output();
        return o != null && o.voicesAlone();
    }

    public static void playsOn() {
        Output o = output();
        if (o != null) o.dropHoldAsked();
    }

    public static boolean plays() {
        Output o = output();
        return o != null && o.hasPlayer();
    }

    public static boolean setLevel(float to) {
        synchronized (SingleOutput.class) {
            level = to;
            if (current == null) return false;
            current.applyLevel();
            return current.hasPlayer();
        }
    }

    static void userPlays() {
        Output o = output();
        if (o != null) o.userPlays();
    }

    static void userMovedOn() {
        Output o = output();
        if (o != null) o.dropHeld();
    }

    /** the real track and the thread feeding it from the mixer */
    static final class Output implements Runnable {
        private static final String[] STATES = {"?", "stopped", "paused", "playing"};

        final OutputMixer mixer;
        final int session, mode;
        final AudioAttributes attributes;
        final AudioTrack track;
        private final int block, bufferFrames;
        final SpeedStage stage;
        private final List<VirtualTrack> streams = new ArrayList<>();
        private boolean flushPending, playing;
        private final RenderPacer pacer;
        private long lateSince;
        volatile boolean closed;
        volatile boolean dead;
        private boolean trackGone;
        private long emptySince = SystemClock.uptimeMillis();
        long base;
        private long headHigh;
        private int lastHead;
        private long quiet;
        private int underruns;
        private long holdAskedAt;
        // then the pause holds the voices even if the player's track plays on
        private boolean holdSurely;
        private long heldSince;
        private long holdEpoch;
        private static Method latency;
        private final int actualMode;
        private float meterPeak;
        private double meterSquares;
        private long meterSamples, meterClipped;
        private int gapFrames;
        private boolean heard;
        private float lastLeft;
        private float meanStep;
        private int jumps;
        private String streamsLogged = "";
        private final IdentityHashMap<VirtualTrack, Float> gains = new IdentityHashMap<>();

        Output(int rate, int session, int mode, AudioAttributes attributes) {
            this.session = session;
            this.mode = mode;
            this.attributes = attributes;
            mixer = new OutputMixer(rate, 2);
            block = Math.max(64, rate / 100);
            stage = new SpeedStage(rate, 2);
            pacer = new RenderPacer(rate * SPARE_MS / 1000, BUFFER_MS);
            int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT);
            int bytes = Math.max(min, rate * BUFFER_MS / 1000 * 2 * 4);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(bytes)
                    .setSessionId(session)
                    .setPerformanceMode(mode)
                    .build();
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                track.release();
                throw new IllegalStateException("output track not initialized");
            }
            bufferFrames = track.getBufferSizeInFrames();
            actualMode = track.getPerformanceMode();
            CrossfadeLog.info(() -> String.format(Locale.US,
                    "SingleOutput: output %d Hz, session %d, mode %d (asked %d), buffer %d frames",
                    rate, session, track.getPerformanceMode(), mode, bufferFrames));
            Thread t = new Thread(this, "crossfade-output");
            t.setDaemon(true);
            t.start();
        }

        synchronized void attach(VirtualTrack v) {
            streams.add(v);
            emptySince = -1;
        }

        synchronized void detach(VirtualTrack v) {
            if (!streams.remove(v)) return;
            if (!v.voice && !mixer.active()) flushPending = true;
            if (streams.isEmpty()) emptySince = SystemClock.uptimeMillis();
            notifyAll();
        }

        private boolean closeIfIdle() {
            synchronized (SingleOutput.class) {
                synchronized (this) {
                    if (!streams.isEmpty() || emptySince < 0
                            || SystemClock.uptimeMillis() - emptySince < GRACE_MS) {
                        return false;
                    }
                    closed = true;
                    forget(this);
                    return true;
                }
            }
        }

        int performanceMode() {
            return actualMode;
        }

        synchronized void wake() {
            notifyAll();
        }

        synchronized void applyLevel() {
            if (!trackGone) track.setVolume(level);
        }

        synchronized boolean hasPlayer() {
            if (closed || dead) return false;
            for (VirtualTrack v : streams) {
                if (!v.voice) return true;
            }
            return false;
        }

        synchronized boolean voicesAlone() {
            boolean voice = false;
            for (VirtualTrack v : streams) {
                if (v.stream().state() != OutputMixer.PLAYING) continue;
                if (!v.voice) return false;
                voice = true;
            }
            return voice;
        }

        synchronized void dropHoldAsked() {
            holdAskedAt = 0;
        }

        int voiceCapacity(int rate) {
            return (int) ((long) bufferFrames * rate / mixer.rate()) + rate / 10;
        }

        synchronized boolean userHolds() {
            return heldSince != 0 || holdAskedAt != 0 && SystemClock.uptimeMillis() - holdAskedAt <= HOLD_ASK_MS;
        }

        synchronized void holdWithPlayer(boolean surely) {
            for (VirtualTrack v : streams) {
                if (!v.voice && v.stream().state() == OutputMixer.PLAYING) {
                    // service and player report the same pause, the first one's wait counts
                    long now = SystemClock.uptimeMillis();
                    if (holdAskedAt != 0 && now - holdAskedAt <= HOLD_ASK_MS) {
                        holdSurely |= surely;
                        return;
                    }
                    holdAskedAt = now;
                    holdSurely = surely;
                    long asked = holdAskedAt;
                    CrossfadeLog.info(() -> "SingleOutput: the user paused, waiting for player track "
                            + Integer.toHexString(System.identityHashCode(v)) + " to pause, " + streams.size() + " streams");
                    main.postDelayed(() -> {
                        synchronized (this) {
                            if (holdAskedAt != asked) return;
                            if (!holdSurely) {
                                CrossfadeLog.info("SingleOutput: the player's track never paused, nothing held");
                                return;
                            }
                            synchronized (mixer) {
                                holdVoices("the service paused, the player's track not");
                            }
                            notifyAll();
                        }
                    }, HOLD_ASK_MS + 50);
                    return;
                }
            }
            synchronized (mixer) {
                holdVoices("the user paused");
            }
            notifyAll();
        }

        synchronized void paused(VirtualTrack v) {
            synchronized (mixer) {
                v.stream().pause();
                if (!v.voice && holdAskedAt != 0 && SystemClock.uptimeMillis() - holdAskedAt <= HOLD_ASK_MS) {
                    holdVoices("paused with the player");
                }
            }
            notifyAll();
        }

        // player wrote its song end, once stopped media3 pauses its track no more so a pending pause holds now
        synchronized void stopped(VirtualTrack v) {
            synchronized (mixer) {
                boolean played = v.stream().state() == OutputMixer.PLAYING;
                v.stream().stop();
                if (played && !v.voice && holdSurely && holdAskedAt != 0
                        && SystemClock.uptimeMillis() - holdAskedAt <= HOLD_ASK_MS) {
                    holdVoices("the player's track ended before it paused");
                }
            }
            notifyAll();
        }

        synchronized void played(VirtualTrack v) {
            synchronized (mixer) {
                v.stream().play();
                if (!v.voice) resumeVoices("with the player");
            }
            if (!v.voice) main.post(AdaptiveCrossfadePatch::onOutputPlays);
            notifyAll();
        }

        synchronized void userPlays() {
            holdAskedAt = 0;
            if (heldSince == 0) return;
            for (VirtualTrack v : streams) {
                if (!v.voice && v.pausedAfterPlay()) {
                    // plays on when media3 plays it, one waiting for frames keeps waiting
                    long epoch = holdEpoch;
                    main.postDelayed(() -> {
                        synchronized (this) {
                            if (holdEpoch != epoch) return;
                            synchronized (mixer) {
                                resumeVoices("alone, the player waits");
                            }
                            notifyAll();
                        }
                    }, RESUME_WAIT_MS);
                    return;
                }
            }
            synchronized (mixer) {
                resumeVoices("the user played");
            }
            notifyAll();
        }

        private void holdVoices(String why) {
            holdAskedAt = 0;
            // held and about to resume, paused again they stay
            if (heldSince != 0) holdEpoch++;
            int n = 0;
            for (VirtualTrack v : streams) {
                if (!v.voice || v.held || v.stream().state() != OutputMixer.PLAYING) continue;
                v.stream().pause();
                v.held = true;
                n++;
                VirtualTrack.Holder h = v.holder();
                if (h != null) h.held();
            }
            if (n == 0) {
                StringBuilder b = new StringBuilder();
                for (VirtualTrack v : streams) b.append(v.voice ? " voice " : " player ").append(v.stream().state()).append(v.held ? "h" : "");
                CrossfadeLog.info("SingleOutput: nothing to hold, " + why + ", streams:" + b);
                return;
            }
            // a song end its player already stopped plays out under them and waits too
            for (VirtualTrack v : streams) if (!v.voice) v.stream().hold(true);
            if (heldSince == 0) heldSince = System.nanoTime();
            holdEpoch++;
            int count = n;
            CrossfadeLog.info(() -> "SingleOutput: " + count + (count == 1 ? " voice" : " voices") + " held, " + why);
        }

        private void resumeVoices(String why) {
            if (heldSince == 0) return;
            long held = System.nanoTime() - heldSince;
            heldSince = 0;
            holdEpoch++;
            int n = 0;
            for (VirtualTrack v : streams) {
                if (!v.voice) v.stream().hold(false);
                if (!v.held) continue;
                v.held = false;
                v.stream().play();
                n++;
                VirtualTrack.Holder h = v.holder();
                if (h != null) h.resumed(held);
            }
            int count = n;
            CrossfadeLog.info(() -> String.format(Locale.US, "SingleOutput: %d %s on %s, held %.1f s",
                    count, count == 1 ? "voice plays" : "voices play", why, held / 1e9));
        }

        void dropHeld() {
            List<VirtualTrack> drop = new ArrayList<>();
            synchronized (this) {
                holdAskedAt = 0;
                if (heldSince == 0) return;
                heldSince = 0;
                holdEpoch++;
                for (VirtualTrack v : streams) {
                    if (!v.held) continue;
                    v.held = false;
                    drop.add(v);
                }
            }
            for (VirtualTrack v : drop) v.release();
            synchronized (this) {
                // nor what the track still has of them, held at the level before a fade
                if (!mixer.active()) flushPending = true;
                notifyAll();
            }
            CrossfadeLog.info(() -> "SingleOutput: " + drop.size() + " held, dropped, the user moved on");
        }

        synchronized void flushed() {
            if (!mixer.active()) flushPending = true;
            notifyAll();
        }

        synchronized long head() {
            if (trackGone) return headHigh + (lastHead & 0xffffffffL);
            int h = track.getPlaybackHeadPosition();
            if (Integer.compareUnsigned(h, lastHead) < 0) headHigh += 1L << 32;
            lastHead = h;
            return headHigh + (h & 0xffffffffL);
        }

        synchronized boolean timestamp(AudioTimestamp ts) {
            if (trackGone || !track.getTimestamp(ts)) return false;
            long head = head();
            ts.framePosition = stage.mixFrame(base + head - (int) (head - ts.framePosition));
            return true;
        }

        synchronized long playing() {
            return stage.mixFrame(base + head());
        }

        int latencyMs() {
            try {
                synchronized (this) {
                    if (trackGone) return (int) (bufferFrames * 1000L / mixer.rate());
                }
                if (latency == null) latency = AudioTrack.class.getMethod("getLatency");
                return (Integer) latency.invoke(track);
            } catch (Exception e) {
                CrossfadeLog.progress("latency", 60_000, () -> "output latency not read: " + e);
                return (int) (bufferFrames * 1000L / mixer.rate());
            }
        }

        private boolean holding() {
            boolean paused = false;
            long at = playing();
            for (VirtualTrack v : streams) {
                if (v.pausedAfterPlay()) paused = true;
                else if (v.drainingAt(at)) return false;
            }
            return paused;
        }

        private void meter(float[] out, boolean active) {
            if (!CrossfadeLog.enabled()) return;
            int rate = mixer.rate();
            for (int i = 0; i < out.length; i += 2) {
                float l = out[i], a = Math.max(Math.abs(l), Math.abs(out[i + 1]));
                if (a > meterPeak) meterPeak = a;
                if (Math.abs(l) > 1f) meterClipped++;
                if (Math.abs(out[i + 1]) > 1f) meterClipped++;
                meterSquares += l * l + out[i + 1] * out[i + 1];
                if (a < 1e-4f) {
                    // silence from streams stopping isnt a gap
                    if (active) gapFrames++;
                    else heard = false;
                } else {
                    if (heard && gapFrames >= rate / 200) {
                        float ms = gapFrames * 1000f / rate;
                        CrossfadeLog.info(() -> String.format(Locale.US, "SingleOutput: gap of %.1f ms in the output, a stream playing |%s",
                                ms, describeStreams()));
                    }
                    gapFrames = 0;
                    heard = true;
                }
                float step = Math.abs(l - lastLeft);
                lastLeft = l;
                if (step > 0.5f && step > 20 * meanStep) {
                    jumps++;
                }
                meanStep += (step - meanStep) * 0.001f;
            }
            meterSamples += out.length;
            watchStreams();
            if (meterSamples < 2L * rate) return;
            CrossfadeLog.info(String.format(Locale.US,
                    "SingleOutput: level peak %.3f rms %.1f dB, %d clipped, %d jumps, %d underruns |",
                    meterPeak, 10 * Math.log10(meterSquares / meterSamples + 1e-12), meterClipped, jumps, underruns)
                    + describeStreams());
            meterPeak = 0;
            meterSquares = 0;
            meterSamples = 0;
            meterClipped = 0;
            jumps = 0;
        }

        private void watchStreams() {
            StringBuilder key = new StringBuilder();
            String jumped = null;
            synchronized (this) {
                for (VirtualTrack v : streams) {
                    OutputMixer.Stream st = v.stream();
                    key.append(System.identityHashCode(v)).append(st.state()).append(v.held).append(',');
                    float g = st.gain();
                    Float was = gains.put(v, g);
                    if (was != null && Math.abs(g - was) > 0.25f) {
                        jumped = String.format(Locale.US, "%s %x gain %.3f -> %.3f in one block",
                                v.voice ? "voice" : "player", System.identityHashCode(v), was, g);
                    }
                }
                gains.keySet().retainAll(streams);
            }
            if (jumped != null) CrossfadeLog.info("SingleOutput: " + jumped + " |" + describeStreams());
            String k = key.toString();
            if (!k.equals(streamsLogged)) {
                streamsLogged = k;
                CrossfadeLog.info("SingleOutput: streams now |" + describeStreams());
            }
        }

        private String describeStreams() {
            StringBuilder b = new StringBuilder();
            synchronized (this) {
                if (streams.isEmpty()) return " none";
                for (VirtualTrack v : streams) {
                    OutputMixer.Stream st = v.stream();
                    int state = st.state();
                    b.append(' ').append(v.voice ? "voice " : "player ").append(Integer.toHexString(System.identityHashCode(v)))
                            .append(' ').append(state >= 0 && state < STATES.length ? STATES[state] : String.valueOf(state))
                            .append(String.format(Locale.US, " gain %.3f", st.gain()))
                            .append(v.held ? " held" : "").append(st.underruns() > 0 ? " underruns " + st.underruns() : "")
                            .append(';');
                }
            }
            return b.toString();
        }

        private void followSpeed() {
            float[] to = null;
            synchronized (this) {
                for (VirtualTrack v : streams) {
                    if (v.voice || v.stream().state() == OutputMixer.PAUSED) continue;
                    float[] s = v.speedAt(mixer.rendered());
                    if (s != null) to = s;
                }
            }
            if (to == null || to[0] == stage.speed() && to[1] == stage.pitch()) return;
            float speed = to[0], pitch = to[1], before = stage.speed();
            stage.set(speed, pitch);
            if (speed != before) PlayerOverlay.speedChanged(before, speed);
            CrossfadeLog.info(() -> String.format(Locale.US, "SingleOutput: plays at speed %.2f, pitch %.2f |%s",
                    speed, pitch, describeStreams()));
        }

        private boolean waitsForLate() throws InterruptedException {
            long now = SystemClock.uptimeMillis();
            synchronized (this) {
                long head = head();
                if (pacer.waits(mixer.shortOf(block), head > 0, stage.given() - base - head, now)) {
                    if (lateSince == 0) lateSince = now;
                    wait(LATE_POLL_MS);
                    return true;
                }
            }
            if (lateSince != 0) {
                long ms = now - lateSince;
                lateSince = 0;
                if (ms >= 10) {
                    boolean came = !mixer.shortOf(block);
                    CrossfadeLog.info(() -> "SingleOutput: waited " + ms + " ms for a late stream, "
                            + (came ? "no gap" : "it is still late") + " |" + describeStreams());
                }
            }
            return false;
        }

        @Override
        public void run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
            float[] out = new float[block * 2];
            try {
                while (true) {
                    boolean active, idle = false;
                    synchronized (this) {
                        while (true) {
                            if (dead) return;
                            if (flushPending) {
                                flushPending = false;
                                if (playing) track.pause();
                                playing = false;
                                track.flush();
                                stage.flush();
                                base = stage.given();
                                headHigh = 0;
                                lastHead = 0;
                                quiet = 0;
                            }
                            active = mixer.active();
                            if (active) break;
                            if (playing && (holding() || quiet >= bufferFrames + block)) {
                                track.pause();
                                playing = false;
                            }
                            if (playing) break;
                            if (streams.isEmpty()) {
                                long left = emptySince + GRACE_MS - SystemClock.uptimeMillis();
                                if (left <= 0) {
                                    idle = true;
                                    break;
                                }
                                wait(left);
                            } else {
                                wait();
                            }
                        }
                        if (!idle && !playing) {
                            track.play();
                            playing = true;
                        }
                    }
                    if (idle) {
                        if (closeIfIdle()) {
                            CrossfadeLog.info(() -> "SingleOutput: output closed, no track for " + GRACE_MS + " ms");
                            return;
                        }
                        continue;
                    }
                    if (waitsForLate()) continue;
                    followSpeed();
                    mixer.render(out, block);
                    meter(out, active);
                    int frames = stage.process(out, block);
                    quiet = active ? 0 : quiet + frames;
                    if (frames == 0) continue;
                    int n = track.write(stage.frames(), 0, frames * 2, AudioTrack.WRITE_BLOCKING);
                    if (n != frames * 2) {
                        CrossfadeLog.info(() -> "SingleOutput: output write " + n + ", rebuilding");
                        dead = true;
                        return;
                    }
                    int u = track.getUnderrunCount();
                    if (u != underruns) {
                        int was = underruns;
                        underruns = u;
                        CrossfadeLog.info(() -> "SingleOutput: output underran, " + was + " -> " + u);
                    }
                }
            } catch (Throwable e) {
                dead = true;
                fail("output", e);
            } finally {
                closed = true;
                forget(this);
                synchronized (this) {
                    try {
                        head();
                    } catch (Exception e) {
                        CrossfadeLog.warn("last position not read", e);
                    }
                    trackGone = true;
                    try {
                        track.release();
                    } catch (Exception e) {
                        CrossfadeLog.warn("output not released", e);
                    }
                }
            }
        }
    }
}
