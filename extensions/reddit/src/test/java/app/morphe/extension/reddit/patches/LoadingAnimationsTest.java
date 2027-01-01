/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;

public class LoadingAnimationsTest {

    private static final double DELTA = 0.0001;
    private static final double TARGET_RADIUS = 72.0;
    private static final int TEST_COLOR = 0xFFFF4500;

    @Test
    public void pageShapeRadiiArePositiveAndHitTargetMax() {
        for (int shape = 0; shape < LoadingAnimations.PAGE_SHAPE_COUNT; shape++) {
            double[] radii = LoadingAnimations.pageShapeRadii(shape, TARGET_RADIUS);
            double max = 0.0;
            for (double r : radii) {
                assertTrue("Radius must be positive for shape " + shape, r > 0.0);
                if (r > max) {
                    max = r;
                }
            }
            assertEquals("Max radius mismatch for shape " + shape, TARGET_RADIUS, max, DELTA);
        }
    }

    @Test
    public void jsonIsBalancedFiniteAndUsesDotDecimalsInGermanyLocale() {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try {
            String page = LoadingAnimations.pageJson(TEST_COLOR);
            String inline = LoadingAnimations.inlineJson();

            assertValidJsonShape(page);
            assertValidJsonShape(inline);

            // Verifies appendColor ignores default locale comma decimal separators.
            assertTrue(page.contains("\"k\":[1.000,0.271,0.000,1]"));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    public void inlineJsonKeepsTintLayerNames() {
        String inline = LoadingAnimations.inlineJson();
        assertTrue(inline.contains("\"Shape Layer 4\""));
        assertTrue(inline.contains("\"Ellipse 1\""));
        assertTrue(inline.contains("\"Stroke 1\""));
    }

    private static void assertValidJsonShape(String json) {
        assertFalse(json.contains("NaN"));
        assertFalse(json.contains("Infinity"));

        Deque<Character> stack = new ArrayDeque<>();
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < json.length(); i++) {
            final char c = json.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{' || c == '[') {
                stack.push(c);
            } else if (c == '}' || c == ']') {
                assertFalse("Unmatched closing bracket " + c, stack.isEmpty());
                final char open = stack.pop();
                assertTrue("Mismatched brackets " + open + " and " + c,
                        (open == '{' && c == '}') || (open == '[' && c == ']'));
            }
        }
        assertFalse("Unterminated string", inString);
        assertTrue("Unclosed brackets", stack.isEmpty());

        // Every formatted float in the JSON must use '.' and never a locale comma inside a color array.
        final int colorStart = json.indexOf("\"c\":{\"a\":0,\"k\":[");
        if (colorStart >= 0) {
            final int arrayStart = json.indexOf('[', colorStart);
            final int arrayEnd = json.indexOf(']', arrayStart);
            String[] parts = json.substring(arrayStart + 1, arrayEnd).split(",");
            assertEquals("Color array must have 4 components", 4, parts.length);
            for (String part : parts) {
                assertTrue("Invalid decimal in color component: " + part,
                        part.matches("\\d+(\\.\\d+)?"));
            }
        }
    }
}
