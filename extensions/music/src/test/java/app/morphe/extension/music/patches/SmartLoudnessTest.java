/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.media.AudioTrack;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;

import org.junit.BeforeClass;
import org.junit.Test;

public class SmartLoudnessTest {
    private static final float EPSILON = 0.0001f;

    @BeforeClass
    public static void bootstrapSettings() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void neverAddsTheOriginalGainAgain() {
        assertEquals(0.0f, SmartLoudnessPatch.compensationDb(-14, -10.0f, -4.0f, 2), 0.0f);
        assertEquals(-2.0f, SmartLoudnessPatch.compensationDb(-16, -10.0f, -4.0f, 2), 0.0f);
        assertEquals(0.0f, SmartLoudnessPatch.compensationDb(-7, -10.0f, -4.0f, 2), 0.0f);
    }

    @Test
    public void capsBoostAndPassesThroughUnknownMetadata() {
        assertEquals(1.0f, SmartLoudnessPatch.compensationDb(-14, -15.0f, 0.0f, 2), 0.0f);
        assertEquals(3.0f, SmartLoudnessPatch.compensationDb(-7, -24.0f, 0.0f, 2), 0.0f);
        assertEquals(0.0f, SmartLoudnessPatch.compensationDb(-7, -24.0f, 0.0f, 1), 0.0f);
        assertEquals(0.0f, SmartLoudnessPatch.compensationDb(-7, Float.NaN, 0.0f, 2), 0.0f);
        assertEquals(0.0f, SmartLoudnessPatch.compensationDb(-7, -20.0f, null, 2), 0.0f);
    }

    @Test
    public void songBoostRaisesTheAmplitudeByThePercentage() {
        assertEquals(0.0f, SmartLoudnessPatch.songBoostDb(0), 0.0f);
        assertEquals(158, Math.round(100 * SmartLoudnessPatch.songBoostDb(20)));
        assertEquals(602, Math.round(100 * SmartLoudnessPatch.songBoostDb(100)));
        assertEquals(scale(SmartLoudnessPatch.songBoostDb(50)), 1.5, EPSILON);
        assertEquals(scale(SmartLoudnessPatch.songBoostDb(100)), 2.0, EPSILON);
    }

    @Test
    public void gainRampUsesBoundedStepsInBothDirections() {
        assertEquals(25, SmartLoudnessPatch.nextGainMb(0, 602));
        assertEquals(602, SmartLoudnessPatch.nextGainMb(600, 602));
        assertEquals(577, SmartLoudnessPatch.nextGainMb(602, 0));
        assertEquals(0, SmartLoudnessPatch.nextGainMb(2, 0));
    }

    @Test
    public void crossfadePlaysASongAtTheVolumeItsTrackHad() {
        assertEquals(0.5f, SmartLoudnessPatch.volumeScale(0.4f, 0.8f), EPSILON);
        assertEquals(1.0f, SmartLoudnessPatch.volumeScale(0.8f, 0.8f), EPSILON);
        // muted or no volume yet, nothing to tell it from
        assertEquals(1.0f, SmartLoudnessPatch.volumeScale(0.0f, 0.0f), EPSILON);
        assertEquals(1.0f, SmartLoudnessPatch.volumeScale(Float.NaN, 0.8f), EPSILON);
    }

    @Test
    public void clampsSavedSongBoost() {
        try {
            Settings.SMART_LOUDNESS_SONG_BOOST.save(-5);
            assertEquals(0, SmartLoudnessPatch.songBoostPercent());
            Settings.SMART_LOUDNESS_SONG_BOOST.save(150);
            assertEquals(100, SmartLoudnessPatch.songBoostPercent());
        } finally {
            Settings.SMART_LOUDNESS_SONG_BOOST.save(0);
        }
    }

    @Test
    public void clampsTargetsSavedWithOlderVersions() {
        try {
            Settings.SMART_LOUDNESS_TARGET.save(-24);
            assertEquals(-19, SmartLoudnessPatch.target());
            Settings.SMART_LOUDNESS_TARGET.save(-13);
            assertEquals(-13, SmartLoudnessPatch.target());
            Settings.SMART_LOUDNESS_TARGET.save(0);
            assertEquals(-7, SmartLoudnessPatch.target());
        } finally {
            Settings.SMART_LOUDNESS_TARGET.save(-14);
        }
    }

