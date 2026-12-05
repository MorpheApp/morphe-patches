/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Adapted from Xiph.Org RNNoise (BSD-3-Clause):
 * Copyright (c) 2007-2009 Xiph.Org Foundation, 2008-2011 Octasic Inc.,
 * 2012-2017 Jean-Marc Valin, 2017 Mozilla, 2018 Gregor Richards.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.audio;

import java.util.Arrays;

/**
 * Pure-Java RNNoise voice isolator with Mid-Side stereo music attenuation and
 * continuous background music volume control (0.0 = remove music, 1.0 = original audio).
 * <p>
 * Operates on 48 kHz frames of {@link #FRAME_SIZE} (480) samples (10 ms) in 16-bit PCM scale
 * ([-32768, 32767]). All working buffers are preallocated per instance.
 */
final class RnnoiseDenoiser {

    static final int SAMPLE_RATE = 48_000;
    static final int FRAME_SIZE_SHIFT = 2;
    static final int FRAME_SIZE = 120 << FRAME_SIZE_SHIFT;
    static final int WINDOW_SIZE = 2 * FRAME_SIZE;
    static final int FREQ_SIZE = FRAME_SIZE + 1;

    private static final int PITCH_MIN_PERIOD = 60;
    private static final int PITCH_MAX_PERIOD = 768;
    private static final int PITCH_FRAME_SIZE = 960;
    private static final int PITCH_BUF_SIZE = PITCH_MAX_PERIOD + PITCH_FRAME_SIZE;

    private static final int NB_BANDS = 22;
    private static final int CEPS_MEM = 8;
    private static final int NB_DELTA_CEPS = 6;
    private static final int NB_FEATURES = NB_BANDS + 3 * NB_DELTA_CEPS + 2;

    private static final float GAIN_RELEASE_ALPHA = 0.6f;
    private static final float SIDE_SUPPRESSION_WEIGHT = 2.0f;

    private static final int[] EBAND_5MS = {
            0, 1, 2, 3, 4, 5, 6, 7, 8, 10, 12, 14, 16, 20, 24, 28, 34, 40, 48, 60, 78, 100
    };

    private static final int[] SECOND_CHECK = {
            0, 0, 3, 2, 3, 2, 5, 2, 3, 2, 3, 2, 5, 2, 3, 2
    };

    private static final float[] A_HP = {-1.99599f, 0.99600f};
    private static final float[] B_HP = {-2.0f, 1.0f};

    private static final float[] HALF_WINDOW = new float[FRAME_SIZE];
    private static final float[] DCT_TABLE = new float[NB_BANDS * NB_BANDS];
    private static final float DCT_SCALE = (float) Math.sqrt(2.0 / NB_BANDS);

    static {
        for (int i = 0; i < FRAME_SIZE; i++) {
            final double s = Math.sin(0.5 * Math.PI * (i + 0.5) / FRAME_SIZE);
            HALF_WINDOW[i] = (float) Math.sin(0.5 * Math.PI * s * s);
        }
        final double invSqrt2 = Math.sqrt(0.5);
        for (int i = 0; i < NB_BANDS; i++) {
            for (int j = 0; j < NB_BANDS; j++) {
                double v = Math.cos((i + 0.5) * j * Math.PI / NB_BANDS);
                if (j == 0) v *= invSqrt2;
                DCT_TABLE[i * NB_BANDS + j] = (float) v;
            }
        }
    }

    private final RnnoiseModel model;
    private final Fft960 fft = new Fft960();

    // Persistent RNNoise state.
    private final float[] analysisMem = new float[FRAME_SIZE];
    private final float[] synthesisMem = new float[FRAME_SIZE];
    private final float[] sideAnalysisMem = new float[FRAME_SIZE];
    private final float[] sideSynthesisMem = new float[FRAME_SIZE];
    private final float[][] cepstralMem = new float[CEPS_MEM][NB_BANDS];
    private int memId;
    private final float[] pitchBuf = new float[PITCH_BUF_SIZE];
    private float lastGain;
    private int lastPeriod;
    private final float[] memHpX = new float[2];
    private final float[] memHpSide = new float[2];
    private final float[] lastG = new float[NB_BANDS];

    // Persistent GRU hidden states.
    private final float[] vadGruState = new float[RnnoiseModel.VAD_GRU_SIZE];
    private final float[] noiseGruState = new float[RnnoiseModel.NOISE_GRU_SIZE];
    private final float[] denoiseGruState = new float[RnnoiseModel.DENOISE_GRU_SIZE];

