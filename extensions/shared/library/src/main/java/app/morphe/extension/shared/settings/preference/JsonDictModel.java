/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Pure JSON helpers for {@link JsonDictDialog}. */
public final class JsonDictModel {

    private JsonDictModel() {
    }

    /** Parses a stored object, falling back to the default when the value is unusable. */
    public static JSONObject parse(@Nullable String raw, @Nullable String fallback) {
        JSONObject defaults = tryParse(fallback);
        JSONObject parsed = tryParse(raw);
        return parsed != null && fitsShape(parsed, defaults)
                ? parsed : (defaults != null ? defaults : new JSONObject());
    }

    private static boolean fitsShape(@Nullable JSONObject parsed, @Nullable JSONObject defaults) {
        if (parsed == null || defaults == null) return false;
        for (Iterator<String> it = defaults.keys(); it.hasNext(); ) {
            String key = it.next();
            Object expected = defaults.opt(key);
            Object actual = parsed.opt(key);
            if (expected instanceof JSONObject) {
                if (!(actual instanceof JSONObject)
                        || !fitsShape((JSONObject) actual, (JSONObject) expected)) return false;
            } else if (expected instanceof JSONArray && !(actual instanceof JSONArray)) {
                return false;
            }
        }
        return true;
    }

    @Nullable
    private static JSONObject tryParse(@Nullable String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            return new JSONObject(raw.trim());
        } catch (JSONException ex) {
            return null;
        }
    }

    /** Text shown in the editor for a value, with array items separated by commas. */
    public static String format(@Nullable Object value) {
        if (value == null || value == JSONObject.NULL) return "";
        if (value instanceof JSONArray array) {
            List<String> parts = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) {
                parts.add(String.valueOf(array.opt(i)));
            }
            return String.join(", ", parts);
        }
        return String.valueOf(value);
    }

    /** Parses an edited field back to the type of the original value, keeping it on a typo. */
    public static Object parseEdited(@Nullable Object original, String edited) {
        String text = edited.trim();
        if (original instanceof Boolean) return Boolean.parseBoolean(text);
        if (original instanceof Integer) {
            try {
                return Integer.parseInt(text);
            } catch (NumberFormatException ignored) {
            }
        } else if (original instanceof Long) {
            try {
                return Long.parseLong(text);
            } catch (NumberFormatException ignored) {
            }
        } else if (original instanceof Number) {
            try {
                return Double.parseDouble(text);
            } catch (NumberFormatException ignored) {
            }
        } else if (original instanceof JSONArray array) {
            return parseArray(array, text);
        } else if (original instanceof JSONObject) {
            try {
                return new JSONObject(text);
            } catch (JSONException ignored) {
            }
        } else {
            return text;
        }
        return original;
    }

    private static JSONArray parseArray(JSONArray original, String text) {
        if (text.isEmpty()) return new JSONArray();
        boolean numbers = false;
        for (int i = 0; i < original.length(); i++) {
            if (original.opt(i) instanceof Number) {
                numbers = true;
                break;
            }
        }
        try {
            JSONArray result = new JSONArray();
            for (String part : text.split(",")) {
                String item = part.trim();
                if (item.isEmpty()) continue;
                if (numbers) {
                    try {
                        result.put(Double.parseDouble(item));
                    } catch (NumberFormatException ex) {
                        return original;
                    }
                } else {
                    result.put(item);
                }
            }
            return result;
        } catch (JSONException ex) {
            return original;
        }
    }
}
