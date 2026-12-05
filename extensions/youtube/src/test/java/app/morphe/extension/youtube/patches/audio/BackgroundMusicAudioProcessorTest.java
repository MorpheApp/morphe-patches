/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.audio;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

public class BackgroundMusicAudioProcessorTest {
    private static UlunasModel model;

    @BeforeClass
    public static void loadModel() throws IOException {
        File weightsFile = UlunasMusicSeparatorTest.locateWeightsFile();
        assertNotNull(weightsFile);
        try (InputStream stream = new FileInputStream(weightsFile)) {
            model = UlunasModel.load(stream);
        }
        assertNotNull(model);
    }

    @Test
    public void isSupportedFormatValidatesBounds() {
        assertTrue(BackgroundMusicAudioProcessor.isSupportedFormat(
                48000, 2, BackgroundMusicAudioProcessor.ENCODING_PCM_16BIT));
        assertTrue(BackgroundMusicAudioProcessor.isSupportedFormat(
                44100, 1, BackgroundMusicAudioProcessor.ENCODING_PCM_FLOAT));
        assertTrue(BackgroundMusicAudioProcessor.isSupportedFormat(
                16000, 2, BackgroundMusicAudioProcessor.ENCODING_PCM_16BIT));

        assertFalse(BackgroundMusicAudioProcessor.isSupportedFormat(
                0, 2, BackgroundMusicAudioProcessor.ENCODING_PCM_16BIT));
        assertFalse(BackgroundMusicAudioProcessor.isSupportedFormat(
                48000, 6, BackgroundMusicAudioProcessor.ENCODING_PCM_16BIT));
        assertFalse(BackgroundMusicAudioProcessor.isSupportedFormat(
                48000, 2, 5)); // ENCODING_AC3
    }

    @Test
    public void native48kStereoPcm16PreservesExactByteCountAcrossArbitraryChunks() {
        BackgroundMusicAudioProcessor processor = new BackgroundMusicAudioProcessor(model);
        processor.configure(48000, 2, BackgroundMusicAudioProcessor.ENCODING_PCM_16BIT);

        int[] chunkFrames = {17, 300, 480, 1024, 1, 777, 2048};
        ByteBuffer output = ByteBuffer.allocateDirect(4096 * 4);
        int sampleIndex = 0;

        for (int frames : chunkFrames) {
            final int bytes = frames * 4;
            ByteBuffer input = ByteBuffer.allocate(bytes + 16).order(ByteOrder.LITTLE_ENDIAN);
            input.position(8);
            for (int i = 0; i < frames; i++) {
                final double t = sampleIndex++ / 48000.0;
                final short s = (short) (6000.0 * Math.sin(2.0 * Math.PI * 220.0 * t));
                input.putShort(s);
                input.putShort(s);
            }
            input.limit(8 + bytes);
            input.position(8);

            processor.process(input, input.position(), bytes, output, 0.0f);

            // Input buffer position, limit, and byte order must not be modified.
            assertEquals(8, input.position());
            assertEquals(8 + bytes, input.limit());
            assertEquals(ByteOrder.LITTLE_ENDIAN, input.order());

            assertEquals(0, output.position());
            assertEquals(bytes, output.limit());
        }
    }

    @Test
    public void resampled44100StereoPcm16ProducesExactCountAndAttenuatesNoise() {
        final double rmsAtZero = runResampledNoise(44100, 0.0f);
        final double rmsAtFull = runResampledNoise(44100, 1.0f);

        assertTrue("Resampled 44.1 kHz stream should produce non-silent output at 100%",
                rmsAtFull > 1000.0);
        assertTrue("Resampled 44.1 kHz stream should attenuate wideband noise at 0% (zero="
                + rmsAtZero + ", full=" + rmsAtFull + ")", rmsAtZero < rmsAtFull * 0.35);
    }

    @Test
    public void pcmFloatSupportsBigEndianInputBufferWithoutMutatingOrder() {
        BackgroundMusicAudioProcessor processor = new BackgroundMusicAudioProcessor(model);
        processor.configure(48000, 1, BackgroundMusicAudioProcessor.ENCODING_PCM_FLOAT);

        final int frames = 3072;
        final int bytes = frames * 4;
        // Put little-endian float bytes into a BIG_ENDIAN ByteBuffer to exercise byte-swap path.
        ByteBuffer leBuilder = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < frames; i++) {
            final float sample = (float) (0.3 * Math.sin(2.0 * Math.PI * 200.0 * i / 48000.0));
            leBuilder.putFloat(sample);
        }
        ByteBuffer input = ByteBuffer.wrap(leBuilder.array());
        assertEquals(ByteOrder.BIG_ENDIAN, input.order());

        ByteBuffer output = ByteBuffer.allocate(bytes);
        processor.process(input, 0, bytes, output, 0.5f);

        assertEquals(ByteOrder.BIG_ENDIAN, input.order());
        assertEquals(0, input.position());
        assertEquals(bytes, output.limit());

        double energy = 0.0;
        for (int i = 0; i < frames; i++) {
            final float s = output.getFloat(i * 4);
            assertTrue(Float.isFinite(s));
            assertTrue("Float output out of [-1, 1]: " + s, s >= -1.0f && s <= 1.0f);
            energy += s * s;
        }
        assertTrue("Expected non-zero float output energy", energy > 1.0);
    }

    @Test
    public void resetProducesDeterministicOutput() {
        BackgroundMusicAudioProcessor processor = new BackgroundMusicAudioProcessor(model);
        processor.configure(44100, 2, BackgroundMusicAudioProcessor.ENCODING_PCM_16BIT);

        final int frames = 2304;
        final int bytes = frames * 4;
        ByteBuffer input = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < frames; i++) {
            final short s = (short) (5000.0 * Math.sin(2.0 * Math.PI * 300.0 * i / 44100.0));
            input.putShort(s);
            input.putShort(s);
        }
        input.flip();

        ByteBuffer out1 = ByteBuffer.allocate(bytes);
        ByteBuffer out2 = ByteBuffer.allocate(bytes);
        processor.process(input, 0, bytes, out1, 0.0f);

        processor.reset();
        processor.process(input, 0, bytes, out2, 0.0f);

        assertArrayEquals(out1.array(), out2.array());
    }

    private static double runResampledNoise(int sampleRate, float musicVolume) {
        BackgroundMusicAudioProcessor processor = new BackgroundMusicAudioProcessor(model);
        processor.configure(sampleRate, 2, BackgroundMusicAudioProcessor.ENCODING_PCM_16BIT);

        Random rng = new Random(99L);
        final int framesPerChunk = 1024;
        final int bytesPerChunk = framesPerChunk * 4;
        ByteBuffer input = ByteBuffer.allocate(bytesPerChunk).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer output = ByteBuffer.allocate(bytesPerChunk);

        double energy = 0.0;
        int count = 0;

        for (int c = 0; c < 40; c++) {
            input.clear();
            for (int i = 0; i < framesPerChunk; i++) {
                final short l = (short) ((rng.nextFloat() * 2.0f - 1.0f) * 4000.0f);
                final short r = (short) ((rng.nextFloat() * 2.0f - 1.0f) * 4000.0f);
                input.putShort(l);
                input.putShort(r);
            }
            input.flip();

            processor.process(input, 0, bytesPerChunk, output, musicVolume);
            assertEquals(bytesPerChunk, output.limit());

            if (c >= 15) {
                for (int i = 0; i < framesPerChunk * 2; i++) {
                    final short s = output.getShort(i * 2);
                    energy += (double) s * s;
                    count++;
                }
            }
        }
        return Math.sqrt(energy / count);
    }
}
