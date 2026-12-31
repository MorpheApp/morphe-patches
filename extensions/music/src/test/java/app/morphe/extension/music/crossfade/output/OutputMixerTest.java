/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.output;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class OutputMixerTest {
    private static float[] ramp(int frames, int channels, int seed) {
        float[] pcm = new float[frames * channels];
        for (int i = 0; i < pcm.length; i++) pcm[i] = ((i * 7919 + seed) % 65536 - 32768) / 32768f;
        return pcm;
    }

    private static float[] renderAll(OutputMixer m, int channels, int frames, int block) {
        float[] all = new float[frames * channels];
        float[] out = new float[block * channels];
        for (int at = 0; at < frames; at += block) {
            int n = Math.min(block, frames - at);
            m.render(out, n);
            System.arraycopy(out, 0, all, at * channels, n * channels);
        }
        return all;
    }

    @Test
    public void oneStreamAtTheOutputsFormatComesOutBitForBit() {
        OutputMixer m = new OutputMixer(48000, 2);
        OutputMixer.Stream s = m.open(48000, 2, 10000);
        float[] pcm = ramp(9000, 2, 3);
        assertEquals(9000, s.write(pcm, 0, 9000));
        s.play();
        float[] out = renderAll(m, 2, 9000, 480);
        assertArrayEquals(pcm, out, 0f);
    }

    @Test
    public void writesStopAtTheCapacityAndGoOnAsTheOutputTakes() {
        OutputMixer m = new OutputMixer(48000, 2);
        OutputMixer.Stream s = m.open(48000, 2, 1000);
        float[] pcm = ramp(3000, 2, 1);
        assertEquals(1000, s.write(pcm, 0, 3000));
        assertEquals(0, s.write(pcm, 1000, 2000));
        s.play();
        m.render(new float[400 * 2], 400);
        assertEquals(400, s.write(pcm, 1000, 2000));
    }

    @Test
    public void whatAStoppedStreamHoldsWaitsAndGoesOn() {
        OutputMixer m = new OutputMixer(48000, 2);
        OutputMixer.Stream s = m.open(48000, 2, 5000);
        float[] pcm = ramp(2000, 2, 1);
        s.write(pcm, 0, 2000);
        s.play();
        assertFalse("plays, a pause is for that", s.hold(true));
        renderAll(m, 2, 500, 250);
        s.stop();
        assertTrue(s.hold(true));
        assertFalse(m.active());
        assertArrayEquals(new float[500 * 2], renderAll(m, 2, 500, 250), 0f);
        assertEquals(500, s.takenAt(1000));
        s.hold(false);
        assertTrue(m.active());
        assertArrayEquals(Arrays.copyOfRange(pcm, 500 * 2, 2000 * 2), renderAll(m, 2, 1500, 250), 0f);
        assertFalse("nothing left", s.hold(true));
    }

    @Test
    public void takenFollowsTheOutputFrameForFrame() {
        OutputMixer m = new OutputMixer(48000, 2);
        OutputMixer.Stream s = m.open(48000, 2, 5000);
        s.write(ramp(5000, 2, 0), 0, 5000);
        m.render(new float[100 * 2], 100);
        s.play();
        renderAll(m, 2, 1000, 250);
        assertEquals(0, s.takenAt(100));
        assertEquals(37, s.takenAt(137));
        assertEquals(1000, s.takenAt(1100));
        assertEquals(1000, s.takenAt(5000));
        s.pause();
        renderAll(m, 2, 500, 250);
        s.play();
        renderAll(m, 2, 250, 250);
        // paused over output frames 1100 to 1600, the stream holds still there
        assertEquals(1000, s.takenAt(1400));
        assertEquals(1010, s.takenAt(1610));
    }

    @Test
    public void aFrameIsPlacedOnTheOutputBeforeAndAfterItIsTaken() {
        OutputMixer m = new OutputMixer(48000, 2);
        OutputMixer.Stream s = m.open(48000, 2, 5000);
        s.write(ramp(5000, 2, 0), 0, 5000);
        assertEquals(-1, s.outputFrameOf(0));
        m.render(new float[100 * 2], 100);
        s.play();
        assertEquals(100, s.outputFrameOf(0));
        renderAll(m, 2, 1000, 250);
        assertEquals(100, s.outputFrameOf(0));
        assertEquals(637, s.outputFrameOf(537));
        assertEquals(1100, s.outputFrameOf(1000));
        assertEquals(1400, s.outputFrameOf(1300));
        s.pause();
        renderAll(m, 2, 500, 250);
        s.play();
        renderAll(m, 2, 250, 250);
        assertEquals(1610, s.outputFrameOf(1010));
        assertEquals(1850, s.outputFrameOf(1250));
    }

    @Test
    public void aResampledFrameIsPlacedAtTheOutputsRate() {
        OutputMixer m = new OutputMixer(48000, 2);
        OutputMixer.Stream s = m.open(44100, 2, 44100);
        s.write(ramp(44100, 2, 0), 0, 44100);
        s.play();
        renderAll(m, 2, 24000, 480);
        assertEquals(24000, s.outputFrameOf(22050), 1);
        assertEquals(s.takenAt(s.outputFrameOf(11025)), 11025, 2);
    }

    @Test
    public void anUnderrunStallsTheClockAndIsCounted() {
        OutputMixer m = new OutputMixer(48000, 2);
        OutputMixer.Stream s = m.open(48000, 2, 5000);
        s.write(ramp(300, 2, 0), 0, 300);
        s.play();
        renderAll(m, 2, 1000, 250);
        assertEquals(1, s.underruns());
        assertEquals(300, s.takenAt(1000));
        s.write(ramp(300, 2, 0), 0, 300);
        renderAll(m, 2, 250, 250);
        assertEquals(1, s.underruns());
        assertEquals(400, s.takenAt(1100));
    }

    @Test
    public void stopPlaysOutWhatIsHeldThenDrains() {
        OutputMixer m = new OutputMixer(48000, 2);
        OutputMixer.Stream s = m.open(48000, 2, 5000);
        s.write(ramp(600, 2, 0), 0, 600);
        s.play();
        renderAll(m, 2, 250, 250);
        s.stop();
        assertEquals(OutputMixer.STOPPED, s.state());
        assertTrue(m.active());
        renderAll(m, 2, 500, 250);
        assertTrue(s.drained());
        assertTrue(!m.active());
        assertEquals(0, s.underruns());
        assertEquals(600, s.takenAt(m.rendered()));
    }

    @Test
    public void flushDropsWhatIsHeldAndCountsFromZero() {
        OutputMixer m = new OutputMixer(48000, 2);
        OutputMixer.Stream s = m.open(48000, 2, 5000);
        s.write(ramp(2000, 2, 0), 0, 2000);
        s.play();
        renderAll(m, 2, 500, 250);
        s.pause();
        s.flush();
        assertEquals(0, s.written());
        assertEquals(0, s.takenAt(m.rendered()));
        float[] fresh = ramp(1000, 2, 9);
        s.write(fresh, 0, 1000);
        s.play();
        float[] out = renderAll(m, 2, 1000, 250);
        assertArrayEquals(fresh, out, 0f);
    }

    @Test
    public void aFlushWhilePlayingIsIgnoredAsByATrack() {
        OutputMixer m = new OutputMixer(48000, 2);
        OutputMixer.Stream s = m.open(48000, 2, 5000);
        s.write(ramp(1000, 2, 0), 0, 1000);
        s.play();
        s.flush();
        assertEquals(1000, s.written());
    }

    @Test
    public void anotherRateIsResampledAndItsClockScaled() {
        OutputMixer m = new OutputMixer(48000, 2);
        OutputMixer.Stream s = m.open(44100, 2, 44100);
        float[] tone = new float[44100 * 2];
        for (int f = 0; f < 44100; f++) tone[2 * f] = tone[2 * f + 1] = (float) Math.sin(2 * Math.PI * 1000 * f / 44100.0);
        assertEquals(44100, s.write(tone, 0, 44100));
        s.stop();
        s.play();
        float[] out = renderAll(m, 2, 48000, 480);
        assertTrue(s.drained() || s.takenAt(m.rendered()) == 44100);
        assertEquals(44100, s.takenAt(48000));
        assertEquals(22050, s.takenAt(24000));
        // still a 1 kHz tone at the output rate, compared in the middle past the filter edges
        double err = 0;
        for (int f = 1000; f < 47000; f++) err = Math.max(err, Math.abs(out[2 * f] - Math.sin(2 * Math.PI * 1000 * f / 48000.0)));
        assertTrue("error " + err, err < 1e-3);
    }

    @Test
    public void monoIsSpreadToStereo() {
        OutputMixer m = new OutputMixer(48000, 2);
        OutputMixer.Stream s = m.open(48000, 1, 1000);
        float[] mono = ramp(500, 1, 5);
        s.write(mono, 0, 500);
        s.play();
        float[] out = renderAll(m, 2, 500, 250);
        for (int f = 0; f < 500; f++) {
            assertEquals(mono[f], out[2 * f], 0.0);
            assertEquals(mono[f], out[2 * f + 1], 0.0);
        }
    }

    @Test
    public void streamsAddUpAndAGainChangeRampsOverABlock() {
        OutputMixer m = new OutputMixer(48000, 1);
        OutputMixer.Stream a = m.open(48000, 1, 1000), b = m.open(48000, 1, 1000);
        float[] ones = new float[1000];
        Arrays.fill(ones, 0.25f);
        a.write(ones, 0, 1000);
        b.write(ones, 0, 1000);
        a.play();
        b.play();
        float[] out = renderAll(m, 1, 100, 100);
        assertEquals(0.5f, out[50], 0.0);
        a.setGain(0f);
        out = renderAll(m, 1, 100, 100);
        assertTrue(out[0] > 0.49f && out[0] < 0.5f);
        assertEquals(0.25f, out[99], 1e-7);
        out = renderAll(m, 1, 100, 100);
        assertEquals(0.25f, out[0], 0.0);
    }

    @Test
    public void aReleasedStreamLeavesTheMix() {
        OutputMixer m = new OutputMixer(48000, 2);
        OutputMixer.Stream s = m.open(48000, 2, 1000);
        s.write(ramp(1000, 2, 0), 0, 1000);
        s.play();
        s.release();
        assertTrue(!m.active());
        float[] out = renderAll(m, 2, 100, 100);
        for (float v : out) assertEquals(0f, v, 0.0);
        assertEquals(0, s.write(ramp(10, 2, 0), 0, 10));
    }

    // skip carries a stream on, another writer continues where the player left it and the player starts over on a new stream
    // heard as a song without a seam
    @Test
    public void aStreamCarriedOnByAnotherWriterPlaysWithoutASeam() {
        OutputMixer m = new OutputMixer(48000, 2);
        float[] song = ramp(6000, 2, 5);
        OutputMixer.Stream s = m.open(48000, 2, 2000);
        s.setGain(0.5f);
        s.write(song, 0, 2000);
        m.render(new float[100 * 2], 100); // the gain settles while paused
        s.play();
        float[] head = renderAll(m, 2, 1500, 500);
        long cut = s.written();
        OutputMixer.Stream player = m.open(48000, 2, 2000);
        player.setGain(s.gain());
        assertEquals(0.5f, player.gain(), 0.0);
        assertEquals(1500, s.write(song, (int) cut, 2500));
        float[] tail = renderAll(m, 2, 2000, 500);
        for (int i = 0; i < head.length; i++) assertEquals(song[i] * 0.5f, head[i], 0.0);
        for (int i = 0; i < tail.length; i++) assertEquals(song[head.length + i] * 0.5f, tail[i], 0.0);
        assertEquals(0, player.written());
    }

    // two songs loud at once are held at full scale or as loud as one alone, one alone isnt touched
    @Test
    public void overlappingSongsAreHeldAtFullScale() {
        overlap(0.9, 1.0);
        overlap(1.2, 1.2);
    }

    private static void overlap(double level, double most) {
        int rate = 48000, block = 480, blocks = 100;
        OutputMixer mixer = new OutputMixer(rate, 2);
        OutputMixer.Stream a = mixer.open(rate, 2, rate), b = mixer.open(rate, 2, rate);
        float[] song = new float[2 * block * blocks];
        for (int f = 0; f < block * blocks; f++) {
            song[2 * f] = song[2 * f + 1] = (float) (level * Math.sin(2 * Math.PI * 100 * f / rate));
        }
        a.write(song, 0, block * blocks);
        a.play();
        float[] out = new float[2 * block];
        float alone = 0f, both = 0f, jump = 0f, last = 0f;
        for (int k = 0; k < blocks; k++) {
            if (k == 20) {
                b.write(song, block * 20, block * 40);
                b.play();
            }
            mixer.render(out, block);
            for (int i = 0; i < out.length; i += 2) {
                if (k < 20) assertEquals("a song alone is changed", song[2 * block * k + i], out[i], 0f);
                else if (k < 60) both = Math.max(both, Math.abs(out[i]));
                if (k > 20 && k < 60) jump = Math.max(jump, Math.abs(out[i] - last));
                if (k > 97) alone = Math.max(alone, Math.abs(out[i]));
                last = out[i];
            }
        }
        assertTrue("peak " + both + " of songs at " + level, both <= most + 0.00001 && both > most - 0.01);
        assertTrue("a click of " + jump, jump < 0.05f);
        assertTrue("it lets go of the song that goes on alone: " + alone, alone > level - 0.1);
    }
}
