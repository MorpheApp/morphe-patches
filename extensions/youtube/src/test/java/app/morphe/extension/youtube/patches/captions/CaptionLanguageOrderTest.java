package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;
import java.util.Locale;

public class CaptionLanguageOrderTest {
    @Test
    public void legacyOrderSkipsInactiveSlotsWithoutEnablingDormantFallbacks() {
        assertEquals(List.of(), CaptionLanguage.legacyOrder("off", "tr", "en"));
        assertEquals(List.of("video"), CaptionLanguage.legacyOrder("video", "tr", "en"));
        assertEquals(List.of("en", "tr"), CaptionLanguage.legacyOrder("en", "off", "tr"));
    }

    @Test
    public void savedOrderCanBeEmptyAndPreservesRegionalVariantsAndOriginalLanguage() {
        assertEquals(List.of(), CaptionLanguage.parseOrder(""));
        assertEquals(List.of("en-us", "video", "en-gb"), CaptionLanguage.parseOrder("en-US,video,en-GB"));
        assertEquals(List.of("en", "tr"), CaptionLanguage.parseOrder("en,EN,tr"));
        assertEquals(List.of("tr-tr", "video", "en-us"), CaptionLanguage.orderedTargets(
                Locale.forLanguageTag("tr-TR"), List.of("default", "video", "en-us")));
    }
}
