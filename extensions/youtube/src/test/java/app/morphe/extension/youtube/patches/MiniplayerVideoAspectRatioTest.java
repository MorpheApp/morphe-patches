package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MiniplayerVideoAspectRatioTest {
    @Test
    public void feedPreviewsDoNotChangeTheRegularVideoRatio() {
        var ratios = new MiniplayerVideoAspectRatio();
        ratios.put("playing", 1920, 1080);
        ratios.put("portraitPreview", 1080, 1920);
        ratios.put("squarePreview", 720, 720);
        assertEquals(16f / 9f, ratios.get("playing"), 0.0001f);
        assertEquals(9f / 16f, ratios.get("portraitPreview"), 0.0001f);
        assertEquals(1f, ratios.get("squarePreview"), 0.0001f);
    }

    @Test
    public void queuedVideoFormatsAreAvailableWhenPlaybackChanges() {
        var ratios = new MiniplayerVideoAspectRatio();
        ratios.put("next", 1080, 1920);
        assertEquals(16f / 9f, ratios.get("unknown"), 0.0001f);
        assertEquals(9f / 16f, ratios.get("next"), 0.0001f);
        ratios.put("next", 0, 0);
        assertEquals(9f / 16f, ratios.get("next"), 0.0001f);
    }

    @Test
    public void cacheIsBoundedAndRetainsRecentlyUsedRatios() {
        var ratios = new MiniplayerVideoAspectRatio();
        ratios.put("playing", 1080, 1920);
        ratios.put("stale", 720, 720);
        for (int i = 0; i < 128; i++) {
            ratios.put("preview" + i, 720, 720);
            assertEquals(9f / 16f, ratios.get("playing"), 0.0001f);
        }
        assertEquals(16f / 9f, ratios.get("stale"), 0.0001f);
    }
}
