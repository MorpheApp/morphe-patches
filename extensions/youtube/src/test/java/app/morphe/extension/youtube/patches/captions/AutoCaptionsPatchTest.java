/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5733
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class AutoCaptionsPatchTest {
    private static final PreferredCaptionLanguagePatch.CaptionTrackInterface TRACK =
            new PreferredCaptionLanguagePatch.CaptionTrackInterface() {
                @Override public String patch_getLanguageCode() { return "en"; }
                @Override public String patch_getVssId() { return ".en"; }
            };

    @Test
    public void clearingTheTracksSelectsNoTrack() {
        try {
            AutoCaptionsPatch.setCaptionSelectionReason(0);
            assertNull(PreferredCaptionLanguagePatch.restoreRememberedTrack(null, null));
            assertSame(TRACK, PreferredCaptionLanguagePatch.restoreRememberedTrack(null, TRACK));
        } finally {
            AutoCaptionsPatch.setCaptionSelectionReason(0);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void selectionAppliedAgainIsNotRememberedAsUserChoice() throws Exception {
        var field = PreferredCaptionLanguagePatch.class.getDeclaredField("replayingSelection");
        field.setAccessible(true);
        var replay = (ThreadLocal<Boolean>) field.get(null);
        try {
            replay.set(true);
            AutoCaptionsPatch.setCaptionSelectionReason(1);
            // Remembering the choice would read and write the settings, which fails in unit tests.
            assertSame(TRACK, PreferredCaptionLanguagePatch.restoreRememberedTrack(null, TRACK));
            assertNull(PreferredCaptionLanguagePatch.restoreRememberedTrack(null, null));
        } finally {
            replay.remove();
            AutoCaptionsPatch.setCaptionSelectionReason(0);
        }
    }
}
