/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.output;

import app.morphe.extension.music.crossfade.dsp.Resampler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** mixes every stream into one output that never stops between songs */
public final class OutputMixer {
    public static final int PLAYING = 3, PAUSED = 2, STOPPED = 1;
    private static final int HISTORY = 512;

    private final int rate, channels;
    private final List<Stream> streams = new ArrayList<>();
    private final PeakLimiter limiter;
    private float[] own = new float[0];
    private long rendered;

    public OutputMixer(int rate, int channels) {
        if (rate <= 0 || channels < 1 || channels > 2) throw new IllegalArgumentException(rate + " Hz x" + channels);
        this.rate = rate;
        this.channels = channels;
        this.limiter = new PeakLimiter(rate, channels);
    }

    public int rate() {
        return rate;
    }

    public static boolean mixable(int rate, int channels) {
        return rate > 0 && (channels == 1 || channels == 2);
    }

    public synchronized Stream open(int streamRate, int streamChannels, int capacity) {
        if (!mixable(streamRate, streamChannels) || capacity <= 0) {
            throw new IllegalArgumentException(streamRate + " Hz x" + streamChannels + ", " + capacity + " frames");
        }
        Stream s = new Stream(streamRate, streamChannels, capacity);
        streams.add(s);
        return s;
    }

    public synchronized long rendered() {
        return rendered;
    }

    public synchronized boolean active() {
        for (Stream s : streams) if (s.contributes()) return true;
        return false;
    }

    public synchronized boolean shortOf(int frames) {
        for (Stream s : streams) if (!s.released && s.state == PLAYING && s.ringFrames < frames) return true;
        return false;
    }

    public synchronized void render(float[] out, int frames) {
        Arrays.fill(out, 0, frames * channels, 0f);
        if (own.length < frames) own = new float[frames];
        Arrays.fill(own, 0, frames, 0f);
        int heard = 0;
        for (Stream s : streams) {
            if (s.contributes() && s.audible(frames)) heard++;
            s.mixInto(out, frames, rendered);
        }
        limiter.process(out, 0, frames, heard > 1 ? own : null);
        rendered += frames;
    }

    public final class Stream {
        private final int sourceRate, sourceChannels, capacity;
        private final boolean resampling;
        private Resampler resampler;
        private float[] ring;
        private int ringStart, ringFrames;
        private int state = PAUSED;
        private boolean released, finished;
        private boolean waits;
        private long written;
        private long taken;
        private int underruns;
        private boolean starved;
        private float gain = 1f, appliedGain = 1f;
        private final long[] histOut = new long[HISTORY], histTaken = new long[HISTORY];
        private final int[] histCount = new int[HISTORY];
        private int histNext, histSize;
        private float[] scratch = new float[0];

        private Stream(int sourceRate, int sourceChannels, int capacity) {
            this.sourceRate = sourceRate;
            this.sourceChannels = sourceChannels;
            this.capacity = capacity;
            this.resampling = Resampler.needed(sourceRate, rate);
            this.resampler = resampling ? new Resampler(sourceRate, rate, channels, this::push) : null;
            ring = new float[(outFrames(capacity) + 4096 + 64) * channels];
        }

        public int write(float[] pcm, int offset, int frames) {
            synchronized (OutputMixer.this) {
                if (released || finished) return 0;
                int n = Math.max(0, Math.min(frames, capacity - queuedSource()));
                if (n == 0) return 0;
                float[] in = layout(pcm, offset, n);
                written += n;
                if (resampling) resampler.feed(in, 0, n);
                else push(in, n);
                return n;
            }
        }

        public int queued() {
            synchronized (OutputMixer.this) { return queuedSource(); }
        }

        private int queuedSource() {
            return (int) Math.max(0, written - sourceOf(taken));
        }

        private float[] layout(float[] pcm, int offset, int frames) {
            if (scratch.length < frames * channels) scratch = new float[frames * channels];
            if (sourceChannels == channels) {
                System.arraycopy(pcm, offset * channels, scratch, 0, frames * channels);
            } else if (sourceChannels == 1) {
                for (int f = 0; f < frames; f++) scratch[2 * f] = scratch[2 * f + 1] = pcm[offset + f];
            } else {
                for (int f = 0; f < frames; f++) {
                    int at = (offset + f) * 2;
                    scratch[f] = 0.5f * (pcm[at] + pcm[at + 1]);
                }
            }
            return scratch;
        }

        private void push(float[] pcm, int frames) {
            if (ringFrames + frames > ring.length / channels) {
                float[] grown = new float[Math.max(ring.length * 2, (ringFrames + frames) * channels)];
                copyOut(grown, 0, ringFrames);
                ring = grown;
                ringStart = 0;
            }
            int cap = ring.length / channels;
            int end = (ringStart + ringFrames) % cap;
            int first = Math.min(frames, cap - end);
            System.arraycopy(pcm, 0, ring, end * channels, first * channels);
            System.arraycopy(pcm, first * channels, ring, 0, (frames - first) * channels);
            ringFrames += frames;
        }

        private void copyOut(float[] dst, int at, int frames) {
            int cap = ring.length / channels;
            int first = Math.min(frames, cap - ringStart);
            System.arraycopy(ring, ringStart * channels, dst, at * channels, first * channels);
            System.arraycopy(ring, 0, dst, (at + first) * channels, (frames - first) * channels);
        }

