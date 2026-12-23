/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.media.AudioFormat;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

public class PcmConverterTest {

    @Test
    public void passthroughAtTargetRateMono() throws Exception {
        List<Float> out = new ArrayList<>();
        PcmConverter converter = new PcmConverter(PcmConverter.TARGET_SAMPLE_RATE, out::add);
        short[] samples = {0, 16384, -16384, 32767, -32768};
        ByteBuffer buf = ByteBuffer.allocate(samples.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (short s : samples) {
            buf.putShort(s);
        }
        buf.flip();

        converter.push(buf, samples.length * 2, 1, AudioFormat.ENCODING_PCM_16BIT);
        assertEquals(samples.length, out.size());
        for (int i = 0; i < samples.length; i++) {
            assertEquals(samples[i] / 32768f, out.get(i), 1e-6f);
        }
    }

    @Test
    public void resamples48kHzStereoToOneThirdFrames() throws Exception {
        List<Float> out = new ArrayList<>();
        PcmConverter converter = new PcmConverter(48000, out::add);
        int inFrames = 480;
        int byteCount = inFrames * 2 * 2;
        ByteBuffer buf = ByteBuffer.allocate(byteCount).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < inFrames * 2; i++) {
            buf.putShort((short) 0);
        }
        buf.flip();

        converter.push(buf, byteCount, 2, AudioFormat.ENCODING_PCM_16BIT);
        assertEquals(160, out.size());
        for (float sample : out) {
            assertEquals(0f, sample, 0f);
        }
    }

    @Test
    public void toPcm16ClampsOutOfRangeSamples() {
        assertEquals(32767, PcmConverter.toPcm16(2.0f));
        assertEquals(32767, PcmConverter.toPcm16(1.0f));
        assertEquals(0, PcmConverter.toPcm16(0.0f));
        assertEquals(-32767, PcmConverter.toPcm16(-1.0f));
        assertEquals(-32767, PcmConverter.toPcm16(-2.0f));
    }

    @Test
    public void hasAudioAboveFor16BitAndFloat() {
        ByteBuffer quiet16 = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        quiet16.putShort((short) 0).putShort((short) 3276).flip();
        assertFalse(PcmConverter.hasAudioAbove(quiet16, 4, 1, AudioFormat.ENCODING_PCM_16BIT, 0.1f));

        ByteBuffer loud16 = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN);
        loud16.putShort((short) 3277).flip();
        assertTrue(PcmConverter.hasAudioAbove(loud16, 2, 1, AudioFormat.ENCODING_PCM_16BIT, 0.1f));

        ByteBuffer min16 = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN);
        min16.putShort(Short.MIN_VALUE).flip();
        assertTrue(PcmConverter.hasAudioAbove(min16, 2, 1, AudioFormat.ENCODING_PCM_16BIT, 0.1f));

        ByteBuffer quietFloat = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        quietFloat.putFloat(0f).putFloat(0.1f).flip();
        assertFalse(PcmConverter.hasAudioAbove(quietFloat, 8, 1, AudioFormat.ENCODING_PCM_FLOAT, 0.1f));

        ByteBuffer loudFloat = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        loudFloat.putFloat(-0.2f).flip();
        assertTrue(PcmConverter.hasAudioAbove(loudFloat, 4, 1, AudioFormat.ENCODING_PCM_FLOAT, 0.1f));
    }
}
