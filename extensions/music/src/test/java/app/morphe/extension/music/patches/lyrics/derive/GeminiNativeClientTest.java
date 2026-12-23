/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GeminiNativeClientTest {

    @Test
    public void generateContentUrlUsesV1betaModelsModelGenerateContent() {
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent",
                GeminiNativeClient.INSTANCE.requestUrl(
                        "https://generativelanguage.googleapis.com/v1beta",
                        GeminiNativeClient.normalizeModel("models/gemini-flash-latest")));
    }

    @Test
    public void normalizeModelStripsModelsPrefix() {
        assertEquals("gemini-2.5-flash", GeminiNativeClient.normalizeModel(" models/gemini-2.5-flash "));
        assertEquals("gemini-2.5-flash", GeminiNativeClient.normalizeModel("gemini-2.5-flash"));
        assertEquals("", GeminiNativeClient.normalizeModel(null));
    }

    @Test
    public void xhighIsOnlyKeptForModelsThatSupportIt() {
        assertEquals("high", GeminiNativeClient.sanitizeEffort("xhigh", "gemini-2.5-flash"));
        assertEquals("xhigh", GeminiNativeClient.sanitizeEffort("xhigh", "gemini-3-hydrogen"));
        assertTrue(GeminiNativeClient.supportsExtraHigh("models/gemini-3-neon"));
        assertFalse(GeminiNativeClient.supportsExtraHigh("gemini-2.5-flash"));
    }

    @Test
    public void effortDefaultsToLow() {
        assertEquals("low", GeminiNativeClient.sanitizeEffort(null, "gemini-2.5-flash"));
        assertEquals("low", GeminiNativeClient.sanitizeEffort("", "gemini-2.5-flash"));
        assertEquals("low", GeminiNativeClient.sanitizeEffort("unknown", "gemini-2.5-flash"));
    }

    @Test
    public void reasoningEffortsExposeXhighOnlyWhenSupported() {
        assertFalse(GeminiNativeClient.INSTANCE.reasoningEfforts("gemini-2.5-flash").length == 4
                && "xhigh".equals(GeminiNativeClient.INSTANCE.reasoningEfforts("gemini-2.5-flash")[3]));
        assertTrue(contains(GeminiNativeClient.INSTANCE.reasoningEfforts("gemini-3-neon"), "xhigh"));
    }

    private static boolean contains(String[] values, String wanted) {
        for (String value : values) {
            if (wanted.equals(value)) return true;
        }
        return false;
    }
}
