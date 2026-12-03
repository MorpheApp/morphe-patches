package app.morphe.extension.youtube.learning;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class TokenizerTest {

    @Test
    public void hindiWordsKeepTheirVowelMarks() {
        // From a real Home feed. Before marks counted as letters, this gave only the English words.
        List<String> tokens = Tokenizer.tokenize(
                "ऐसा क्या बोल गई Aradhya Bachchan कि शर्म से मुंह छिपाने लगे Amitabh Bachchan | KBC New Episode");
        assertTrue(tokens.contains("शर्म"));
        assertTrue(tokens.contains("मुंह"));
        assertTrue(tokens.contains("छिपाने"));
        assertTrue(tokens.contains("aradhya"));
        assertFalse(tokens.contains("क्या")); // Function word.
    }

    @Test
    public void pureHindiTitleIsNotEmpty() {
        List<String> tokens = Tokenizer.tokenize("कौन बनेगा करोड़पति अमिताभ बच्चन");
        assertTrue(tokens.contains("बनेगा"));
        assertTrue(tokens.contains("करोड़पति"));
        assertTrue(tokens.contains("अमिताभ"));
        assertTrue(tokens.contains("बच्चन"));
        assertFalse(tokens.contains("कौन")); // Function word.
    }

    @Test
    public void hinglishFunctionWordsAreDropped() {
        assertEquals(Arrays.asList("dadi", "sahi", "baji", "funni", "viral"),
                Tokenizer.tokenize("Dadi sahi h ya baji batao me funny viral 2026"));
        assertFalse(Tokenizer.tokenize("yeh kya hai bahut").contains("kya"));
    }

    @Test
    public void arabicVowelMarksDoNotSplitOrChangeAWord() {
        assertEquals(Tokenizer.tokenize("مُحَمَّد"), Tokenizer.tokenize("محمد"));
        assertEquals(1, Tokenizer.tokenize("محمد").size());
    }

    @Test
    public void russianAndTurkishWordsAreKept() {
        assertTrue(Tokenizer.tokenize("Как приготовить борщ").contains("борщ"));
        assertFalse(Tokenizer.tokenize("Как приготовить борщ").contains("как"));
        assertTrue(Tokenizer.tokenize("Ev yapımı pizza tarifi").contains("pizza"));
    }

    @Test
    public void mixedScriptWordIsCutAtTheScriptChange() {
        List<String> tokens = Tokenizer.tokenize("iPhone手机评测");
        assertTrue(tokens.contains("iphon"));
        assertTrue(tokens.contains("手机"));
        assertTrue(tokens.contains("评测"));
    }

    @Test
    public void thaiIsSplitIntoMoreThanOneWord() {
        assertTrue(Tokenizer.tokenize("สอนทำอาหารไทยง่ายๆ").size() >= 2);
    }

    @Test
    public void fullWidthFormsMatchPlainOnes() {
        assertEquals(Tokenizer.tokenize("ＧＰＵ review"), Tokenizer.tokenize("gpu review"));
    }

    @Test
    public void onlyPlainLatinWordsAreStemmed() {
        assertEquals(Arrays.asList("cook"), Tokenizer.tokenize("cooking"));
        assertEquals(Arrays.asList("películas"), Tokenizer.tokenize("películas"));
    }

    @Test
    public void wordsThatWereMangledByTheOldRulesAreKept() {
        // Seen in a real profile: "census" was shown as "censu".
        assertEquals(Arrays.asList("census"), Tokenizer.tokenize("census"));
        // "speed" was cut to "spe" and "running" to "runn".
        assertEquals(Arrays.asList("speed"), Tokenizer.tokenize("speed"));
        assertEquals(Arrays.asList("run"), Tokenizer.tokenize("running"));
    }

    @Test
    public void differentFormsOfAWordAreLearnedAsOne() {
        assertEquals(Tokenizer.tokenize("movie"), Tokenizer.tokenize("movies"));
        assertEquals(Tokenizer.tokenize("make"), Tokenizer.tokenize("making"));
        assertEquals(Tokenizer.tokenize("recipe"), Tokenizer.tokenize("recipes"));
        assertEquals(Tokenizer.tokenize("story"), Tokenizer.tokenize("stories"));
    }

    @Test
    public void numbersInAnyScriptAreDropped() {
        assertTrue(Tokenizer.tokenize("2026 ٢٠٢٦ २०२६").isEmpty());
    }

    @Test
    public void nullAndEmptyGiveNothing() {
        assertTrue(Tokenizer.tokenize(null).isEmpty());
        assertTrue(Tokenizer.tokenize("").isEmpty());
    }
}
