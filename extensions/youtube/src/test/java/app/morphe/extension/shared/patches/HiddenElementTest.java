/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import app.morphe.extension.shared.patches.components.ContextInterface;

public class HiddenElementTest {

    private static final byte[] BYTES = {1, 2, 3};
    private static final byte[] HOOKED_BYTES = {4, 5};

    private static void checkElement() {
        ElementProtoParserPatch.onRenderNextCheck();
        assertNull(ElementProtoParserPatch.getHookedElement(BYTES));
        ElementProtoParserPatch.setHookedElement(BYTES, HOOKED_BYTES);
    }

    @Test
    public void checkedElementKeepsItsBytes() {
        checkElement();
        assertSame(HOOKED_BYTES, ElementProtoParserPatch.getHookedElement(BYTES));
    }

    @Test
    public void hiddenElementHasNoBytes() {
        checkElement();
        assertTrue(ElementProtoParserPatch.hideCheckedElement(HOOKED_BYTES));
        byte[] hidden = ElementProtoParserPatch.getHookedElement(BYTES);
        assertNotNull(hidden);
        assertEquals(0, hidden.length);
        // The next element is not hidden.
        assertNull(ElementProtoParserPatch.getHookedElement(BYTES));
    }

    @Test
    public void anotherElementIsNotHidden() {
        checkElement();
        assertFalse(ElementProtoParserPatch.hideCheckedElement(new byte[]{4, 5}));
        assertSame(HOOKED_BYTES, ElementProtoParserPatch.getHookedElement(BYTES));
        assertFalse(ElementProtoParserPatch.hideCheckedElement(HOOKED_BYTES));
    }

    @Test
    public void valuesThatRenderNextDoesNotGiveAreKnown() {
        ContextInterface context = RenderNextElementsPatch.getElementContext(
                "\u0011lockup.eml-fe|123".getBytes(StandardCharsets.US_ASCII));
        assertNotNull(context);
        assertEquals("lockup.eml-fe", context.patch_getIdentifier());
        assertFalse(RenderNextElementsPatch.isUnknownValueRead(context));
        assertTrue(context.isHomeFeedOrRelatedVideo());
        assertTrue(RenderNextElementsPatch.isUnknownValueRead(context));
    }

    /**
     * YouTube sends the same templates with the extension ".eml", or ".e" in a newer A/B test.
     */
    @Test
    public void elementsOfBothTemplateExtensionsHaveContext() {
        assertIdentifier("lockup.eml", "\u000elockup.eml|123");
        assertIdentifier("comment.eml-js-fe", "\u0015comment.eml-js-fe|123");
        assertIdentifier("lockup.e", "\u000clockup.e|123");
        assertIdentifier("reel_player_overlay.e-w", "\n\u001breel_player_overlay.e-w|123");
        // Texts that are not the name of a template.
        assertIdentifier("lockup.e-w", "\u000esetup.exe|1234\n\u000elockup.e-w|123");
        assertNull(RenderNextElementsPatch.getElementContext(
                "\u000ewww.example.com".getBytes(StandardCharsets.US_ASCII)));
        assertNull(RenderNextElementsPatch.getElementContext("lockup.e".getBytes(StandardCharsets.US_ASCII)));
    }

    private static void assertIdentifier(String identifier, String element) {
        ContextInterface context = RenderNextElementsPatch.getElementContext(
                element.getBytes(StandardCharsets.US_ASCII));
        assertNotNull(context);
        assertEquals(identifier, context.patch_getIdentifier());
    }
}
