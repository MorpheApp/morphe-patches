/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class CldrTransliteratorTest {

    private static final char COMBINING_ACUTE = 0x0301;
    private static final char THAI_MAI_EK = 0x0E48;
    private static final char PRIVATE_USE = 0xE001;

    @Test
    public void literalRulesApply() {
        CldrTransliterator t = CldrTransliterator.parse("a→b\nc→d\n");
        assertEquals("bd", t.apply("ac"));
    }

    @Test
    public void longestMatchWins() {
        CldrTransliterator t = CldrTransliterator.parse("a→1\nab→2\n");
        assertEquals("2", t.apply("ab"));
    }

    @Test
    public void ruleOrderBreaksTies() {
        CldrTransliterator t = CldrTransliterator.parse("a→1\na→2\n");
        assertEquals("1", t.apply("a"));
    }

    @Test
    public void leftContext() {
        CldrTransliterator t = CldrTransliterator.parse("a { b } → X\n");
        assertEquals("aX", t.apply("ab"));
        assertEquals("cb", t.apply("cb"));
    }

    @Test
    public void rightContext() {
        CldrTransliterator t = CldrTransliterator.parse("a { b } c → X\n");
        assertEquals("aXc", t.apply("abc"));
        assertEquals("ab", t.apply("ab"));
    }

    @Test
    public void leftAndRightContext() {
        CldrTransliterator t = CldrTransliterator.parse("x { a } y → Z\n");
        assertEquals("xZy", t.apply("xay"));
    }

    @Test
    public void unicodeSetMatch() {
        CldrTransliterator t = CldrTransliterator.parse("[a-z]→_\n");
        assertEquals("__", t.apply("ab"));
        assertEquals("1A", t.apply("1A"));
    }

    @Test
    public void unicodeSetContext() {
        CldrTransliterator t = CldrTransliterator.parse("[0-9] { a } → X\n");
        assertEquals("1X", t.apply("1a"));
        assertEquals("xa", t.apply("xa"));
    }

    @Test
    public void scriptUnicodeSet() {
        CldrTransliterator t = CldrTransliterator.parse("[[:Script=Greek:]]→?\n");
        assertEquals("?", t.apply("α"));
        assertEquals("a", t.apply("a"));
    }

    @Test
    public void negatedSet() {
        CldrTransliterator t = CldrTransliterator.parse("[^a]→_\n");
        assertEquals("a_", t.apply("ab"));
    }

    @Test
    public void variables() {
        CldrTransliterator t = CldrTransliterator.parse("$v = [aeiou];\n$v→*\n");
        assertEquals("*", t.apply("a"));
        assertEquals("*", t.apply("e"));
        assertEquals("b", t.apply("b"));
    }

    @Test
    public void nfdNormalizeStage() {
        CldrTransliterator t = CldrTransliterator.parse("::NFD;" + COMBINING_ACUTE + "→;\n");
        assertEquals("a", t.apply("á"));
    }

    @Test
    public void thaiToneMarkRemoved() {
        CldrTransliterator t = CldrTransliterator.parse(THAI_MAI_EK + "→;");
        assertEquals("ท", t.apply("ท่"));
    }

    @Test
    public void nfcNormalizeStage() {
        CldrTransliterator t = CldrTransliterator.parse("::NFC;\na→b\n");
        assertEquals("á", t.apply("á"));
    }

    @Test
    public void chainedTransforms() {
        Map<String, CldrTransliterator> registry = new HashMap<>();
        registry.put("First", CldrTransliterator.parse("a→b\n"));
        registry.put("Second", CldrTransliterator.parse("b→c\n"));
        CldrTransliterator t = CldrTransliterator.parse("::First; ::Second;", name -> registry.get(name));
        assertEquals("c", t.apply("a"));
    }

    @Test
    public void unknownChainPassesThrough() {
        CldrTransliterator t = CldrTransliterator.parse("::Nope; a→b\n");
        assertEquals("b", t.apply("a"));
    }

    @Test
    public void inputFilterKeepsCharactersOutsideTheSet() {
        CldrTransliterator t = CldrTransliterator.parse("::[a];\nb→_\n");
        assertEquals("a_c", t.apply("abc"));
    }

    @Test
    public void unmatchedContextBracesDoNotSwallowLaterRules() {
        // Real CLDR writes context braces asymmetrically (`$wordBoundary{X -> d`, `X} $lower -> Th`).
        // Tracking brace depth would swallow every rule after one such line into a single segment.
        CldrTransliterator t = CldrTransliterator.parse(
                "$wordBoundary{ab → X\nab → Y\n} cd → Z\ncd → W\n");
        assertEquals("YW", t.apply("abcd"));
    }

    @Test
    public void variableRightContextIsNotAnEndAnchor() {
        CldrTransliterator t = CldrTransliterator.parse(
                "$lower = [a-z];\nX } $lower → Th;\nX → TH;\n");
        assertEquals("Tha", t.apply("Xa"));
        assertEquals("TH", t.apply("X"));
    }

    @Test
    public void reverseArrowIsNotAppliedForward() {
        CldrTransliterator t = CldrTransliterator.parse("a←b\n");
        assertEquals("a", t.apply("a"));
    }

    @Test
    public void bidirectionalArrowAppliesForward() {
        CldrTransliterator t = CldrTransliterator.parse("a↔b\n");
        assertEquals("b", t.apply("a"));
    }

    @Test
    public void commentsAndBlankLinesIgnored() {
        CldrTransliterator t = CldrTransliterator.parse("# comment\n\na→b  # trailing\n");
        assertEquals("b", t.apply("a"));
    }

    @Test
    public void quotedAndEscapedLiterals() {
        CldrTransliterator t = CldrTransliterator.parse("\\;→;\n");
        assertEquals("x", t.apply("x;"));
    }

    @Test
    public void puaPassesThroughChainedStages() {
        CldrTransliterator first = CldrTransliterator.parse("a→" + PRIVATE_USE + "\n");
        CldrTransliterator second = CldrTransliterator.parse(PRIVATE_USE + "→x\n");
        Map<String, CldrTransliterator> registry = new HashMap<>();
        registry.put("First", first);
        registry.put("Second", second);
        CldrTransliterator t = CldrTransliterator.parse("::First; ::Second;", name -> registry.get(name));
        assertEquals("x", t.apply("a"));
    }
}
