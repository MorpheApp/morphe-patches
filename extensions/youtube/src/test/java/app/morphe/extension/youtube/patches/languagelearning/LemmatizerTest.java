package app.morphe.extension.youtube.patches.languagelearning;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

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
}
