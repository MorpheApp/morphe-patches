/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

public final class JsonUtils {

    private JsonUtils() {
    }

    /**
     * @param path Key of each object to go through, and last the key of the object to find.
     * @return The nested object, or null if any part of the path is missing.
     */
    @Nullable
    public static JSONObject findObject(@Nullable JSONObject json, String... path) {
        for (String key : path) {
            if (json == null) {
                return null;
            }
            json = json.optJSONObject(key);
        }
        return json;
    }

    /**
     * @return The object of the array, or null if the array has no object at the index.
     */
    @Nullable
    public static JSONObject findObject(@Nullable JSONArray array, int index) {
        return array == null ? null : array.optJSONObject(index);
    }

    /**
     * @param path Key of each object to go through, and last the key of the array to find.
     * @return The nested array, or null if any part of the path is missing.
     */
    @Nullable
    public static JSONArray findArray(@Nullable JSONObject json, String... path) {
        final int last = path.length - 1;
        JSONObject parent = findObject(json, Arrays.copyOf(path, last));
        return parent == null ? null : parent.optJSONArray(path[last]);
    }

    /**
     * @param path Key of each object to go through, and last the key of the text to find.
     * @return The text as is, or null if any part of the path is missing or if the text is null or blank.
     */
    @Nullable
    public static String findString(@Nullable JSONObject json, String... path) {
        final int last = path.length - 1;
        JSONObject parent = findObject(json, Arrays.copyOf(path, last));
        // On Android the text of a null entry is "null".
        if (parent == null || parent.isNull(path[last])) {
            return null;
        }
        String text = parent.optString(path[last]);
        return text.trim().isEmpty() ? null : text;
    }

    /**
     * @return The objects of the array. Entries that are not an object are left out.
     *         Empty if the array is null.
     */
    public static List<JSONObject> objects(@Nullable JSONArray array) {
        final int length = array == null ? 0 : array.length();
        List<JSONObject> objects = new ArrayList<>(length);
        for (int i = 0; i < length; i++) {
            JSONObject object = array.optJSONObject(i);
            if (object != null) {
                objects.add(object);
            }
        }
        return objects;
    }

    /**
     * @return The trimmed texts of the array. Entries that are null or blank are left out.
     *         Empty if the array is null.
     */
    public static List<String> strings(@Nullable JSONArray array) {
        final int length = array == null ? 0 : array.length();
        List<String> strings = new ArrayList<>(length);
        for (int i = 0; i < length; i++) {
            // On Android the text of a null entry is "null".
            String text = array.isNull(i) ? "" : array.optString(i).trim();
            if (!text.isEmpty()) {
                strings.add(text);
            }
        }
        return strings;
    }

    /**
     * @return The trimmed texts that the objects of the array have for the key, such as the names of artists.
     *         Objects without a text are left out. Empty if the array is null.
     */
    public static List<String> strings(@Nullable JSONArray array, String key) {
        List<String> strings = new ArrayList<>();
        for (JSONObject object : objects(array)) {
            String text = object.isNull(key) ? "" : object.optString(key).trim();
            if (!text.isEmpty()) {
                strings.add(text);
            }
        }
        return strings;
    }

    /**
     * Removes the null entries of the object and of all objects in it, so they are the same as missing ones.
     * Otherwise {@link JSONObject#optString(String)} has the text "null" for them on Android.
     */
    public static void removeNulls(JSONObject json) {
        for (Iterator<String> keys = json.keys(); keys.hasNext(); ) {
            String key = keys.next();
            if (json.isNull(key)) {
                keys.remove();
            } else {
                removeNestedNulls(json.opt(key));
            }
        }
    }

    private static void removeNestedNulls(@Nullable Object value) {
        if (value instanceof JSONObject object) {
            removeNulls(object);
        } else if (value instanceof JSONArray array) {
            for (int i = 0; i < array.length(); i++) {
                removeNestedNulls(array.opt(i));
            }
        }
    }
}
