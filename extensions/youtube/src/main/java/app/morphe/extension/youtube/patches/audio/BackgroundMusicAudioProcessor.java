/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.audio;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Streaming PCM audio processor that wraps {@link UlunasMusicSeparator} to isolate speech and
 * attenuate background music at any supported sample rate, channel count, and PCM encoding.
 * <p>
 * Maintains a fixed 16 ms (768-sample at 48 kHz) algorithmic framing delay so every call to
 * {@link #process} produces the exact same number of output bytes as input bytes, regardless of
 * incoming chunk size. Non-48 kHz streams are resampled using exact integer-ratio linear
 * interpolation so input and output sample counts never drift.
 */
final class BackgroundMusicAudioProcessor {
    // Matches android.media.AudioFormat constants so this class stays pure Java for unit tests.
    static final int ENCODING_PCM_16BIT = 2;
    static final int ENCODING_PCM_FLOAT = 4;

    private static final int BYTES_PER_PCM16_SAMPLE = 2;
    private static final int BYTES_PER_FLOAT_SAMPLE = 4;
    private static final int MIN_CHANNELS = 1;
    private static final int MAX_CHANNELS = 2;
    private static final int MODEL_SAMPLE_RATE = UlunasMusicSeparator.SAMPLE_RATE;
    private static final int FRAME_SIZE = UlunasMusicSeparator.FRAME_SIZE;
    private static final int MIN_SAMPLE_RATE = 8000;
    private static final int MAX_SAMPLE_RATE = 192000;
    private static final int RING_CAPACITY = 4096;
    private static final int RING_MASK = RING_CAPACITY - 1;
    private static final int RESAMPLE_PREFILL_MARGIN = 4;
    private static final float PCM16_SCALE = 32768.0f;
    private static final float INV_PCM16_SCALE = 1.0f / PCM16_SCALE;
    private static final float PCM16_MIN = -32768.0f;
    private static final float PCM16_MAX = 32767.0f;

    private final UlunasMusicSeparator separator;

    private int sampleRate;
    private int channelCount;
    private int encoding;
    private boolean configured;

    // Exact reduced ratio sampleRate / MODEL_SAMPLE_RATE for drift-free resampling.
    private int rateNum;
    private int rateDen;
    private int upAcc;
    private int downAcc;
    private float upPrevL;
    private float upPrevR;
    private float downPrevL;
    private float downPrevR;
    private float downCurrL;
    private float downCurrR;

    // 48 kHz frame accumulation buffers.
    private final float[] inFrameL = new float[FRAME_SIZE];
    private final float[] inFrameR = new float[FRAME_SIZE];
    private final float[] outFrameL = new float[FRAME_SIZE];
    private final float[] outFrameR = new float[FRAME_SIZE];
    private int inFill;

    // 48 kHz output ring buffer.
    private final float[] ringL = new float[RING_CAPACITY];
    private final float[] ringR = new float[RING_CAPACITY];
    private int ringReadPos;
    private int ringWritePos;

    BackgroundMusicAudioProcessor(UlunasModel model) {
        this.separator = new UlunasMusicSeparator(model);
    }

    /**
     * Returns whether the given PCM stream format is supported by this processor.
     */
    static boolean isSupportedFormat(int sampleRate, int channelCount, int encoding) {
        return sampleRate >= MIN_SAMPLE_RATE
                && sampleRate <= MAX_SAMPLE_RATE
                && (channelCount == MIN_CHANNELS || channelCount == MAX_CHANNELS)
                && (encoding == ENCODING_PCM_16BIT || encoding == ENCODING_PCM_FLOAT);
    }

    /**
     * Configures the processor for the given PCM format. Resets internal state if the format
     * changed or the processor was not yet configured.
     */
    void configure(int sampleRate, int channelCount, int encoding) {
        if (configured
                && this.sampleRate == sampleRate
                && this.channelCount == channelCount
                && this.encoding == encoding) {
            return;
        }
        this.sampleRate = sampleRate;
        this.channelCount = channelCount;
        this.encoding = encoding;

        final int g = gcd(sampleRate, MODEL_SAMPLE_RATE);
        this.rateNum = sampleRate / g;
        this.rateDen = MODEL_SAMPLE_RATE / g;
        this.configured = true;
        reset();
    }

    /**
     * Clears all buffering, resampling, and separator state (called on seek, flush, or track switch).
     */
    void reset() {
        separator.reset();
        inFill = 0;
        upAcc = 0;
        downAcc = 0;
        upPrevL = 0.0f;
        upPrevR = 0.0f;
        downPrevL = 0.0f;
        downPrevR = 0.0f;
        downCurrL = 0.0f;
        downCurrR = 0.0f;

        Arrays.fill(ringL, 0.0f);
        Arrays.fill(ringR, 0.0f);
        ringReadPos = 0;
        final int prefill = sampleRate == MODEL_SAMPLE_RATE
                ? FRAME_SIZE
                : FRAME_SIZE + RESAMPLE_PREFILL_MARGIN;
        ringWritePos = prefill & RING_MASK;
    }

    /**
     * Processes {@code sizeInBytes} bytes from {@code input} starting at {@code inputOffset} and
     * writes the exact same number of processed bytes into {@code output} starting at position 0.
     * Does not modify {@code input}'s position, limit, or byte order.
     *
     * @param input       Source PCM buffer (little-endian samples).
     * @param inputOffset Starting byte offset in {@code input}.
     * @param sizeInBytes Number of bytes to process.
     * @param output      Destination buffer with capacity at least {@code sizeInBytes}; positioned
     *                    at {@code [0, sizeInBytes)} on return with {@link ByteOrder#LITTLE_ENDIAN}.
     * @param musicVolume Background music retention level in {@code [0.0, 1.0]}.
     */
    void process(ByteBuffer input, int inputOffset, int sizeInBytes,
                 ByteBuffer output, float musicVolume) {
        output.order(ByteOrder.LITTLE_ENDIAN);
        output.clear();

        final boolean isFloat = encoding == ENCODING_PCM_FLOAT;
        final int bytesPerSample = isFloat ? BYTES_PER_FLOAT_SAMPLE : BYTES_PER_PCM16_SAMPLE;
        final int bytesPerFrame = bytesPerSample * channelCount;
        final int frameCount = sizeInBytes / bytesPerFrame;
        final boolean swapInputBytes = input.order() != ByteOrder.LITTLE_ENDIAN;
        final boolean nativeRate = sampleRate == MODEL_SAMPLE_RATE;

        int inPos = inputOffset;
        int outPos = 0;

        if (channelCount == MIN_CHANNELS) {
            for (int i = 0; i < frameCount; i++) {
                final float sampleIn = readSample(input, inPos, isFloat, swapInputBytes);
                inPos += bytesPerSample;

                final float sampleOut;
                if (nativeRate) {
                    push48kMono(sampleIn, musicVolume);
                    sampleOut = pop48kLeft();
                } else {
                    sampleOut = resampleMonoSample(sampleIn, musicVolume);
                }

                writeSample(output, outPos, sampleOut, isFloat);
                outPos += bytesPerSample;
            }
        } else {
            for (int i = 0; i < frameCount; i++) {
                final float leftIn = readSample(input, inPos, isFloat, swapInputBytes);
                final float rightIn = readSample(input, inPos + bytesPerSample, isFloat, swapInputBytes);
                inPos += bytesPerFrame;

                if (nativeRate) {
                    push48kStereo(leftIn, rightIn, musicVolume);
                    final int readIdx = ringReadPos;
                    final float leftOut = ringL[readIdx];
                    final float rightOut = ringR[readIdx];
                    ringReadPos = (readIdx + 1) & RING_MASK;
                    writeSample(output, outPos, leftOut, isFloat);
                    writeSample(output, outPos + bytesPerSample, rightOut, isFloat);
                } else {
                    resampleStereoSample(leftIn, rightIn, output, outPos, bytesPerSample, isFloat, musicVolume);
                }
                outPos += bytesPerFrame;
            }
        }

        // Preserve any trailing sub-frame bytes verbatim.
        final int alignedBytes = frameCount * bytesPerFrame;
        for (int i = alignedBytes; i < sizeInBytes; i++) {
            output.put(i, input.get(inputOffset + i));
        }

        output.position(0);
        output.limit(sizeInBytes);
    }

    private void push48kMono(float sample, float musicVolume) {
        inFrameL[inFill++] = sample;
        if (inFill == FRAME_SIZE) {
            separator.processMonoFrame(inFrameL, outFrameL, musicVolume);
            appendRingMono(outFrameL);
            inFill = 0;
        }
    }

    private void push48kStereo(float left, float right, float musicVolume) {
        inFrameL[inFill] = left;
        inFrameR[inFill] = right;
        inFill++;
        if (inFill == FRAME_SIZE) {
            separator.processStereoFrame(inFrameL, inFrameR, outFrameL, outFrameR, musicVolume);
            appendRingStereo(outFrameL, outFrameR);
            inFill = 0;
        }
    }

    private float resampleMonoSample(float sampleIn, float musicVolume) {
        while (upAcc < rateDen) {
            final float frac = (float) upAcc / rateDen;
            push48kMono(upPrevL + frac * (sampleIn - upPrevL), musicVolume);
            upAcc += rateNum;
        }
        upAcc -= rateDen;
        upPrevL = sampleIn;

        final float frac = (float) downAcc / rateNum;
        final float out = downPrevL + frac * (downCurrL - downPrevL);
        downAcc += rateDen;
        while (downAcc >= rateNum) {
            downAcc -= rateNum;
            downPrevL = downCurrL;
            downCurrL = pop48kLeft();
        }
        return out;
    }

    private void resampleStereoSample(float leftIn, float rightIn, ByteBuffer output, int outPos,
                                      int bytesPerSample, boolean isFloat, float musicVolume) {
        while (upAcc < rateDen) {
            final float frac = (float) upAcc / rateDen;
            push48kStereo(
                    upPrevL + frac * (leftIn - upPrevL),
                    upPrevR + frac * (rightIn - upPrevR),
                    musicVolume
            );
            upAcc += rateNum;
        }
        upAcc -= rateDen;
        upPrevL = leftIn;
        upPrevR = rightIn;

        final float frac = (float) downAcc / rateNum;
        final float leftOut = downPrevL + frac * (downCurrL - downPrevL);
        final float rightOut = downPrevR + frac * (downCurrR - downPrevR);
        downAcc += rateDen;
        while (downAcc >= rateNum) {
            downAcc -= rateNum;
            downPrevL = downCurrL;
            downPrevR = downCurrR;
            final int readIdx = ringReadPos;
            downCurrL = ringL[readIdx];
            downCurrR = ringR[readIdx];
            ringReadPos = (readIdx + 1) & RING_MASK;
        }

        writeSample(output, outPos, leftOut, isFloat);
        writeSample(output, outPos + bytesPerSample, rightOut, isFloat);
    }

    private void appendRingMono(float[] src) {
        final int firstPart = Math.min(FRAME_SIZE, RING_CAPACITY - ringWritePos);
        System.arraycopy(src, 0, ringL, ringWritePos, firstPart);
        final int secondPart = FRAME_SIZE - firstPart;
        if (secondPart > 0) {
            System.arraycopy(src, firstPart, ringL, 0, secondPart);
        }
        ringWritePos = (ringWritePos + FRAME_SIZE) & RING_MASK;
    }

    private void appendRingStereo(float[] srcL, float[] srcR) {
        final int firstPart = Math.min(FRAME_SIZE, RING_CAPACITY - ringWritePos);
        System.arraycopy(srcL, 0, ringL, ringWritePos, firstPart);
        System.arraycopy(srcR, 0, ringR, ringWritePos, firstPart);
        final int secondPart = FRAME_SIZE - firstPart;
        if (secondPart > 0) {
            System.arraycopy(srcL, firstPart, ringL, 0, secondPart);
            System.arraycopy(srcR, firstPart, ringR, 0, secondPart);
        }
        ringWritePos = (ringWritePos + FRAME_SIZE) & RING_MASK;
    }

    private float pop48kLeft() {
        final float value = ringL[ringReadPos];
        ringReadPos = (ringReadPos + 1) & RING_MASK;
        return value;
    }

    private static float readSample(ByteBuffer buffer, int pos, boolean isFloat, boolean swapBytes) {
        if (isFloat) {
            final float sample = swapBytes
                    ? Float.intBitsToFloat(Integer.reverseBytes(buffer.getInt(pos)))
                    : buffer.getFloat(pos);
            return sample * PCM16_SCALE;
        }
        final short sample = swapBytes
                ? Short.reverseBytes(buffer.getShort(pos))
                : buffer.getShort(pos);
        return sample;
    }

    private static void writeSample(ByteBuffer buffer, int pos, float sample, boolean isFloat) {
        if (isFloat) {
            float scaled = sample * INV_PCM16_SCALE;
            if (scaled > 1.0f) {
                scaled = 1.0f;
            } else if (scaled < -1.0f) {
                scaled = -1.0f;
            }
            buffer.putFloat(pos, scaled);
        } else {
            float clamped = sample;
            if (clamped > PCM16_MAX) {
                clamped = PCM16_MAX;
            } else if (clamped < PCM16_MIN) {
                clamped = PCM16_MIN;
            }
            buffer.putShort(pos, (short) Math.round(clamped));
        }
    }

    private static int gcd(int a, int b) {
        int x = a;
        int y = b;
        while (y != 0) {
            final int t = x % y;
            x = y;
            y = t;
        }
        return x;
    }
}
