/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Expected values come from the reference Snowball English (Porter2) stemmer and its published test
 * vocabulary, https://github.com/snowballstem/snowball-data/tree/master/english.
 */
public class EnglishStemmerTest {

    private static void check(String... wordAndStemPairs) {
        for (int i = 0; i < wordAndStemPairs.length; i += 2) {
            assertEquals("stem of " + wordAndStemPairs[i],
                    wordAndStemPairs[i + 1], EnglishStemmer.stem(wordAndStemPairs[i]));
        }
    }

    @Test
    public void wordsEndingInUsAreNotCut() {
        // Seen in a real profile: "census" was shown as "censu".
        check("census", "census", "virus", "virus", "bonus", "bonus", "status", "status", "gas", "gas",
              "this", "this");
    }

    @Test
    public void singularAndPluralGiveTheSameStem() {
        check("movie", "movi", "movies", "movi", "cookie", "cooki", "cookies", "cooki", "story", "stori",
              "stories", "stori", "recipe", "recip", "recipes", "recip", "laptop", "laptop",
              "laptops", "laptop", "cat", "cat", "cats", "cat");
    }

    @Test
    public void verbFormsGiveTheSameStem() {
        check("make", "make", "making", "make", "run", "run", "running", "run", "cook", "cook",
              "cooking", "cook", "cooked", "cook", "stop", "stop", "stopped", "stop", "hop", "hop",
              "hopping", "hop");
    }

    @Test
    public void wordsThatMustNotBeCut() {
        // "speed" was cut to "spe" and "running" to "runn" by the earlier rules.
        check("speed", "speed", "breed", "breed", "need", "need", "exceed", "exceed",
              "proceed", "proceed", "succeed", "succeed", "inning", "inning", "herring", "herring");
    }

    @Test
    public void exceptionalWordsAreStemmedByTheirOwnTable() {
        check("skis", "ski", "skies", "sky", "dying", "die", "lying", "lie", "tying", "tie",
              "idly", "idl", "gently", "gentl", "ugly", "ugli", "early", "earli", "only", "onli",
              "singly", "singl", "sky", "sky", "news", "news", "howe", "howe", "atlas", "atlas",
              "cosmos", "cosmos", "bias", "bias", "andes", "andes");
    }

    @Test
    public void regionPrefixesFollowTheReference() {
        check("generate", "generat", "general", "general", "generous", "generous",
              "communication", "communic", "community", "communiti", "arsenal", "arsenal");
    }

    @Test
    public void shortWordsAreLeftAlone() {
        check("a", "a", "is", "is", "to", "to", "ox", "ox", "it", "it", "be", "be", "no", "no");
    }

    @Test
    public void wordsWithDigitsStayWhole() {
        // The tokenizer lets digits through, so titles such as "4k" and "1080p" reach the stemmer.
        check("4k", "4k", "1080p", "1080p", "3d", "3d", "2026s", "2026s", "ps5", "ps5",
              "iphone15", "iphone15", "mp3", "mp3", "h264", "h264");
    }

    @Test
    public void sampleOfTheReferenceVocabulary() {
        check("'", "'", "additionally", "addit", "airy", "airi", "angers", "anger",
              "archbishop", "archbishop", "athol", "athol", "bak", "bak", "beavers", "beaver",
              "betrayal", "betray", "blundering", "blunder", "brasiliensis", "brasiliensi", "bum", "bum",
              "cannot", "cannot", "ceded", "cede", "chestnut", "chestnut", "cleansing", "cleans",
              "colymbetes", "colymbet", "conduce", "conduc", "contradictory", "contradictori",
              "coupling", "coupl", "crusoe", "cruso", "dash", "dash", "deludes", "delud",
              "devilry", "devilri", "discoveries", "discoveri", "divinities", "divin", "droit", "droit",
              "efther", "efther", "endeavours", "endeavour", "erflowing", "erflow", "executed", "execut",
              "falconbridge", "falconbridg", "feverous", "fever", "flitting", "flit",
              "fortuitous", "fortuit", "further", "further", "getrude", "getrud", "govern", "govern",
              "guerra", "guerra", "hastening", "hasten", "hied", "hie", "hous", "hous",
              "imaginings", "imagin", "inculcating", "inculc", "inquisitiveness", "inquisit",
              "invigorating", "invigor", "jordan", "jordan", "kyind", "kyind", "lechery", "lecheri",
              "literatured", "literatur", "lust", "lust", "manuals", "manual", "meliboeus", "meliboeus",
              "misbehaved", "misbehav", "mores", "more", "napier", "napier", "noddings", "nod",
              "offenceful", "offenc", "outdares", "outdar", "palynology", "palynolog", "pawing", "paw",
              "pertain", "pertain", "pitchy", "pitchi", "pomposity", "pompos", "prefiguring", "prefigur",
              "prolixities", "prolix", "purifier", "purifi", "ralph", "ralph", "recorder", "record",
              "remuneration", "remuner", "returneth", "returneth", "romping", "romp",
              "saltire", "saltir", "scoresby", "scoresbi", "serenities", "seren", "show", "show",
              "skittish", "skittish", "sobre", "sobr", "spherical", "spheric", "statists", "statist",
              "stroke", "stroke", "superiors", "superior", "tacticians", "tactician",
              "tertiary", "tertiari", "tigress", "tigress", "transactions", "transact",
              "tumblers", "tumbler", "uncomplainingly", "uncomplain", "unkempt", "unkempt",
              "untaxed", "untax", "vast", "vast", "vittoria", "vittoria", "waterfalls", "waterfal",
              "whosoe", "whoso", "wow", "wow");
    }
}
