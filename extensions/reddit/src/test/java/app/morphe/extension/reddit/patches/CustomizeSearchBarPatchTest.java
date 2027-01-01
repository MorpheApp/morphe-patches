/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.shared.TestEnvironment;

public class CustomizeSearchBarPatchTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void cleanHintTrimsAndReplacesLineBreaks() {
        assertEquals("", CustomizeSearchBarPatch.cleanHint(null));
        assertEquals("", CustomizeSearchBarPatch.cleanHint(""));
        assertEquals("", CustomizeSearchBarPatch.cleanHint("  \t\r\n  "));
        assertEquals("Find anything", CustomizeSearchBarPatch.cleanHint("  Find anything  "));
        assertEquals("Line one Line two", CustomizeSearchBarPatch.cleanHint("Line one\nLine two"));
        assertEquals("Line one Line two", CustomizeSearchBarPatch.cleanHint("Line one\r\nLine two"));
        assertEquals("Line one Line two", CustomizeSearchBarPatch.cleanHint("Line one\n\nLine two"));
    }
}