    // Reusable per-frame scratch buffers (zero heap allocation during playback).
    private final float[] hpMid = new float[FRAME_SIZE];
    private final float[] hpSide = new float[FRAME_SIZE];
    private final float[] midIn = new float[FRAME_SIZE];
    private final float[] sideIn = new float[FRAME_SIZE];
    private final float[] midOut = new float[FRAME_SIZE];
    private final float[] sideOut = new float[FRAME_SIZE];
    private final float[] frameBuf = new float[WINDOW_SIZE];
    private final float[] pitchWindow = new float[WINDOW_SIZE];
    private final float[] pitchDownsampled = new float[PITCH_BUF_SIZE >> 1];
    private final float[] xLp4 = new float[PITCH_FRAME_SIZE >> 2];
    private final float[] yLp4 = new float[(PITCH_FRAME_SIZE + PITCH_MAX_PERIOD) >> 2];
    private final float[] xcorr = new float[PITCH_MAX_PERIOD >> 1];
    private final float[] yyLookup = new float[(PITCH_MAX_PERIOD >> 1) + 1];

    private final float[] xRe = new float[FREQ_SIZE];
    private final float[] xIm = new float[FREQ_SIZE];
    private final float[] sRe = new float[FREQ_SIZE];
    private final float[] sIm = new float[FREQ_SIZE];
    private final float[] pRe = new float[FREQ_SIZE];
    private final float[] pIm = new float[FREQ_SIZE];
    private final float[] ex = new float[NB_BANDS];
    private final float[] es = new float[NB_BANDS];
    private final float[] ep = new float[NB_BANDS];
    private final float[] exp = new float[NB_BANDS];
    private final float[] ly = new float[NB_BANDS];
    private final float[] dctTmp = new float[NB_BANDS];
    private final float[] features = new float[NB_FEATURES];
    private final float[] bandGains = new float[NB_BANDS];
    private final float[] midBandGains = new float[NB_BANDS];
    private final float[] sideBandGains = new float[NB_BANDS];
    private final float[] freqGains = new float[FREQ_SIZE];
    private final float[] sideFreqGains = new float[FREQ_SIZE];
    private final float[] pitchR = new float[NB_BANDS];
    private final float[] pitchRf = new float[FREQ_SIZE];
    private final float[] newE = new float[NB_BANDS];
    private final float[] normBand = new float[NB_BANDS];
    private final float[] normFreq = new float[FREQ_SIZE];

    // RNN scratch buffers.
    private final float[] denseOut = new float[RnnoiseModel.INPUT_DENSE_SIZE];
    private final float[] vadOut = new float[RnnoiseModel.VAD_OUTPUT_SIZE];
    private final float[] noiseInput = new float[RnnoiseModel.INPUT_DENSE_SIZE
            + RnnoiseModel.VAD_GRU_SIZE + RnnoiseModel.INPUT_SIZE];
    private final float[] denoiseInput = new float[RnnoiseModel.VAD_GRU_SIZE
            + RnnoiseModel.NOISE_GRU_SIZE + RnnoiseModel.INPUT_SIZE];
    private final float[] gruZ = new float[RnnoiseModel.DENOISE_GRU_SIZE];
    private final float[] gruR = new float[RnnoiseModel.DENOISE_GRU_SIZE];
    private final float[] gruH = new float[RnnoiseModel.DENOISE_GRU_SIZE];
    private final int[] periodOut = new int[1];
    private final int[] bestPitch = new int[2];
    private final float[] lpcAc = new float[5];
    private final float[] lpcCoeffs = new float[4];

    RnnoiseDenoiser(RnnoiseModel model) {
        this.model = model;
    }

    /**
     * Clears all overlap-add, pitch, filter, and RNN states (called on seek or track switch).
     */
    void reset() {
        Arrays.fill(analysisMem, 0.0f);
        Arrays.fill(synthesisMem, 0.0f);
        Arrays.fill(sideAnalysisMem, 0.0f);
        Arrays.fill(sideSynthesisMem, 0.0f);
        for (float[] row : cepstralMem) {
            Arrays.fill(row, 0.0f);
        }
        memId = 0;
        Arrays.fill(pitchBuf, 0.0f);
        lastGain = 0.0f;
        lastPeriod = 0;
        Arrays.fill(memHpX, 0.0f);
        Arrays.fill(memHpSide, 0.0f);
        Arrays.fill(lastG, 0.0f);
        Arrays.fill(vadGruState, 0.0f);
        Arrays.fill(noiseGruState, 0.0f);
        Arrays.fill(denoiseGruState, 0.0f);
    }