    @Test
    public void highGainRequiresConsentAndManualMode() {
        try {
            Settings.SMART_LOUDNESS_MAX_GAIN.save(6);
            assertEquals(6, SmartLoudnessPatch.maximumGainDb());
            assertEquals(3.0f, SmartLoudnessPatch.compensationDb(-7, -24.0f, 0.0f, 2), 0.0f);
            Settings.SMART_LOUDNESS_CONFIRMED_GAIN.save(6);
            assertEquals(6.0f, SmartLoudnessPatch.compensationDb(-7, -24.0f, 0.0f, 2), 0.0f);
            assertEquals(4.0f, SmartLoudnessPatch.compensationDb(-14, -18.0f, 0.0f, 2), 0.0f);
            Settings.SMART_LOUDNESS_AUTO_LIMIT.save(true);
            assertEquals(2.0f, SmartLoudnessPatch.compensationDb(-7, -24.0f, 0.0f, 2), 0.0f);
            assertEquals(1.0f, SmartLoudnessPatch.compensationDb(-14, -15.0f, 0.0f, 2), 0.0f);
            Settings.SMART_LOUDNESS_AUTO_LIMIT.save(false);
            Settings.SMART_LOUDNESS_MAX_GAIN.save(9);
            assertEquals(6.0f, SmartLoudnessPatch.compensationDb(-7, -24.0f, 0.0f, 2), 0.0f);
            Settings.SMART_LOUDNESS_CONFIRMED_GAIN.save(9);
            assertEquals(9.0f, SmartLoudnessPatch.compensationDb(-7, -24.0f, 0.0f, 2), 0.0f);
            assertEquals(-2.0f, SmartLoudnessPatch.compensationDb(-16, -10.0f, -4.0f, 2), 0.0f);
        } finally {
            Settings.SMART_LOUDNESS_AUTO_LIMIT.save(false);
            Settings.SMART_LOUDNESS_CONFIRMED_GAIN.save(3);
            Settings.SMART_LOUDNESS_MAX_GAIN.save(3);
        }
    }

    @Test
    public void overlappingPlayersKeepTheirOwnGainAndNativeFade() {
        var outgoing = new TestTrack(1);
        var incoming = new TestTrack(2);
        Object outgoingSink = new Object();
        Object incomingSink = new Object();
        try {
            Settings.SMART_LOUDNESS_TARGET.save(-14);
            Settings.SMART_LOUDNESS.save(true);
            Settings.CROSSFADE_ENABLED.save(true);
            SmartLoudnessPatch.onNormalization(player(outgoingSink), -10.0f, -1.0f, 2);
            SmartLoudnessPatch.onNormalization(player(incomingSink), -12.0f, 0.0f, 2);
            assertTrue(SmartLoudnessPatch.setVolume(outgoingSink, outgoing, 0.8f));
            assertTrue(SmartLoudnessPatch.setVolume(incomingSink, incoming, 0.0f));

            assertEquals(0.8 * scale(-3), outgoing.volume, EPSILON);
            assertEquals(0.0f, incoming.volume, EPSILON);
            SmartLoudnessPatch.setVolume(outgoingSink, outgoing, 0.4f);
            SmartLoudnessPatch.setVolume(incomingSink, incoming, 0.6f);
            assertEquals(0.4 * scale(-3), outgoing.volume, EPSILON);
            assertEquals(0.6 * scale(-2), incoming.volume, EPSILON);

            SmartLoudnessPatch.stopAudioTrack(outgoing);
            assertEquals(0.4f, outgoing.volume, EPSILON);
            assertEquals(0.6 * scale(-2), incoming.volume, EPSILON);
            SmartLoudnessPatch.startAudioTrack(outgoing);
            assertEquals(0.4 * scale(-3), outgoing.volume, EPSILON);
            SmartLoudnessPatch.releaseAudioTrack(outgoing);
            assertTrue(outgoing.released);
            Settings.SMART_LOUDNESS_TARGET.save(-16);
            assertEquals(0.6 * scale(-4), incoming.volume, EPSILON);
            Settings.DISABLE_LOUDNESS_NORMALIZATION.save(true);
            assertEquals(0.6f, incoming.volume, EPSILON);
        } finally {
            if (!outgoing.released) SmartLoudnessPatch.releaseAudioTrack(outgoing);
            SmartLoudnessPatch.releaseAudioTrack(incoming);
            Settings.CROSSFADE_ENABLED.save(false);
            Settings.DISABLE_LOUDNESS_NORMALIZATION.save(false);
            Settings.SMART_LOUDNESS.save(false);
            Settings.SMART_LOUDNESS_TARGET.save(-14);
        }
    }

