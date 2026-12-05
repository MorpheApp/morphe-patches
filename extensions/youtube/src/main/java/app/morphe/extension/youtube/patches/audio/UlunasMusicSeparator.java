/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Adapted from Xiaobin Rong's UL-UNAS (MIT License):
 * Copyright (c) 2026 Xiaobin Rong.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.audio;

import androidx.annotation.Nullable;

import java.util.Arrays;

/**
 * Streaming neural speech isolator and background music suppressor combining:
 * <ul>
 *   <li><b>UL-UNAS</b> (Ultra-Lightweight U-Net with Dual-Path Grouped RNNs and Causal
 *       Time-Frequency Attention) for 31.25 Hz narrowband harmonic/formant separation,</li>
 *   <li><b>Zero-resampling 48 kHz 1536-point STFT</b> with sibilant-driven high-band extension,</li>
 *   <li><b>Per-bin stereo phase/level coherence</b> to reject panned and wide-stereo instruments,</li>
 *   <li><b>Adaptive speech-presence gating</b> to silence loud music during pauses and interludes.</li>
 * </ul>
 * All working buffers and recurrent states are preallocated per instance for zero GC pressure.
 */
final class UlunasMusicSeparator {
    static final int SAMPLE_RATE = 48_000;
    static final int FRAME_SIZE = 768; // 16 ms hop at 48 kHz
    static final int WINDOW_SIZE = Fft1536.WINDOW_SIZE; // 1536 (32 ms window)
    static final int FREQ_SIZE = Fft1536.FREQ_SIZE; // 769 bins (0 - 24 kHz)

    private static final int LOW_BINS = UlunasModel.LOW_FREQ_BINS; // 257 bins (0 - 8 kHz)
    private static final int ERB_LOW = UlunasModel.ERB_LOW_BINS; // 65
    private static final int ERB_HIGH = UlunasModel.ERB_HIGH_BANDS; // 64
    private static final int ERB_TOTAL = UlunasModel.ERB_TOTAL_BINS; // 129
    private static final int ERB_SRC_BINS = LOW_BINS - ERB_LOW; // 192
    private static final int SIBILANT_START_BIN = 176; // ~5.5 kHz
    private static final int HIGH_EXT_END_BIN = 512; // 16 kHz
    private static final int PRESENCE_START_BIN = 6; // ~187 Hz
    private static final int PRESENCE_END_BIN = 112; // 3500 Hz
    private static final int PRESENCE_COUNT = PRESENCE_END_BIN - PRESENCE_START_BIN;

    private static final float PCM16_NORM = 1.0f / 32768.0f;
    private static final float PCM16_RESTORE = 32768.0f;
    private static final float STFT_48K_TO_16K_SCALE = 1.0f / 3.0f;
    private static final float INV_LN10 = (float) (1.0 / Math.log(10.0));
    private static final float MAG_EPS = 1e-12f;
    private static final float COHERENCE_EPS = 1e-12f;
    private static final double LAYER_NORM_EPS = 1e-8;
    private static final float STEREO_MID_BASE = 0.35f;
    private static final float STEREO_MID_COH_WEIGHT = 0.65f;
    private static final float STEREO_SIDE_SCALE = 0.20f;
    private static final int PRESENCE_PERCENTILE = 85;
    private static final int PERCENT_DENOM = 100;
    private static final float PRESENCE_ATTACK_PREV = 0.60f;
    private static final float PRESENCE_ATTACK_CURR = 0.40f;
    private static final float PRESENCE_RELEASE_PREV = 0.88f;
    private static final float PRESENCE_RELEASE_CURR = 0.12f;
    private static final float GATE_THRESHOLD = 0.12f;
    private static final float GATE_SPAN = 0.25f;
    private static final float MASK_SHARPEN_EXTRA = 0.35f;
    private static final float GATE_FLOOR = 0.015f;

    private static final int WIDTH_65 = UlunasModel.ERB_LOW_BINS;
    private static final int WIDTH_33 = UlunasModel.BOTTLENECK_WIDTH;
    private static final int CH_12 = 12;
    private static final int CH_16 = UlunasModel.BOTTLENECK_CHANNELS;
    private static final int CH_24 = 24;
    private static final int CH_32 = 32;
    private static final int MAX_GRU_HIDDEN = 64;
    private static final int CTFA_GROUP_WIDTH = 4;
    private static final int CTFA_BI_WIDTH = 8;
    private static final int CTFA_MAX_PADDED_WIDTH = 132;
    private static final int DP_QUARTER_CHANNELS = CH_16 / 4;

    private static final float[] ANALYSIS_WINDOW = new float[WINDOW_SIZE];
    private static final float[] SYNTHESIS_WINDOW = new float[WINDOW_SIZE];

