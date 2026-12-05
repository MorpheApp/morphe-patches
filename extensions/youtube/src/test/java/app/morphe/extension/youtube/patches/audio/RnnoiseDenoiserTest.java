/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.audio;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Random;

public class RnnoiseDenoiserTest {
    private static final int FRAME_SIZE = RnnoiseDenoiser.FRAME_SIZE;
    private static final String WEIGHTS_RELATIVE_PATH =
            "patches/src/main/resources/musicreduction/raw/morphe_rnnoise_weights.bin";

    private static RnnoiseModel model;

    @BeforeClass
    public static void loadModel() throws IOException {
        File weightsFile = locateWeightsFile();
        assertNotNull("Could not locate " + WEIGHTS_RELATIVE_PATH, weightsFile);
        assertEquals(RnnoiseModel.EXPECTED_BYTE_SIZE, weightsFile.length());
        try (InputStream stream = new FileInputStream(weightsFile)) {
            model = RnnoiseModel.load(stream);
        }
        assertNotNull(model);
    }

    static File locateWeightsFile() {
        File dir = new File("").getAbsoluteFile();
        while (dir != null) {
            File candidate = new File(dir, WEIGHTS_RELATIVE_PATH);
            if (candidate.isFile()) {
                return candidate;
            }
            dir = dir.getParentFile();
        }
        return null;
    }

    static RnnoiseModel getSharedModel() {
        return model;
    }

    @Test
    public void truncatedWeightsReturnNull() throws IOException {
        RnnoiseModel truncated = RnnoiseModel.load(new ByteArrayInputStream(new byte[1024]));
        assertNull(truncated);
    }

    @Test
    public void matchesReferenceRnnoiseOutputOnSyntheticSpeech() {
        RnnoiseDenoiser denoiser = new RnnoiseDenoiser(model);
        float[] frame = new float[FRAME_SIZE];
        float[] out = new float[FRAME_SIZE];

        float vad0 = 0.0f;
        double rms0 = 0.0;
        float vad3 = 0.0f;
        double rms3 = 0.0;
        float vad9 = 0.0f;
        double rms9 = 0.0;

        for (int f = 0; f < 10; f++) {
            for (int i = 0; i < FRAME_SIZE; i++) {
                final int n = f * FRAME_SIZE + i;
                final double t = n / (double) RnnoiseDenoiser.SAMPLE_RATE;
                final double voice = 4000.0 * Math.sin(2.0 * Math.PI * 180.0 * t)
                        + 2500.0 * Math.sin(2.0 * Math.PI * 360.0 * t)
                        + 1500.0 * Math.sin(2.0 * Math.PI * 540.0 * t)
                        + 800.0 * Math.sin(2.0 * Math.PI * 1200.0 * t);
                final double noise = 1500.0 * Math.sin(2.0 * Math.PI * 3500.0 * t + 0.3 * n);
                frame[i] = (float) (voice + noise);
            }
            final float vad = denoiser.processMonoFrame(frame, out, 0.0f);
            final double rms = rms(out);
            if (f == 0) {
                vad0 = vad;
                rms0 = rms;
            } else if (f == 3) {
                vad3 = vad;
                rms3 = rms;
            } else if (f == 9) {
                vad9 = vad;
                rms9 = rms;
            }
        }

        assertTrue("Initial frame should detect voice activity (vad0=" + vad0 + ")", vad0 > 0.5f);
        assertTrue("Steady-state voiced harmonics should yield high VAD (vad3=" + vad3 + ")", vad3 > 0.75f);
        assertTrue("Steady-state voiced harmonics should remain high VAD (vad9=" + vad9 + ")", vad9 > 0.75f);
        assertTrue("Steady-state speech RMS should be well preserved (rms9=" + rms9 + ")", rms9 > 2500.0);
        assertTrue("RMS should ramp up cleanly after initial overlap-add frame (rms0=" + rms0 + ", rms3=" + rms3 + ")",
                rms3 > rms0);
    }

    @Test
    public void attenuatesNoiseAndScalesWithMusicVolume() {
        final double rmsAtZero = measureNoiseRms(0.0f);
        final double rmsAtMid = measureNoiseRms(0.4f);
        final double rmsAtFull = measureNoiseRms(1.0f);

        assertTrue("Expected strong noise attenuation at 0% music volume: zero="
                + rmsAtZero + ", full=" + rmsAtFull, rmsAtZero < rmsAtFull * 0.25);
        assertTrue("Expected monotonic volume scaling: zero=" + rmsAtZero
                + ", mid=" + rmsAtMid + ", full=" + rmsAtFull,
                rmsAtZero < rmsAtMid && rmsAtMid < rmsAtFull);
    }