    @Test
    public void missingFormatOnTheSameSinkRestoresTheNativeVolume() {
        var track = new TestTrack(3);
        Object sink = new Object();
        try {
            Settings.SMART_LOUDNESS.save(true);
            SmartLoudnessPatch.onNormalization(player(sink), -9.0f, 0.0f, 2);
            SmartLoudnessPatch.setVolume(sink, track, 0.5f);
            assertEquals(0.5 * scale(-5), track.volume, EPSILON);

            SmartLoudnessPatch.onNormalization(player(sink), null, null, 1);
            assertEquals(0.5f, track.volume, EPSILON);
        } finally {
            SmartLoudnessPatch.releaseAudioTrack(track);
            Settings.SMART_LOUDNESS.save(false);
        }
    }

    @Test
    public void limitsOverlappingFullScaleSignalsWithoutChangingTheirRatio() {
        var outgoing = new TestTrack(4);
        var incoming = new TestTrack(5);
        Object outgoingSink = new Object();
        Object incomingSink = new Object();
        try {
            Settings.SMART_LOUDNESS.save(true);
            Settings.CROSSFADE_ENABLED.save(true);
            SmartLoudnessPatch.setVolume(outgoingSink, outgoing, 0.9f);
            SmartLoudnessPatch.setVolume(incomingSink, incoming, 0.6f);
            assertEquals(0.9f, outgoing.volume, EPSILON);
            assertEquals(0.6f, incoming.volume, EPSILON);

            // A prepared player has a volume but is silent until play().
            SmartLoudnessPatch.startAudioTrack(outgoing);
            incoming.beforePlay = () -> {
                assertEquals(0.6 * scale(-1), outgoing.volume, EPSILON);
                assertEquals(0.4 * scale(-1), incoming.volume, EPSILON);
            };
            SmartLoudnessPatch.startAudioTrack(incoming);
            assertEquals(0.6 * scale(-1), outgoing.volume, EPSILON);
            assertEquals(0.4 * scale(-1), incoming.volume, EPSILON);

            SmartLoudnessPatch.setVolume(outgoingSink, outgoing, 0.4f);
            assertEquals(0.4 * scale(-1), outgoing.volume, EPSILON);
            assertEquals(0.6 * scale(-1), incoming.volume, EPSILON);
            SmartLoudnessPatch.setVolume(incomingSink, incoming, 0.8f);
            assertEquals(scale(-1) / 3, outgoing.volume, EPSILON);
            assertEquals(2 * scale(-1) / 3, incoming.volume, EPSILON);

            SmartLoudnessPatch.stopAudioTrack(outgoing);
            assertEquals(0.8f, incoming.volume, EPSILON);
            SmartLoudnessPatch.startAudioTrack(outgoing);
            assertEquals(2 * scale(-1) / 3, incoming.volume, EPSILON);
            Settings.CROSSFADE_ENABLED.save(false);
            assertEquals(0.4f, outgoing.volume, EPSILON);
            assertEquals(0.8f, incoming.volume, EPSILON);
            Settings.CROSSFADE_ENABLED.save(true);
            assertEquals(2 * scale(-1) / 3, incoming.volume, EPSILON);
            Settings.DISABLE_LOUDNESS_NORMALIZATION.save(true);
            assertEquals(0.4f, outgoing.volume, EPSILON);
            assertEquals(0.8f, incoming.volume, EPSILON);
        } finally {
            SmartLoudnessPatch.releaseAudioTrack(outgoing);
            SmartLoudnessPatch.releaseAudioTrack(incoming);
            Settings.CROSSFADE_ENABLED.save(false);
            Settings.DISABLE_LOUDNESS_NORMALIZATION.save(false);
            Settings.SMART_LOUDNESS.save(false);
        }
    }

    @Test
    public void songBoostOffsetsTheTargetReduction() {
        var track = new TestTrack(8);
        Object sink = new Object();
        try {
            Settings.SMART_LOUDNESS.save(true);
            Settings.SMART_LOUDNESS_SONG_BOOST.save(26);
            SmartLoudnessPatch.onNormalization(player(sink), -9.0f, 0.0f, 2);
            assertTrue(SmartLoudnessPatch.setVolume(sink, track, 0.5f));
            assertEquals(0.5 * scale(-5) * 1.26, track.volume, EPSILON);

            Settings.SMART_LOUDNESS_SONG_BOOST.save(0);
            assertEquals(0.5 * scale(-5), track.volume, EPSILON);
        } finally {
            SmartLoudnessPatch.releaseAudioTrack(track);
            Settings.SMART_LOUDNESS_SONG_BOOST.save(0);
            Settings.SMART_LOUDNESS.save(false);
        }
    }

