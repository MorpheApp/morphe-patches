/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.innertube.utils;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import app.morphe.extension.shared.utils.JsonUtils;

/**
 * Reads the text objects of a JSON response of YouTube.
 */
public final class InnertubeText {

    private InnertubeText() {
    }

    /**
     * Text is either a plain string or a list of runs, depending on the field.
     *
     * @return The text, or an empty string if there is none.
     */
    public static String of(@Nullable JSONObject text) {
        if (text == null) {
            return "";
        }
        String simpleText = text.optString("simpleText");
        return simpleText.isEmpty() ? joinRuns(text.optJSONArray("runs")) : simpleText;
    }

    /**
     * @return The text of all runs, or an empty string if there are none.
     */
    public static String joinRuns(@Nullable JSONArray runs) {
        StringBuilder text = new StringBuilder();
        for (JSONObject run : JsonUtils.objects(runs)) {
            text.append(run.optString("text"));
        }
        return text.toString();
    }
}