        public void play() {
            synchronized (OutputMixer.this) {
                if (released) return;
                if (state == STOPPED) finished = false;
                waits = false;
                state = PLAYING;
            }
        }

        public void pause() {
            synchronized (OutputMixer.this) {
                if (state == PLAYING) state = PAUSED;
            }
        }

        public void stop() {
            synchronized (OutputMixer.this) {
                if (released) return;
                if (resampling && !finished) resampler.finish();
                finished = true;
                state = STOPPED;
            }
        }

        public boolean hold(boolean on) {
            synchronized (OutputMixer.this) {
                if (on && (state != STOPPED || released || ringFrames == 0)) return false;
                waits = on;
                return true;
            }
        }

        public boolean waits() {
            synchronized (OutputMixer.this) { return waits; }
        }

        public void flush() {
            synchronized (OutputMixer.this) {
                if (state == PLAYING) return;
                ringStart = ringFrames = 0;
                waits = false;
                written = taken = 0;
                histNext = histSize = 0;
                finished = false;
                starved = false;
                if (resampling) resampler = new Resampler(sourceRate, rate, channels, this::push);
            }
        }

        public void release() {
            synchronized (OutputMixer.this) {
                released = true;
                streams.remove(this);
            }
        }

        public void setGain(float gain) {
            synchronized (OutputMixer.this) {
                this.gain = Math.max(0f, gain);
            }
        }

        public float gain() {
            synchronized (OutputMixer.this) { return gain; }
        }

        public int state() {
            synchronized (OutputMixer.this) { return state; }
        }

        public int underruns() {
            synchronized (OutputMixer.this) { return underruns; }
        }

        public boolean drained() {
            synchronized (OutputMixer.this) { return finished && ringFrames == 0; }
        }

        public long written() {
            synchronized (OutputMixer.this) { return written; }
        }

        public long takenAt(long outputFrame) {
            synchronized (OutputMixer.this) { return Math.min(written, sourceOf(outTakenAt(outputFrame))); }
        }

        // history first, past it from the next render on while the stream keeps up
        public long outputFrameOf(long sourceFrame) {
            synchronized (OutputMixer.this) {
                if (histSize == 0 && state != PLAYING) return -1;
                long t = resampling ? sourceFrame * rate / sourceRate : sourceFrame;
                if (t >= taken) return rendered + (t - taken);
                for (int i = 0; i < histSize; i++) {
                    int k = Math.floorMod(histNext - 1 - i, HISTORY);
                    if (histTaken[k] <= t) return histOut[k] + (t - histTaken[k]);
                }
                return -1;
            }
        }

        private long outTakenAt(long outputFrame) {
            for (int i = 0; i < histSize; i++) {
                int k = Math.floorMod(histNext - 1 - i, HISTORY);
                if (histOut[k] <= outputFrame) {
                    return histTaken[k] + Math.min(histCount[k], outputFrame - histOut[k]);
                }
            }
            return histSize == 0 ? 0 : histTaken[Math.floorMod(histNext - histSize, HISTORY)];
        }

        private long sourceOf(long outFrames) {
            return resampling ? outFrames * sourceRate / rate : outFrames;
        }

        private int outFrames(int sourceFrames) {
            return resampling ? (int) ((long) sourceFrames * rate / sourceRate + 1) : sourceFrames;
        }

        private boolean contributes() {
            return !released && (state == PLAYING || state == STOPPED && ringFrames > 0 && !waits);
        }

        private boolean audible(int frames) {
            int n = Math.min(frames, ringFrames), cap = ring.length / channels;
            float g = Math.max(gain, appliedGain);
            for (int f = 0; f < n; f++) {
                int src = (ringStart + f) % cap * channels;
                for (int c = 0; c < channels; c++) if (Math.abs(ring[src + c]) * g > PeakLimiter.SILENCE) return true;
            }
            return false;
        }

        private void mixInto(float[] out, int frames, long at) {
            if (!contributes()) {
                appliedGain = gain;
                return;
            }
            int n = Math.min(frames, ringFrames);
            if (n < frames && state == PLAYING) {
                if (!starved) underruns++;
                starved = true;
            } else if (n > 0) {
                starved = false;
            }
            histOut[histNext] = at;
            histTaken[histNext] = taken;
            histCount[histNext] = n;
            histNext = (histNext + 1) % HISTORY;
            histSize = Math.min(HISTORY, histSize + 1);
            float g0 = appliedGain, g1 = gain;
            int cap = ring.length / channels;
            int pos = ringStart;
            for (int f = 0; f < n; f++) {
                float g = g0 == g1 ? g1 : g0 + (g1 - g0) * (f + 1) / n;
                int src = pos * channels, dst = f * channels;
                for (int c = 0; c < channels; c++) {
                    float v = ring[src + c] * g;
                    out[dst + c] += v;
                    own[f] = Math.max(own[f], Math.abs(v));
                }
                if (++pos == cap) pos = 0;
            }
            if (n > 0) appliedGain = g1;
            ringStart = pos;
            ringFrames -= n;
            taken += n;
        }
    }
}
