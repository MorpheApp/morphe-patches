/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

public class ForceOriginalAudioPatchTest {

    @Before
    public void resetState() {
        ForceOriginalAudioPatch.onAppBackgrounded();
    }

    @Test
    public void disablesAtInitialNormalSpeed() {
        assertFalse(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.0f));
        assertFalse(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(0.5f));
    }

    @Test
    public void keepsFrameRateAfterFasterPlayback() {
        assertFalse(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.0f));
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(2.0f));
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.0f));
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(0.5f));
    }

    @Test
    public void resetsWhenAppReturnsFromBackground() {
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.5f));
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.0f));

        ForceOriginalAudioPatch.onAppBackgrounded();

        assertFalse(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.0f));
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(2.0f));
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.0f));
    }
}
