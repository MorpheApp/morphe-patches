/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5757
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

public class ThaiRomanizerTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void scriptDetectorRecognizesThai() {
        assertEquals(ScriptDetector.Script.THAI, ScriptDetector.detect("สวัสดี"));
        assertTrue(ScriptDetector.isThai('ก'));
    }

    @Test
    public void basicWordsAreRtgs() {
        assertEquals("thai", ThaiRomanizer.romanizeWord("ไทย"));
        assertEquals("phasa", ThaiRomanizer.romanizeWord("ภาษา"));
        assertEquals("swatdi", ThaiRomanizer.romanizeWord("สวัสดี"));
        assertEquals("krungthep", ThaiRomanizer.romanizeWord("กรุงเทพ"));
    }

    @Test
    public void silentLettersAndTonesAreDropped() {
        assertEquals("thi", ThaiRomanizer.romanizeWord("ที่"));
        assertEquals("khon", ThaiRomanizer.romanizeWord("คน"));
    }

    @Test
    public void loneHoHipIsSilent() {
        assertEquals("", ThaiRomanizer.romanizeWord("ห"));
    }

    @Test
    public void nonThaiPassesThrough() {
        assertEquals("hello", ThaiRomanizer.romanizeWord("hello"));
    }

    @Test
    public void implicitVowelAndFinalConsonant() {
        assertEquals("krung", ThaiRomanizer.romanizeWord("กรุง"));
        assertEquals("thep", ThaiRomanizer.romanizeWord("เทพ"));
    }

    @Test
    public void wholeLineSplitsRomajiIntoSyllables() {
        assertEquals("swat di", ThaiRomanizer.romanize("สวัสดี"));
        assertEquals("krung thep", ThaiRomanizer.romanize("กรุงเทพ"));
        assertEquals("pha sa", ThaiRomanizer.romanize("ภาษา"));
        assertEquals("thai", ThaiRomanizer.romanize("ไทย"));
    }

    @Test
    public void eachSyllableSlotGetsItsOwnGuide() {
        assertEquals("swat", LocalRomanizer.syllableReading("สวัส", "สวัสดี"));
        assertEquals("di", LocalRomanizer.syllableReading("ดี", "สวัสดี"));
        assertEquals("krung", LocalRomanizer.syllableReading("กรุง", "กรุงเทพ"));
        assertEquals("thep", LocalRomanizer.syllableReading("เทพ", "กรุงเทพ"));
        assertEquals("pha", LocalRomanizer.syllableReading("ภา", "ภาษา"));
        assertEquals("sa", LocalRomanizer.syllableReading("ษา", "ภาษา"));
    }
}
