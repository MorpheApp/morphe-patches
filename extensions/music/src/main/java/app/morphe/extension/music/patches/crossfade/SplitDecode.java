/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.SystemClock;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.music.crossfade.analysis.TrackAnalyzer;
import app.morphe.extension.music.crossfade.analysis.TrackFeatures;

/** decodes and analyzes a whole opus track in parts at once, one core each */
final class SplitDecode {
    static final int PARTS = 4;
    // shorter tracks arent worth the warmups
    private static final double MIN_SECONDS = 60.0;
    private static final double WARMUP_SECONDS = 3.0;
    private static final double CHECK_BEFORE_SECONDS = 1.0;
    private static final double CHECK_AFTER_SECONDS = 1.0;
    private static final int OPUS_RATE = 48_000;
    private static final long DEADLINE_MS = 120_000;

    // as many as needed, a track waiting for one needed sooner keeps its threads
    private static final ExecutorService parts = Executors.newCachedThreadPool(Threads.background("crossfade-split"));

    /** split cant vouch for the bits, decode in one pass instead */
    static final class Refused extends Exception {
        Refused(String message) {
            super(message);
        }
    }

    interface Source {
        MediaExtractor open() throws Exception;
    }

    interface Hooks {
        long pause() throws InterruptedException;

        void decoded(long frames);
    }

    static boolean suits(MediaFormat format) {
        return "audio/opus".equals(format.getString(MediaFormat.KEY_MIME))
                && format.containsKey(MediaFormat.KEY_DURATION)
                && format.getLong(MediaFormat.KEY_DURATION) >= MIN_SECONDS * 1e6
                && format.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                && format.getInteger(MediaFormat.KEY_SAMPLE_RATE) == OPUS_RATE;
    }

    static TrackLibrary.Decoded run(Source source, MediaFormat format, Hooks hooks) throws Exception {
        int rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        double seconds = format.getLong(MediaFormat.KEY_DURATION) / 1e6;
        int frames = (int) (seconds * EngineDefaults.ANALYSIS_RATE / TrackAnalyzer.HOP);
        Part[] p = new Part[PARTS];
        int[] from = new int[PARTS];
        for (int k = 0; k < PARTS; k++) {
            from[k] = (int) ((long) frames * k / PARTS);
            p[k] = new Part(k, new FixedRateAnalyzer(rate, channels, from[k]));
        }
        int check = (int) (CHECK_BEFORE_SECONDS * rate), after = (int) (CHECK_AFTER_SECONDS * rate);
        for (int k = 1; k < PARTS; k++) {
            long start = p[k].analyzer.firstInput() - check;
            p[k].head = new Window(start, check + after, channels);
            p[k - 1].tail = new Window(start, check + after, channels);
            p[k - 1].to = from[k];
        }
        Shared shared = new Shared(source, format, rate, channels, hooks);
        // first part uses the decoder a single pass would make, so all parts use that one
        MediaCodec first = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
        shared.codecName = first.getName();
        List<Future<?>> running = new ArrayList<>();
        Exception failure = null;
        try {
            for (int k = 1; k < PARTS; k++) {
                Part part = p[k];
                running.add(parts.submit(() -> {
                    try {
                        part.run(shared, null);
                    } catch (Exception e) {
                        shared.cancelled.set(true);
                        throw e;
                    }
                    return null;
                }));
            }
            try {
                p[0].run(shared, first);
            } catch (Exception e) {
                shared.cancelled.set(true);
                failure = e;
            }
            first = null;
        } finally {
            if (first != null) {
                // the first part never ran to its end, the others would wait for it
                shared.cancelled.set(true);
                first.release();
            }
            for (Future<?> f : running) {
                try {
                    f.get();
                } catch (ExecutionException e) {
                    // the part that failed first says why, not the ones it stopped
                    if (failure == null || failure instanceof Refused && "another part failed".equals(failure.getMessage())) {
                        failure = e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
                    }
                }
            }
        }
        if (failure != null) throw failure;

        for (int k = 1; k < PARTS; k++) {
            String why = p[k - 1].tail.differs(p[k].head);
            if (why != null) throw new Refused(String.format(Locale.US, "cut %d at %.1f s: %s", k,
                    p[k].head.start / (double) rate, why));
        }
        TrackFeatures[] features = new TrackFeatures[PARTS];
        TrackLibrary.Decoded r = new TrackLibrary.Decoded();
        for (int k = 0; k < PARTS; k++) {
            features[k] = p[k].analyzer.snapshot();
            r.paused = Math.max(r.paused, p[k].paused);
            r.feedNanos += p[k].feedNanos;
            if (p[k].wallNanos > r.slowestNanos) {
                r.slowestNanos = p[k].wallNanos;
                r.slowestFeedNanos = p[k].feedNanos;
                r.slowestWaitNanos = p[k].waitNanos;
            }
        }
        r.features = TrackAnalyzer.join(features, from);
        r.sampleRate = rate;
        r.channels = channels;
        r.seconds = p[PARTS - 1].end / (double) rate;
        r.complete = true;
        r.parts = PARTS;
        return r;
    }

