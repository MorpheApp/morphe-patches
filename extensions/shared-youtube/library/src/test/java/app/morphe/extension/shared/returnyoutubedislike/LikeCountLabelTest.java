/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.returnyoutubedislike;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LikeCountLabelTest {

    @Test
    public void wholeCountsAreRead() {
        assertEquals(2589, LikeCountLabel.parse("like this video along with 2,589 other people"));
        assertEquals(1234567, LikeCountLabel.parse("1.234.567 Mal"));
        assertEquals(1234567, LikeCountLabel.parse("1 234 567 autres"));
        assertEquals(1234, LikeCountLabel.parse("1’234"));
        assertEquals(7, LikeCountLabel.parse("7 likes"));
        assertEquals("Other digits", 123, LikeCountLabel.parse("١٢٣"));
        assertEquals("A sentence can end after the count", 589, LikeCountLabel.parse("Likes: 589."));
    }

    @Test
    public void labelWithoutNumberIsHidden() {
        assertEquals(LikeCountLabel.HIDDEN, LikeCountLabel.parse("like this video"));
        assertEquals(LikeCountLabel.HIDDEN, LikeCountLabel.parse(""));
    }

    @Test
    public void decimalsAndLongNumbersAreUnknown() {
        assertEquals(LikeCountLabel.UNKNOWN, LikeCountLabel.parse("2,5K"));
        assertEquals(LikeCountLabel.UNKNOWN, LikeCountLabel.parse("1.25 million"));
        assertEquals(LikeCountLabel.UNKNOWN, LikeCountLabel.parse("1,23,456"));
        assertEquals(LikeCountLabel.UNKNOWN, LikeCountLabel.parse("99999999999999999999"));
    }
}
