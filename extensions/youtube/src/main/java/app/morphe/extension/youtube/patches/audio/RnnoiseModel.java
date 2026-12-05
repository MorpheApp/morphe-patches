/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Adapted from Xiph.Org RNNoise (BSD-3-Clause):
 * Copyright (c) 2008-2011 Octasic Inc., 2012-2017 Jean-Marc Valin, 2017 Mozilla.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.audio;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.InputStream;

/**
 * Immutable RNNoise neural network weights loaded lazily from raw resource bytes,
 * plus forward-pass dense and GRU layer evaluation.
 */
final class RnnoiseModel {

    static final int INPUT_SIZE = 42;
    static final int INPUT_DENSE_SIZE = 24;
    static final int VAD_GRU_SIZE = 24;
    static final int NOISE_GRU_SIZE = 48;
    static final int DENOISE_GRU_SIZE = 96;
    static final int DENOISE_OUTPUT_SIZE = 22;
    static final int VAD_OUTPUT_SIZE = 1;

    static final int ACTIVATION_TANH = 0;
    static final int ACTIVATION_SIGMOID = 1;
    static final int ACTIVATION_RELU = 2;

    static final int EXPECTED_BYTE_SIZE =
            1008 + 24
                    + 1728 + 1728 + 72
                    + 12960 + 6912 + 144
                    + 32832 + 27648 + 288
                    + 2112 + 22
                    + 24 + 1;

    private static final float WEIGHTS_SCALE = 1.0f / 256.0f;

    final byte[] inputDenseWeights;
    final byte[] inputDenseBias;

    final byte[] vadGruWeights;
    final byte[] vadGruRecurrentWeights;
    final byte[] vadGruBias;

    final byte[] noiseGruWeights;
    final byte[] noiseGruRecurrentWeights;
    final byte[] noiseGruBias;

    final byte[] denoiseGruWeights;
    final byte[] denoiseGruRecurrentWeights;
    final byte[] denoiseGruBias;

    final byte[] denoiseOutputWeights;
    final byte[] denoiseOutputBias;

    final byte[] vadOutputWeights;
    final byte[] vadOutputBias;

    private RnnoiseModel(byte[] raw) {
        int offset = 0;
        inputDenseWeights = slice(raw, offset, 1008);
        offset += 1008;
        inputDenseBias = slice(raw, offset, 24);
        offset += 24;

        vadGruWeights = slice(raw, offset, 1728);
        offset += 1728;
        vadGruRecurrentWeights = slice(raw, offset, 1728);
        offset += 1728;
        vadGruBias = slice(raw, offset, 72);
        offset += 72;

        noiseGruWeights = slice(raw, offset, 12960);
        offset += 12960;
        noiseGruRecurrentWeights = slice(raw, offset, 6912);
        offset += 6912;
        noiseGruBias = slice(raw, offset, 144);
        offset += 144;

        denoiseGruWeights = slice(raw, offset, 32832);
        offset += 32832;
        denoiseGruRecurrentWeights = slice(raw, offset, 27648);
        offset += 27648;
        denoiseGruBias = slice(raw, offset, 288);
        offset += 288;

        denoiseOutputWeights = slice(raw, offset, 2112);
        offset += 2112;
        denoiseOutputBias = slice(raw, offset, 22);
        offset += 22;

        vadOutputWeights = slice(raw, offset, 24);
        offset += 24;
        vadOutputBias = slice(raw, offset, 1);
    }

    private static byte[] slice(byte[] src, int offset, int length) {
        byte[] out = new byte[length];
        System.arraycopy(src, offset, out, 0, length);
        return out;
    }

    @Nullable
    static RnnoiseModel load(InputStream stream) throws IOException {
        byte[] raw = new byte[EXPECTED_BYTE_SIZE];
        int totalRead = 0;
        while (totalRead < EXPECTED_BYTE_SIZE) {
            final int read = stream.read(raw, totalRead, EXPECTED_BYTE_SIZE - totalRead);
            if (read < 0) {
                return null;
            }
            totalRead += read;
        }
        return new RnnoiseModel(raw);
    }

