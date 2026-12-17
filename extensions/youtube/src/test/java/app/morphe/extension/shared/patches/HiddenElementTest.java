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
        ContextInterface context = ElementHostsPatch.getElementContext(
                "\u0011lockup.eml-fe|123".getBytes(StandardCharsets.US_ASCII));
        assertNotNull(context);
        assertEquals("lockup.eml-fe", context.patch_getIdentifier());
        assertFalse(ElementHostsPatch.isUnknownValueRead(context));
        assertTrue(context.isHomeFeedOrRelatedVideo());
        assertTrue(ElementHostsPatch.isUnknownValueRead(context));
    }

    @Test
    public void elementsOfTheNewerTemplateNamesAreFound() {
        ContextInterface context = ElementHostsPatch.getElementContext(
                "\u000elockup.e-w|123".getBytes(StandardCharsets.US_ASCII));
        assertNotNull(context);
        assertEquals("lockup.e-w", context.patch_getIdentifier());

        ContextInterface shelf = ElementHostsPatch.getElementContext(
                "\u0016horizontal_shelf.e|123".getBytes(StandardCharsets.US_ASCII));
        assertNotNull(shelf);
        assertEquals("horizontal_shelf.e", shelf.patch_getIdentifier());
    }
}
