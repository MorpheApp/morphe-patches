/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.crossfade.DeckProcessor;
import app.morphe.extension.music.crossfade.plan.TransitionPlan;
import app.morphe.extension.shared.Logger;

/** outgoing song's part of a single player transition */
final class TailRender {
    // tail starts this long before the player's end so the join lands in it
    static final double LEAD_SECONDS = 2.0;
    private static final long DECODE_DEADLINE_MS = 30_000;
    // too short to hear, long enough not to click
    private static final double SILENCE_FADE_SECONDS = 0.06;

    final String outId, inId;
    final TransitionPlan plan;
    final double clipAt;
    final double startMedia;
    final float[] pcm;
    final int frames, sampleRate, channels;
    final double stretch;
    final double silentFrom;

    private TailRender(String outId, String inId, TransitionPlan plan, double clipAt, double startMedia,
                       float[] pcm, int frames, int sampleRate, int channels, double stretch, double silentFrom) {
        this.outId = outId;
        this.inId = inId;
        this.plan = plan;
        this.clipAt = clipAt;
        this.startMedia = startMedia;
        this.pcm = pcm;
        this.frames = frames;
        this.sampleRate = sampleRate;
        this.channels = channels;
        this.stretch = stretch;
        this.silentFrom = silentFrom;
    }

    boolean fits(String outId, String inId, TransitionPlan plan, double clipAt, int sampleRate, int channels,
                 double silentFrom) {
        TransitionPlan p = this.plan;
        return this.outId.equals(outId) && this.inId.equals(inId) && this.sampleRate == sampleRate
                && this.channels == channels && this.silentFrom == silentFrom && this.clipAt == clipAt && p.kind == plan.kind
                && p.outStart == plan.outStart && p.duration == plan.duration && p.inStart == plan.inStart
                && p.tempoRatio == plan.tempoRatio && p.beatMatched == plan.beatMatched && p.notes.equals(plan.notes);
    }

    TailRender forPlan(TransitionPlan plan) {
        return new TailRender(outId, inId, plan, clipAt, startMedia, pcm, frames, sampleRate, channels, stretch, silentFrom);
    }

    static double clipAt(TransitionPlan plan) {
        return plan.outStart - plan.inStart / stretchOf(plan);
    }

    // plan has the incoming at the outgoing tempo, reversed is the same match
    private static double stretchOf(TransitionPlan plan) {
        return plan.beatMatched && Math.abs(plan.tempoRatio - 1.0) > 1e-3 ? plan.tempoRatio : 1.0;
    }

    static TailRender render(String outId, String inId, TransitionPlan plan, double clipAt,
                             int sampleRate, int channels, double silentFrom) throws Exception {
        DeckProcessor processor = DeckProcessor.forSettings(sampleRate, channels, Engine.settings());
        processor.setAutomation(plan.outgoing);
        double latency = (double) processor.latencyFrames() / sampleRate;
        double startMedia = clipAt - LEAD_SECONDS;
        double feedStart = Math.max(0.0, startMedia - DeckProcessor.WARM_UP_SECONDS - latency);
        double end = plan.outEnd();
        int feedFrames = (int) Math.ceil((end - feedStart + latency) * sampleRate) + 1;
        float[] feed = decode(outId, feedStart, feedFrames, sampleRate, channels);
        silence(feed, feedFrames, channels, sampleRate, feedStart, silentFrom);

        processor.setPositionSeconds(feedStart);
        int block = 4096;
        for (int at = 0; at < feedFrames; at += block) {
            processor.process(feed, at * channels, Math.min(block, feedFrames - at));
        }
        int first = (int) Math.round((startMedia - feedStart) * sampleRate) + processor.latencyFrames();
        int frames = Math.max(0, Math.min(feedFrames - first, (int) Math.ceil((end - startMedia) * sampleRate)));
        double stretch = stretchOf(plan);
        float[] pcm = new float[frames * channels];
        System.arraycopy(feed, first * channels, pcm, 0, frames * channels);
        feed = null;
        if (stretch != 1.0) {
            int at = Math.min(frames, (int) Math.round((clipAt - startMedia) * sampleRate));
            pcm = stretched(pcm, at, frames, channels, sampleRate, stretch);
            frames = pcm.length / channels;
        }
        return new TailRender(outId, inId, plan, clipAt, startMedia, pcm, frames, sampleRate, channels, stretch, silentFrom);
    }

