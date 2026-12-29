/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import app.morphe.extension.shared.Logger;

/** Pure JSON helpers for {@link JsonDictDialog}. */
public final class JsonDictModel {

    private JsonDictModel() {
    }

    /** The stored values with the keys of the defaults. A missing or unusable value is the default one. */
    public static JSONObject parse(String raw, JSONObject defaults) throws JSONException {
        JSONObject stored;
        try {
            stored = new JSONObject(raw);
        } catch (JSONException ex) {
            Logger.printDebug(() -> "Stored value is not a JSON object, using the defaults", ex);
            return defaults;
        }
        return withDefaults(stored, defaults);
    }

    private static JSONObject withDefaults(JSONObject stored, JSONObject defaults) throws JSONException {
        JSONObject merged = new JSONObject();
        for (Iterator<String> it = defaults.keys(); it.hasNext(); ) {
            String key = it.next();
            Object defaultValue = defaults.get(key);
            Object value = stored.opt(key);
            if (!isSameType(value, defaultValue)) {
                merged.put(key, defaultValue);
            } else if (defaultValue instanceof JSONObject section) {
                merged.put(key, withDefaults((JSONObject) value, section));
            } else {
                merged.put(key, value);
            }
        }
        return merged;
    }

    private static boolean isSameType(@Nullable Object value, Object defaultValue) {
        // Whether a number is an int or a double only depends on how it was written.
        return defaultValue instanceof Number
                ? value instanceof Number number && Double.isFinite(number.doubleValue())
                : defaultValue.getClass().isInstance(value);
    }

    /** Text shown in the editor for a value, with array items separated by commas. */
    public static String format(Object value) {
        if (value instanceof JSONArray array) {
            List<String> parts = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) {
                parts.add(format(array.opt(i)));
            }
            return String.join(", ", parts);
        }
        if (value instanceof Number number) {
            // JSON has no floats: 0.78f is stored as 0.7799999713897705.
            final float asFloat = number.floatValue();
            String text = asFloat == number.doubleValue() ? Float.toString(asFloat) : number.toString();
            return new BigDecimal(text).stripTrailingZeros().toPlainString();
        }
        return String.valueOf(value);
    }

    /**
     * Parses an edited field to the type of the default value.
     *
     * @throws NumberFormatException If the text is not a number, but has to be one.
     */
    public static Object parseEdited(Object defaultValue, String edited) {
        String text = edited.trim();
        if (text.equals(format(defaultValue))) {
            // Exactly the default, so a setting with only default values counts as not changed.
            return defaultValue;
        }
        if (defaultValue instanceof Number) {
            return parseNumber(text);
        }
        if (defaultValue instanceof JSONArray array) {
            final boolean numbers = array.opt(0) instanceof Number;
            JSONArray result = new JSONArray();
            for (String part : text.split(",")) {
                String item = part.trim();
                if (!item.isEmpty()) {
                    result.put(numbers ? (Object) parseNumber(item) : item);
                }
            }
            return result;
        }
        return text;
    }

    /** Always a double, since a default such as 1 can be a whole number only by chance. */
    private static Double parseNumber(String text) {
        final double number = Double.parseDouble(text);
        if (!Double.isFinite(number)) {
            throw new NumberFormatException("Not finite: " + text);
        }
        return number;
    }
}
