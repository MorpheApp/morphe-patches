/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Locale;

public class LoadingAnimationsTest {

    private static final double DELTA = 0.0001;
    private static final double COLOR_DELTA = 0.001;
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
    public void jsonIsValidWithCommaDecimalLocale() throws JSONException {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try {
            JSONArray pageShapes = getGroupItems(LoadingAnimations.pageJson(TEST_COLOR));
            JSONArray color = pageShapes.getJSONObject(1).getJSONObject("c").getJSONArray("k");
            assertEquals(4, color.length());
            assertEquals(1, color.getDouble(0), COLOR_DELTA);
            assertEquals(0x45 / 255.0, color.getDouble(1), COLOR_DELTA);
            assertEquals(0, color.getDouble(2), COLOR_DELTA);
            assertEquals(1, color.getDouble(3), COLOR_DELTA);

            // One keyframe for each shape, and the first shape again so that the loop has no jump.
            JSONArray keyframes = pageShapes.getJSONObject(0).getJSONObject("ks").getJSONArray("k");
            final int last = LoadingAnimations.PAGE_SHAPE_COUNT;
            assertEquals(last + 1, keyframes.length());
            assertEquals(keyframes.getJSONObject(0).getJSONArray("s").toString(),
                    keyframes.getJSONObject(last).getJSONArray("s").toString());

            // Numbers that are not finite are read as strings.
            JSONArray inlinePoints = getGroupItems(LoadingAnimations.inlineJson())
                    .getJSONObject(0).getJSONObject("ks").getJSONObject("k").getJSONArray("v");
            for (int i = 0, length = inlinePoints.length(); i < length; i++) {
                assertEquals(2, inlinePoints.getJSONArray(i).length());
                assertTrue(inlinePoints.getJSONArray(i).get(0) instanceof Number);
                assertTrue(inlinePoints.getJSONArray(i).get(1) instanceof Number);
            }
        } finally {
            Locale.setDefault(previous);
        }
    }

    private static JSONArray getGroupItems(String json) throws JSONException {
        return new JSONObject(json)
                .getJSONArray("layers").getJSONObject(0)
                .getJSONArray("shapes").getJSONObject(0)
                .getJSONArray("it");
    }
}
