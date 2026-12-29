/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class JsonDictModelTest {

    @Test
    public void unusableJsonFallsBackToDefault() throws Exception {
        String fallback = "{\"blur\": {\"maxDistanceLines\": 10}}";
        for (String raw : new String[]{null, "", "{", "[]", "null", "{\"blur\": 5}"}) {
            JSONObject parsed = JsonDictModel.parse(raw, fallback);
            assertEquals(10, parsed.getJSONObject("blur").getInt("maxDistanceLines"));
        }
    }

    @Test
    public void formatRoundTripsScalarsAndArrays() throws Exception {
        assertEquals("0.035", JsonDictModel.format(0.035));
        assertEquals("-2", JsonDictModel.format(-2));
        assertEquals("true", JsonDictModel.format(true));
        assertEquals("charcoal", JsonDictModel.format("charcoal"));
        assertEquals("0.1, 0.9", JsonDictModel.format(new JSONArray("[0.1, 0.9]")));
        assertEquals("", JsonDictModel.format(new JSONArray()));

        assertEquals(0.035, (Double) JsonDictModel.parseEdited(0.035, "0.035"), 0);
        assertEquals(-2, JsonDictModel.parseEdited(-2, "-2"));
        assertEquals(10L, JsonDictModel.parseEdited(10L, "10"));
        assertEquals(true, JsonDictModel.parseEdited(true, "true"));
        assertEquals("ivory", JsonDictModel.parseEdited("charcoal", "ivory"));
        assertTrue(JsonDictModel.parseEdited(false, "true") instanceof Boolean);
        assertEquals("0.1, 0.9", JsonDictModel.format(
                (JSONArray) JsonDictModel.parseEdited(new JSONArray("[0.1, 0.9]"), "0.1,0.9")));
    }

    @Test
    public void typoKeepsTheOriginalValue() throws Exception {
        JSONArray array = new JSONArray("[0.1, 0.9]");
        JSONObject object = new JSONObject("{\"a\": 1}");
        assertEquals(0.035, (Double) JsonDictModel.parseEdited(0.035, "nope"), 0);
        assertEquals(10, JsonDictModel.parseEdited(10, "1.5"));
        assertEquals(array.toString(),
                ((JSONArray) JsonDictModel.parseEdited(array, "bad, text")).toString());
        assertEquals(object.toString(),
                ((JSONObject) JsonDictModel.parseEdited(object, "{")).toString());
    }

    @Test
    public void arrayItemsFollowTheOriginalElementType() throws Exception {
        JSONArray numbers = new JSONArray("[1, 2]");
        JSONArray parsedNumbers = (JSONArray) JsonDictModel.parseEdited(numbers, "3, 4.5");
        assertEquals(2, parsedNumbers.length());
        assertEquals(3.0, parsedNumbers.getDouble(0), 0);
        assertEquals(4.5, parsedNumbers.getDouble(1), 0);

        JSONArray words = new JSONArray("[\"a\", \"b\"]");
        JSONArray parsedWords = (JSONArray) JsonDictModel.parseEdited(words, "x, y");
        assertEquals("x", parsedWords.getString(0));
        assertEquals("y", parsedWords.getString(1));
    }
}
