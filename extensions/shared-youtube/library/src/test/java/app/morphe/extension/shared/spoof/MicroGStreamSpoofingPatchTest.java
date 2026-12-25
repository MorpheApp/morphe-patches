/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7017
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.spoof;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Arrays;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.spoof.MicroGStreamSpoofingPatch.MicroGStreamSpoofing;

public class MicroGStreamSpoofingPatchTest {

    private static final String TOKEN_ACTION = "app.morphe.android.gms.potokens.service.START";
    private static final String OTHER_ACTION = "app.morphe.android.gms.droidguard.service.START";

    @BeforeClass
    public static void bootstrapSettings() {
        TestEnvironment.bootstrap();
    }

    @Before
    public void useApi() {
        MicroGStreamSpoofingPatch.microGIncompatible = false;
        SharedYouTubeSettings.MICROG_STREAM_SPOOFING.save(MicroGStreamSpoofing.API);
    }

    @Test
    public void eachModeHasItsOwnService() {
        assertEquals("app.morphe.microg.api.potokens.service.START",
                MicroGStreamSpoofingPatch.getOverriddenServiceAction(TOKEN_ACTION));

        SharedYouTubeSettings.MICROG_STREAM_SPOOFING.save(MicroGStreamSpoofing.LOCAL);
        assertEquals("app.morphe.microg.local.potokens.service.START",
                MicroGStreamSpoofingPatch.getOverriddenServiceAction(TOKEN_ACTION));

        SharedYouTubeSettings.MICROG_STREAM_SPOOFING.save(MicroGStreamSpoofing.DISABLED);
        assertEquals(TOKEN_ACTION, MicroGStreamSpoofingPatch.getOverriddenServiceAction(TOKEN_ACTION));
    }

    @Test
    public void onlyTheTokenServiceIsChanged() {
        assertEquals(OTHER_ACTION, MicroGStreamSpoofingPatch.getOverriddenServiceAction(OTHER_ACTION));
        assertNull(MicroGStreamSpoofingPatch.getOverriddenServiceAction(null));
    }

    @Test
    public void onlyTheApiGetsTheStatement() {
        assertTrue(MicroGStreamSpoofingPatch.isApiUsed(TOKEN_ACTION));
        assertFalse(MicroGStreamSpoofingPatch.isApiUsed(OTHER_ACTION));
        assertFalse(MicroGStreamSpoofingPatch.isApiUsed(null));

        SharedYouTubeSettings.MICROG_STREAM_SPOOFING.save(MicroGStreamSpoofing.LOCAL);
        assertFalse(MicroGStreamSpoofingPatch.isApiUsed(TOKEN_ACTION));

        SharedYouTubeSettings.MICROG_STREAM_SPOOFING.save(MicroGStreamSpoofing.DISABLED);
        assertFalse(MicroGStreamSpoofingPatch.isApiUsed(TOKEN_ACTION));
    }

    @Test
    public void spoofVideoStreamsIsOnlyAvailableIfDisabled() {
        for (MicroGStreamSpoofing spoofing : MicroGStreamSpoofing.values()) {
            SharedYouTubeSettings.MICROG_STREAM_SPOOFING.save(spoofing);
            assertEquals(spoofing == MicroGStreamSpoofing.DISABLED,
                    SharedYouTubeSettings.SPOOF_VIDEO_STREAMS.isAvailable());
        }
    }

    @Test
    public void onlyRejectedTokensCount() {
        assertTrue(MicroGStreamSpoofingPatch.isTokenRejected("ump.spsrejectfailure"));

        assertFalse(MicroGStreamSpoofingPatch.isTokenRejected("net.unavailable"));
        assertFalse(MicroGStreamSpoofingPatch.isTokenRejected("ump.unknown"));
        assertFalse(MicroGStreamSpoofingPatch.isTokenRejected(null));
    }

    private static byte[] createToken(int content) {
        byte[] token = new byte[268];
        Arrays.fill(token, (byte) content);
        return token;
    }

    @Test
    public void statsForNerdsShowTheTokenAndIfItWorks() {
        MicroGStreamSpoofingPatch.onTokenReceived(null);
        assertEquals("API token none", MicroGStreamSpoofingPatch.getStatsForNerds());
        // Without a token the app uses a short placeholder.
        MicroGStreamSpoofingPatch.onTokenReceived(new byte[8]);
        assertEquals("API token none", MicroGStreamSpoofingPatch.getStatsForNerds());

        MicroGStreamSpoofingPatch.onTokenReceived(createToken(1));
        assertEquals("API token active", MicroGStreamSpoofingPatch.getStatsForNerds());

        SharedYouTubeSettings.MICROG_STREAM_SPOOFING.save(MicroGStreamSpoofing.LOCAL);
        assertEquals("Local token active", MicroGStreamSpoofingPatch.getStatsForNerds());

        SharedYouTubeSettings.MICROG_STREAM_SPOOFING.save(MicroGStreamSpoofing.DISABLED);
        assertNull(MicroGStreamSpoofingPatch.getStatsForNerds());
    }

    @Test
    public void statsForNerdsShowAnIncompatibleMicroG() {
        MicroGStreamSpoofingPatch.microGIncompatible = true;
        MicroGStreamSpoofingPatch.onTokenReceived(null);
        assertEquals("API token none: incompatible MicroG", MicroGStreamSpoofingPatch.getStatsForNerds());

        SharedYouTubeSettings.MICROG_STREAM_SPOOFING.save(MicroGStreamSpoofing.LOCAL);
        assertEquals("Local token none: incompatible MicroG", MicroGStreamSpoofingPatch.getStatsForNerds());

        MicroGStreamSpoofingPatch.onTokenReceived(createToken(1));
        assertEquals("Local token active", MicroGStreamSpoofingPatch.getStatsForNerds());
    }

    @Test
    public void statsForNerdsShowARejectedTokenUntilThereIsANewOne() {
        MicroGStreamSpoofingPatch.onTokenReceived(createToken(2));
        MicroGStreamSpoofingPatch.onTokenRejected();
        assertEquals("API token rejected", MicroGStreamSpoofingPatch.getStatsForNerds());

        MicroGStreamSpoofingPatch.onTokenReceived(createToken(2));
        assertEquals("API token rejected", MicroGStreamSpoofingPatch.getStatsForNerds());

        MicroGStreamSpoofingPatch.onTokenReceived(createToken(3));
        assertEquals("API token active", MicroGStreamSpoofingPatch.getStatsForNerds());
    }

    @Test
    public void statsForNerdsAreAvailableWithBothKindsOfSpoofing() {
        SharedYouTubeSettings.SPOOF_VIDEO_STREAMS.save(false);
        assertTrue(SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_STATS_FOR_NERDS.isAvailable());

        SharedYouTubeSettings.MICROG_STREAM_SPOOFING.save(MicroGStreamSpoofing.DISABLED);
        assertFalse(SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_STATS_FOR_NERDS.isAvailable());

        SharedYouTubeSettings.SPOOF_VIDEO_STREAMS.save(true);
        assertTrue(SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_STATS_FOR_NERDS.isAvailable());
    }
}