    static {
        for (int n = 0; n < WINDOW_SIZE; n++) {
            ANALYSIS_WINDOW[n] = (float) (0.5 - 0.5 * Math.cos(2.0 * Math.PI * n / WINDOW_SIZE));
        }
        for (int n = 0; n < FRAME_SIZE; n++) {
            final float w0 = ANALYSIS_WINDOW[n];
            final float w1 = ANALYSIS_WINDOW[n + FRAME_SIZE];
            final float norm = w0 * w0 + w1 * w1;
            SYNTHESIS_WINDOW[n] = w0 / norm;
            SYNTHESIS_WINDOW[n + FRAME_SIZE] = w1 / norm;
        }
    }

    private final UlunasModel model;
    private final Fft1536 fft = new Fft1536();

    // STFT overlap-add state (mono/Mid + Side).
    private final float[] anaMemMid = new float[FRAME_SIZE];
    private final float[] synMemMid = new float[FRAME_SIZE];
    private final float[] anaMemSide = new float[FRAME_SIZE];
    private final float[] synMemSide = new float[FRAME_SIZE];
    private float smoothPresence;

    // Temporal convolution state caches matching StreamULUNAS.CONV_CACHE_SHAPES.
    private final float[] cE0Prev0 = new float[ERB_TOTAL];
    private final float[] cE0Prev1 = new float[ERB_TOTAL];
    private final float[] cE1Prev = new float[CH_24 * WIDTH_65];
    private final float[] cE2Prev = new float[CH_24 * WIDTH_33];
    private final float[] cD2Prev = new float[CH_24 * WIDTH_33];
    private final float[] cD3Prev = new float[CH_12 * WIDTH_33];
    private final float[] cD4Prev0 = new float[CH_12 * WIDTH_65];
    private final float[] cD4Prev1 = new float[CH_12 * WIDTH_65];

    // Causal time-frequency attention (cTFA) GRU states.
    private final float[] tfaState0 = new float[CH_24];
    private final float[] tfaState1 = new float[CH_24 * 2];
    private final float[] tfaState2 = new float[CH_24 * 2];
    private final float[] tfaState3 = new float[MAX_GRU_HIDDEN];
    private final float[] tfaState4 = new float[CH_32];
    private final float[] tfaState5 = new float[MAX_GRU_HIDDEN];
    private final float[] tfaState6 = new float[CH_24 * 2];
    private final float[] tfaState7 = new float[CH_24 * 2];
    private final float[] tfaState8 = new float[CH_24];
    private final float[] tfaState9 = new float[2];

    // Dual-path grouped RNN inter-frame states (33 * 16).
    private final float[] interState0 = new float[WIDTH_33 * CH_16];
    private final float[] interState1 = new float[WIDTH_33 * CH_16];

    // Preallocated STFT & stereo scratch buffers.
    private final float[] windowBuf = new float[WINDOW_SIZE];
    private final float[] midIn = new float[FRAME_SIZE];
    private final float[] sideIn = new float[FRAME_SIZE];
    private final float[] midOut = new float[FRAME_SIZE];
    private final float[] sideOut = new float[FRAME_SIZE];
    private final float[] mRe = new float[FREQ_SIZE];
    private final float[] mIm = new float[FREQ_SIZE];
    private final float[] sRe = new float[FREQ_SIZE];
    private final float[] sIm = new float[FREQ_SIZE];
    private final float[] lowRe = new float[LOW_BINS];
    private final float[] lowIm = new float[LOW_BINS];
    private final float[] lowMask = new float[LOW_BINS];
    private final float[] presenceScratch = new float[PRESENCE_COUNT];

    // Preallocated U-Net layer activation buffers.
    private final float[] logMag257 = new float[LOW_BINS];
    private final float[] erbFeat = new float[ERB_TOTAL];
    private final float[] enOut0 = new float[CH_12 * WIDTH_65];
    private final float[] enOut1 = new float[CH_24 * WIDTH_33];
    private final float[] enOut2 = new float[CH_24 * WIDTH_33];
    private final float[] enOut3 = new float[CH_32 * WIDTH_33];
    private final float[] enOut4 = new float[CH_16 * WIDTH_33];
    private final float[] dpBuf0 = new float[CH_16 * WIDTH_33];
    private final float[] dpBuf1 = new float[CH_16 * WIDTH_33];
    private final float[] skipIn = new float[CH_32 * WIDTH_65];
    private final float[] workA = new float[CH_32 * WIDTH_65];
    private final float[] workB = new float[CH_32 * WIDTH_65];
    private final float[] workC = new float[CH_32 * WIDTH_65];
    private final float[] deOut0 = new float[CH_32 * WIDTH_33];
    private final float[] deOut1 = new float[CH_24 * WIDTH_33];
    private final float[] deOut2 = new float[CH_24 * WIDTH_33];
    private final float[] deOut3 = new float[CH_12 * WIDTH_65];
    private final float[] deOut4 = new float[ERB_TOTAL];

