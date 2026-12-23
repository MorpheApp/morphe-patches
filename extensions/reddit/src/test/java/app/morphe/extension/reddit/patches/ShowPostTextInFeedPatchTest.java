/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.shared.TestEnvironment;

public class ShowPostTextInFeedPatchTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    private static void assertText(String expected, String markdown) {
        assertEquals(expected, ShowPostTextInFeedPatch.toPlainText(markdown));
    }

    @Test
    public void linesAreJoined() {
        assertText("", null);
        assertText("", "");
        assertText("", " \n ");
        assertText("one two three", "one\n\ntwo  \n\tthree ");
    }

    @Test
    public void formattingIsRemoved() {
        assertText("bold italic gone code", "**bold** *italic* ~~gone~~ `code`");
        assertText("bold italic", "__bold__ _italic_");
        assertText("both both", "***both*** ___both___");
        assertText("bold and italic", "**bold *and italic***");
        assertText("Title text", "# Title\n---\ntext");
        assertText("quote nested", "> quote\n>> nested");
        assertText("a b c d", "* a\n- b\n1. c\n2) d");
        assertText("super", "^(super)");
    }

    @Test
    public void textThatOnlyLooksLikeFormattingStays() {
        assertText("2 * 3 = 6", "2 * 3 = 6");
        assertText("snake_case_name", "snake_case_name");
        assertText("*not italic*", "\\*not italic\\*");
        assertText("[text](not a link", "[text](not a link");
    }

    @Test
    public void linksShowTheirText() {
        assertText("see this page now", "see [this page](https://example.com/a_(b)) now");
        assertText("titled", "[titled](https://example.com \"title\")");
        assertText("before after", "before https://preview.redd.it/abc.png?width=1 after");
    }

    @Test
    public void entitiesAreDecodedOnce() {
        assertText("a < b & c", "a &lt; b &amp; c");
        assertText("&lt;", "&amp;lt;");
        assertText("a b", "a&nbsp;b&#x200B;");
    }

    @Test
    public void longTextIsCut() {
        assertEquals(1500, ShowPostTextInFeedPatch.toPlainText("a".repeat(5000)).length());
    }
}
