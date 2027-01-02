/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.output;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** the output loop against a phone that takes 40 ms at a time and starts once its buffer is full */
public class RenderPacerTest {
    private static final int BLOCK = 480, BUFFER = 7200, CHUNK = 1920, SPARE = 3840, LONGEST = 150;

    private interface Writer {
        long writtenBy(int ms);
    }

    /** silent frames mixed into each stream, and times it ran dry */
    private static final class Result {
        final int[] silent;
        int dry;

        Result(int streams) {
            silent = new int[streams];
        }
    }

    private static Result play(boolean paced, int ms, Writer... writers) {
        OutputMixer m = new OutputMixer(48000, 2);
        RenderPacer pacer = new RenderPacer(SPARE, LONGEST);
        OutputMixer.Stream[] streams = new OutputMixer.Stream[writers.length];
        long[] written = new long[writers.length];
        for (int i = 0; i < streams.length; i++) {
            streams[i] = m.open(48000, 2, 24000);
            streams[i].play();
        }
        Result r = new Result(writers.length);
        float[] out = new float[BLOCK * 2];
        long played = 0;
        boolean begun = false;
        for (int now = 0; now < ms; now++) {
            for (int i = 0; i < streams.length; i++) {
                int n = (int) (writers[i].writtenBy(now) - written[i]);
                if (n > 0) written[i] += streams[i].write(new float[n * 2], 0, n);
            }
            if (begun && now % 40 == 0) {
                if (m.rendered() - played < CHUNK) r.dry++;
                played = Math.min(m.rendered(), played + CHUNK);
            }
            while (m.rendered() - played + BLOCK <= BUFFER) {
                if (paced && pacer.waits(m.shortOf(BLOCK), played > 0, m.rendered() - played, now)) break;
                long[] before = new long[streams.length];
                for (int i = 0; i < streams.length; i++) before[i] = streams[i].takenAt(m.rendered());
                m.render(out, BLOCK);
                for (int i = 0; i < streams.length; i++) {
                    r.silent[i] += BLOCK - (int) (streams[i].takenAt(m.rendered()) - before[i]);
                }
            }
            if (m.rendered() - played >= BUFFER - BLOCK) begun = true;
        }
        return r;
    }

    // one buffer at once, then late, then faster than it plays, like a decoder starting
    private static long starting(int ms) {
        return ms < 60 ? 960 : 960 + (ms - 60) * 200L;
    }

    // well ahead but nothing between 500 and 560 ms, when it had just run out
    private static long late(int ms) {
        long full = (ms + 150) * 48L + BLOCK;
        return ms < 500 ? full : ms < 560 ? (500 + 150) * 48L : (ms + 400) * 48L;
    }

    @Test
    public void aSongThatStartsSlowlyHasNoSilenceInIt() {
        assertTrue("the fault", play(false, 1000, RenderPacerTest::starting).silent[0] > 0);
        Result r = play(true, 1000, RenderPacerTest::starting);
        assertEquals(0, r.silent[0]);
        assertEquals(0, r.dry);
    }

    @Test
    public void aWriterAMomentLateIsCoveredByTheBuffer() {
        assertTrue("the fault", play(false, 1500, RenderPacerTest::late).silent[0] > 0);
        Result r = play(true, 1500, RenderPacerTest::late);
        assertEquals(0, r.silent[0]);
        assertEquals(0, r.dry);
    }

    @Test
    public void aStreamThatStaysEmptyDoesNotHoldAnotherUp() {
        Writer steady = ms -> (ms + 400) * 48L;
        Result r = play(true, 2000, steady, ms -> 0);
        assertEquals(0, r.dry);
        assertEquals(0, r.silent[0]);
    }

    @Test
    public void itWaitsOnlyWhileTheRestOfTheBufferCovers() {
        RenderPacer p = new RenderPacer(SPARE, LONGEST);
        assertFalse(p.waits(false, true, BUFFER, 0));
        assertTrue(p.waits(true, true, SPARE + 1, 10));
        assertFalse(p.waits(true, true, SPARE, 20));
        assertTrue("nothing plays yet, nothing runs dry", p.waits(true, false, 0, 30));
        assertFalse(p.waits(true, false, 0, 10 + LONGEST));
        assertFalse("the same shortage", p.waits(true, true, BUFFER, 11 + LONGEST));
        assertFalse(p.waits(false, true, BUFFER, 300));
        assertTrue("a new one", p.waits(true, true, BUFFER, 310));
    }
}
