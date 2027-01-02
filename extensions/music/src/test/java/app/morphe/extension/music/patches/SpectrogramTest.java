/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.media.AudioFormat;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.SpectrogramTrack.Column;

public class SpectrogramTest {

    private static final int SAMPLE_RATE = 48000;
    private static final int WINDOW_SIZE = 2048;
    private static final double TIME_TOLERANCE = 1e-9;

    /** Track that is heard up to a time the test sets. */
    private static final class FakeTrack extends SpectrogramTrack {
        boolean playing;
        boolean released;
        double heard;

        FakeTrack() {
            super(null, SAMPLE_RATE);
        }

        void addColumns(double... times) {
            for (double time : times) columns.add(new Column(time, 1, new byte[1]));
        }

        @Override
        boolean isPlaying() {
            return playing;
        }

        @Override
        boolean isReleased() {
            return released;
        }

        @Override
        double getHeardTime() {
            return playing ? heard : -1;
        }
    }

    private final SpectrogramTimeline timeline = new SpectrogramTimeline(30);
    private final List<SpectrogramTrack> tracks = new ArrayList<>();

    private FakeTrack playNewTrack() {
        FakeTrack track = new FakeTrack();
        track.playing = true;
        tracks.add(track);
        return track;
    }

    private static int loudestBin(byte[] levels) {
        int loudest = 0;
        for (int i = 1; i < levels.length; i++) {
            if ((levels[i] & 0xFF) > (levels[loudest] & 0xFF)) loudest = i;
        }
        return loudest;
    }

    @Test
    public void toneHasItsPitchAndLoudness() {
        SpectrogramAnalyzer analyzer = new SpectrogramAnalyzer(WINDOW_SIZE);
        final int bin = 100;
        final int oldest = 300;
        float[] samples = new float[WINDOW_SIZE];
        for (int i = 0; i < WINDOW_SIZE; i++) {
            samples[(oldest + i) % WINDOW_SIZE] = 0.5f * (float) Math.sin(2 * Math.PI * bin * i / WINDOW_SIZE);
        }

        byte[] levels = analyzer.analyze(samples, oldest);

        assertEquals(bin, loudestBin(levels));
        assertEquals(-6, SpectrogramAnalyzer.toDb(levels[bin] & 0xFF), 0.5);
        // A wrong start of the ring buffer or a wrong transform spreads the tone.
        assertTrue(SpectrogramAnalyzer.toDb(levels[bin + 20] & 0xFF) < -90);
        assertTrue(SpectrogramAnalyzer.toDb(levels[bin - 20] & 0xFF) < -90);
    }

    @Test
    public void columnTimeIsWhenTheSoundIsHeard() {
        FakeTrack track = new FakeTrack();
        // Written before the page was opened.
        final int hiddenFrames = 1000;
        track.onAudioWritten(ByteBuffer.allocate(hiddenFrames * 4), AudioFormat.ENCODING_PCM_16BIT, 2, 0);

        final int frames = 4 * WINDOW_SIZE;
        final int clickFrame = 2 * WINDOW_SIZE;
        ByteBuffer audio = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN);
        audio.putShort(clickFrame * 4, Short.MAX_VALUE);
        audio.putShort(clickFrame * 4 + 2, Short.MAX_VALUE);
        // In two writes, since the app does not write whole windows.
        final int split = 777 * 4;
        audio.limit(split);
        track.onAudioWritten(audio, AudioFormat.ENCODING_PCM_16BIT, 2, WINDOW_SIZE);
        audio.position(split);
        audio.limit(audio.capacity());
        track.onAudioWritten(audio, AudioFormat.ENCODING_PCM_16BIT, 2, WINDOW_SIZE);

