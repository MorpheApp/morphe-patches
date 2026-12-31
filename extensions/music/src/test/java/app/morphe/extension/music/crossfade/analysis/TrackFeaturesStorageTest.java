/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.analysis;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;

import org.junit.Test;
import org.junit.runner.RunWith;

import app.morphe.extension.music.crossfade.testing.ParallelTests;
import app.morphe.extension.music.crossfade.testing.SyntheticTrack;

/**
 * stored features must be the analyzer's own bit for bit so analyzing loaded features is a fresh analysis
 * phone analyzes stored features again after an analysis update instead of dropping the songs
 */
@RunWith(ParallelTests.class)
public class TrackFeaturesStorageTest {

    private static TrackFeatures features(SyntheticTrack track) {
        float[] audio = track.render();
        TrackAnalyzer analyzer = new TrackAnalyzer(SyntheticTrack.SAMPLE_RATE, 2);
        int frames = audio.length / 2;
        for (int f = 0; f < frames; f += 1913) analyzer.feed(audio, f * 2, Math.min(1913, frames - f));
        return analyzer.snapshot();
    }

    private static byte[] bytes(TrackFeatures f) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(b)) {
            f.write(out);
        }
        return b.toByteArray();
    }

    private static TrackFeatures load(byte[] bytes) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        TrackFeatures f = TrackFeatures.read(in);
        assertEquals("read() leaves bytes over", -1, in.read());
        return f;
    }

    private static float[][] arrays(TrackFeatures f) {
        return new float[][]{f.power, f.lowPower, f.midPower, f.highPower, f.flux, f.lowFlux, f.chroma,
                f.centerTonal, f.sideTonal, f.tonalChroma};
    }

    private static SyntheticTrack[] tracks() {
        return new SyntheticTrack[]{
                new SyntheticTrack().bpm(124).leadingSilence(1.0).full(40, false),
                new SyntheticTrack().bpm(92).full(30, true),
        };
    }

    @Test
    public void analyzerKeepsEveryFeatureRounded() {
        for (SyntheticTrack t : tracks()) {
            for (float[] x : arrays(features(t))) {
                for (float v : x) {
                    if (v != v) assertEquals(Float.floatToRawIntBits(Float.NaN), Float.floatToRawIntBits(v));
                    else assertEquals(Float.floatToRawIntBits(v), Float.floatToRawIntBits(TrackFeatures.round(v)));
                }
            }
        }
    }

    @Test
    public void roundingIsToNearest() {
        assertEquals(1.0f, TrackFeatures.round(1.001f), 0.0);
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(TrackFeatures.round(-0.0f)));
        assertEquals(Float.POSITIVE_INFINITY, TrackFeatures.round(Float.POSITIVE_INFINITY), 0.0);
        for (float v : new float[]{1e-30f, 3.3e-7f, 0.123f, 7.77f, 1234.5f}) {
            float r = TrackFeatures.round(v);
            assertEquals(r, TrackFeatures.round(r), 0.0);
            assertEquals(1.0, r / v, 1.0 / 256);
        }
    }

    @Test
    public void damagedOrForeignDataIsRefused() throws IOException {
        byte[] good = bytes(features(tracks()[1]));
        assertThrows(IOException.class, () -> load(Arrays.copyOf(good, good.length - 1)));
        assertThrows(IOException.class, () -> load(Arrays.copyOf(good, 20)));
        byte[] other = good.clone();
        other[0] = 2;
        assertThrows(IOException.class, () -> load(other));
        byte[] count = good.clone();
        count[9] = 0x7F;
        assertThrows(IOException.class, () -> load(count));
        TrackFeatures raw = new TrackFeatures(86.0, 1, new float[]{0.1234567f}, new float[1], new float[1],
                new float[1], new float[1], new float[1], new float[12], new float[1], new float[1], new float[12]);
        assertThrows(IllegalStateException.class, () -> bytes(raw));
    }

    // two frames as format 1 wrote them, on phones for good
    private static final String FORMAT_1 =
            "014055888000000000000000023d01cd243e004dc53e009a923e00cd783fc100003f001a5e3f3f3f3f40404040404040"
                    + "400101010000000000000000003389b8e80c233b536a818d99712704e0c8bdb1a49887807a3f004d493f00663d3f3f3f"
                    + "40404040404040404001010000000000000000000080afdf071f364e667d8b96a22e0be7cbbeb3a79a89817c76";

    @Test
    public void songsStoredInFormatOneStayReadable() throws IOException {
        byte[] stored = new byte[FORMAT_1.length() / 2];
        for (int i = 0; i < stored.length; i++) stored[i] = (byte) Integer.parseInt(FORMAT_1.substring(2 * i, 2 * i + 2), 16);
        TrackFeatures f = load(stored);
        assertEquals(44100.0 / 512, f.frameRate, 0.0);
        assertEquals(2, f.frameCount);
        float[][] series = arrays(f);
        for (int s = 0; s < series.length; s++) {
            for (int i = 0; i < series[s].length; i++) {
                float expected = s == 4 && i == 1 ? 0f : TrackFeatures.round((s + 1) * 0.1f + i * 0.37f);
                assertEquals("series " + s + " at " + i, expected, series[s][i], 0f);
            }
        }
    }
}