    // Scratch buffers for cTFA and DPGRNN.
    private final float[] gruNextScratch = new float[MAX_GRU_HIDDEN];
    private final float[] ctfaZt = new float[CH_32];
    private final float[] ctfaAt = new float[CH_32];
    private final float[] ctfaFreqEnergy = new float[CTFA_MAX_PADDED_WIDTH];
    private final float[] ctfaFaFwdH = new float[CTFA_GROUP_WIDTH];
    private final float[] ctfaFaRevH = new float[CTFA_GROUP_WIDTH];
    private final float[] ctfaFaBi = new float[WIDTH_33 * CTFA_BI_WIDTH];
    private final float[] ctfaAf = new float[CTFA_MAX_PADDED_WIDTH];
    private final float[] dpXfc = new float[WIDTH_33 * CH_16];
    private final float[] dpBiOut = new float[WIDTH_33 * CH_16];
    private final float[] dpLinearOut = new float[WIDTH_33 * CH_16];
    private final float[] dpIntraOut = new float[WIDTH_33 * CH_16];
    private final float[] dpGruH1 = new float[DP_QUARTER_CHANNELS];
    private final float[] dpGruH2 = new float[DP_QUARTER_CHANNELS];

    UlunasMusicSeparator(UlunasModel model) {
        this.model = model;
    }

    void reset() {
        Arrays.fill(anaMemMid, 0.0f);
        Arrays.fill(synMemMid, 0.0f);
        Arrays.fill(anaMemSide, 0.0f);
        Arrays.fill(synMemSide, 0.0f);
        smoothPresence = 0.0f;

        Arrays.fill(cE0Prev0, 0.0f);
        Arrays.fill(cE0Prev1, 0.0f);
        Arrays.fill(cE1Prev, 0.0f);
        Arrays.fill(cE2Prev, 0.0f);
        Arrays.fill(cD2Prev, 0.0f);
        Arrays.fill(cD3Prev, 0.0f);
        Arrays.fill(cD4Prev0, 0.0f);
        Arrays.fill(cD4Prev1, 0.0f);

        Arrays.fill(tfaState0, 0.0f);
        Arrays.fill(tfaState1, 0.0f);
        Arrays.fill(tfaState2, 0.0f);
        Arrays.fill(tfaState3, 0.0f);
        Arrays.fill(tfaState4, 0.0f);
        Arrays.fill(tfaState5, 0.0f);
        Arrays.fill(tfaState6, 0.0f);
        Arrays.fill(tfaState7, 0.0f);
        Arrays.fill(tfaState8, 0.0f);
        Arrays.fill(tfaState9, 0.0f);

        Arrays.fill(interState0, 0.0f);
        Arrays.fill(interState1, 0.0f);
    }

    /**
     * Processes one 768-sample (16 ms) mono frame at 48 kHz in 16-bit PCM range [-32768, 32767].
     */
    float processMonoFrame(float[] in, float[] out, float musicVolume) {
        final float alpha = clamp01(musicVolume);
        final float reduction = 1.0f - alpha;

        analyzeFrame(anaMemMid, in, mRe, mIm);
        for (int k = 0; k < LOW_BINS; k++) {
            lowRe[k] = mRe[k] * STFT_48K_TO_16K_SCALE;
            lowIm[k] = mIm[k] * STFT_48K_TO_16K_SCALE;
        }

        inferMask257(lowRe, lowIm, lowMask);
        final float speechProb = updateSpeechPresence(lowMask);

        if (reduction > 0.0f) {
            final float gate = computeSpeechGate(speechProb);
            final float sharpenExp = 1.0f + MASK_SHARPEN_EXTRA * reduction;
            for (int k = 0; k < LOW_BINS; k++) {
                final float isoGain = sharpenMask(lowMask[k], sharpenExp) * gate;
                final float g = alpha + reduction * isoGain;
                mRe[k] *= g;
                mIm[k] *= g;
            }
            final float sibDrive = sharpenMask(meanRange(lowMask, SIBILANT_START_BIN, LOW_BINS), sharpenExp) * gate;
            final float invSpan = 1.0f / (HIGH_EXT_END_BIN - LOW_BINS);
            for (int k = LOW_BINS; k < HIGH_EXT_END_BIN; k++) {
                final float taper = 1.0f - (k - LOW_BINS) * invSpan;
                final float g = alpha + reduction * sibDrive * taper;
                mRe[k] *= g;
                mIm[k] *= g;
            }
            for (int k = HIGH_EXT_END_BIN; k < FREQ_SIZE; k++) {
                mRe[k] *= alpha;
                mIm[k] *= alpha;
            }
        }

        synthesizeFrame(synMemMid, mRe, mIm, out);
        return speechProb;
    }