        Column loudest = track.columns.peek();
        for (Column column : track.columns) {
            if ((column.levels()[10] & 0xFF) > (loudest.levels()[10] & 0xFF)) loudest = column;
        }
        final double hop = 256.0 / SAMPLE_RATE;
        assertEquals((double) (hiddenFrames + clickFrame) / SAMPLE_RATE, loudest.time(), hop);
    }

    @Test
    public void pauseHoldsThePicture() {
        FakeTrack track = playNewTrack();
        track.heard = 100;
        timeline.update(tracks);
        final double start = timeline.getNow();

        track.heard = 102;
        timeline.update(tracks);
        assertEquals(start + 2, timeline.getNow(), TIME_TOLERANCE);

        track.playing = false;
        timeline.update(tracks);
        assertEquals(start + 2, timeline.getNow(), TIME_TOLERANCE);

        // The position is a little behind right after playback resumes.
        track.playing = true;
        track.heard = 101.9;
        timeline.update(tracks);
        assertEquals(start + 2, timeline.getNow(), TIME_TOLERANCE);
        track.heard = 103;
        timeline.update(tracks);
        assertEquals(start + 3, timeline.getNow(), TIME_TOLERANCE);
    }

    @Test
    public void seekReplacesAudioThatWasNotHeard() {
        FakeTrack beforeSeek = playNewTrack();
        timeline.update(tracks);
        beforeSeek.addColumns(0, 1, 2, 3);
        beforeSeek.heard = 2.5;
        timeline.update(tracks);
        assertEquals(3, timeline.getEnd(), TIME_TOLERANCE);

        beforeSeek.playing = false;
        beforeSeek.released = true;
        FakeTrack afterSeek = playNewTrack();
        afterSeek.addColumns(0.25, 1.25);
        timeline.update(tracks);

        assertEquals(2.5, timeline.getNow(), TIME_TOLERANCE);
        assertEquals(2, timeline.getColumn(2.7).time(), TIME_TOLERANCE);
        assertEquals(2.75, timeline.getColumn(3).time(), TIME_TOLERANCE);
        assertEquals(3.75, timeline.getEnd(), TIME_TOLERANCE);
        assertNull(timeline.getColumn(-1));
    }

    @Test
    public void crossfadeShowsTheNextSongOnceItPlays() {
        FakeTrack current = playNewTrack();
        timeline.update(tracks);
        current.heard = 1;
        current.addColumns(0, 1);
        timeline.update(tracks);

        // The next song is written before it plays.
        FakeTrack next = new FakeTrack();
        next.addColumns(0.5);
        tracks.add(next);
        current.addColumns(1.5);
        current.heard = 1.5;
        timeline.update(tracks);
        assertEquals(1.5, timeline.getNow(), TIME_TOLERANCE);
        assertEquals(1.5, timeline.getEnd(), TIME_TOLERANCE);

        next.playing = true;
        current.addColumns(2);
        current.heard = 2;
        timeline.update(tracks);
        assertEquals(2, timeline.getEnd(), TIME_TOLERANCE);

        // The previous song still plays, and is not mixed in.
        current.addColumns(2.5, 3, 3.5);
        current.heard = 3.5;
        next.heard = 0.6;
        timeline.update(tracks);
        assertEquals(2.1, timeline.getNow(), TIME_TOLERANCE);
        assertEquals(2, timeline.getEnd(), TIME_TOLERANCE);
        assertTrue(current.columns.isEmpty());
    }

    @Test
    public void pinchKeepsThePitchBetweenTheFingers() {
        for (boolean musical : new boolean[]{true, false}) {
            SpectrogramRange range = new SpectrogramRange(500, 8000, 8, musical);
            final float height = 0.3f;
            final float hz = range.getHz(height);
            range.startPinch();
            range.zoomPitch(0.5f, height);
            assertEquals(hz, range.getHz(height), 0.5);
            assertTrue(range.getHz(0) > 500 && range.getHz(1) < 8000);
        }
    }

    @Test
    public void rangeStaysInsideThePitchesOfTheAudio() {
        for (boolean musical : new boolean[]{true, false}) {
            // Settings of a song with a higher sample rate.
            SpectrogramRange range = new SpectrogramRange(23000, 24000, 8, musical);
            range.setSampleRate(44100);
            assertEquals(22050, range.getHz(1), 0.5);
            assertTrue(range.getHz(0) < range.getHz(1));

            range.startPinch();
            range.zoomPitch(1000, 0.5f);
            assertEquals(20, range.getHz(0), 0.01);
            assertEquals(22050, range.getHz(1), 0.5);

            // All pitches of the next song are shown too.
            range.setSampleRate(48000);
            assertEquals(24000, range.getHz(1), 0.5);

            range.pan(-1);
            assertEquals(20, range.getHz(0), 0.01);
        }
    }
}
