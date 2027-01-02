/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.function.Supplier;

import app.morphe.extension.music.crossfade.dsp.Resampler;
import app.morphe.extension.shared.Logger;

/** plays the finished mix at the speed and pitch the user set */
final class SpeedStage {
    // well over the output latency
    private static final int HISTORY = 1024;

    private final int rate, channels;
    private static final int PITCH_STEPS = 1000;
    // more than the resampler filter reaches back
    private static final int BEFORE = 256;

    private AppSonic sonic;
    private final Supplier<AppSonic> sonics;
    // pitch and that much speed, sonic's own way distorts well above 1x
    private Resampler resampler;
    private long resampled, resampledOut;
    private int leaveOut;
    private final float[] before;
    private int beforeFrames;
    private volatile float speed = 1f, pitch = 1f;
    private long taken, given;
    private final long[] outAt = new long[HISTORY], mixAt = new long[HISTORY];
    private int next, size;
    private float[] out = new float[0];
    private int outFrames;
    private float[] tempoed = new float[0];
    private ByteBuffer in = ByteBuffer.allocateDirect(0);

    SpeedStage(int rate, int channels) {
        this(rate, channels, AppSonic::create);
    }

    SpeedStage(int rate, int channels, Supplier<AppSonic> sonics) {
        this.rate = rate;
        this.channels = channels;
        this.sonics = sonics;
        before = new float[BEFORE * channels];
    }

    float speed() {
        return speed;
    }

    float pitch() {
        return pitch;
    }

    synchronized long given() {
        return given;
    }

    synchronized void set(float newSpeed, float newPitch) {
        if (newSpeed == speed && newPitch == pitch || !(newSpeed > 0f) || !(newPitch > 0f)) return;
        mark();
        if (sonic != null) {
            sonic.patch_sonicQueueEndOfStream();
            drain();
        }
        if (resampler != null) resampler.finish();
        speed = newSpeed;
        pitch = newPitch;
        make(true);
    }

    private void make(boolean goesOn) {
        float tempo = speed / pitch;
        sonic = Math.abs(tempo - 1f) < 1e-4f ? null : sonics.get();
        if (sonic != null) {
            sonic.patch_sonicStart(rate, channels, tempo);
        } else if (Math.abs(tempo - 1f) >= 1e-4f) {
            Logger.printInfo(() -> "Crossfade: the app's speed processor is missing, the mix keeps its tempo");
        }
        int steps = Math.round(pitch * PITCH_STEPS);
        resampler = steps == PITCH_STEPS ? null : new Resampler(steps, PITCH_STEPS, channels, this::give);
        resampled = resampledOut = 0;
        leaveOut = 0;
        if (resampler != null && sonic == null && goesOn && beforeFrames > 0) {
            leaveOut = Math.round(beforeFrames / pitch);
            resampler.feed(before, (BEFORE - beforeFrames) * channels, beforeFrames);
        }
    }

    synchronized int process(float[] mix, int frames) {
        mark();
        taken += frames;
        if (sonic == null) {
            changePitch(mix, frames);
        } else {
            int bytes = frames * channels * 4;
            if (in.capacity() < bytes) in = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
            in.clear();
            in.asFloatBuffer().put(mix, 0, frames * channels);
            in.limit(bytes);
            sonic.patch_sonicQueueInput(in);
            drain();
        }
        remember(mix, frames);
        int n = outFrames;
        outFrames = 0;
        return n;
    }

    float[] frames() {
        return out;
    }

    synchronized void flush() {
        size = 0;
        outFrames = 0;
        beforeFrames = 0;
        make(false);
    }

    synchronized long mixFrame(long frame) {
        long toOut = given, toMix = heardUpTo();
        if (frame >= toOut) return toMix;
        for (int i = 0; i < size; i++) {
            int k = Math.floorMod(next - 1 - i, HISTORY);
            if (outAt[k] <= frame) {
                return toOut == outAt[k] ? mixAt[k]
                        : mixAt[k] + Math.round((double) (frame - outAt[k]) * (toMix - mixAt[k]) / (toOut - outAt[k]));
            }
            toOut = outAt[k];
            toMix = mixAt[k];
        }
        return Math.max(0, toMix - (toOut - frame));
    }

    private long heardUpTo() {
        double held = sonic == null ? 0 : sonic.patch_sonicPendingInputBytes() / (4.0 * channels);
        if (resampler != null) held += Math.max(0, resampled - resampledOut * (double) pitch) * speed / pitch;
        return taken - Math.round(held);
    }

    private void mark() {
        long mix = heardUpTo();
        if (size > 0) {
            int last = Math.floorMod(next - 1, HISTORY);
            if (outAt[last] == given) {
                mixAt[last] = mix;
                return;
            }
        }
        outAt[next] = given;
        mixAt[next] = mix;
        next = (next + 1) % HISTORY;
        size = Math.min(HISTORY, size + 1);
    }

    private void drain() {
        ByteBuffer drain = sonic.patch_sonicGetOutput().order(ByteOrder.nativeOrder());
        int frames = drain.remaining() / (4 * channels);
        if (tempoed.length < frames * channels) tempoed = new float[frames * channels];
        drain.asFloatBuffer().get(tempoed, 0, frames * channels);
        changePitch(tempoed, frames);
    }

    private void changePitch(float[] pcm, int frames) {
        if (resampler == null) {
            give(pcm, frames);
            return;
        }
        resampled += frames;
        resampler.feed(pcm, 0, frames);
    }

    private void give(float[] pcm, int frames) {
        int skip = Math.min(leaveOut, frames);
        leaveOut -= skip;
        int n = frames - skip;
        room(n);
        System.arraycopy(pcm, skip * channels, out, outFrames * channels, n * channels);
        outFrames += n;
        given += n;
        resampledOut += n;
    }

    private void remember(float[] mix, int frames) {
        int n = Math.min(BEFORE, frames);
        System.arraycopy(before, n * channels, before, 0, (BEFORE - n) * channels);
        System.arraycopy(mix, (frames - n) * channels, before, (BEFORE - n) * channels, n * channels);
        beforeFrames = Math.min(BEFORE, beforeFrames + n);
    }

    private void room(int frames) {
        int samples = (outFrames + frames) * channels;
        if (out.length < samples) out = Arrays.copyOf(out, samples);
    }
}
