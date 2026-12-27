/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

public class JsonUtilsTest {

    @Test
    public void findsNestedObjectsAndArrays() throws JSONException {
        JSONObject json = new JSONObject("{\"a\":{\"b\":{\"id\":1,\"list\":[{\"id\":2},3]}}}");
        assertEquals(1, JsonUtils.findObject(json, "a", "b").getInt("id"));
        assertSame(json, JsonUtils.findObject(json));

        JSONArray list = JsonUtils.findArray(json, "a", "b", "list");
        assertEquals(2, list.length());
        assertEquals(2, JsonUtils.findObject(list, 0).getInt("id"));
        assertEquals(2, JsonUtils.findArray(json.getJSONObject("a").getJSONObject("b"), "list").length());
    }

    @Test
    public void pathThatIsMissingOrOfAnotherTypeIsNotFound() throws JSONException {
        JSONObject json = new JSONObject("{\"a\":{\"text\":\"b\",\"nothing\":null,\"list\":[1]}}");
        assertNull(JsonUtils.findObject(json, "x", "y", "z"));
        assertNull(JsonUtils.findObject(json, "a", "text"));
        assertNull(JsonUtils.findObject(json, "a", "text", "more"));
        assertNull(JsonUtils.findObject(json, "a", "nothing"));
        assertNull(JsonUtils.findObject(json, "a", "list"));
        assertNull(JsonUtils.findArray(json, "a"));
        assertNull(JsonUtils.findArray(json, "a", "text"));
        assertNull(JsonUtils.findArray(json, "x", "list"));
        assertNull(JsonUtils.findObject((JSONObject) null, "a"));
        assertNull(JsonUtils.findArray(null, "a"));
        assertNull(JsonUtils.findObject((JSONArray) null, 0));
        assertNull(JsonUtils.findObject(json.getJSONObject("a").getJSONArray("list"), 0));
        assertNull(JsonUtils.findObject(json.getJSONObject("a").getJSONArray("list"), 5));
    }

    @Test
    public void findsNestedText() throws JSONException {
        JSONObject json = new JSONObject("{\"title\":\"  Hello  \",\"a\":{\"b\":{\"title\":\"nested\"}}}");
        // Returned as is, since the spaces of lyrics matter.
        assertEquals("  Hello  ", JsonUtils.findString(json, "title"));
        assertEquals("nested", JsonUtils.findString(json, "a", "b", "title"));
    }

    @Test
    public void textThatIsMissingNullOrBlankIsNotFound() throws JSONException {
        JSONObject json = new JSONObject("{\"nothing\":null,\"blank\":\"   \",\"empty\":\"\",\"text\":\"a\"}");
        assertNull(JsonUtils.findString(json, "missing"));
        assertNull(JsonUtils.findString(json, "nothing"));
        assertNull(JsonUtils.findString(json, "blank"));
        assertNull(JsonUtils.findString(json, "empty"));
        assertNull(JsonUtils.findString(json, "missing", "text"));
        assertNull(JsonUtils.findString(json, "text", "text"));
        assertNull(JsonUtils.findString(null, "text"));
    }

    @Test
    public void objectsLeavesOutOtherEntries() throws JSONException {
        List<JSONObject> objects = JsonUtils.objects(new JSONArray("[null,1,\"text\",[{}],{\"id\":3}]"));
        assertEquals(1, objects.size());
        assertEquals(3, objects.get(0).getInt("id"));
    }

    @Test
    public void stringsLeavesOutNullsAndBlanks() {
        JSONArray array = new JSONArray()
                .put("one")
                .put(JSONObject.NULL)
                .put("  ")
                .put(" two ")
                .put("")
                .put(3);
        assertEquals(List.of("one", "two", "3"), JsonUtils.strings(array));
    }

    @Test
    public void removesNullsOfNestedObjects() throws JSONException {
        JSONObject json = new JSONObject(
                "{\"a\":null,\"b\":\"\",\"c\":{\"d\":null,\"e\":1},\"list\":[{\"f\":null},[{\"g\":null,\"h\":2}],null]}");
        JsonUtils.removeNulls(json);
        assertEquals(3, json.length());
        assertEquals(1, json.getJSONObject("c").length());
        assertEquals(0, json.getJSONArray("list").getJSONObject(0).length());
        assertEquals(1, json.getJSONArray("list").getJSONArray(1).getJSONObject(0).length());
    }
}