    /**
     * Processes one 768-sample (16 ms) stereo frame at 48 kHz in 16-bit PCM range [-32768, 32767].
     */
    float processStereoFrame(float[] leftIn, float[] rightIn,
                             float[] leftOut, float[] rightOut, float musicVolume) {
        final float alpha = clamp01(musicVolume);
        final float reduction = 1.0f - alpha;

        for (int i = 0; i < FRAME_SIZE; i++) {
            final float l = leftIn[i];
            final float r = rightIn[i];
            midIn[i] = 0.5f * (l + r);
            sideIn[i] = 0.5f * (l - r);
        }

        analyzeFrame(anaMemMid, midIn, mRe, mIm);
        analyzeFrame(anaMemSide, sideIn, sRe, sIm);

        for (int k = 0; k < LOW_BINS; k++) {
            lowRe[k] = mRe[k] * STFT_48K_TO_16K_SCALE;
            lowIm[k] = mIm[k] * STFT_48K_TO_16K_SCALE;
        }

        inferMask257(lowRe, lowIm, lowMask);
        final float speechProb = updateSpeechPresence(lowMask);

        if (reduction > 0.0f) {
            final float gate = computeSpeechGate(speechProb);
            final float sharpenExp = 1.0f + MASK_SHARPEN_EXTRA * reduction;
            final float sibDrive = sharpenMask(meanRange(lowMask, SIBILANT_START_BIN, LOW_BINS), sharpenExp) * gate;
            final float invSpan = 1.0f / (HIGH_EXT_END_BIN - LOW_BINS);

            for (int k = 0; k < FREQ_SIZE; k++) {
                final float baseMask;
                if (k < LOW_BINS) {
                    baseMask = sharpenMask(lowMask[k], sharpenExp) * gate;
                } else if (k < HIGH_EXT_END_BIN) {
                    baseMask = sibDrive * (1.0f - (k - LOW_BINS) * invSpan);
                } else {
                    baseMask = 0.0f;
                }

                // Recover L = M + S and R = M - S at bin k to measure stereo dialogue coherence.
                final float mr = mRe[k];
                final float mi = mIm[k];
                final float sr = sRe[k];
                final float si = sIm[k];
                final float lr = mr + sr;
                final float li = mi + si;
                final float rr = mr - sr;
                final float ri = mi - si;

                final float crossRe = lr * rr + li * ri;
                final float avgPower = 0.5f * (lr * lr + li * li + rr * rr + ri * ri) + COHERENCE_EPS;
                final float coh = clamp01(crossRe / avgPower);

                final float isoMid = baseMask * (STEREO_MID_BASE + STEREO_MID_COH_WEIGHT * coh);
                final float isoSide = baseMask * coh * coh * STEREO_SIDE_SCALE;
                final float gMid = alpha + reduction * isoMid;
                final float gSide = alpha + reduction * isoSide;

                mRe[k] = mr * gMid;
                mIm[k] = mi * gMid;
                sRe[k] = sr * gSide;
                sIm[k] = si * gSide;
            }
        }

        synthesizeFrame(synMemMid, mRe, mIm, midOut);
        synthesizeFrame(synMemSide, sRe, sIm, sideOut);

        for (int i = 0; i < FRAME_SIZE; i++) {
            final float m = midOut[i];
            final float s = sideOut[i];
            leftOut[i] = m + s;
            rightOut[i] = m - s;
        }
        return speechProb;
    }