    /**
     * Processes one 480-sample mono frame at 48 kHz.
     *
     * @param in          Input samples in 16-bit PCM range [-32768, 32767].
     * @param out         Output samples (may alias {@code in}).
     * @param musicVolume Background music retention level in [0.0, 1.0].
     * @return Estimated voice activity probability in [0.0, 1.0].
     */
    float processMonoFrame(float[] in, float[] out, float musicVolume) {
        final float alpha = clamp01(musicVolume);
        final float reduction = 1.0f - alpha;

        biquad(hpMid, memHpX, in, B_HP, A_HP, FRAME_SIZE);
        final boolean silence = computeFrameFeatures(hpMid);
        float vadProb = 0.0f;

        if (!silence) {
            vadProb = computeRnn(bandGains, features);
            if (reduction > 0.0f) {
                pitchFilter(xRe, xIm, pRe, pIm, ex, ep, exp, bandGains, reduction);
            }
            for (int i = 0; i < NB_BANDS; i++) {
                float g = Math.max(bandGains[i], GAIN_RELEASE_ALPHA * lastG[i]);
                lastG[i] = g;
                midBandGains[i] = alpha + reduction * g;
            }
            interpBandGain(freqGains, midBandGains, alpha);
            for (int i = 0; i < FREQ_SIZE; i++) {
                xRe[i] *= freqGains[i];
                xIm[i] *= freqGains[i];
            }
        } else if (alpha < 1.0f) {
            for (int i = 0; i < FREQ_SIZE; i++) {
                xRe[i] *= alpha;
                xIm[i] *= alpha;
            }
        }

        frameSynthesis(synthesisMem, out, xRe, xIm);
        return vadProb;
    }