    private static final class Shared {
        final Source source;
        final MediaFormat format;
        final int rate, channels;
        final Hooks hooks;
        final AtomicBoolean cancelled = new AtomicBoolean();
        final AtomicLong decoded = new AtomicLong();
        final CountDownLatch trimKnown = new CountDownLatch(1);
        volatile int firstTrim;
        String codecName;

        Shared(Source source, MediaFormat format, int rate, int channels, Hooks hooks) {
            this.source = source;
            this.format = format;
            this.rate = rate;
            this.channels = channels;
            this.hooks = hooks;
        }
    }

    private static final class Window {
        final long start;
        final float[] samples;
        final int channels;
        int filled;

        Window(long start, int frames, int channels) {
            this.start = start;
            this.channels = channels;
            samples = new float[frames * channels];
        }

        void keep(float[] pcm, long at, int frames) {
            long from = Math.max(at, start), to = Math.min(at + frames, start + samples.length / channels);
            if (from >= to) return;
            System.arraycopy(pcm, (int) (from - at) * channels, samples, (int) (from - start) * channels,
                    (int) (to - from) * channels);
            filled = (int) Math.max(filled, (to - start) * channels);
        }

        boolean full() {
            return filled == samples.length;
        }

        String differs(Window other) {
            if (!full() || !other.full()) return "not all decoded";
            int sounding = 0;
            for (int i = 0; i < samples.length; i++) {
                if (Float.floatToRawIntBits(samples[i]) != Float.floatToRawIntBits(other.samples[i])) {
                    return String.format(Locale.US, "differs %.3f s in", i / channels / (double) OPUS_RATE);
                }
                if (samples[i] != 0f) sounding++;
            }
            // silence matches either way
            if (sounding < samples.length / 2) return "too quiet to tell";
            return null;
        }
    }

    private static final class Part {
        final int index;
        final FixedRateAnalyzer analyzer;
        Window head, tail;
        int to;
        long end;
        long paused, feedNanos, waitNanos, wallNanos;

        Part(int index, FixedRateAnalyzer analyzer) {
            this.index = index;
            this.analyzer = analyzer;
        }

        boolean last() {
            return tail == null;
        }

