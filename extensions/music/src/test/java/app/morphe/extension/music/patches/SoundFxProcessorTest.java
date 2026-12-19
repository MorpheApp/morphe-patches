/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.media.AudioFormat;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

public class SoundFxProcessorTest {

    private static final int SAMPLE_RATE = 44100;
    private static final int[] ENCODINGS = {
            AudioFormat.ENCODING_PCM_16BIT,
            AudioFormat.ENCODING_PCM_24BIT_PACKED,
            AudioFormat.ENCODING_PCM_32BIT,
            AudioFormat.ENCODING_PCM_FLOAT
    };

    private static SoundFxProfile profile(String preset) {
        SoundFxProfile profile = new SoundFxProfile();
        assertTrue(profile.applyPreset(preset));
        profile.generation = 1;
        return profile;
    }

    /**
     * @return Stereo sine wave frames, with the buffer position at the first frame.
     */
    private static ByteBuffer sine(int encoding, int frames, float amplitude, int offset) {
        final int frameBytes = SoundFxProcessor.bytesPerFrame(encoding);
        ByteBuffer buffer = ByteBuffer.allocate(offset + frames * frameBytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < frames; i++) {
            float value = amplitude * (float) Math.sin(2 * Math.PI * 220 * i / SAMPLE_RATE);
            SoundFxProcessor.writeSample(buffer, offset + i * frameBytes, encoding, value);
            SoundFxProcessor.writeSample(buffer, offset + i * frameBytes + frameBytes / 2, encoding, -value);
        }
        buffer.position(offset);
        return buffer;
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.duplicate().get(bytes);
        return bytes;
    }

    @Test
    public void samplesKeepTheirValueInEveryFormat() {
        for (int encoding : ENCODINGS) {
            ByteBuffer buffer = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            for (float value : new float[]{0f, 0.5f, -0.5f, 0.25f, -0.97f}) {
                SoundFxProcessor.writeSample(buffer, 0, encoding, value);
                assertEquals("encoding " + encoding, value,
                        SoundFxProcessor.readSample(buffer, 0, encoding), 1e-4f);
            }
        }
    }

    @Test
    public void sixteenBitSamplesDoNotWrapAround() {
        ByteBuffer buffer = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN);
        SoundFxProcessor.writeSample(buffer, 0, AudioFormat.ENCODING_PCM_16BIT, 1.5f);
        assertTrue(buffer.getShort(0) > 0);
        SoundFxProcessor.writeSample(buffer, 0, AudioFormat.ENCODING_PCM_16BIT, -1.5f);
        assertTrue(buffer.getShort(0) < 0);
    }

    @Test
    public void processingCopiesAndLeavesTheSourceAsItIs() {
        for (int encoding : ENCODINGS) {
            SoundFxProcessor processor = new SoundFxProcessor(SAMPLE_RATE);
            ByteBuffer source = sine(encoding, 1024, 0.5f, 6);
            byte[] original = bytes(source);
            final int size = source.remaining();

            ByteBuffer out = processor.process(source, size, encoding, profile("Rock"), 0);

            assertNotSame(source, out);
            assertEquals(size, out.remaining());
            assertEquals(6, source.position());
            assertTrue(Arrays.equals(original, bytes(source)));
            assertFalse("encoding " + encoding, Arrays.equals(original, bytes(out)));
        }
    }

    @Test
    public void loudBoostedAudioIsLimited() {
        SoundFxProfile profile = profile("Beat blast");
        for (int i = 0; i < SoundFxProfile.BAND_COUNT; i++) profile.eqDb[i] = SoundFxProfile.MAX_EQ_DB;
        profile.bassDb = SoundFxProfile.MAX_BASS_DB;
        profile.drivePct = 100;
        profile.reverbPct = 100;
        profile.eightDEnabled = true;

        for (int encoding : ENCODINGS) {
            SoundFxProcessor processor = new SoundFxProcessor(48000);
            ByteBuffer source = sine(encoding, 8192, 1f, 0);
            ByteBuffer out = processor.process(source, source.remaining(), encoding, profile, 0);
            final int frameBytes = SoundFxProcessor.bytesPerFrame(encoding);
            for (int offset = out.position(); offset < out.limit(); offset += frameBytes / 2) {
                float value = SoundFxProcessor.readSample(out, offset, encoding);
                assertTrue(Float.isFinite(value));
                assertTrue("encoding " + encoding + " value " + value, Math.abs(value) <= 0.981f);
            }
        }
    }

    @Test
    public void restOfAPartialWriteIsNotProcessedAgain() {
        final int encoding = AudioFormat.ENCODING_PCM_16BIT;
        SoundFxProcessor processor = new SoundFxProcessor(SAMPLE_RATE);
        SoundFxProfile profile = profile("Jazz");
        ByteBuffer source = sine(encoding, 1000, 0.5f, 0);
        final int size = source.remaining();

        ByteBuffer first = processor.process(source, size, encoding, profile, 0);
        byte[] processed = bytes(first);

        final int written = 1200;
        processor.onWritten(source, written);
        assertEquals(written, source.position());

        ByteBuffer rest = processor.process(source, size - written, encoding, profile, 0);
        assertSame(first, rest);
        assertEquals(size - written, rest.remaining());
        byte[] expected = Arrays.copyOfRange(processed, written, size);
        assertTrue(Arrays.equals(expected, bytes(rest)));

        processor.onWritten(source, size - written);
        assertEquals(size, source.position());
    }

    @Test
    public void newAudioInTheSameBufferIsProcessed() {
        final int encoding = AudioFormat.ENCODING_PCM_16BIT;
        SoundFxProcessor processor = new SoundFxProcessor(SAMPLE_RATE);
        SoundFxProfile profile = profile("Pop");
        ByteBuffer source = sine(encoding, 1000, 0.5f, 0);
        final int size = source.remaining();

        processor.process(source, size, encoding, profile, 0);
        processor.onWritten(source, 2000);

        // The app reuses the buffer for the next audio.
        ByteBuffer next = sine(encoding, 1000, 0.25f, 0);
        source.clear();
        source.put(next);
        source.flip();
        source.position(2000);

        ByteBuffer out = processor.process(source, size - 2000, encoding, profile, 0);
        assertEquals(0, out.position());
        assertEquals(size - 2000, out.remaining());
    }

    @Test
    public void failedWriteDoesNotMoveTheSource() {
        final int encoding = AudioFormat.ENCODING_PCM_FLOAT;
        SoundFxProcessor processor = new SoundFxProcessor(SAMPLE_RATE);
        ByteBuffer source = sine(encoding, 256, 0.5f, 0);
        processor.process(source, source.remaining(), encoding, profile("Vinyl"), 0);
        processor.onWritten(source, -3);
        assertEquals(0, source.position());
    }

    @Test
    public void partialFrameIsCopiedUnchanged() {
        final int encoding = AudioFormat.ENCODING_PCM_16BIT;
        SoundFxProcessor processor = new SoundFxProcessor(SAMPLE_RATE);
        ByteBuffer source = ByteBuffer.allocate(3).order(ByteOrder.LITTLE_ENDIAN);
        source.put(new byte[]{1, 2, 3}).flip();
        ByteBuffer out = processor.process(source, 3, encoding, profile("Rock"), 0);
        assertTrue(Arrays.equals(new byte[]{1, 2, 3}, bytes(out)));
    }
}