    static void silence(float[] pcm, int frames, int channels, int rate, double start, double from) {
        double at = (from - start) * rate;
        if (at >= frames) return;
        int fade = (int) (SILENCE_FADE_SECONDS * rate);
        for (int f = (int) Math.max(0, Math.floor(at) - fade); f < frames; f++) {
            float g = (float) Math.max(0.0, Math.min(1.0, (at - f) / fade));
            for (int c = 0; c < channels; c++) pcm[f * channels + c] *= g;
        }
    }

    private static float[] stretched(float[] pcm, int from, int frames, int channels, int sampleRate, double stretch) {
        float speed = (float) (1.0 / stretch);
        // processor passes changes this small through as is
        if (Math.abs(speed - 1.0f) < 1e-4f) return pcm;
        AppSonic sonic = AppSonic.create();
        if (sonic == null) {
            Logger.printInfo(() -> "Crossfade: the app's speed processor is missing, the tail is not stretched");
            return pcm;
        }
        sonic.patch_sonicStart(sampleRate, channels, speed);
        int expected = (int) Math.ceil((frames - from) * stretch) + sampleRate;
        float[] out = new float[(from + expected) * channels];
        System.arraycopy(pcm, 0, out, 0, from * channels);
        int written = from * channels;
        int block = 4096;
        ByteBuffer in = ByteBuffer.allocateDirect(block * channels * 4).order(ByteOrder.nativeOrder());
        for (int at = from; ; at += block) {
            int n = Math.max(0, Math.min(block, frames - at));
            if (n > 0) {
                in.clear();
                in.asFloatBuffer().put(pcm, at * channels, n * channels);
                in.limit(n * channels * 4);
                sonic.patch_sonicQueueInput(in);
            } else {
                sonic.patch_sonicQueueEndOfStream();
            }
            ByteBuffer drain = sonic.patch_sonicGetOutput();
            int floats = Math.min(drain.remaining() / 4, out.length - written);
            drain.order(ByteOrder.nativeOrder()).asFloatBuffer().get(out, written, floats);
            written += floats;
            if (n == 0) break;
        }
        return Arrays.copyOf(out, written - written % channels);
    }

    /** decodes to another format than asked, like for another deck */
    static final class OtherFormat extends IllegalStateException {
        final int rate, channels;

        OtherFormat(int rate, int channels, int sinkRate, int sinkChannels) {
            super(String.format(Locale.US, "decodes to %d Hz x%d, the sink plays %d Hz x%d", rate, channels, sinkRate, sinkChannels));
            this.rate = rate;
            this.channels = channels;
        }
    }

    static final class Decoded {
        final float[] pcm;
        final int frames;
        final boolean ended;

        Decoded(float[] pcm, int frames, boolean ended) {
            this.pcm = pcm;
            this.frames = frames;
            this.ended = ended;
        }
    }

    static float[] decode(String videoId, double from, int frames, int sampleRate, int channels) throws Exception {
        StreamPackets packets = StreamPackets.open(videoId);
        try {
            Decoded d = decode(packets, from, frames, sampleRate, channels);
            if (d.frames < frames && !d.ended) {
                throw new StreamPackets.NotDownloaded(String.format(Locale.US, "not downloaded from %.1f s",
                        from + (double) d.frames / sampleRate));
            }
            return d.pcm;
        } finally {
            packets.release();
        }
    }

    static Decoded decode(StreamPackets packets, double from, int frames, int sampleRate, int channels) throws Exception {
        Decoded first = null;
        OtherFormat wrong = null;
        try {
            first = decodeCopy(packets, from, frames, sampleRate, channels);
            if (first.frames >= frames || first.ended) return first;
        } catch (OtherFormat e) {
            wrong = e;
        }
        if (packets.source != null) {
            List<MediaTap.Stream> tried = new ArrayList<>();
            tried.add(packets.source);
            while (true) {
                StreamPackets other;
                try {
                    other = StreamPackets.open(packets.source.videoId, tried);
                } catch (Exception none) {
                    break;
                }
                try {
                    Decoded d = decodeCopy(other, from, frames, sampleRate, channels);
                    if (d.frames >= frames || d.ended) {
                        int itag = packets.source.itag;
                        String why = wrong != null ? wrong.getMessage() : "has less of it";
                        CrossfadeLog.info(() -> "decoded " + other.source.videoId + " from its itag " + other.source.itag
                                + " copy, the itag " + itag + " one read last " + why);
                        return d;
                    }
                } catch (Exception ignored) {
                } finally {
                    other.release();
                }
                tried.add(other.source);
            }
        }
        if (wrong != null) throw wrong;
        return first;
    }

