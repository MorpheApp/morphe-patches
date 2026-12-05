/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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

public class UlunasMusicSeparatorTest {
    private static final int FRAME_SIZE = UlunasMusicSeparator.FRAME_SIZE;
    private static final String WEIGHTS_RELATIVE_PATH =
            "patches/src/main/resources/musicreduction/raw/morphe_ulunas_weights.bin";

    private static UlunasModel model;

    @BeforeClass
    public static void loadModel() throws IOException {
        File weightsFile = locateWeightsFile();
        assertNotNull("Could not locate " + WEIGHTS_RELATIVE_PATH, weightsFile);
        assertEquals(UlunasModel.EXPECTED_BYTE_SIZE, weightsFile.length());
        try (InputStream stream = new FileInputStream(weightsFile)) {
            model = UlunasModel.load(stream);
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

    @Test
    public void invalidOrTruncatedWeightsReturnNull() throws IOException {
        assertNull(UlunasModel.load(new ByteArrayInputStream(new byte[1024])));
        byte[] badMagic = new byte[UlunasModel.EXPECTED_BYTE_SIZE];
        badMagic[0] = 'X';
        assertNull(UlunasModel.load(new ByteArrayInputStream(badMagic)));
    }

    @Test
    public void fp16DecoderHandlesZeroSubnormalAndNegativeValues() {
        assertEquals(0.0f, UlunasModel.fp16ToFloat((short) 0x0000), 0.0f);
        assertEquals(-0.0f, UlunasModel.fp16ToFloat((short) 0x8000), 0.0f);
        assertEquals(1.0f, UlunasModel.fp16ToFloat((short) 0x3C00), 1e-6f);
        assertEquals(-2.5f, UlunasModel.fp16ToFloat((short) 0xC100), 1e-6f);
        assertTrue(UlunasModel.fp16ToFloat((short) 0x0001) > 0.0f);
    }

    @Test
    public void suppressesLoudMusicAndNoiseAndScalesMonotonically() {
        final double rmsAtZero = measureMusicAndNoiseRms(0.0f);
        final double rmsAtMid = measureMusicAndNoiseRms(0.35f);
        final double rmsAtFull = measureMusicAndNoiseRms(1.0f);

        assertTrue("Expected >95% music/noise suppression during non-speech at 0%: zero="
                + rmsAtZero + ", full=" + rmsAtFull, rmsAtZero < rmsAtFull * 0.05);
        assertTrue("Expected monotonic volume scaling: zero=" + rmsAtZero
                + ", mid=" + rmsAtMid + ", full=" + rmsAtFull,
                rmsAtZero < rmsAtMid && rmsAtMid < rmsAtFull);
    }

    @Test
    public void suppressesStereoMusicWhilePreservingUnityAtFullVolume() {
        UlunasMusicSeparator separator = new UlunasMusicSeparator(model);
        float[] leftIn = new float[FRAME_SIZE];
        float[] rightIn = new float[FRAME_SIZE];
        float[] leftOut = new float[FRAME_SIZE];
        float[] rightOut = new float[FRAME_SIZE];

        // Verify 100% music volume reconstructs input delayed by 1 hop (768 samples).
        float[] prevLeft = new float[FRAME_SIZE];
        for (int f = 0; f < 6; f++) {
            for (int i = 0; i < FRAME_SIZE; i++) {
                final double t = (f * FRAME_SIZE + i) / 48000.0;
                leftIn[i] = (float) (5000.0 * Math.sin(2.0 * Math.PI * 330.0 * t));
                rightIn[i] = (float) (4000.0 * Math.cos(2.0 * Math.PI * 550.0 * t));
            }
            separator.processStereoFrame(leftIn, rightIn, leftOut, rightOut, 1.0f);
            if (f >= 2) {
                for (int i = 0; i < FRAME_SIZE; i++) {
                    assertEquals(prevLeft[i], leftOut[i], 2.0f);
                }
            }
            System.arraycopy(leftIn, 0, prevLeft, 0, FRAME_SIZE);
        }

        // Verify wide stereo music is deeply attenuated at 0% music volume.
        separator.reset();
        double inSideEnergy = 0.0;
        double outSideEnergy = 0.0;
        for (int f = 0; f < 30; f++) {
            for (int i = 0; i < FRAME_SIZE; i++) {
                final double t = (f * FRAME_SIZE + i) / 48000.0;
                final float chord = (float) (4000.0 * Math.sin(2.0 * Math.PI * 261.63 * t)
                        + 3000.0 * Math.sin(2.0 * Math.PI * 329.63 * t)
                        + 2500.0 * Math.sin(2.0 * Math.PI * 392.00 * t));
                leftIn[i] = chord;
                rightIn[i] = -chord;
            }
            separator.processStereoFrame(leftIn, rightIn, leftOut, rightOut, 0.0f);
            if (f >= 10) {
                for (int i = 0; i < FRAME_SIZE; i++) {
                    final double sIn = 0.5 * (leftIn[i] - rightIn[i]);
                    final double sOut = 0.5 * (leftOut[i] - rightOut[i]);
                    inSideEnergy += sIn * sIn;
                    outSideEnergy += sOut * sOut;
                }
            }
        }
        final double sideRetention = Math.sqrt(outSideEnergy / inSideEnergy);
        assertTrue("Stereo music should be attenuated below 2% (retention=" + sideRetention + ")",
                sideRetention < 0.02);
    }

    @Test
    public void resetRestoresDeterministicState() {
        UlunasMusicSeparator separator = new UlunasMusicSeparator(model);
        float[] input = new float[FRAME_SIZE];
        for (int i = 0; i < FRAME_SIZE; i++) {
            input[i] = (float) (4000.0 * Math.sin(2.0 * Math.PI * 220.0 * i / 48000.0));
        }

        float[] firstRun = new float[FRAME_SIZE];
        float[] secondRun = new float[FRAME_SIZE];
        separator.processMonoFrame(input, firstRun, 0.0f);
        separator.processMonoFrame(input, firstRun, 0.0f);

        separator.reset();
        separator.processMonoFrame(input, secondRun, 0.0f);
        separator.processMonoFrame(input, secondRun, 0.0f);

        assertArrayEquals(firstRun, secondRun, 0.0f);
    }

    private static double measureMusicAndNoiseRms(float musicVolume) {
        UlunasMusicSeparator separator = new UlunasMusicSeparator(model);
        Random rng = new Random(42L);
        float[] frame = new float[FRAME_SIZE];
        float[] out = new float[FRAME_SIZE];
        double energy = 0.0;
        int count = 0;

        for (int f = 0; f < 35; f++) {
            for (int i = 0; i < FRAME_SIZE; i++) {
                final double t = (f * FRAME_SIZE + i) / 48000.0;
                // Loud chord + bass + drums burst without speech.
                final double music = 4500.0 * Math.sin(2.0 * Math.PI * 220.0 * t)
                        + 3500.0 * Math.sin(2.0 * Math.PI * 277.18 * t)
                        + 3000.0 * Math.sin(2.0 * Math.PI * 329.63 * t)
                        + 4000.0 * Math.sin(2.0 * Math.PI * 110.0 * t)
                        + (rng.nextFloat() * 2.0f - 1.0f) * 2000.0;
                frame[i] = (float) music;
            }
            separator.processMonoFrame(frame, out, musicVolume);
            if (f >= 12) {
                for (int i = 0; i < FRAME_SIZE; i++) {
                    energy += (double) out[i] * out[i];
                    count++;
                }
            }
        }
        return Math.sqrt(energy / count);
    }
}
