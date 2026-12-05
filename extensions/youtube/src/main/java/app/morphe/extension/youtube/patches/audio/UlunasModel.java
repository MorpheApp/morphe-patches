/*
 * Copyright 2026 Morphe.
 *
 * Adapted from Xiaobin Rong's UL-UNAS (MIT License):
 * Copyright (c) 2026 Xiaobin Rong.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.audio;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * Immutable weights and layer kernels for the UL-UNAS (Ultra-Lightweight U-Net via Neural
 * Architecture Search) causal speech isolation network trained on the 2,000-hour DNS3 corpus.
 * <p>
 * Weights are stored on disk as BatchNorm-folded IEEE-754 binary16 values ({@code ~310 KB}) and
 * decoded once lazily when background music reduction is enabled.
 */
final class UlunasModel {
    static final int LOW_FREQ_BINS = 257;
    static final int ERB_LOW_BINS = 65;
    static final int ERB_HIGH_BANDS = 64;
    static final int ERB_TOTAL_BINS = ERB_LOW_BINS + ERB_HIGH_BANDS; // 129
    static final int BOTTLENECK_CHANNELS = 16;
    static final int BOTTLENECK_WIDTH = 33;
    static final int EXPECTED_BYTE_SIZE = 317_304;

    private static final byte MAGIC_0 = 'U';
    private static final byte MAGIC_1 = 'L';
    private static final byte MAGIC_2 = 'U';
    private static final byte MAGIC_3 = '1';

    // Analytical ERB filterbank mapping 192 upper linear bins (2-8 kHz) <-> 64 ERB bands.
    static final float[] ERB_FILTERS = buildErbFilterBank();

    final XConvWeights en0;
    final XMBWeights en1;
    final XDWSWeights en2;
    final XMBWeights en3;
    final XDWSWeights en4;

    final DpgrnnWeights dpgrnn0;
    final DpgrnnWeights dpgrnn1;

    final XDWSWeights de0;
    final XMBWeights de1;
    final XDWSWeights de2;
    final XMBWeights de3;
    final XConvWeights de4;

    private UlunasModel(ShortBuffer reader) {
        en0 = new XConvWeights(reader, 1, 12, 129, 65, 3, 3, 2, 1, false, false);
        en1 = new XMBWeights(reader, 12, 24, 65, 33, 2, 3, 2, 2, false);
        en2 = new XDWSWeights(reader, 24, 24, 33, 33, 2, 3, 1, 2, false);
        en3 = new XMBWeights(reader, 24, 32, 33, 33, 1, 5, 1, 2, false);
        en4 = new XDWSWeights(reader, 32, 16, 33, 33, 1, 5, 1, 2, false);

        dpgrnn0 = new DpgrnnWeights(reader, BOTTLENECK_CHANNELS, BOTTLENECK_WIDTH);
        dpgrnn1 = new DpgrnnWeights(reader, BOTTLENECK_CHANNELS, BOTTLENECK_WIDTH);

        de0 = new XDWSWeights(reader, 16, 32, 33, 33, 1, 5, 1, 2, true);
        de1 = new XMBWeights(reader, 32, 24, 33, 33, 1, 5, 1, 2, true);
        de2 = new XDWSWeights(reader, 24, 24, 33, 33, 2, 3, 1, 2, true);
        de3 = new XMBWeights(reader, 24, 12, 33, 65, 2, 3, 2, 2, true);
        de4 = new XConvWeights(reader, 12, 1, 65, 129, 3, 3, 2, 1, true, true);
    }