    private static Decoded decodeCopy(StreamPackets packets, double from, int frames, int sampleRate, int channels) throws Exception {
        float[] out = new float[frames * channels];
        int covered = 0;
        boolean stopped = false, missing = false;
        long lastUs = -1;
        MediaCodec codec = null;
        try {
            MediaFormat input = packets.format;
            // decoder needs a bit of audio before the first frame it gets right
            long fromUs = Math.round(from * 1e6);
            packets.seekTo(Math.max(0, fromUs - 200_000));
            codec = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME));
            codec.configure(input, null, null, 0);
            codec.start();

            int rate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int ch = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            int encoding = AudioFormat.ENCODING_PCM_16BIT;
            float[] samples = new float[0];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            long endUs = fromUs + Math.round(frames * 1e6 / sampleRate);
            long deadline = SystemClock.uptimeMillis() + DECODE_DEADLINE_MS;
            while (true) {
                if (SystemClock.uptimeMillis() > deadline) throw new IllegalStateException("decode timed out");
                while (!inputDone) {
                    int index = codec.dequeueInputBuffer(0);
                    if (index < 0) break;
                    ByteBuffer buffer = codec.getInputBuffer(index);
                    int size = buffer == null ? StreamPackets.END : packets.next(buffer);
                    if (size < 0 || packets.timeUs() > endUs + 100_000) {
                        if (size < 0) {
                            stopped = true;
                            missing = size == StreamPackets.MISSING ? !packets.audioEndsAt(lastUs) : !packets.endIsFinal(lastUs);
                        }
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inputDone = true;
                    } else {
                        lastUs = packets.timeUs();
                        codec.queueInputBuffer(index, 0, size, lastUs, 0);
                    }
                }
                int index = codec.dequeueOutputBuffer(info, 10_000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat output = codec.getOutputFormat();
                    rate = output.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    ch = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    encoding = pcmEncoding(output);
                    continue;
                }
                if (index < 0) continue;
                if (info.size > 0) {
                    if (rate != sampleRate || (ch != channels && ch != 1)) {
                        throw new OtherFormat(rate, ch, sampleRate, channels);
                    }
                    ByteBuffer buffer = codec.getOutputBuffer(index);
                    if (buffer != null) {
                        samples = toFloats(buffer, info, encoding, samples);
                        // placed by timestamp so the tail lines up with the player's media time
                        long at = Math.round((info.presentationTimeUs - fromUs) * sampleRate / 1e6);
                        int n = sampleCount(info, encoding) / ch;
                        for (int f = 0; f < n; f++) {
                            long o = at + f;
                            if (o < 0) continue;
                            if (o >= frames) break;
                            for (int c = 0; c < channels; c++) {
                                out[(int) o * channels + c] = samples[f * ch + (ch == 1 ? 0 : c)];
                            }
                            covered = Math.max(covered, (int) o + 1);
                        }
                    }
                }
                codec.releaseOutputBuffer(index, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
            if (!stopped) covered = frames;
            return new Decoded(out, covered, stopped && !missing);
        } finally {
            release(codec);
        }
    }

    // 16 bit unless the decoder says otherwise
    static int pcmEncoding(MediaFormat output) {
        return output.containsKey(MediaFormat.KEY_PCM_ENCODING)
                ? output.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
    }

    static int sampleCount(MediaCodec.BufferInfo info, int encoding) {
        return info.size / (encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : 2);
    }

    static float[] toFloats(ByteBuffer buffer, MediaCodec.BufferInfo info, int encoding, float[] samples) {
        buffer.position(info.offset);
        buffer.limit(info.offset + info.size);
        buffer.order(ByteOrder.nativeOrder());
        int count = sampleCount(info, encoding);
        if (samples.length < count) samples = new float[count];
        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            buffer.asFloatBuffer().get(samples, 0, count);
        } else {
            ShortBuffer shorts = buffer.asShortBuffer();
            for (int i = 0; i < count; i++) samples[i] = shorts.get(i) / 32768f;
        }
        return samples;
    }

    // float or 16 bit samples from this byte on, the buffer's position and limit stay
    static void toFloats(ByteBuffer buffer, int from, boolean floats, float[] out, int count) {
        if (floats) {
            for (int i = 0; i < count; i++) out[i] = buffer.getFloat(from + i * 4);
        } else {
            for (int i = 0; i < count; i++) out[i] = buffer.getShort(from + i * 2) / 32768f;
        }
    }

    static void release(@Nullable MediaCodec codec) {
        if (codec == null) return;
        try {
            codec.stop();
        } catch (Exception e) {
            CrossfadeLog.warn("decoder not stopped", e);
        }
        try {
            codec.release();
        } catch (Exception e) {
            CrossfadeLog.warn("decoder not released", e);
        }
    }
}
