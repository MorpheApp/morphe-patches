/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4709
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;

public class LyricsTranslatorTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void sanitizeTranslationReplacesNullWithEmpty() {
        // List.of() rejects null elements, so use Arrays.asList() to include null.
        List<String> result = LyricsTranslator.sanitizeTranslation(Arrays.asList("text", null, "more"));
        assertEquals("text", result.get(0));
        assertEquals("", result.get(1));
        assertEquals("more", result.get(2));
    }

    @Test
    public void sanitizeTranslationKeepsText() {
        List<String> result = LyricsTranslator.sanitizeTranslation(List.of("hello", "world"));
        assertEquals("hello", result.get(0));
        assertEquals("world", result.get(1));
    }

    @Test
    public void sanitizeTranslationEmptyList() {
        List<String> result = LyricsTranslator.sanitizeTranslation(List.of());
        assertTrue(result.isEmpty());
    }

    @Test
    public void hasTranslationTrueWhenDifferent() {
        assertTrue(LyricsTranslator.hasTranslation(List.of("translated"), List.of("source")));
    }

    @Test
    public void hasTranslationFalseWhenSame() {
        assertFalse(LyricsTranslator.hasTranslation(List.of("source"), List.of("source")));
    }

    @Test
    public void hasTranslationFalseWhenNull() {
        assertFalse(LyricsTranslator.hasTranslation(null, List.of("source")));
    }

    @Test
    public void hasTranslationFalseWhenDifferentSize() {
        assertFalse(LyricsTranslator.hasTranslation(List.of("translated"), List.of("source1", "source2")));
    }

    @Test
    public void hasTranslationFalseWhenEmpty() {
        assertFalse(LyricsTranslator.hasTranslation(List.of(), List.of()));
    }

    @Test
    public void hasTranslationTrueWithTrimmedDifference() {
        assertTrue(LyricsTranslator.hasTranslation(List.of("translated"), List.of("source")));
    }

    @Test
    public void hasTranslationFalseWhenOnlyEmptyLines() {
        List<String> translated = List.of("", "");
        List<String> source = List.of("source1", "source2");
        assertFalse(LyricsTranslator.hasTranslation(translated, source));
    }

    @Test
    public void hasTranslationTrueWhenOneLineDiffers() {
        List<String> translated = List.of("source1", "translated2");
        List<String> source = List.of("source1", "source2");
        assertTrue(LyricsTranslator.hasTranslation(translated, source));
    }

    @Test
    public void isSameAsSourceTrueWhenProviderReturnsSourceText() {
        List<String> source = List.of("Hello darkness", "", "my old friend");
        assertTrue(LyricsTranslator.isSameAsSource(List.of("Hello darkness", "", "my old friend"), source));
    }

    @Test
    public void isSameAsSourceIgnoresSurroundingWhitespace() {
        assertTrue(LyricsTranslator.isSameAsSource(List.of(" Hello darkness "), List.of("Hello darkness")));
    }

    @Test
    public void isSameAsSourceFalseWhenOneLineIsTranslated() {
        assertFalse(LyricsTranslator.isSameAsSource(List.of("Hello", "mi viejo amigo"), List.of("Hello", "my old friend")));
    }

    @Test
    public void isSameAsSourceFalseWhenProviderReturnsNothing() {
        assertFalse(LyricsTranslator.isSameAsSource(null, List.of("Hello")));
        assertFalse(LyricsTranslator.isSameAsSource(List.of(), List.of("Hello")));
    }

    @Test
    public void isSameAsSourceFalseWhenLinesAreMissing() {
        // An empty or null line in place of text is an incomplete answer, not the source text.
        assertFalse(LyricsTranslator.isSameAsSource(Arrays.asList("Hello", null), List.of("Hello", "friend")));
        assertFalse(LyricsTranslator.isSameAsSource(List.of("Hello", ""), List.of("Hello", "friend")));
    }

    @Test
    public void isSameAsSourceIgnoresLinesWithoutLetters() {
        List<String> source = List.of("Hello darkness", "♪", "...");
        assertTrue(LyricsTranslator.isSameAsSource(List.of("Hello darkness", "", "…"), source));
    }

    @Test
    public void isSameAsSourceFalseWhenNoLineHasLetters() {
        assertFalse(LyricsTranslator.isSameAsSource(List.of("♪", ""), List.of("♪", "")));
    }

    @Test
    public void embeddedTranslationNullWhenNoTranslations() {
        List<LyricsLine> lines = List.of(new LyricsLine(0, "hello"));
        Lyrics lyrics = new Lyrics(lines, "provider", true, null, null, null, null, null, null, null);
        assertNull(LyricsTranslator.embeddedTranslation(lyrics, "en", 1));
    }

    @Test
    public void embeddedTranslationNullWhenEmptyTranslations() {
        List<LyricsLine> lines = List.of(new LyricsLine(0, "hello"));
        Lyrics lyrics = new Lyrics(lines, "provider", true, null, java.util.Map.of(), null, null, null, null, null);
        assertNull(LyricsTranslator.embeddedTranslation(lyrics, "en", 1));
    }
}
