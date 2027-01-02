/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

public class JsonDictModelTest {

    private static JSONObject defaults() throws JSONException {
        // The same calls as the configs, where 1f becomes 1 and 0.78f becomes 0.7799999713897705.
        return new JSONObject(new JSONObject()
                .put("scale", new JSONObject().put("activeLine", 1f).put("inactiveLine", 0.78f)
                        .put("stops", new JSONArray().put(0).put(0.35f)))
                .put("cover", new JSONObject().put("style", "vinyl").put("shadow", true))
                .toString());
    }

    @Test
    public void unusableJsonIsTheDefault() throws JSONException {
        String expected = defaults().toString();
        for (String raw : new String[]{"", "{", "[]", "null", "{\"scale\": 5}"}) {
            assertEquals(raw, expected, JsonDictModel.parse(raw, defaults()).toString());
        }
    }

    @Test
    public void storedValuesAreKeptIfOthersAreMissing() throws JSONException {
        JSONObject parsed = JsonDictModel.parse(
                "{\"scale\": {\"inactiveLine\": 0.5, \"activeLine\": \"big\", \"stops\": 1}}", defaults());
        assertEquals(0.5, parsed.getJSONObject("scale").getDouble("inactiveLine"), 0);
        assertEquals(1, parsed.getJSONObject("scale").getInt("activeLine"));
        assertEquals(2, parsed.getJSONObject("scale").getJSONArray("stops").length());
        assertEquals("vinyl", parsed.getJSONObject("cover").getString("style"));
    }

    @Test
    public void numbersAreShownAsWritten() throws JSONException {
        JSONObject scale = defaults().getJSONObject("scale");
        assertEquals("1", JsonDictModel.format(scale.get("activeLine")));
        assertEquals("0.78", JsonDictModel.format(scale.get("inactiveLine")));
        assertEquals("0, 0.35", JsonDictModel.format(scale.get("stops")));
        assertEquals("0.0005", JsonDictModel.format((double) 0.0005f));
        assertEquals("0.123456789", JsonDictModel.format(0.123456789));
        assertEquals("16777217", JsonDictModel.format(16777217));
        assertEquals("2500", JsonDictModel.format(2500));
    }

    @Test
    public void uneditedDefaultsStayTheDefault() throws JSONException {
        JSONObject scale = defaults().getJSONObject("scale");
        for (String key : new String[]{"activeLine", "inactiveLine", "stops"}) {
            Object value = scale.get(key);
            assertEquals(value, JsonDictModel.parseEdited(value, JsonDictModel.format(value)));
        }
    }

    @Test
    public void defaultThatIsAWholeNumberCanBeEditedToAFraction() throws JSONException {
        assertEquals(0.95, JsonDictModel.parseEdited(defaults().getJSONObject("scale").get("activeLine"), "0.95"));
        assertEquals("[0,4.5]", JsonDictModel.parseEdited(new JSONArray("[1, 2]"), "0, 4.5").toString());
        assertEquals("[\"x\",\"2\"]", JsonDictModel.parseEdited(new JSONArray("[\"a\"]"), "x, 2").toString());
    }

    @Test
    public void textThatIsNotANumberIsRefused() throws JSONException {
        JSONArray numbers = new JSONArray("[0.1, 0.9]");
        for (String text : new String[]{"", "-", "1.2.3", "NaN", "Infinity"}) {
            assertThrows(text, NumberFormatException.class, () -> JsonDictModel.parseEdited(10, text));
        }
        assertThrows(NumberFormatException.class, () -> JsonDictModel.parseEdited(numbers, "0.1, bad"));
    }
}
