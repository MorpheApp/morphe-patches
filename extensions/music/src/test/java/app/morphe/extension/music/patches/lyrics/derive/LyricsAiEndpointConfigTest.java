/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig.Feature;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Before;
import org.junit.Test;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;

public class LyricsAiEndpointConfigTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
        Settings.LYRICS_AI_ENDPOINT_SLOTS.resetToDefault();
    }

    @Test
    public void featureWithoutSlotFallsBackToTheSharedEndpoint() {
        assertNull(LyricsAiEndpointConfig.saved(Feature.ROMANIZATION));
        assertEquals(LyricsAiEndpointConfig.Endpoint.shared(),
                LyricsAiEndpointConfig.effective(Feature.ROMANIZATION));
    }

    @Test
    public void savedSlotOverridesTheSharedEndpointForItsFeatureOnly() {
        LyricsAiEndpointConfig.Endpoint slot = new LyricsAiEndpointConfig.Endpoint(
                "https://example.test/v1/chat/completions", "key", "test-model",
                "{}", "{\"temperature\":0.2}", "high");
        LyricsAiEndpointConfig.save(Feature.TRANSLATION, slot);

        assertEquals(slot, LyricsAiEndpointConfig.saved(Feature.TRANSLATION));
        assertEquals(slot, LyricsAiEndpointConfig.effective(Feature.TRANSLATION));
        assertNull(LyricsAiEndpointConfig.saved(Feature.SECTION));
        assertEquals(LyricsAiEndpointConfig.Endpoint.shared(),
                LyricsAiEndpointConfig.effective(Feature.SECTION));
    }

    @Test
    public void fourFeaturesKeepIndependentSlots() {
        for (Feature feature : Feature.values()) {
            LyricsAiEndpointConfig.save(feature, new LyricsAiEndpointConfig.Endpoint(
                    "https://" + feature.key + ".test", feature.key + "-key",
                    feature.key + "-model", "", "", ""));
        }
        for (Feature feature : Feature.values()) {
            LyricsAiEndpointConfig.Endpoint saved = LyricsAiEndpointConfig.saved(feature);
            assertEquals(feature.key + "-model", saved.model());
            assertEquals(feature.key + "-key", saved.apiToken());
        }
    }

    @Test
    public void clearingOneSlotKeepsTheOthers() {
        LyricsAiEndpointConfig.save(Feature.SHARE, new LyricsAiEndpointConfig.Endpoint(
                "https://share.test", "", "share-model", "", "", ""));
        LyricsAiEndpointConfig.save(Feature.SECTION, new LyricsAiEndpointConfig.Endpoint(
                "https://section.test", "", "section-model", "", "", ""));
        LyricsAiEndpointConfig.clear(Feature.SHARE);

        assertNull(LyricsAiEndpointConfig.saved(Feature.SHARE));
        assertEquals("section-model", LyricsAiEndpointConfig.saved(Feature.SECTION).model());
    }

    @Test
    public void oldSlotWithoutProtocolDefaultsToOpenAiCompatible() {
        Settings.LYRICS_AI_ENDPOINT_SLOTS.save("{\"translation\":{"
                + "\"baseUrl\":\"https://example.test/v1\","
                + "\"apiToken\":\"key\","
                + "\"model\":\"test-model\","
                + "\"extraHeaders\":\"{}\","
                + "\"extraBody\":\"{}\","
                + "\"reasoningEffort\":\"high\"}}");
        LyricsAiEndpointConfig.Endpoint saved = LyricsAiEndpointConfig.saved(Feature.TRANSLATION);
        assertEquals(AiProtocol.OPENAI_COMPATIBLE, saved.protocol());
    }

    @Test
    public void malformedStoredSlotsFallBackToTheSharedEndpoint() {
        Settings.LYRICS_AI_ENDPOINT_SLOTS.save("{not json");
        assertNull(LyricsAiEndpointConfig.saved(Feature.SHARE));
        assertEquals(LyricsAiEndpointConfig.Endpoint.shared(),
                LyricsAiEndpointConfig.effective(Feature.SHARE));
    }
}