    @Nullable
    static UlunasModel load(InputStream stream) throws IOException {
        byte[] raw = new byte[EXPECTED_BYTE_SIZE];
        int totalRead = 0;
        while (totalRead < EXPECTED_BYTE_SIZE) {
            final int read = stream.read(raw, totalRead, EXPECTED_BYTE_SIZE - totalRead);
            if (read < 0) {
                return null;
            }
            totalRead += read;
        }
        if (raw[0] != MAGIC_0 || raw[1] != MAGIC_1 || raw[2] != MAGIC_2 || raw[3] != MAGIC_3) {
            return null;
        }
        ShortBuffer reader = ByteBuffer.wrap(raw, 4, EXPECTED_BYTE_SIZE - 4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer();
        UlunasModel model = new UlunasModel(reader);
        if (reader.hasRemaining()) {
            return null;
        }
        return model;
    }

    static float[] readFp16Array(ShortBuffer reader, int count) {
        float[] out = new float[count];
        for (int i = 0; i < count; i++) {
            out[i] = fp16ToFloat(reader.get());
        }
        return out;
    }

    /**
     * Pure bitwise IEEE-754 binary16 to binary32 conversion compatible with Android API 26+ and JVM
     * unit tests without framework dependencies.
     */
    static float fp16ToFloat(short h) {
        final int bits = h & 0xFFFF;
        final int sign = (bits & 0x8000) << 16;
        final int exp = (bits >>> 10) & 0x1F;
        final int mant = bits & 0x03FF;
        if (exp == 0) {
            if (mant == 0) {
                return Float.intBitsToFloat(sign);
            }
            float val = mant * (1.0f / (1 << 24));
            return sign != 0 ? -val : val;
        }
        if (exp == 31) {
            return Float.intBitsToFloat(sign | 0x7F800000 | (mant << 13));
        }
        return Float.intBitsToFloat(sign | ((exp + 112) << 23) | (mant << 13));
    }

    private static float[] buildErbFilterBank() {
        final int nfft = 512;
        final float fs = 16000.0f;
        final float highLim = 8000.0f;
        final int highBins = LOW_FREQ_BINS - ERB_LOW_BINS; // 192
        final double lowLim = (double) ERB_LOW_BINS / nfft * fs;
        final double erbLow = 21.4 * Math.log10(0.00437 * lowLim + 1.0);
        final double erbHigh = 21.4 * Math.log10(0.00437 * highLim + 1.0);

        int[] bins = new int[ERB_HIGH_BANDS];
        for (int i = 0; i < ERB_HIGH_BANDS; i++) {
            final double erb = erbLow + (erbHigh - erbLow) * i / (ERB_HIGH_BANDS - 1);
            final double hz = (Math.pow(10.0, erb / 21.4) - 1.0) / 0.00437;
            bins[i] = (int) Math.round(hz / fs * nfft);
        }

        float[][] full = new float[ERB_HIGH_BANDS][LOW_FREQ_BINS];
        final int b0 = bins[0];
        final int b1 = bins[1];
        for (int k = b0; k < b1; k++) {
            full[0][k] = (float) ((b1 - k + 1e-12) / (b1 - b0 + 1e-12));
        }
        for (int i = 0; i < ERB_HIGH_BANDS - 2; i++) {
            final int left = bins[i];
            final int center = bins[i + 1];
            final int right = bins[i + 2];
            for (int k = left; k < center; k++) {
                full[i + 1][k] = (float) ((k - left + 1e-12) / (center - left + 1e-12));
            }
            for (int k = center; k < right; k++) {
                full[i + 1][k] = (float) ((right - k + 1e-12) / (right - center + 1e-12));
            }
        }
        final int prev = bins[ERB_HIGH_BANDS - 2];
        final int last = bins[ERB_HIGH_BANDS - 1];
        for (int k = prev; k <= last; k++) {
            full[ERB_HIGH_BANDS - 1][k] = Math.abs(1.0f - full[ERB_HIGH_BANDS - 2][k]);
        }

        float[] compact = new float[ERB_HIGH_BANDS * highBins];
        for (int band = 0; band < ERB_HIGH_BANDS; band++) {
            final int rowOff = band * highBins;
            for (int k = 0; k < highBins; k++) {
                compact[rowOff + k] = Math.abs(full[band][ERB_LOW_BINS + k]);
            }
        }
        return compact;
    }

    static float sigmoid(float x) {
        if (x <= -20.0f) return 0.0f;
        if (x >= 20.0f) return 1.0f;
        return 1.0f / (1.0f + (float) Math.exp(-x));
    }

    static final class ConvWeights {
        final int inC;
        final int outC;
        final int inW;
        final int outW;
        final int kT;
        final int kF;
        final int strideF;
        final int groups;
        final boolean isDeconv;
        final float[] weight;
        final float[] bias;

        ConvWeights(ShortBuffer reader, int inC, int outC, int inW, int outW,
                    int kT, int kF, int strideF, int groups, boolean isDeconv) {
            this.inC = inC;
            this.outC = outC;
            this.inW = inW;
            this.outW = outW;
            this.kT = kT;
            this.kF = kF;
            this.strideF = strideF;
            this.groups = groups;
            this.isDeconv = isDeconv;
            final int weightCount = isDeconv
                    ? inC * (outC / groups) * kT * kF
                    : outC * (inC / groups) * kT * kF;
            this.weight = readFp16Array(reader, weightCount);
            this.bias = readFp16Array(reader, outC);
        }
    }

    static final class AffinePreluWeights {
        final int size;
        final float[] posScale;
        final float[] negScale;
        final float[] bias;

        AffinePreluWeights(ShortBuffer reader, int channels, int width) {
            this.size = channels * width;
            this.posScale = readFp16Array(reader, size);
            this.negScale = readFp16Array(reader, size);
            this.bias = readFp16Array(reader, size);
        }

        void applyInPlace(float[] x) {
            final int n = size;
            for (int i = 0; i < n; i++) {
                final float v = x[i];
                x[i] = (v > 0.0f ? posScale[i] : negScale[i]) * v + bias[i];
            }
        }
    }

    static final class GruWeights {
        final int inputSize;
        final int hiddenSize;
        final float[] wIh;
        final float[] wHh;
        final float[] bR;
        final float[] bZ;
        final float[] bIn;
        final float[] bHn;

        GruWeights(ShortBuffer reader, int inputSize, int hiddenSize) {
            this.inputSize = inputSize;
            this.hiddenSize = hiddenSize;
            this.wIh = readFp16Array(reader, 3 * hiddenSize * inputSize);
            this.wHh = readFp16Array(reader, 3 * hiddenSize * hiddenSize);
            this.bR = readFp16Array(reader, hiddenSize);
            this.bZ = readFp16Array(reader, hiddenSize);
            this.bIn = readFp16Array(reader, hiddenSize);
            this.bHn = readFp16Array(reader, hiddenSize);
        }

        void step(float[] x, int xOff, float[] h, int hOff, float[] scratchNextH) {
            final int inSz = inputSize;
            final int hidSz = hiddenSize;
            final int irBase = 0;
            final int izBase = hidSz * inSz;
            final int inBase = 2 * hidSz * inSz;
            final int hrBase = 0;
            final int hzBase = hidSz * hidSz;
            final int hnBase = 2 * hidSz * hidSz;

            for (int j = 0; j < hidSz; j++) {
                float sumR = bR[j];
                float sumZ = bZ[j];
                float sumIn = bIn[j];
                final int irRow = irBase + j * inSz;
                final int izRow = izBase + j * inSz;
                final int inRow = inBase + j * inSz;
                for (int i = 0; i < inSz; i++) {
                    final float xv = x[xOff + i];
                    sumR += wIh[irRow + i] * xv;
                    sumZ += wIh[izRow + i] * xv;
                    sumIn += wIh[inRow + i] * xv;
                }

                float sumHn = bHn[j];
                final int hrRow = hrBase + j * hidSz;
                final int hzRow = hzBase + j * hidSz;
                final int hnRow = hnBase + j * hidSz;
                for (int i = 0; i < hidSz; i++) {
                    final float hv = h[hOff + i];
                    sumR += wHh[hrRow + i] * hv;
                    sumZ += wHh[hzRow + i] * hv;
                    sumHn += wHh[hnRow + i] * hv;
                }

                final float r = sigmoid(sumR);
                final float z = sigmoid(sumZ);
                final float n = (float) Math.tanh(sumIn + r * sumHn);
                scratchNextH[j] = (1.0f - z) * n + z * h[hOff + j];
            }
            System.arraycopy(scratchNextH, 0, h, hOff, hidSz);
        }
    }

    static final class LinearWeights {
        final int inFeatures;
        final int outFeatures;
        final float[] weight;
        final float[] bias;

        LinearWeights(ShortBuffer reader, int inFeatures, int outFeatures) {
            this.inFeatures = inFeatures;
            this.outFeatures = outFeatures;
            this.weight = readFp16Array(reader, outFeatures * inFeatures);
            this.bias = readFp16Array(reader, outFeatures);
        }

        void apply(float[] in, int inOff, float[] out, int outOff) {
            final int inF = inFeatures;
            final int outF = outFeatures;
            for (int o = 0; o < outF; o++) {
                float acc = bias[o];
                final int row = o * inF;
                for (int i = 0; i < inF; i++) {
                    acc += weight[row + i] * in[inOff + i];
                }
                out[outOff + o] = acc;
            }
        }
    }

    static final class CtfaWeights {
        final int channels;
        final int width;
        final int paddedWidth;
        final int numGroups;
        final GruWeights taGru;
        final LinearWeights taFc;
        final GruWeights faGruFwd;
        final GruWeights faGruRev;
        final LinearWeights faFc;

        CtfaWeights(ShortBuffer reader, int channels, int width) {
            this.channels = channels;
            this.width = width;
            final int rem = width % 4;
            this.paddedWidth = rem == 0 ? width : width + (4 - rem);
            this.numGroups = paddedWidth / 4;
            this.taGru = new GruWeights(reader, channels, channels * 2);
            this.taFc = new LinearWeights(reader, channels * 2, channels);
            this.faGruFwd = new GruWeights(reader, 4, 4);
            this.faGruRev = new GruWeights(reader, 4, 4);
            this.faFc = new LinearWeights(reader, 8, 4);
        }
    }

    static final class XConvWeights {
        final ConvWeights conv;
        @Nullable
        final AffinePreluWeights aprelu;
        final CtfaWeights ctfa;
        final boolean shuffleOut;

        XConvWeights(ShortBuffer reader, int inC, int outC, int inW, int outW,
                     int kT, int kF, int strideF, int groups, boolean isDeconv, boolean isLast) {
            this.conv = new ConvWeights(reader, inC, outC, inW, outW, kT, kF, strideF, groups, isDeconv);
            this.aprelu = isLast ? null : new AffinePreluWeights(reader, outC, outW);
            this.ctfa = new CtfaWeights(reader, outC, outW);
            this.shuffleOut = !isLast && groups == 2;
        }
    }

    static final class XDWSWeights {
        final ConvWeights pconv;
        final AffinePreluWeights pAprelu;
        final boolean shuffleMid;
        final ConvWeights dconv;
        final AffinePreluWeights dAprelu;
        final CtfaWeights ctfa;

        XDWSWeights(ShortBuffer reader, int inC, int outC, int inW, int outW,
                    int kT, int kF, int strideF, int groups, boolean isDeconv) {
            this.pconv = new ConvWeights(reader, inC, outC, inW, inW, 1, 1, 1, groups, false);
            this.pAprelu = new AffinePreluWeights(reader, outC, inW);
            this.shuffleMid = groups == 2;
            this.dconv = new ConvWeights(reader, outC, outC, inW, outW, kT, kF, strideF, outC, isDeconv);
            this.dAprelu = new AffinePreluWeights(reader, outC, outW);
            this.ctfa = new CtfaWeights(reader, outC, outW);
        }
    }

    static final class XMBWeights {
        final ConvWeights pconv1;
        final AffinePreluWeights aprelu1;
        final boolean shuffleMid;
        final ConvWeights dconv;
        final AffinePreluWeights aprelu2;
        final ConvWeights pconv2;
        final CtfaWeights ctfa;
        final boolean hasResidual;
        final boolean shuffleOut;

        XMBWeights(ShortBuffer reader, int inC, int outC, int inW, int outW,
                   int kT, int kF, int strideF, int groups, boolean isDeconv) {
            this.pconv1 = new ConvWeights(reader, inC, outC, inW, inW, 1, 1, 1, groups, false);
            this.aprelu1 = new AffinePreluWeights(reader, outC, inW);
            this.shuffleMid = groups == 2;
            this.dconv = new ConvWeights(reader, outC, outC, inW, outW, kT, kF, strideF, outC, isDeconv);
            this.aprelu2 = new AffinePreluWeights(reader, outC, outW);
            this.pconv2 = new ConvWeights(reader, outC, outC, outW, outW, 1, 1, 1, groups, false);
            this.ctfa = new CtfaWeights(reader, outC, outW);
            this.hasResidual = inC == outC && inW == outW;
            this.shuffleOut = groups == 2;
        }
    }

    static final class DpgrnnWeights {
        final int channels;
        final int width;
        final GruWeights intraFwd1;
        final GruWeights intraRev1;
        final GruWeights intraFwd2;
        final GruWeights intraRev2;
        final LinearWeights intraFc;
        final float[] intraLnWeight;
        final float[] intraLnBias;
        final GruWeights interGru1;
        final GruWeights interGru2;
        final LinearWeights interFc;
        final float[] interLnWeight;
        final float[] interLnBias;

        DpgrnnWeights(ShortBuffer reader, int channels, int width) {
            this.channels = channels;
            this.width = width;
            final int halfC = channels / 2;
            final int quarterC = channels / 4;
            this.intraFwd1 = new GruWeights(reader, halfC, quarterC);
            this.intraRev1 = new GruWeights(reader, halfC, quarterC);
            this.intraFwd2 = new GruWeights(reader, halfC, quarterC);
            this.intraRev2 = new GruWeights(reader, halfC, quarterC);
            this.intraFc = new LinearWeights(reader, channels, channels);
            this.intraLnWeight = readFp16Array(reader, width * channels);
            this.intraLnBias = readFp16Array(reader, width * channels);
            this.interGru1 = new GruWeights(reader, halfC, halfC);
            this.interGru2 = new GruWeights(reader, halfC, halfC);
            this.interFc = new LinearWeights(reader, channels, channels);
            this.interLnWeight = readFp16Array(reader, width * channels);
            this.interLnBias = readFp16Array(reader, width * channels);
        }
    }
}
