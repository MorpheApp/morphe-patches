/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.innertube.utils;

import static org.junit.Assert.assertEquals;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

public class InnertubeTextTest {

    @Test
    public void simpleTextIsPreferred() throws JSONException {
        assertEquals("Simple", InnertubeText.of(
                new JSONObject("{\"simpleText\":\"Simple\",\"runs\":[{\"text\":\"Run\"}]}")));
    }

    @Test
    public void runsAreJoinedAsTheyAre() throws JSONException {
        assertEquals("1.2M views • 3 days ago", InnertubeText.of(new JSONObject(
                "{\"runs\":[{\"text\":\"1.2M views\"},{\"text\":\" • \"},{\"text\":\"3 days ago\"}]}")));
        assertEquals("ab", InnertubeText.of(
                new JSONObject("{\"simpleText\":\"\",\"runs\":[{\"text\":\"a\"},{\"text\":\"b\"}]}")));
    }

    @Test
    public void runsWithoutTextAreLeftOut() throws JSONException {
        assertEquals("ab", InnertubeText.joinRuns(
                new JSONArray("[{\"text\":\"a\"},null,{\"emoji\":{}},\"x\",{\"text\":\"b\"}]")));
    }
}