    /**
     * Runs one streaming frame of the UL-UNAS neural network on 257 complex STFT bins (0-8 kHz)
     * and writes the predicted real-valued speech mask into {@code outMask257}.
     */
    void inferMask257(float[] specRe257, float[] specIm257, float[] outMask257) {
        for (int k = 0; k < LOW_BINS; k++) {
            final float r = specRe257[k];
            final float im = specIm257[k];
            final float mag = Math.max((float) Math.sqrt(r * r + im * im), MAG_EPS);
            logMag257[k] = (float) Math.log(mag) * INV_LN10;
        }

        // ERB compression: 65 low linear bins + 64 high ERB bands = 129 features.
        System.arraycopy(logMag257, 0, erbFeat, 0, ERB_LOW);
        float[] erbFilters = UlunasModel.ERB_FILTERS;
        for (int band = 0; band < ERB_HIGH; band++) {
            float acc = 0.0f;
            final int row = band * ERB_SRC_BINS;
            for (int k = 0; k < ERB_SRC_BINS; k++) {
                acc += logMag257[ERB_LOW + k] * erbFilters[row + k];
            }
            erbFeat[ERB_LOW + band] = acc;
        }

        // 5-stage causal U-Net encoder.
        runXConv(erbFeat, enOut0, cE0Prev0, cE0Prev1, tfaState0, model.en0);
        runXmb(enOut0, enOut1, cE1Prev, tfaState1, model.en1);
        runXdws(enOut1, enOut2, cE2Prev, tfaState2, model.en2);
        runXmb(enOut2, enOut3, null, tfaState3, model.en3);
        runXdws(enOut3, enOut4, null, tfaState4, model.en4);

        // 2-stage Dual-Path Grouped RNN bottleneck.
        runDpgrnn(enOut4, dpBuf0, interState0, model.dpgrnn0);
        runDpgrnn(dpBuf0, dpBuf1, interState1, model.dpgrnn1);

        // 5-stage U-Net decoder with additive skip connections.
        addVectors(dpBuf1, enOut4, skipIn, CH_16 * WIDTH_33);
        runXdws(skipIn, deOut0, null, tfaState5, model.de0);

        addVectors(deOut0, enOut3, skipIn, CH_32 * WIDTH_33);
        runXmb(skipIn, deOut1, null, tfaState6, model.de1);

        addVectors(deOut1, enOut2, skipIn, CH_24 * WIDTH_33);
        runXdws(skipIn, deOut2, cD2Prev, tfaState7, model.de2);

        addVectors(deOut2, enOut1, skipIn, CH_24 * WIDTH_33);
        runXmb(skipIn, deOut3, cD3Prev, tfaState8, model.de3);

        addVectors(deOut3, enOut0, skipIn, CH_12 * WIDTH_65);
        runXConv(skipIn, deOut4, cD4Prev0, cD4Prev1, tfaState9, model.de4);

        for (int i = 0; i < ERB_TOTAL; i++) {
            deOut4[i] = UlunasModel.sigmoid(deOut4[i]);
        }

        // ERB expansion back to 257 bins.
        System.arraycopy(deOut4, 0, outMask257, 0, ERB_LOW);
        for (int k = 0; k < ERB_SRC_BINS; k++) {
            float acc = 0.0f;
            for (int band = 0; band < ERB_HIGH; band++) {
                acc += deOut4[ERB_LOW + band] * erbFilters[band * ERB_SRC_BINS + k];
            }
            outMask257[ERB_LOW + k] = clamp01(acc);
        }
    }

    private void analyzeFrame(float[] mem, float[] pcmIn, float[] outRe, float[] outIm) {
        for (int i = 0; i < FRAME_SIZE; i++) {
            windowBuf[i] = mem[i] * ANALYSIS_WINDOW[i];
            final float currNorm = pcmIn[i] * PCM16_NORM;
            mem[i] = currNorm;
            windowBuf[FRAME_SIZE + i] = currNorm * ANALYSIS_WINDOW[FRAME_SIZE + i];
        }
        fft.forward(windowBuf, outRe, outIm);
    }

    private void synthesizeFrame(float[] mem, float[] inRe, float[] inIm, float[] pcmOut) {
        fft.inverse(inRe, inIm, windowBuf);
        for (int i = 0; i < FRAME_SIZE; i++) {
            final float sample = mem[i] + windowBuf[i] * SYNTHESIS_WINDOW[i];
            pcmOut[i] = sample * PCM16_RESTORE;
            mem[i] = windowBuf[FRAME_SIZE + i] * SYNTHESIS_WINDOW[FRAME_SIZE + i];
        }
    }

    private float updateSpeechPresence(float[] mask257) {
        System.arraycopy(mask257, PRESENCE_START_BIN, presenceScratch, 0, PRESENCE_COUNT);
        Arrays.sort(presenceScratch);
        final float p85 = presenceScratch[(PRESENCE_COUNT * PRESENCE_PERCENTILE) / PERCENT_DENOM];
        if (p85 > smoothPresence) {
            smoothPresence = PRESENCE_ATTACK_PREV * smoothPresence + PRESENCE_ATTACK_CURR * p85;
        } else {
            smoothPresence = PRESENCE_RELEASE_PREV * smoothPresence + PRESENCE_RELEASE_CURR * p85;
        }
        return smoothPresence;
    }

    private static float computeSpeechGate(float presence) {
        final float g = (presence - GATE_THRESHOLD) / GATE_SPAN;
        if (g <= GATE_FLOOR) return GATE_FLOOR;
        return Math.min(1.0f, g);
    }

    private static float sharpenMask(float m, float exp) {
        if (m <= 0.0f) return 0.0f;
        if (m >= 1.0f || exp == 1.0f) return Math.min(1.0f, m);
        return (float) Math.pow(m, exp);
    }

    private static float meanRange(float[] arr, int start, int end) {
        float sum = 0.0f;
        for (int i = start; i < end; i++) {
            sum += arr[i];
        }
        return sum / (end - start);
    }