    @Test
    public void rendererAndAudioTrackShareNormalizationThroughSinkDelegates() {
        var track = new TestTrack(6);
        Object sink = new Object();
        SmartLoudnessPatch.SinkDelegate delegate = () -> sink;
        SmartLoudnessPatch.SinkDelegate outer = () -> delegate;
        try {
            Settings.SMART_LOUDNESS.save(true);
            SmartLoudnessPatch.onNormalization(player(outer), -9.0f, 0.0f, 2);
            assertTrue(SmartLoudnessPatch.setVolume(sink, track, 0.5f));
            assertEquals(0.5 * scale(-5), track.volume, EPSILON);
        } finally {
            SmartLoudnessPatch.releaseAudioTrack(track);
            Settings.SMART_LOUDNESS.save(false);
        }
    }

    @Test
    public void enablingCastingWithoutAnActiveSpeakerKeepsLocalNormalization() {
        var track = new TestTrack(7);
        Object sink = new Object();
        try {
            Settings.CASTING.save(true);
            Settings.SMART_LOUDNESS.save(true);
            SmartLoudnessPatch.onNormalization(player(sink), -9.0f, 0.0f, 2);
            assertTrue(SmartLoudnessPatch.setVolume(sink, track, 0.5f));
            assertEquals(0.5 * scale(-5), track.volume, EPSILON);
        } finally {
            SmartLoudnessPatch.releaseAudioTrack(track);
            Settings.CASTING.save(false);
            Settings.SMART_LOUDNESS.save(false);
        }
    }

    @Test
    public void fullBoostUsesOneSharedPeakBudget() {
        final float boosted = (float) (scale(6) / Math.sqrt(2.0));
        final float sum = 2 * boosted;
        final float multiplier = SmartLoudnessPatch.crossfadeScale(sum, boosted);
        assertEquals(scale(-1), sum * multiplier, EPSILON);
        assertEquals(1.0f, SmartLoudnessPatch.crossfadeScale(boosted, boosted), EPSILON);
    }

    @Test
    public void unboostedEqualPowerFadeIntroducesAndReleasesHeadroomGradually() {
        float previous = 1.0f;
        for (int step = 0; step <= 100; step++) {
            final double angle = Math.PI * step / 200.0;
            final float outgoing = (float) Math.cos(angle);
            final float incoming = step == 100 ? 1.0f : (float) Math.sin(angle);
            final float sum = outgoing + incoming;
            final float multiplier = SmartLoudnessPatch.crossfadeScale(sum, Math.max(outgoing, incoming));
            final float peak = sum * multiplier;
            assertTrue(peak <= 1.0f + EPSILON);
            assertTrue(Math.abs(peak - previous) < 0.01f);
            previous = peak;
        }
        assertEquals(1.0f, previous, EPSILON);
    }

    private static SmartLoudnessPatch.PlayerAccess player(Object sink) {
        return () -> new Object[]{(SmartLoudnessPatch.RendererAccess) () -> sink};
    }

    private static double scale(double db) {
        return Math.pow(10.0, db / 20.0);
    }

    private static final class TestTrack extends AudioTrack {
        final int sessionId;
        float volume;
        boolean released;
        int playState = PLAYSTATE_STOPPED;
        Runnable beforePlay = () -> {};

        @SuppressWarnings("deprecation")
        TestTrack(int sessionId) {
            super(3, 48000, 12, 2, 2048, 1);
            this.sessionId = sessionId;
        }

        @Override
        public int getAudioSessionId() {
            return sessionId;
        }

        @Override
        public int setVolume(float volume) {
            this.volume = volume;
            return SUCCESS;
        }

        @Override
        public int getPlayState() {
            return playState;
        }

        @Override
        public void play() {
            beforePlay.run();
            playState = PLAYSTATE_PLAYING;
        }

        @Override
        public void stop() {
            playState = PLAYSTATE_STOPPED;
        }

        @Override
        public void release() {
            released = true;
        }
    }
}
