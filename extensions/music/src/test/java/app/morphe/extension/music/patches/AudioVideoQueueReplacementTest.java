/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5607
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class AudioVideoQueueReplacementTest {
    @Test
    public void onlyOneTrustedCachedVideoCanBypassThePicker() {
        assertNull(EnableAudioVideoSwitchPatch.uniqueCandidate(List.of()));
        assertEquals("mv", EnableAudioVideoSwitchPatch.uniqueCandidate(List.of("mv")));
        assertNull(EnableAudioVideoSwitchPatch.uniqueCandidate(List.of("mv", "another")));
    }

    @Test
    public void confirmedPairSurvivesAStaleNativeMode() {
        EnableAudioVideoSwitchPatch.rememberSwitch("video", "song");
        assertFalse(EnableAudioVideoSwitchPatch.requestsVideo("video", true));
        assertTrue(EnableAudioVideoSwitchPatch.requestsVideo("song", false));
        assertFalse(EnableAudioVideoSwitchPatch.requestsVideo("unrelated", false));
    }

    @Test
    public void titleCreditsSupportAutomaticSelectionButDifferentRecordingsDoNot() {
        assertTrue(EnableAudioVideoSwitchPatch.titleCreditsMatch("Blue Moon", "Eve", "Eve - Blue Moon [Vietsub]"));
        assertFalse(EnableAudioVideoSwitchPatch.titleCreditsMatch("Blue Moon", "Eve", "DJ Eve - Blue Moon"));
        assertFalse(EnableAudioVideoSwitchPatch.titleCreditsMatch("Blue Moon", "Eve", "Eve - Blue Moon (Official Audio)"));
        assertFalse(EnableAudioVideoSwitchPatch.titleCreditsMatch("Blue Moon", "", "Blue Moon (Official MV)"));
    }

    @Test
    public void decoratedTitlesMatchTheCompleteSongAndRecognizeMvLabels() {
        assertTrue(EnableAudioVideoSwitchPatch.containsSongTitle("Blue Moon", "Artist — Blue Moon [Official MV]"));
        assertFalse(EnableAudioVideoSwitchPatch.containsSongTitle("Blue Moon", "Moon"));
        assertFalse(EnableAudioVideoSwitchPatch.containsSongTitle("Blue Moon", "Blue Moonlight"));
        assertTrue(EnableAudioVideoSwitchPatch.hasMvLabel("Blue Moon [ＯＦＦＩＣＩＡＬ ＭＶ]"));
        assertFalse(EnableAudioVideoSwitchPatch.hasMvLabel("Blue Moon remix mvp"));
    }

    @Test
    public void nativeReplacementRequiresTheSameQueueOrder() {
        Object current = new Object(), next = new Object(), previous = new Object(), target = new Object();
        Object[] before = {previous, current, next};
        assertTrue(EnableAudioVideoSwitchPatch.onlyReplaced(before, new Object[]{previous, target, next}, 1));
        assertFalse(EnableAudioVideoSwitchPatch.onlyReplaced(before, new Object[]{next, target, previous}, 1));
        assertFalse(EnableAudioVideoSwitchPatch.onlyReplaced(before, new Object[]{previous, target}, 1));
    }

    @Test
    public void bufferingCannotTriggerPlaybackRestore() {
        assertFalse(EnableAudioVideoSwitchPatch.stablePlayback(android.media.session.PlaybackState.STATE_BUFFERING));
        assertTrue(EnableAudioVideoSwitchPatch.stablePlayback(android.media.session.PlaybackState.STATE_PLAYING));
        assertTrue(EnableAudioVideoSwitchPatch.stablePlayback(android.media.session.PlaybackState.STATE_PAUSED));
    }

    @Test
    public void unavailableClickKeepsKeywordSearchReachableWithoutCandidates() {
        assertTrue(EnableAudioVideoSwitchPatch.shouldOpenVersionPicker(true, false, false));
        assertTrue(EnableAudioVideoSwitchPatch.shouldOpenVersionPicker(true, true, false));
        assertFalse(EnableAudioVideoSwitchPatch.shouldOpenVersionPicker(false, true, false));
        assertTrue(EnableAudioVideoSwitchPatch.shouldOpenVersionPicker(false, true, true));
    }

    @Test
    public void onlyAcceptsAnInsertionAfterTheExactSourceOccurrence() {
        Object first = new Object();
        Object source = new Object();
        Object target = new Object();
        Object last = new Object();
        Object[] before = {first, source, last};
        assertTrue(EnableAudioVideoSwitchPatch.onlyInserted(before,
                new Object[]{first, source, target, last}, 1, target));
        assertFalse(EnableAudioVideoSwitchPatch.onlyInserted(before,
                new Object[]{first, target, source, last}, 1, target));
        assertFalse(EnableAudioVideoSwitchPatch.onlyInserted(before,
                new Object[]{source, first, target, last}, 1, target));
        assertFalse(EnableAudioVideoSwitchPatch.onlyInserted(before,
                new Object[]{first, source, new Object(), last}, 1, target));
    }
}