    /**
     * Processes one 480-sample stereo frame at 48 kHz using Mid-Side decomposition combined with
     * RNNoise voice isolation.
     *
     * @param leftIn      Left input samples in 16-bit PCM range [-32768, 32767].
     * @param rightIn     Right input samples in 16-bit PCM range [-32768, 32767].
     * @param leftOut     Left output samples.
     * @param rightOut    Right output samples.
     * @param musicVolume Background music retention level in [0.0, 1.0].
     * @return Estimated voice activity probability in [0.0, 1.0].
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

        biquad(hpMid, memHpX, midIn, B_HP, A_HP, FRAME_SIZE);
        biquad(hpSide, memHpSide, sideIn, B_HP, A_HP, FRAME_SIZE);

        final boolean silence = computeFrameFeatures(hpMid);
        frameAnalysis(sideAnalysisMem, sRe, sIm, es, hpSide);

        float vadProb = 0.0f;
        if (!silence) {
            vadProb = computeRnn(bandGains, features);
            if (reduction > 0.0f) {
                pitchFilter(xRe, xIm, pRe, pIm, ex, ep, exp, bandGains, reduction);
            }
            for (int i = 0; i < NB_BANDS; i++) {
                final float g = Math.max(bandGains[i], GAIN_RELEASE_ALPHA * lastG[i]);
                lastG[i] = g;
                midBandGains[i] = alpha + reduction * g;
                // Wide stereo energy (high Side relative to Mid) is predominantly music/ambience.
                final float centerDominance = ex[i] / (ex[i] + SIDE_SUPPRESSION_WEIGHT * es[i] + 1e-6f);
                sideBandGains[i] = alpha + reduction * g * centerDominance;
            }
            interpBandGain(freqGains, midBandGains, alpha);
            interpBandGain(sideFreqGains, sideBandGains, alpha);
            for (int i = 0; i < FREQ_SIZE; i++) {
                xRe[i] *= freqGains[i];
                xIm[i] *= freqGains[i];
                sRe[i] *= sideFreqGains[i];
                sIm[i] *= sideFreqGains[i];
            }
        } else {
            for (int i = 0; i < FREQ_SIZE; i++) {
                xRe[i] *= alpha;
                xIm[i] *= alpha;
                sRe[i] *= alpha;
                sIm[i] *= alpha;
            }
        }

        frameSynthesis(synthesisMem, midOut, xRe, xIm);
        frameSynthesis(sideSynthesisMem, sideOut, sRe, sIm);

        for (int i = 0; i < FRAME_SIZE; i++) {
            final float m = midOut[i];
            final float s = sideOut[i];
            leftOut[i] = m + s;
            rightOut[i] = m - s;
        }
        return vadProb;
    }

    private static float clamp01(float v) {
        if (v <= 0.0f) return 0.0f;
        return Math.min(1.0f, v);
    }

    private void frameAnalysis(float[] mem, float[] outRe, float[] outIm, float[] bandE, float[] in) {
        System.arraycopy(mem, 0, frameBuf, 0, FRAME_SIZE);
        System.arraycopy(in, 0, frameBuf, FRAME_SIZE, FRAME_SIZE);
        System.arraycopy(in, 0, mem, 0, FRAME_SIZE);
        applyWindow(frameBuf);
        fft.forward(frameBuf, outRe, outIm);
        computeBandEnergy(bandE, outRe, outIm);
    }

    private void frameSynthesis(float[] mem, float[] out, float[] inRe, float[] inIm) {
        fft.inverse(inRe, inIm, frameBuf);
        applyWindow(frameBuf);
        for (int i = 0; i < FRAME_SIZE; i++) {
            out[i] = frameBuf[i] + mem[i];
        }
        System.arraycopy(frameBuf, FRAME_SIZE, mem, 0, FRAME_SIZE);
    }

    private static void applyWindow(float[] x) {
        for (int i = 0; i < FRAME_SIZE; i++) {
            final float w = HALF_WINDOW[i];
            x[i] *= w;
            x[WINDOW_SIZE - 1 - i] *= w;
        }
    }

    private static void computeBandEnergy(float[] bandE, float[] re, float[] im) {
        Arrays.fill(bandE, 0.0f);
        for (int i = 0; i < NB_BANDS - 1; i++) {
            final int bandStart = EBAND_5MS[i] << FRAME_SIZE_SHIFT;
            final int bandSize = (EBAND_5MS[i + 1] - EBAND_5MS[i]) << FRAME_SIZE_SHIFT;
            final float invBandSize = 1.0f / bandSize;
            for (int j = 0; j < bandSize; j++) {
                final float frac = j * invBandSize;
                final int idx = bandStart + j;
                final float r = re[idx];
                final float k = im[idx];
                final float energy = r * r + k * k;
                bandE[i] += (1.0f - frac) * energy;
                bandE[i + 1] += frac * energy;
            }
        }
        bandE[0] *= 2.0f;
        bandE[NB_BANDS - 1] *= 2.0f;
    }

    private static void computeBandCorr(float[] bandC, float[] xRe, float[] xIm, float[] pRe, float[] pIm) {
        Arrays.fill(bandC, 0.0f);
        for (int i = 0; i < NB_BANDS - 1; i++) {
            final int bandStart = EBAND_5MS[i] << FRAME_SIZE_SHIFT;
            final int bandSize = (EBAND_5MS[i + 1] - EBAND_5MS[i]) << FRAME_SIZE_SHIFT;
            final float invBandSize = 1.0f / bandSize;
            for (int j = 0; j < bandSize; j++) {
                final float frac = j * invBandSize;
                final int idx = bandStart + j;
                final float corr = xRe[idx] * pRe[idx] + xIm[idx] * pIm[idx];
                bandC[i] += (1.0f - frac) * corr;
                bandC[i + 1] += frac * corr;
            }
        }
        bandC[0] *= 2.0f;
        bandC[NB_BANDS - 1] *= 2.0f;
    }

    private static void interpBandGain(float[] g, float[] bandE, float highFreqFill) {
        Arrays.fill(g, highFreqFill);
        for (int i = 0; i < NB_BANDS - 1; i++) {
            final int bandStart = EBAND_5MS[i] << FRAME_SIZE_SHIFT;
            final int bandSize = (EBAND_5MS[i + 1] - EBAND_5MS[i]) << FRAME_SIZE_SHIFT;
            final float invBandSize = 1.0f / bandSize;
            final float e0 = bandE[i];
            final float e1 = bandE[i + 1];
            for (int j = 0; j < bandSize; j++) {
                final float frac = j * invBandSize;
                g[bandStart + j] = (1.0f - frac) * e0 + frac * e1;
            }
        }
    }

    private static void dct(float[] out, float[] in) {
        for (int i = 0; i < NB_BANDS; i++) {
            float sum = 0.0f;
            for (int j = 0; j < NB_BANDS; j++) {
                sum += in[j] * DCT_TABLE[j * NB_BANDS + i];
            }
            out[i] = sum * DCT_SCALE;
        }
    }

    private boolean computeFrameFeatures(float[] in) {
        frameAnalysis(analysisMem, xRe, xIm, ex, in);

        System.arraycopy(pitchBuf, FRAME_SIZE, pitchBuf, 0, PITCH_BUF_SIZE - FRAME_SIZE);
        System.arraycopy(in, 0, pitchBuf, PITCH_BUF_SIZE - FRAME_SIZE, FRAME_SIZE);

        pitchDownsample(pitchBuf, pitchDownsampled, PITCH_BUF_SIZE);
        int pitchIndex = pitchSearch(pitchDownsampled, PITCH_MAX_PERIOD >> 1,
                PITCH_FRAME_SIZE, PITCH_MAX_PERIOD - 3 * PITCH_MIN_PERIOD);
        pitchIndex = PITCH_MAX_PERIOD - pitchIndex;

        periodOut[0] = pitchIndex;
        final float gain = removeDoubling(pitchDownsampled, PITCH_MAX_PERIOD, PITCH_MIN_PERIOD,
                PITCH_FRAME_SIZE, periodOut, lastPeriod, lastGain);
        pitchIndex = periodOut[0];
        lastPeriod = pitchIndex;
        lastGain = gain;

        final int pitchStart = PITCH_BUF_SIZE - WINDOW_SIZE - pitchIndex;
        System.arraycopy(pitchBuf, pitchStart, pitchWindow, 0, WINDOW_SIZE);
        applyWindow(pitchWindow);
        fft.forward(pitchWindow, pRe, pIm);
        computeBandEnergy(ep, pRe, pIm);
        computeBandCorr(exp, xRe, xIm, pRe, pIm);

        for (int i = 0; i < NB_BANDS; i++) {
            exp[i] = (float) (exp[i] / Math.sqrt(0.001 + ex[i] * ep[i]));
        }
        dct(dctTmp, exp);
        for (int i = 0; i < NB_DELTA_CEPS; i++) {
            features[NB_BANDS + 2 * NB_DELTA_CEPS + i] = dctTmp[i];
        }
        features[NB_BANDS + 2 * NB_DELTA_CEPS] -= 1.3f;
        features[NB_BANDS + 2 * NB_DELTA_CEPS + 1] -= 0.9f;
        features[NB_BANDS + 3 * NB_DELTA_CEPS] = 0.01f * (pitchIndex - 300);

        float totalEnergy = 0.0f;
        float logMax = -2.0f;
        float follow = -2.0f;
        for (int i = 0; i < NB_BANDS; i++) {
            float v = (float) Math.log10(1e-2 + ex[i]);
            v = Math.max(logMax - 7.0f, Math.max(follow - 1.5f, v));
            ly[i] = v;
            logMax = Math.max(logMax, v);
            follow = Math.max(follow - 1.5f, v);
            totalEnergy += ex[i];
        }
        if (totalEnergy < 0.04f) {
            Arrays.fill(features, 0.0f);
            return true;
        }

        dct(features, ly);
        features[0] -= 12.0f;
        features[1] -= 4.0f;

        float[] ceps0 = cepstralMem[memId];
        float[] ceps1 = cepstralMem[memId < 1 ? CEPS_MEM + memId - 1 : memId - 1];
        float[] ceps2 = cepstralMem[memId < 2 ? CEPS_MEM + memId - 2 : memId - 2];
        System.arraycopy(features, 0, ceps0, 0, NB_BANDS);
        memId++;
        if (memId == CEPS_MEM) memId = 0;

        for (int i = 0; i < NB_DELTA_CEPS; i++) {
            features[i] = ceps0[i] + ceps1[i] + ceps2[i];
            features[NB_BANDS + i] = ceps0[i] - ceps2[i];
            features[NB_BANDS + NB_DELTA_CEPS + i] = ceps0[i] - 2.0f * ceps1[i] + ceps2[i];
        }

        float specVariability = 0.0f;
        for (int i = 0; i < CEPS_MEM; i++) {
            float minDist = 1e15f;
            float[] rowI = cepstralMem[i];
            for (int j = 0; j < CEPS_MEM; j++) {
                if (j == i) continue;
                float[] rowJ = cepstralMem[j];
                float dist = 0.0f;
                for (int k = 0; k < NB_BANDS; k++) {
                    final float d = rowI[k] - rowJ[k];
                    dist += d * d;
                }
                if (dist < minDist) minDist = dist;
            }
            specVariability += minDist;
        }
        features[NB_BANDS + 3 * NB_DELTA_CEPS + 1] = specVariability / CEPS_MEM - 2.1f;
        return false;
    }

    private float computeRnn(float[] gains, float[] inputFeatures) {
        RnnoiseModel.computeDense(model.inputDenseBias, model.inputDenseWeights,
                RnnoiseModel.INPUT_SIZE, RnnoiseModel.INPUT_DENSE_SIZE,
                RnnoiseModel.ACTIVATION_TANH, denseOut, inputFeatures);

        RnnoiseModel.computeGru(model.vadGruBias, model.vadGruWeights, model.vadGruRecurrentWeights,
                RnnoiseModel.INPUT_DENSE_SIZE, RnnoiseModel.VAD_GRU_SIZE,
                RnnoiseModel.ACTIVATION_RELU, vadGruState, denseOut, gruZ, gruR, gruH);

        RnnoiseModel.computeDense(model.vadOutputBias, model.vadOutputWeights,
                RnnoiseModel.VAD_GRU_SIZE, RnnoiseModel.VAD_OUTPUT_SIZE,
                RnnoiseModel.ACTIVATION_SIGMOID, vadOut, vadGruState);

        System.arraycopy(denseOut, 0, noiseInput, 0, RnnoiseModel.INPUT_DENSE_SIZE);
        System.arraycopy(vadGruState, 0, noiseInput, RnnoiseModel.INPUT_DENSE_SIZE, RnnoiseModel.VAD_GRU_SIZE);
        System.arraycopy(inputFeatures, 0, noiseInput,
                RnnoiseModel.INPUT_DENSE_SIZE + RnnoiseModel.VAD_GRU_SIZE, RnnoiseModel.INPUT_SIZE);

        RnnoiseModel.computeGru(model.noiseGruBias, model.noiseGruWeights, model.noiseGruRecurrentWeights,
                noiseInput.length, RnnoiseModel.NOISE_GRU_SIZE,
                RnnoiseModel.ACTIVATION_RELU, noiseGruState, noiseInput, gruZ, gruR, gruH);

        System.arraycopy(vadGruState, 0, denoiseInput, 0, RnnoiseModel.VAD_GRU_SIZE);
        System.arraycopy(noiseGruState, 0, denoiseInput, RnnoiseModel.VAD_GRU_SIZE, RnnoiseModel.NOISE_GRU_SIZE);
        System.arraycopy(inputFeatures, 0, denoiseInput,
                RnnoiseModel.VAD_GRU_SIZE + RnnoiseModel.NOISE_GRU_SIZE, RnnoiseModel.INPUT_SIZE);

        RnnoiseModel.computeGru(model.denoiseGruBias, model.denoiseGruWeights, model.denoiseGruRecurrentWeights,
                denoiseInput.length, RnnoiseModel.DENOISE_GRU_SIZE,
                RnnoiseModel.ACTIVATION_RELU, denoiseGruState, denoiseInput, gruZ, gruR, gruH);

        RnnoiseModel.computeDense(model.denoiseOutputBias, model.denoiseOutputWeights,
                RnnoiseModel.DENOISE_GRU_SIZE, RnnoiseModel.DENOISE_OUTPUT_SIZE,
                RnnoiseModel.ACTIVATION_SIGMOID, gains, denoiseGruState);

        return vadOut[0];
    }

    private void pitchFilter(float[] xRe, float[] xIm, float[] pRe, float[] pIm,
                             float[] bandEx, float[] bandEp, float[] bandExp,
                             float[] g, float blend) {
        for (int i = 0; i < NB_BANDS; i++) {
            float r;
            if (bandExp[i] > g[i]) {
                r = 1.0f;
            } else {
                final float exp2 = bandExp[i] * bandExp[i];
                final float g2 = g[i] * g[i];
                r = exp2 * (1.0f - g2) / (0.001f + g2 * (1.0f - exp2));
            }
            r = (float) Math.sqrt(Math.min(1.0f, Math.max(0.0f, r)));
            r *= (float) Math.sqrt(bandEx[i] / (1e-8f + bandEp[i]));
            pitchR[i] = r * blend;
        }
        interpBandGain(pitchRf, pitchR, 0.0f);
        for (int i = 0; i < FREQ_SIZE; i++) {
            xRe[i] += pitchRf[i] * pRe[i];
            xIm[i] += pitchRf[i] * pIm[i];
        }
        computeBandEnergy(newE, xRe, xIm);
        for (int i = 0; i < NB_BANDS; i++) {
            normBand[i] = (float) Math.sqrt(bandEx[i] / (1e-8f + newE[i]));
        }
        interpBandGain(normFreq, normBand, 1.0f);
        for (int i = 0; i < FREQ_SIZE; i++) {
            xRe[i] *= normFreq[i];
            xIm[i] *= normFreq[i];
        }
    }

    private static void biquad(float[] y, float[] mem, float[] x, float[] b, float[] a, int n) {
        double m0 = mem[0];
        double m1 = mem[1];
        final double b0 = b[0];
        final double b1 = b[1];
        final double a0 = a[0];
        final double a1 = a[1];
        for (int i = 0; i < n; i++) {
            final double xi = x[i];
            final double yi = xi + m0;
            m0 = m1 + (b0 * xi - a0 * yi);
            m1 = b1 * xi - a1 * yi;
            y[i] = (float) yi;
        }
        mem[0] = (float) m0;
        mem[1] = (float) m1;
    }

    private void pitchDownsample(float[] x, float[] xLp, int len) {
        final int halfLen = len >> 1;
        xLp[0] = 0.5f * (0.5f * x[1] + x[0]);
        for (int i = 1; i < halfLen; i++) {
            xLp[i] = 0.5f * (0.5f * (x[2 * i - 1] + x[2 * i + 1]) + x[2 * i]);
        }

        float[] ac = lpcAc;
        autocorr(xLp, ac, 4, halfLen);
        ac[0] *= 1.0001f;
        for (int i = 1; i <= 4; i++) {
            final float w = 0.008f * i;
            ac[i] -= ac[i] * w * w;
        }

        float[] lpc = lpcCoeffs;
        celtLpc(lpc, ac, 4);
        float tmp = 1.0f;
        for (int i = 0; i < 4; i++) {
            tmp *= 0.9f;
            lpc[i] *= tmp;
        }
        final float c1 = 0.8f;
        final float n0 = lpc[0] + c1;
        final float n1 = lpc[1] + c1 * lpc[0];
        final float n2 = lpc[2] + c1 * lpc[1];
        final float n3 = lpc[3] + c1 * lpc[2];
        final float n4 = c1 * lpc[3];

        float m0 = 0.0f;
        float m1 = 0.0f;
        float m2 = 0.0f;
        float m3 = 0.0f;
        float m4 = 0.0f;
        for (int i = 0; i < halfLen; i++) {
            final float xi = xLp[i];
            final float yi = xi + n0 * m0 + n1 * m1 + n2 * m2 + n3 * m3 + n4 * m4;
            m4 = m3;
            m3 = m2;
            m2 = m1;
            m1 = m0;
            m0 = xi;
            xLp[i] = yi;
        }
    }

    private static void autocorr(float[] x, float[] ac, int lag, int n) {
        final int fastN = n - lag;
        for (int k = 0; k <= lag; k++) {
            float sum = 0.0f;
            for (int i = 0; i < fastN; i++) {
                sum += x[i] * x[i + k];
            }
            for (int i = k + fastN; i < n; i++) {
                sum += x[i] * x[i - k];
            }
            ac[k] = sum;
        }
    }

    private static void celtLpc(float[] lpc, float[] ac, int p) {
        Arrays.fill(lpc, 0.0f);
        if (ac[0] == 0.0f) return;
        float error = ac[0];
        for (int i = 0; i < p; i++) {
            float rr = 0.0f;
            for (int j = 0; j < i; j++) {
                rr += lpc[j] * ac[i - j];
            }
            rr += ac[i + 1];
            final float r = -rr / error;
            lpc[i] = r;
            for (int j = 0; j < ((i + 1) >> 1); j++) {
                final float t1 = lpc[j];
                final float t2 = lpc[i - 1 - j];
                lpc[j] = t1 + r * t2;
                lpc[i - 1 - j] = t2 + r * t1;
            }
            error -= r * r * error;
            if (error < 0.001f * ac[0]) {
                break;
            }
        }
    }

    private int pitchSearch(float[] y, int xOffset, int len, int maxPitch) {
        final int lag = len + maxPitch;
        final int len4 = len >> 2;
        final int lag4 = lag >> 2;
        final int maxPitch4 = maxPitch >> 2;
        final int len2 = len >> 1;
        final int maxPitch2 = maxPitch >> 1;

        for (int j = 0; j < len4; j++) {
            xLp4[j] = y[xOffset + 2 * j];
        }
        for (int j = 0; j < lag4; j++) {
            yLp4[j] = y[2 * j];
        }

        for (int i = 0; i < maxPitch4; i++) {
            float sum = 0.0f;
            for (int j = 0; j < len4; j++) {
                sum += xLp4[j] * yLp4[i + j];
            }
            xcorr[i] = sum;
        }

        bestPitch[0] = 0;
        bestPitch[1] = 1;
        findBestPitch(xcorr, yLp4, len4, maxPitch4, bestPitch);

        for (int i = 0; i < maxPitch2; i++) {
            xcorr[i] = 0.0f;
            if (Math.abs(i - 2 * bestPitch[0]) > 2 && Math.abs(i - 2 * bestPitch[1]) > 2) {
                continue;
            }
            float sum = 0.0f;
            for (int j = 0; j < len2; j++) {
                sum += y[xOffset + j] * y[i + j];
            }
            xcorr[i] = Math.max(-1.0f, sum);
        }
        findBestPitch(xcorr, y, len2, maxPitch2, bestPitch);

        int offset = 0;
        if (bestPitch[0] > 0 && bestPitch[0] < maxPitch2 - 1) {
            final float a = xcorr[bestPitch[0] - 1];
            final float b = xcorr[bestPitch[0]];
            final float c = xcorr[bestPitch[0] + 1];
            if ((c - a) > 0.7f * (b - a)) {
                offset = 1;
            } else if ((a - c) > 0.7f * (b - c)) {
                offset = -1;
            }
        }
        return 2 * bestPitch[0] - offset;
    }

    private static void findBestPitch(float[] xcorr, float[] y, int len, int maxPitch, int[] bestPitch) {
        float syy = 1.0f;
        float bestNum0 = -1.0f;
        float bestNum1 = -1.0f;
        float bestDen0 = 0.0f;
        float bestDen1 = 0.0f;
        bestPitch[0] = 0;
        bestPitch[1] = 1;

        for (int j = 0; j < len; j++) {
            syy += y[j] * y[j];
        }
        for (int i = 0; i < maxPitch; i++) {
            if (xcorr[i] > 0.0f) {
                final float xc = xcorr[i] * 1e-12f;
                final float num = xc * xc;
                if (num * bestDen1 > bestNum1 * syy) {
                    if (num * bestDen0 > bestNum0 * syy) {
                        bestNum1 = bestNum0;
                        bestDen1 = bestDen0;
                        bestPitch[1] = bestPitch[0];
                        bestNum0 = num;
                        bestDen0 = syy;
                        bestPitch[0] = i;
                    } else {
                        bestNum1 = num;
                        bestDen1 = syy;
                        bestPitch[1] = i;
                    }
                }
            }
            syy += y[i + len] * y[i + len] - y[i] * y[i];
            if (syy < 1.0f) syy = 1.0f;
        }
    }

    private float removeDoubling(float[] xBuf, int maxPeriod, int minPeriod,
                                 int n, int[] t0Ref, int prevPeriod, float prevGain) {
        final int minPeriod0 = minPeriod;
        maxPeriod /= 2;
        minPeriod /= 2;
        int t0 = t0Ref[0] / 2;
        prevPeriod /= 2;
        n /= 2;
        final int base = maxPeriod;
        if (t0 >= maxPeriod) t0 = maxPeriod - 1;

        int t = t0;
        float xx = 0.0f;
        float xy = 0.0f;
        for (int i = 0; i < n; i++) {
            final float xi = xBuf[base + i];
            xx += xi * xi;
            xy += xi * xBuf[base + i - t0];
        }
        yyLookup[0] = xx;
        float yy = xx;
        for (int i = 1; i <= maxPeriod; i++) {
            yy += xBuf[base - i] * xBuf[base - i] - xBuf[base + n - i] * xBuf[base + n - i];
            yyLookup[i] = Math.max(0.0f, yy);
        }
        yy = yyLookup[t0];
        float bestXy = xy;
        float bestYy = yy;
        final float g0 = computePitchGain(xy, xx, yy);
        float g = g0;

        for (int k = 2; k <= 15; k++) {
            final int t1 = (2 * t0 + k) / (2 * k);
            if (t1 < minPeriod) break;

            final int t1b;
            if (k == 2) {
                t1b = t1 + t0 > maxPeriod ? t0 : t0 + t1;
            } else {
                t1b = (2 * SECOND_CHECK[k] * t0 + k) / (2 * k);
            }

            float xy1 = 0.0f;
            float xy2 = 0.0f;
            for (int i = 0; i < n; i++) {
                final float xi = xBuf[base + i];
                xy1 += xi * xBuf[base + i - t1];
                xy2 += xi * xBuf[base + i - t1b];
            }
            xy = 0.5f * (xy1 + xy2);
            yy = 0.5f * (yyLookup[t1] + yyLookup[t1b]);
            final float g1 = computePitchGain(xy, xx, yy);

            final float cont;
            if (Math.abs(t1 - prevPeriod) <= 1) {
                cont = prevGain;
            } else if (Math.abs(t1 - prevPeriod) <= 2 && 5 * k * k < t0) {
                cont = 0.5f * prevGain;
            } else {
                cont = 0.0f;
            }

            float thresh = Math.max(0.3f, 0.7f * g0 - cont);
            if (t1 < 3 * minPeriod) {
                thresh = Math.max(0.4f, 0.85f * g0 - cont);
            } else if (t1 < 2 * minPeriod) {
                thresh = Math.max(0.5f, 0.9f * g0 - cont);
            }
            if (g1 > thresh) {
                bestXy = xy;
                bestYy = yy;
                t = t1;
                g = g1;
            }
        }

        bestXy = Math.max(0.0f, bestXy);
        float pg = bestYy <= bestXy ? 1.0f : bestXy / (bestYy + 1.0f);

        float xc0 = innerProd(xBuf, base, base - (t - 1), n);
        float xc1 = innerProd(xBuf, base, base - t, n);
        float xc2 = innerProd(xBuf, base, base - (t + 1), n);
        int offset = 0;
        if ((xc2 - xc0) > 0.7f * (xc1 - xc0)) {
            offset = 1;
        } else if ((xc0 - xc2) > 0.7f * (xc1 - xc2)) {
            offset = -1;
        }
        if (pg > g) pg = g;
        t0Ref[0] = Math.max(minPeriod0, 2 * t + offset);
        return pg;
    }

    private static float innerProd(float[] buf, int aOff, int bOff, int n) {
        float sum = 0.0f;
        for (int i = 0; i < n; i++) {
            sum += buf[aOff + i] * buf[bOff + i];
        }
        return sum;
    }

    private static float computePitchGain(float xy, float xx, float yy) {
        return (float) (xy / Math.sqrt(1.0 + (double) xx * (double) yy));
    }
}
