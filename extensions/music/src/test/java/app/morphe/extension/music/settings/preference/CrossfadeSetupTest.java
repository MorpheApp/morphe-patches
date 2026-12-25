/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.music.patches.CrossfadePatch.CrossfadeAvailability;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.shared.spoof.MicroGStreamSpoofingPatch.MicroGStreamSpoofing;

/**
 * Turning crossfade on sets up the streaming it needs, instead of leaving the switch greyed out.
 */
public class CrossfadeSetupTest {

    @BeforeClass
    public static void bootstrapSettings() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void setupTurnsOnSpoofingWithTvSimply() {
        // As with MicroG spoofing: spoofing off, on a client with SABR.
        Settings.SPOOF_VIDEO_STREAMS.save(false);
        Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.save(ClientType.TV_SABR);

        CrossfadeEnabledPreference.applyCrossfadeStreaming();

        assertTrue(Settings.SPOOF_VIDEO_STREAMS.get());
        assertEquals(ClientType.TV_SIMPLY, Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.get());
    }

    @Test
    public void setupTurnsOffMicroGStreamSpoofing() {
        Settings.MICROG_STREAM_SPOOFING.save(MicroGStreamSpoofing.API);
        Settings.SPOOF_VIDEO_STREAMS.save(false);

        CrossfadeEnabledPreference.applyCrossfadeStreaming();

        assertEquals(MicroGStreamSpoofing.DISABLED, Settings.MICROG_STREAM_SPOOFING.get());
        assertTrue(Settings.SPOOF_VIDEO_STREAMS.isAvailable());
        assertTrue(Settings.SPOOF_VIDEO_STREAMS.get());
    }

    @Test
    public void setupClientStreamsWithoutSabr() {
        // Crossfade cannot play two songs at once with SABR.
        assertFalse(CrossfadeEnabledPreference.CROSSFADE_CLIENT.requireSABR);
    }

    @Test
    public void setupChangesOnlySettingsThatRestartTheApp() {
        // The app restarts once when the settings close, which applies both.
        assertTrue(Settings.SPOOF_VIDEO_STREAMS.rebootApp);
        assertTrue(Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.rebootApp);
        assertTrue(Settings.CROSSFADE_ENABLED.rebootApp);
    }

    private static boolean canCrossfade(String client, boolean signedInToAndroidVr) {
        return CrossfadeAvailability.clientCanCrossfade(ClientType.valueOf(client), signedInToAndroidVr);
    }

    @Test
    public void clientsWithSabrNeverCrossfade() {
        for (String client : new String[]{"ANDROID_MUSIC_REEL", "ANDROID_VR_SABR", "ANDROID_VR_EXPERIMENTAL",
                "MWEB", "TV_SABR"}) {
            assertFalse(client, canCrossfade(client, false));
            assertFalse(client + " signed in to Android VR", canCrossfade(client, true));
        }
    }

    @Test
    public void androidVrDowngradedCrossfadesOnlyWhenSignedInToAndroidVr() {
        // Without the sign in it is skipped, and TV, with SABR, streams instead.
        assertFalse(canCrossfade("ANDROID_VR_DASH", false));
        assertTrue(canCrossfade("ANDROID_VR_DASH", true));
    }

    @Test
    public void clientsWithoutSabrOrAndroidVrSignInCrossfade() {
        for (String client : new String[]{"ANDROID_MUSIC_NO_SDK", "TV_SIMPLY", "VISIONOS_1_02"}) {
            assertTrue(client, canCrossfade(client, false));
        }
    }

    @Test
    public void crossfadeSwitchIsNeverGreyedOut() {
        Settings.SPOOF_VIDEO_STREAMS.save(false);

        assertTrue(Settings.CROSSFADE_ENABLED.isAvailable());
    }
}
