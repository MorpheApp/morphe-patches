/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4709
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

public class CldrTransformsStoreTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void bgnVariantExistsForOnlyScriptsWithAcademicTables() {
        assertEquals("Greek-Latin-BGN", CldrTransformsStore.bgnTransform("greek"));
        assertEquals("Hebrew-Latin-BGN", CldrTransformsStore.bgnTransform("hebrew"));
        assertEquals("Arabic-Latin-BGN", CldrTransformsStore.bgnTransform("arabic"));
        assertEquals("Georgian-Latin-BGN", CldrTransformsStore.bgnTransform("georgian"));
        assertNull(CldrTransformsStore.bgnTransform("russian"));
        assertNull(CldrTransformsStore.bgnTransform("devanagari"));
    }

    @Test
    public void arrowFindsRightArrow() {
        assertEquals(1, CldrTransformsStore.arrow("a→b"));
    }

    @Test
    public void arrowFindsBidirectionalArrow() {
        assertEquals(1, CldrTransformsStore.arrow("a↔b"));
    }

    @Test
    public void arrowReturnsMinusOneWhenNoArrow() {
        assertEquals(-1, CldrTransformsStore.arrow("no arrow here"));
    }

    @Test
    public void arrowReturnsMinusOneForEscapedArrow() {
        assertEquals(-1, CldrTransformsStore.arrow("\\→"));
    }

    @Test
    public void arrowIgnoresArrowAtStart() {
        // Arrow at position 0 has no character before it
        assertEquals(-1, CldrTransformsStore.arrow("→b"));
    }

    @Test
    public void arrowFindsMiddleArrow() {
        assertEquals(3, CldrTransformsStore.arrow("abc→def"));
    }

    @Test
    public void leftReturnsBareChar() {
        assertEquals("a", CldrTransformsStore.left("a→b", 1));
    }

    @Test
    public void leftReturnsTwoChars() {
        assertEquals("ab", CldrTransformsStore.left("ab→c", 2));
    }

    @Test
    public void leftReturnsQuotedChar() {
        assertEquals("a", CldrTransformsStore.left("'a'→b", 4));
    }

    @Test
    public void leftReturnsNullForContextual() {
        assertNull(CldrTransformsStore.left("{a}→b", 4));
    }

    @Test
    public void leftReturnsNullForSet() {
        assertNull(CldrTransformsStore.left("[a]→b", 4));
    }

    @Test
    public void leftReturnsNullForTooLong() {
        assertNull(CldrTransformsStore.left("abc→b", 3));
    }

    @Test
    public void leftReturnsNullForEscapedPunctuation() {
        assertNull(CldrTransformsStore.left("\\;→b", 2));
    }

    @Test
    public void leftReturnsNullForNonLetter() {
        assertNull(CldrTransformsStore.left("1→b", 1));
    }

    @Test
    public void leftReturnsNullForEmpty() {
        assertNull(CldrTransformsStore.left("→b", 0));
    }

    @Test
    public void variableNameFindsEquals() {
        // Space at index 3 is skipped by continue; '=' is at index 4
        assertEquals(4, CldrTransliterator.variableName("$ab = value"));
    }

    @Test
    public void variableNameReturnsMinusOneForNoDollar() {
        assertEquals(-1, CldrTransliterator.variableName("ab = value"));
    }

    @Test
    public void variableNameReturnsMinusOneForNoEquals() {
        assertEquals(-1, CldrTransliterator.variableName("$ab value"));
    }

    @Test
    public void variableNameReturnsMinusOneForInvalidChars() {
        assertEquals(-1, CldrTransliterator.variableName("$a!b = value"));
    }

    @Test
    public void variableNameAllowsUnderscore() {
        // Space at index 4 is skipped; '=' is at index 5
        assertEquals(5, CldrTransliterator.variableName("$a_b = value"));
    }

    @Test
    public void stripMarksRemovesCombiningDiacritics() {
        // Use decomposed form: 'a' + U+0301 (combining acute accent) + 'b'
        assertEquals("ab", CldrTransformsStore.stripMarks("a\u0301b"));
    }

    @Test
    public void stripMarksRemovesSpaces() {
        assertEquals("ab", CldrTransformsStore.stripMarks("a b"));
    }

    @Test
    public void stripMarksKeepsLetters() {
        assertEquals("abc", CldrTransformsStore.stripMarks("abc"));
    }

    @Test
    public void stripMarksRemovesModifierLetters() {
        // U+02B0 is MODIFIER LETTER SMALL H, not a regular letter
        assertEquals("a", CldrTransformsStore.stripMarks("aʰ"));
    }

    @Test
    public void unescapeDecodesHexEscape() {
        assertEquals("A", CldrTransformsStore.unescape("\\u0041"));
    }

    @Test
    public void unescapeDecodesMultiCharEscape() {
        assertEquals("AB", CldrTransformsStore.unescape("\\u0041\\u0042"));
    }

    @Test
    public void unescapeReturnsValueWhenNoEscape() {
        assertEquals("abc", CldrTransformsStore.unescape("abc"));
    }

    @Test
    public void unescapeReturnsValueForIncompleteEscape() {
        assertEquals("\\u00", CldrTransformsStore.unescape("\\u00"));
    }

    @Test
    public void expandWithVariable() {
        Map<String, String> vars = Map.of("x", "hello");
        assertEquals("hello", CldrTransformsStore.expand("$x", vars));
    }

    @Test
    public void expandWithoutVariable() {
        assertEquals("hello", CldrTransformsStore.expand("hello", Map.of()));
    }

    @Test
    public void expandReturnsNullForUnknownVariable() {
        assertNull(CldrTransformsStore.expand("$unknown", Map.of()));
    }

    @Test
    public void expandReturnsNullForSet() {
        assertNull(CldrTransformsStore.expand("{set}", Map.of()));
    }

    @Test
    public void expandReturnsNullForPipe() {
        assertNull(CldrTransformsStore.expand("a|b", Map.of()));
    }

    @Test
    public void expandStripsSemicolonContext() {
        assertEquals("hello", CldrTransformsStore.expand("hello;context", Map.of()));
    }

    @Test
    public void expandStripsQuotes() {
        assertEquals("hello", CldrTransformsStore.expand("'hello'", Map.of()));
    }

    @Test
    public void expandDecodesHexEscape() {
        assertEquals("A", CldrTransformsStore.expand("\\u0041", Map.of()));
    }

    @Test
    public void parseRulesExtractsLiteralRule() throws Exception {
        String content = "a→b\n";
        Map<String, String> rules = parseRules(content, "test");
        assertEquals("b", rules.get("a"));
    }

    @Test
    public void parseRulesSkipsComments() throws Exception {
        String content = "# comment\na→b\n";
        Map<String, String> rules = parseRules(content, "test");
        assertEquals(1, rules.size());
        assertEquals("b", rules.get("a"));
    }

    @Test
    public void parseRulesSkipsVariableDefinitions() throws Exception {
        // A variable definition without ';' is not stored, so $x is unknown and a -> $x fails to expand.
        String content = "$x = hello\na→$x\n";
        Map<String, String> rules = parseRules(content, "test");
        assertEquals(0, rules.size());
    }

    @Test
    public void parseRulesSkipsReverseRules() throws Exception {
        // Latin on the left of a reverse arrow is a reverse rule, which is skipped
        String content = "b←a\n";
        Map<String, String> rules = parseRules(content, "test");
        assertTrue(rules.isEmpty());
    }

    @Test
    public void parseRulesSkipsContextualRules() throws Exception {
        String content = "{context}a→b\n";
        Map<String, String> rules = parseRules(content, "test");
        assertTrue(rules.isEmpty());
    }

    @Test
    public void parseRulesSkipsCapitalLetters() throws Exception {
        // Capital letter rules are skipped; the small letter's rule reads both
        String content = "A→b\na→c\n";
        Map<String, String> rules = parseRules(content, "test");
        // "A -> b" is skipped (uppercase), but "a -> c" is kept (lowercase)
        assertEquals(1, rules.size());
        assertEquals("c", rules.get("a"));
    }

    @Test
    public void parseRulesAppliesOverrides() throws Exception {
        // The OVERRIDES table has entries for "greek", "cyrillic", etc.
        String content = "β→beta\n";
        Map<String, String> rules = parseRules(content, "greek");
        // Greek beta is overridden to "v"
        assertEquals("v", rules.get("β"));
    }

    private static Map<String, String> parseRules(String content, String script) throws Exception {
        return CldrTransformsStore.parseRules(content.getBytes(StandardCharsets.UTF_8), script);
    }
}
