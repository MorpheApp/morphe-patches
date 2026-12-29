/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.json.JSONObject;
import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.shared.TestEnvironment;

public class LyricsTuningConfigTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void unusableJsonUsesTheDefaults() throws Exception {
        String defaults = LyricsTuningConfig.DEFAULT_PARAMS_JSON;
        for (String json : new String[]{"", "{", "[]", "null", "{\"blur\": 5, \"scale\": []}", defaults}) {
            LyricsTuningConfig config = LyricsTuningConfig.fromJson(json);
            assertEquals(LyricsTuningConfig.Blur.defaults(), config.blur());
            assertEquals(LyricsTuningConfig.Scroll.defaults(), config.scroll());
            assertArrayEquals(LyricsTuningConfig.Scale.defaults().spotlightAlphas(),
                    config.scale().spotlightAlphas(), 0f);
        }
    }

    @Test
    public void valuesAreLimited() throws Exception {
        LyricsTuningConfig config = LyricsTuningConfig.fromJson(new JSONObject()
                .put("scale", new JSONObject()
                        .put("activeLine", "NaN")
                        .put("inactiveLine", -5)
                        .put("inactiveAlpha", 1e300)
                        .put("browseAlpha", "text"))
                .put("blur", new JSONObject().put("maxDistanceLines", Long.MAX_VALUE))
                .put("scroll", new JSONObject()
                        .put("plainScrollMinMs", 900)
                        .put("plainScrollMaxMs", 0)
                        .put("flipDurationMs", 0))
                .toString());
        LyricsTuningConfig.Scale defaults = LyricsTuningConfig.Scale.defaults();
        assertEquals(defaults.activeLine(), config.scale().activeLine(), 0f);
        assertEquals(0.5f, config.scale().inactiveLine(), 0f);
        assertEquals(1f, config.scale().inactiveAlpha(), 0f);
        assertEquals(defaults.browseAlpha(), config.scale().browseAlpha(), 0f);
        assertEquals(30, config.blur().maxDistanceLines());
        assertEquals(900, config.scroll().plainScrollMaxMs());
        assertEquals(100, config.scroll().flipDurationMs());
    }
}