    private void runXConv(float[] in, float[] out,
                          float[] prev0, float[] prev1,
                          float[] tfaState, UlunasModel.XConvWeights w) {
        evalTemporalConv(in, workA, prev0, prev1, w.conv);
        if (w.aprelu != null) {
            w.aprelu.applyInPlace(workA);
        }
        evalCtfa(workA, tfaState, w.ctfa);
        if (w.shuffleOut) {
            shuffleChannels(workA, out, w.conv.outC, w.conv.outW);
        } else {
            System.arraycopy(workA, 0, out, 0, w.conv.outC * w.conv.outW);
        }
    }

    private void runXdws(float[] in, float[] out, @Nullable float[] dconvPrev,
                         float[] tfaState, UlunasModel.XDWSWeights w) {
        evalPointwiseConv(in, workA, w.pconv);
        w.pAprelu.applyInPlace(workA);
        float[] mid = workA;
        if (w.shuffleMid) {
            shuffleChannels(workA, workB, w.pconv.outC, w.pconv.outW);
            mid = workB;
        }
        evalTemporalConv(mid, out, null, dconvPrev, w.dconv);
        w.dAprelu.applyInPlace(out);
        evalCtfa(out, tfaState, w.ctfa);
    }

    private void runXmb(float[] in, float[] out, @Nullable float[] dconvPrev,
                        float[] tfaState, UlunasModel.XMBWeights w) {
        evalPointwiseConv(in, workA, w.pconv1);
        w.aprelu1.applyInPlace(workA);
        float[] mid1 = workA;
        if (w.shuffleMid) {
            shuffleChannels(workA, workB, w.pconv1.outC, w.pconv1.outW);
            mid1 = workB;
        }
        evalTemporalConv(mid1, workC, null, dconvPrev, w.dconv);
        w.aprelu2.applyInPlace(workC);
        evalPointwiseConv(workC, workA, w.pconv2);
        evalCtfa(workA, tfaState, w.ctfa);
        if (w.hasResidual) {
            final int total = w.pconv2.outC * w.pconv2.outW;
            for (int i = 0; i < total; i++) {
                workA[i] += in[i];
            }
        }
        if (w.shuffleOut) {
            shuffleChannels(workA, out, w.pconv2.outC, w.pconv2.outW);
        } else {
            System.arraycopy(workA, 0, out, 0, w.pconv2.outC * w.pconv2.outW);
        }
    }

    private static void evalPointwiseConv(float[] in, float[] out, UlunasModel.ConvWeights w) {
        final int outC = w.outC;
        final int width = w.inW;
        final int groups = w.groups;
        final int inPerG = w.inC / groups;
        final int outPerG = outC / groups;
        float[] weights = w.weight;
        float[] bias = w.bias;

        for (int g = 0; g < groups; g++) {
            final int inGroupBase = g * inPerG;
            final int outGroupBase = g * outPerG;
            for (int co = 0; co < outPerG; co++) {
                final int cOut = outGroupBase + co;
                final int outRow = cOut * width;
                final float b = bias[cOut];
                Arrays.fill(out, outRow, outRow + width, b);

                final int wRow = cOut * inPerG;
                for (int ci = 0; ci < inPerG; ci++) {
                    final float wc = weights[wRow + ci];
                    final int inRow = (inGroupBase + ci) * width;
                    for (int f = 0; f < width; f++) {
                        out[outRow + f] += wc * in[inRow + f];
                    }
                }
            }
        }
    }

