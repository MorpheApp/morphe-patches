/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5757
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import org.junit.Assert;
import org.junit.Test;

/** Thai is a non-joining script even though its vowels/tone marks are Unicode combining marks. */
public class LyricsTextUtilsTest {

    @Test
    public void thaiIsNotJoiningScript() {
        Assert.assertFalse(LyricsTextUtils.containsJoiningScript("สวัสดี"));
        Assert.assertFalse(LyricsTextUtils.containsJoiningScript("กรุงเทพ"));
        Assert.assertFalse(LyricsTextUtils.containsJoiningScript("ภาษาไทย"));
        Assert.assertFalse(LyricsTextUtils.containsJoiningScript("สวัสดีครับ"));
    }

    @Test
    public void otherCombiningAndJoiningScriptsStillCount() {
        // True joining scripts and non-Thai combining marks must still be excluded from expansion.
        Assert.assertTrue(LyricsTextUtils.containsJoiningScript("مرحبا"));
        Assert.assertTrue(LyricsTextUtils.containsJoiningScript("हिन्दी"));
        Assert.assertTrue(LyricsTextUtils.containsJoiningScript("e" + (char) 0x0301));
    }

    @Test
    public void latinIsNotJoiningScript() {
        Assert.assertFalse(LyricsTextUtils.containsJoiningScript("hello"));
        Assert.assertFalse(LyricsTextUtils.containsJoiningScript(null));
    }
}
