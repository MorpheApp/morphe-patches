/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LiveCaptionsTextTest {

    @Test
    public void fillerOnlyDetection() {
        assertTrue(LiveCaptionsText.isFillerOnly("uh"));
        assertTrue(LiveCaptionsText.isFillerOnly("um, hmm..."));
        assertTrue(LiveCaptionsText.isFillerOnly("Er uhm hm mm"));
        assertFalse(LiveCaptionsText.isFillerOnly(null));
        assertFalse(LiveCaptionsText.isFillerOnly(""));
        assertFalse(LiveCaptionsText.isFillerOnly("..."));
        assertFalse(LiveCaptionsText.isFillerOnly("um hello"));
    }

    @Test
    public void whitespaceAndPunctuation() {
        assertEquals("hello world", LiveCaptionsText.formatPartial("  hello   world  ", false));
        assertEquals(
                "Hello, world! How are you",
                LiveCaptionsText.formatPartial("hello , world ! how are you", true)
        );
        assertEquals("Wait, what", LiveCaptionsText.formatPartial("wait,what", true));
        assertEquals("E.g. Test", LiveCaptionsText.formatPartial("e.g. test", true));
    }

    @Test
    public void capitalizationFollowsSentenceStart() {
        assertEquals("Hello world", LiveCaptionsText.formatPartial("hello world", true));
        assertEquals("hello world", LiveCaptionsText.formatPartial("hello world", false));
    }

    @Test
    public void fullStopOnlyOnLongEnoughFinalText() {
        assertEquals("", LiveCaptionsText.formatFinal(""));
        assertEquals("One two three", LiveCaptionsText.formatFinal("one two three"));
        assertEquals("One two three four.", LiveCaptionsText.formatFinal("one two three four"));
        assertEquals("One two three four!", LiveCaptionsText.formatFinal("one two three four!"));
        assertEquals("One two three four?", LiveCaptionsText.formatFinal("one two three four?"));
        assertEquals("これはテストの文章です", LiveCaptionsText.formatFinal("これはテストの文章です"));
    }
}