    private static void evalTemporalConv(float[] curr, float[] out,
                                         @Nullable float[] prev0, @Nullable float[] prev1,
                                         UlunasModel.ConvWeights w) {
        final int inC = w.inC;
        final int outC = w.outC;
        final int inW = w.inW;
        final int outW = w.outW;
        final int kT = w.kT;
        final int kF = w.kF;
        final int strideF = w.strideF;
        final int groups = w.groups;
        final int pf = kF / 2;
        final int inPerG = inC / groups;
        final int outPerG = outC / groups;
        float[] weights = w.weight;
        float[] bias = w.bias;

        if (!w.isDeconv) {
            for (int cOut = 0; cOut < outC; cOut++) {
                final int outRow = cOut * outW;
                Arrays.fill(out, outRow, outRow + outW, bias[cOut]);
            }
            for (int tau = 0; tau < kT; tau++) {
                float[] frame = selectFrame(curr, prev0, prev1, kT, tau);
                for (int g = 0; g < groups; g++) {
                    final int inBase = g * inPerG;
                    final int outBase = g * outPerG;
                    for (int co = 0; co < outPerG; co++) {
                        final int cOut = outBase + co;
                        final int outRow = cOut * outW;
                        for (int ci = 0; ci < inPerG; ci++) {
                            final int cInRow = (inBase + ci) * inW;
                            final int wTap = (((cOut * inPerG + ci) * kT) + tau) * kF;
                            for (int kf = 0; kf < kF; kf++) {
                                final float wk = weights[wTap + kf];
                                final int fShift = kf - pf;
                                for (int fo = 0; fo < outW; fo++) {
                                    final int fi = fo * strideF + fShift;
                                    if (fi >= 0 && fi < inW) {
                                        out[outRow + fo] += wk * frame[cInRow + fi];
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            for (int cOut = 0; cOut < outC; cOut++) {
                final int outRow = cOut * outW;
                Arrays.fill(out, outRow, outRow + outW, bias[cOut]);
            }
            for (int tau = 0; tau < kT; tau++) {
                float[] frame = selectFrame(curr, prev0, prev1, kT, tau);
                final int ktIdx = kT - 1 - tau;
                for (int g = 0; g < groups; g++) {
                    final int inBase = g * inPerG;
                    final int outBase = g * outPerG;
                    for (int ci = 0; ci < inPerG; ci++) {
                        final int cIn = inBase + ci;
                        final int cInRow = cIn * inW;
                        for (int co = 0; co < outPerG; co++) {
                            final int outRow = (outBase + co) * outW;
                            final int wTap = (((cIn * outPerG + co) * kT) + ktIdx) * kF;
                            for (int kf = 0; kf < kF; kf++) {
                                final float wk = weights[wTap + kf];
                                final int fShift = kf - pf;
                                for (int fi = 0; fi < inW; fi++) {
                                    final int fo = fi * strideF + fShift;
                                    if (fo >= 0 && fo < outW) {
                                        out[outRow + fo] += wk * frame[cInRow + fi];
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Advance causal temporal cache.
        final int frameLen = inC * inW;
        if (kT == 2 && prev1 != null) {
            System.arraycopy(curr, 0, prev1, 0, frameLen);
        } else if (kT == 3 && prev0 != null && prev1 != null) {
            System.arraycopy(prev1, 0, prev0, 0, frameLen);
            System.arraycopy(curr, 0, prev1, 0, frameLen);
        }
    }

    private static float[] selectFrame(float[] curr, @Nullable float[] prev0, @Nullable float[] prev1,
                                       int kT, int tau) {
        if (kT == 1) {
            return curr;
        }
        if (kT == 2) {
            return tau == 0 && prev1 != null ? prev1 : curr;
        }
        if (tau == 0 && prev0 != null) {
            return prev0;
        }
        if (tau == 1 && prev1 != null) {
            return prev1;
        }
        return curr;
    }

    private void evalCtfa(float[] x, float[] taState, UlunasModel.CtfaWeights w) {
        final int channels = w.channels;
        final int width = w.width;
        final float invWidth = 1.0f / width;
        final float invChannels = 1.0f / channels;

        // Temporal branch: pool mean(x^2) across frequency -> GRU -> Linear -> Sigmoid.
        for (int c = 0; c < channels; c++) {
            float sum = 0.0f;
            final int row = c * width;
            for (int f = 0; f < width; f++) {
                final float v = x[row + f];
                sum += v * v;
            }
            ctfaZt[c] = sum * invWidth;
        }
        w.taGru.step(ctfaZt, 0, taState, 0, gruNextScratch);
        w.taFc.apply(taState, 0, ctfaAt, 0);
        for (int c = 0; c < channels; c++) {
            ctfaAt[c] = UlunasModel.sigmoid(ctfaAt[c]);
        }

        // Frequency branch: pool mean(x^2) across channels -> BiGRU(4) -> Linear(8->4) -> Sigmoid.
        Arrays.fill(ctfaFreqEnergy, 0, w.paddedWidth, 0.0f);
        for (int f = 0; f < width; f++) {
            float sum = 0.0f;
            for (int c = 0; c < channels; c++) {
                final float v = x[c * width + f];
                sum += v * v;
            }
            ctfaFreqEnergy[f] = sum * invChannels;
        }

        final int numGroups = w.numGroups;
        Arrays.fill(ctfaFaFwdH, 0.0f);
        Arrays.fill(ctfaFaRevH, 0.0f);
        for (int g = 0; g < numGroups; g++) {
            w.faGruFwd.step(ctfaFreqEnergy, g * CTFA_GROUP_WIDTH, ctfaFaFwdH, 0, gruNextScratch);
            System.arraycopy(ctfaFaFwdH, 0, ctfaFaBi, g * CTFA_BI_WIDTH, CTFA_GROUP_WIDTH);
        }
        for (int g = numGroups - 1; g >= 0; g--) {
            w.faGruRev.step(ctfaFreqEnergy, g * CTFA_GROUP_WIDTH, ctfaFaRevH, 0, gruNextScratch);
            System.arraycopy(
                    ctfaFaRevH, 0, ctfaFaBi, g * CTFA_BI_WIDTH + CTFA_GROUP_WIDTH, CTFA_GROUP_WIDTH);
        }
        for (int g = 0; g < numGroups; g++) {
            w.faFc.apply(ctfaFaBi, g * CTFA_BI_WIDTH, ctfaAf, g * CTFA_GROUP_WIDTH);
        }
        for (int f = 0; f < width; f++) {
            ctfaAf[f] = UlunasModel.sigmoid(ctfaAf[f]);
        }

        for (int c = 0; c < channels; c++) {
            final float at = ctfaAt[c];
            final int row = c * width;
            for (int f = 0; f < width; f++) {
                x[row + f] *= at * ctfaAf[f];
            }
        }
    }

    private void runDpgrnn(float[] inCF, float[] outCF, float[] interState, UlunasModel.DpgrnnWeights w) {
        final int channels = w.channels; // 16
        final int width = w.width; // 33
        final int halfChannels = channels / 2; // 8
        final int quarterChannels = channels / 4; // 4

        // Transpose (C, F) -> (F, C).
        for (int f = 0; f < width; f++) {
            final int dst = f * channels;
            for (int c = 0; c < channels; c++) {
                dpXfc[dst + c] = inCF[c * width + f];
            }
        }

        // Intra-frame bidirectional grouped GRU across frequency.
        Arrays.fill(dpGruH1, 0.0f);
        Arrays.fill(dpGruH2, 0.0f);
        for (int f = 0; f < width; f++) {
            final int xOff = f * channels;
            final int yOff = f * channels;
            w.intraFwd1.step(dpXfc, xOff, dpGruH1, 0, gruNextScratch);
            w.intraFwd2.step(dpXfc, xOff + halfChannels, dpGruH2, 0, gruNextScratch);
            System.arraycopy(dpGruH1, 0, dpBiOut, yOff, quarterChannels);
            System.arraycopy(dpGruH2, 0, dpBiOut, yOff + halfChannels, quarterChannels);
        }

        Arrays.fill(dpGruH1, 0.0f);
        Arrays.fill(dpGruH2, 0.0f);
        for (int f = width - 1; f >= 0; f--) {
            final int xOff = f * channels;
            final int yOff = f * channels;
            w.intraRev1.step(dpXfc, xOff, dpGruH1, 0, gruNextScratch);
            w.intraRev2.step(dpXfc, xOff + halfChannels, dpGruH2, 0, gruNextScratch);
            System.arraycopy(dpGruH1, 0, dpBiOut, yOff + quarterChannels, quarterChannels);
            System.arraycopy(
                    dpGruH2, 0, dpBiOut, yOff + halfChannels + quarterChannels, quarterChannels);
        }

        for (int f = 0; f < width; f++) {
            w.intraFc.apply(dpBiOut, f * channels, dpLinearOut, f * channels);
        }
        applyLayerNorm(dpLinearOut, w.intraLnWeight, w.intraLnBias, width * channels);
        for (int i = 0; i < width * channels; i++) {
            dpIntraOut[i] = dpXfc[i] + dpLinearOut[i];
        }

        // Inter-frame causal grouped GRU across time per frequency bin.
        for (int f = 0; f < width; f++) {
            final int off = f * channels;
            w.interGru1.step(dpIntraOut, off, interState, off, gruNextScratch);
            w.interGru2.step(dpIntraOut, off + halfChannels, interState, off + halfChannels, gruNextScratch);
            w.interFc.apply(interState, off, dpLinearOut, off);
        }
        applyLayerNorm(dpLinearOut, w.interLnWeight, w.interLnBias, width * channels);

        // Residual + transpose (F, C) -> (C, F).
        for (int f = 0; f < width; f++) {
            final int src = f * channels;
            for (int c = 0; c < channels; c++) {
                outCF[c * width + f] = dpIntraOut[src + c] + dpLinearOut[src + c];
            }
        }
    }

    private static void applyLayerNorm(float[] x, float[] weight, float[] bias, int len) {
        double sum = 0.0;
        for (int i = 0; i < len; i++) {
            sum += x[i];
        }
        final float mean = (float) (sum / len);
        double varSum = 0.0;
        for (int i = 0; i < len; i++) {
            final float d = x[i] - mean;
            varSum += (double) d * d;
        }
        final float invStd = (float) (1.0 / Math.sqrt(varSum / len + LAYER_NORM_EPS));
        for (int i = 0; i < len; i++) {
            x[i] = (x[i] - mean) * invStd * weight[i] + bias[i];
        }
    }

    private static void shuffleChannels(float[] src, float[] dst, int channels, int width) {
        final int half = channels / 2;
        for (int c = 0; c < half; c++) {
            System.arraycopy(src, c * width, dst, (2 * c) * width, width);
            System.arraycopy(src, (half + c) * width, dst, (2 * c + 1) * width, width);
        }
    }

    private static void addVectors(float[] a, float[] b, float[] out, int len) {
        for (int i = 0; i < len; i++) {
            out[i] = a[i] + b[i];
        }
    }

    private static float clamp01(float v) {
        if (v <= 0.0f) return 0.0f;
        return Math.min(1.0f, v);
    }
}
