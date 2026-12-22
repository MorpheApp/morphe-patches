package app.morphe.extension.youtube.patches.languagelearning;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.junit.Test;

import java.util.List;

public class LemmatizerTest {

    @Test
    public void plainTextDropsInlineStyleSheets() {
        String markup = "<style data-mw-deduplicate=\"TemplateStyles:r1\">"
                + ".mw-parser-output .object-usage-tag{font-style:italic}</style>"
                + "<a rel=\"mw:WikiLink\" href=\"/wiki/discuss\">to discuss</a>";

        assertEquals("to discuss", Lemmatizer.plainText(markup));
    }

    @Test
    public void plainTextDropsScriptsInAnyCase() {
        assertEquals("before after",
                Lemmatizer.plainText("before <SCRIPT type=\"x\">var a = 1 < 2;</SCRIPT>after"));
    }

    @Test
    public void plainTextKeepsTextBetweenOrdinaryTags() {
        assertEquals("first-person singular of gehen",
                Lemmatizer.plainText("<i>first-person singular</i> of <b>gehen</b>"));
    }

    private static String form(String grammar, String lemma) {
        return "<span class=\\\"form-of-definition use-with-mention\\\">" + grammar + " of "
                + "<span class=\\\"form-of-definition-link\\\"><a title=\\\"" + lemma + "\\\">" + lemma + "</a></span></span>";
    }

    private static Lemmatizer.Lemma read(String word, String... definitions) throws Exception {
        StringBuilder json = new StringBuilder("[{\"partOfSpeech\":\"Word\",\"definitions\":[");
        for (int i = 0; i < definitions.length; i++) {
            if (i != 0) json.append(',');
            json.append("{\"definition\":\"").append(definitions[i]).append("\"}");
        }
        return Lemmatizer.read(word, new JSONArray(json.append("]}]").toString()));
    }

    @Test
    public void inflectionIsFiledUnderItsWord() throws Exception {
        Lemmatizer.Lemma lemma = read("ging", form("singular past indicative", "gaan"));
        assertEquals("gaan", lemma.word);
        assertTrue(lemma.isInflection());
        assertTrue(lemma.senses.isEmpty());
    }

    @Test
    public void wordWithAMeaningOfItsOwnIsNotFiledUnderAnother() throws Exception {
        Lemmatizer.Lemma lemma = read("var", "where; at which place", form("past indicative", "vara"));
        assertEquals("var", lemma.word);
        assertFalse(lemma.isInflection());
        assertEquals(List.of("word: where; at which place"), lemma.senses);
    }

    @Test
    public void ellipsisIsNotAForm() throws Exception {
        assertEquals("nada", read("nada", form("ellipsis", "de nada")).word);
    }

    @Test
    public void meaningsWrittenWithGrammarWordsAreKept() throws Exception {
        assertEquals(List.of("word: first"), read("eerste", "first").senses);
        assertEquals(List.of("word: present, gift"), read("cadeau", "present, gift").senses);
        assertEquals(List.of("word: formal"), read("formell", "formal").senses);
    }

    @Test
    public void grammarWithoutALinkIsNotAMeaning() throws Exception {
        assertTrue(read("x", "nominative plural").senses.isEmpty());
        assertTrue(read("x", "third-person singular present indicative of gehen").senses.isEmpty());
    }

    @Test
    public void linkToAMissingPageKeepsOnlyTheWord() throws Exception {
        assertEquals("gehen", read("geht", form("inflection", "gehen (page does not exist)")).word);
    }

    @Test
    public void firstWordOfASentenceIsAskedForInLowerCase() {
        assertEquals(List.of("gick", "Gick"), Lemmatizer.spellings("Gick", "sv"));
        assertEquals(List.of("gick"), Lemmatizer.spellings("gick", "sv"));
        assertEquals(List.of("Haus", "haus"), Lemmatizer.spellings("Haus", "de"));
    }

    @Test
    public void plainTextDecodesEntities() {
        assertEquals("indicative of gehen & more", Lemmatizer.plainText("indicative of gehen&nbsp;&amp; more"));
    }
}
