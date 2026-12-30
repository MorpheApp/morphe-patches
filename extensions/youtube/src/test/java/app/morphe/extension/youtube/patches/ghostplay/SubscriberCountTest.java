/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7289
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.ghostplay;

import static org.junit.Assert.assertEquals;

import org.json.JSONObject;
import org.junit.Test;

public class SubscriberCountTest {
    @Test
    public void oldAndNewHeaders() throws Exception {
        var old = new JSONObject("""
                {"c4TabbedHeaderRenderer":{"subscriberCountText":{"simpleText":"1 subscriber"}}}
                """);
        assertEquals("1", GhostChannelSearchApi.subscriberCount(old));
        var header = """
                {"pageHeaderRenderer":{"content":{"pageHeaderViewModel":{"metadata":{"contentMetadataViewModel":{
                  "metadataRows":[{"metadataParts":[{"text":{"content":"@channel"}},{"text":{"content":"1.2M subscribers"}}]}]
                }}}}}}
                """;
        assertEquals("1.2M", GhostChannelSearchApi.subscriberCount(new JSONObject(header)));
        assertEquals("1.2M", GhostChannelSearchApi.subscriberCount(new JSONObject(header.replace(
                "\"1.2M subscribers\"", "\"345 videos\"}},{\"text\":{\"content\":\"1.2M subscribers\""))));
        assertEquals("", GhostChannelSearchApi.subscriberCount(new JSONObject(header.replace("1.2M subscribers", "345 videos"))));
        assertEquals("", GhostChannelSearchApi.subscriberCount(null));
    }
}