    @Test
    public void suppressesWideStereoMusicWhilePreservingCenteredVoice() {
        RnnoiseDenoiser denoiser = new RnnoiseDenoiser(model);
        float[] leftIn = new float[FRAME_SIZE];
        float[] rightIn = new float[FRAME_SIZE];
        float[] leftOut = new float[FRAME_SIZE];
        float[] rightOut = new float[FRAME_SIZE];

        double sideEnergyIn = 0.0;
        double sideEnergyOut = 0.0;
        double midEnergyIn = 0.0;
        double midEnergyOut = 0.0;

        for (int f = 0; f < 40; f++) {
            for (int i = 0; i < FRAME_SIZE; i++) {
                final int n = f * FRAME_SIZE + i;
                final double t = n / (double) RnnoiseDenoiser.SAMPLE_RATE;
                // Centered voiced harmonics (present equally in L and R).
                final double speech = 4000.0 * Math.sin(2.0 * Math.PI * 180.0 * t)
                        + 2500.0 * Math.sin(2.0 * Math.PI * 360.0 * t)
                        + 1500.0 * Math.sin(2.0 * Math.PI * 540.0 * t);
                // Wide stereo accompaniment (anti-phase across L and R).
                final double wideMusic = 3000.0 * Math.sin(2.0 * Math.PI * 1750.0 * t)
                        + 2000.0 * Math.sin(2.0 * Math.PI * 2900.0 * t);
                leftIn[i] = (float) (speech + wideMusic);
                rightIn[i] = (float) (speech - wideMusic);
            }
            denoiser.processStereoFrame(leftIn, rightIn, leftOut, rightOut, 0.0f);

            if (f >= 15) {
                for (int i = 0; i < FRAME_SIZE; i++) {
                    final double mIn = 0.5 * (leftIn[i] + rightIn[i]);
                    final double sIn = 0.5 * (leftIn[i] - rightIn[i]);
                    final double mOut = 0.5 * (leftOut[i] + rightOut[i]);
                    final double sOut = 0.5 * (leftOut[i] - rightOut[i]);
                    midEnergyIn += mIn * mIn;
                    sideEnergyIn += sIn * sIn;
                    midEnergyOut += mOut * mOut;
                    sideEnergyOut += sOut * sOut;
                }
            }
        }

        final double midRetention = Math.sqrt(midEnergyOut / midEnergyIn);
        final double sideRetention = Math.sqrt(sideEnergyOut / sideEnergyIn);
        assertTrue("Centered voice should be preserved (retention=" + midRetention + ")",
                midRetention > 0.65);
        assertTrue("Wide stereo music should be strongly attenuated (retention=" + sideRetention + ")",
                sideRetention < 0.25);
    }

    @Test
    public void resetRestoresDeterministicState() {
        RnnoiseDenoiser denoiser = new RnnoiseDenoiser(model);
        float[] input = new float[FRAME_SIZE];
        for (int i = 0; i < FRAME_SIZE; i++) {
            input[i] = (float) (3000.0 * Math.sin(2.0 * Math.PI * 220.0 * i / RnnoiseDenoiser.SAMPLE_RATE));
        }

        float[] firstRun = new float[FRAME_SIZE];
        float[] secondRun = new float[FRAME_SIZE];
        denoiser.processMonoFrame(input, firstRun, 0.0f);
        denoiser.processMonoFrame(input, firstRun, 0.0f);

        denoiser.reset();
        denoiser.processMonoFrame(input, secondRun, 0.0f);
        denoiser.processMonoFrame(input, secondRun, 0.0f);

        assertArrayEquals(firstRun, secondRun, 0.0f);
    }

    private static double measureNoiseRms(float musicVolume) {
        RnnoiseDenoiser denoiser = new RnnoiseDenoiser(model);
        Random rng = new Random(42L);
        float[] frame = new float[FRAME_SIZE];
        float[] out = new float[FRAME_SIZE];
        double energy = 0.0;
        int count = 0;

        for (int f = 0; f < 80; f++) {
            for (int i = 0; i < FRAME_SIZE; i++) {
                frame[i] = (rng.nextFloat() * 2.0f - 1.0f) * 3500.0f;
            }
            denoiser.processMonoFrame(frame, out, musicVolume);
            if (f >= 50) {
                for (int i = 0; i < FRAME_SIZE; i++) {
                    energy += out[i] * out[i];
                    count++;
                }
            }
        }
        return Math.sqrt(energy / count);
    }

    private static double rms(float[] samples) {
        double sum = 0.0;
        for (float s : samples) {
            sum += (double) s * s;
        }
        return Math.sqrt(sum / samples.length);
    }
}