        void run(Shared s, MediaCodec given) throws Exception {
            long wallStart = System.nanoTime();
            MediaExtractor extractor = null;
            MediaCodec codec = given;
            try {
                extractor = s.source.open();
                long origin = extractor.getSampleTime();
                long at = 0;
                if (index > 0) {
                    long target = head.start - (long) (WARMUP_SECONDS * s.rate);
                    extractor.seekTo(origin + target * 1_000_000L / OPUS_RATE, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                    long time = extractor.getSampleTime() - origin;
                    // webm keeps packet times in whole ms, so time alone only places a packet to a ms
                    // read for its size since getSampleSize needs android 9
                    ByteBuffer packet = ByteBuffer.allocate(1 << 16);
                    int size = extractor.readSampleData(packet, 0);
                    if (time < 0 || size <= 0) throw new Refused("packet at " + time + " us");
                    int packetFrames = opusFrames(packet, size);
                    if (packetFrames <= 0) throw new Refused("no packet size");
                    double exact = time * (double) OPUS_RATE / 1_000_000L;
                    at = Math.round(exact / packetFrames) * packetFrames;
                    if (Math.abs(exact - at) > OPUS_RATE / 1000) throw new Refused("packet at " + time + " us is off the grid");
                    // over a sec to settle in, whatever packet the seek found
                    if (at > head.start - s.rate) throw new Refused("seek landed at " + at + " for " + target);
                }
                if (codec == null) codec = MediaCodec.createByCodecName(s.codecName);
                codec.configure(s.format, null, null, 0);
                codec.start();
                decode(s, extractor, codec, at);
            } finally {
                TailRender.release(codec);
                if (extractor != null) extractor.release();
                wallNanos = System.nanoTime() - wallStart;
            }
        }

        private void decode(Shared s, MediaExtractor extractor, MediaCodec codec, long at) throws Exception {
            int encoding = AudioFormat.ENCODING_PCM_16BIT;
            float[] samples = new float[0];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            int firstPacket = -1;
            long next = Long.MIN_VALUE;
            long deadline = SystemClock.uptimeMillis() + DEADLINE_MS;
            while (true) {
                long waited = s.hooks.pause();
                deadline += waited;
                paused += waited;
                if (s.cancelled.get()) throw new Refused("another part failed");
                if (SystemClock.uptimeMillis() > deadline) throw new IllegalStateException("decode timed out");
                while (!inputDone) {
                    int in = codec.dequeueInputBuffer(0);
                    if (in < 0) break;
                    ByteBuffer buffer = codec.getInputBuffer(in);
                    int size = buffer == null ? -1 : extractor.readSampleData(buffer, 0);
                    if (size < 0) {
                        codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inputDone = true;
                    } else {
                        if (firstPacket < 0) firstPacket = opusFrames(buffer, size);
                        codec.queueInputBuffer(in, 0, size, extractor.getSampleTime(), 0);
                        extractor.advance();
                    }
                }
                long waitStart = System.nanoTime();
                int out = codec.dequeueOutputBuffer(info, 10_000);
                waitNanos += System.nanoTime() - waitStart;
                if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat output = codec.getOutputFormat();
                    if (output.getInteger(MediaFormat.KEY_SAMPLE_RATE) != s.rate
                            || output.getInteger(MediaFormat.KEY_CHANNEL_COUNT) != s.channels) {
                        throw new Refused("decodes to " + output.getInteger(MediaFormat.KEY_SAMPLE_RATE) + " Hz x"
                                + output.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                    }
                    encoding = TailRender.pcmEncoding(output);
                    continue;
                }
                if (out < 0) continue;
                boolean done = false;
                if (info.size > 0) {
                    ByteBuffer buffer = codec.getOutputBuffer(out);
                    if (buffer != null) {
                        samples = TailRender.toFloats(buffer, info, encoding, samples);
                        int n = TailRender.sampleCount(info, encoding) / s.channels;
                        if (next == Long.MIN_VALUE) next = placeFirst(s, at, firstPacket, n);
                        done = take(s, samples, next, n);
                        next += n;
                        end = next;
                    }
                }
                codec.releaseOutputBuffer(out, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    if (!last()) throw new Refused("the track ended in part " + index);
                    long feedStart = System.nanoTime();
                    analyzer.finish();
                    feedNanos += System.nanoTime() - feedStart;
                    return;
                }
                if (done) return;
            }
        }

        private long placeFirst(Shared s, long at, int firstPacket, int frames) throws Exception {
            if (firstPacket <= 0) throw new Refused("no packet size");
            int trim = firstPacket - frames;
            if (trim < 0) throw new Refused("first output longer than its packet");
            if (index == 0) {
                s.firstTrim = trim;
                s.trimKnown.countDown();
                return 0;
            }
            long waitUntil = SystemClock.uptimeMillis() + DEADLINE_MS;
            while (!s.trimKnown.await(100, TimeUnit.MILLISECONDS)) {
                if (s.cancelled.get()) throw new Refused("another part failed");
                if (SystemClock.uptimeMillis() > waitUntil) throw new Refused("the first part did not start");
            }
            return at + trim - s.firstTrim;
        }

        private boolean take(Shared s, float[] pcm, long at, int frames) {
            if (head != null) head.keep(pcm, at, frames);
            if (tail != null) tail.keep(pcm, at, frames);
            long first = analyzer.firstInput();
            long from = Math.max(at, first);
            if (from < at + frames) {
                int skip = (int) (from - at);
                long feedStart = System.nanoTime();
                analyzer.feed(pcm, skip * s.channels, frames - skip);
                feedNanos += System.nanoTime() - feedStart;
                s.hooks.decoded(s.decoded.addAndGet(frames - skip));
            }
            return !last() && tail.full() && analyzer.reached(to);
        }
    }

    // samples at 48 khz in an opus packet from its toc byte (rfc 6716 3.1), 0 when malformed
    static int opusFrames(ByteBuffer packet, int size) {
        if (size < 1) return 0;
        int toc = packet.get(0) & 0xFF, config = toc >> 3, code = toc & 3;
        int frame = config < 12 ? new int[]{480, 960, 1920, 2880}[config & 3]
                : config < 16 ? new int[]{480, 960}[config & 1]
                : new int[]{120, 240, 480, 960}[config & 3];
        int count;
        if (code == 0) count = 1;
        else if (code < 3) count = 2;
        else if (size < 2) return 0;
        else count = packet.get(1) & 0x3F;
        return frame * count;
    }
}