    static RnnoiseModel fromBytes(byte[] raw) {
        if (raw.length != EXPECTED_BYTE_SIZE) {
            throw new IllegalArgumentException(
                    "Unexpected RNNoise weights size: " + raw.length + " (expected " + EXPECTED_BYTE_SIZE + ")");
        }
        return new RnnoiseModel(raw);
    }

    static float tanhApprox(float x) {
        if (!(x < 8.0f)) return 1.0f;
        if (!(x > -8.0f)) return -1.0f;
        return (float) Math.tanh(x);
    }

    static float sigmoidApprox(float x) {
        return 0.5f + 0.5f * tanhApprox(0.5f * x);
    }

    static float relu(float x) {
        return x < 0.0f ? 0.0f : x;
    }

    static void computeDense(byte[] bias, byte[] weights, int nbInputs, int nbNeurons,
                             int activation, float[] output, float[] input) {
        for (int i = 0; i < nbNeurons; i++) {
            float sum = bias[i];
            int idx = i;
            for (int j = 0; j < nbInputs; j++) {
                sum += weights[idx] * input[j];
                idx += nbNeurons;
            }
            final float scaled = WEIGHTS_SCALE * sum;
            if (activation == ACTIVATION_SIGMOID) {
                output[i] = sigmoidApprox(scaled);
            } else if (activation == ACTIVATION_TANH) {
                output[i] = tanhApprox(scaled);
            } else {
                output[i] = relu(scaled);
            }
        }
    }

    static void computeGru(byte[] bias, byte[] inputWeights, byte[] recurrentWeights,
                           int nbInputs, int nbNeurons, int activation,
                           float[] state, float[] input,
                           float[] z, float[] r, float[] h) {
        final int stride = 3 * nbNeurons;
        for (int i = 0; i < nbNeurons; i++) {
            float sum = bias[i];
            int inIdx = i;
            for (int j = 0; j < nbInputs; j++) {
                sum += inputWeights[inIdx] * input[j];
                inIdx += stride;
            }
            int recIdx = i;
            for (int j = 0; j < nbNeurons; j++) {
                sum += recurrentWeights[recIdx] * state[j];
                recIdx += stride;
            }
            z[i] = sigmoidApprox(WEIGHTS_SCALE * sum);
        }

        for (int i = 0; i < nbNeurons; i++) {
            final int col = nbNeurons + i;
            float sum = bias[col];
            int inIdx = col;
            for (int j = 0; j < nbInputs; j++) {
                sum += inputWeights[inIdx] * input[j];
                inIdx += stride;
            }
            int recIdx = col;
            for (int j = 0; j < nbNeurons; j++) {
                sum += recurrentWeights[recIdx] * state[j];
                recIdx += stride;
            }
            r[i] = sigmoidApprox(WEIGHTS_SCALE * sum);
        }

        final int hOffset = 2 * nbNeurons;
        for (int i = 0; i < nbNeurons; i++) {
            final int col = hOffset + i;
            float sum = bias[col];
            int inIdx = col;
            for (int j = 0; j < nbInputs; j++) {
                sum += inputWeights[inIdx] * input[j];
                inIdx += stride;
            }
            int recIdx = col;
            for (int j = 0; j < nbNeurons; j++) {
                sum += recurrentWeights[recIdx] * state[j] * r[j];
                recIdx += stride;
            }
            final float scaled = WEIGHTS_SCALE * sum;
            final float activated;
            if (activation == ACTIVATION_SIGMOID) {
                activated = sigmoidApprox(scaled);
            } else if (activation == ACTIVATION_TANH) {
                activated = tanhApprox(scaled);
            } else {
                activated = relu(scaled);
            }
            h[i] = z[i] * state[i] + (1.0f - z[i]) * activated;
        }
        System.arraycopy(h, 0, state, 0, nbNeurons);
    }
}
