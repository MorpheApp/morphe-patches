/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/issues/4847
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Base64;

import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.StreamTag;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.StreamTags;
import app.morphe.extension.shared.patches.AudioTrackTags;

public class AudioTrackTagsTest {

    // Tags of streams of a player response.
    private static final String STABLE_VOLUME = "CggKA2RyYxIBMQ";
    private static final String ORIGINAL_EN = "ChEKBWFjb250EghvcmlnaW5hbAoKCgRsYW5nEgJlbg";
    private static final String ORIGINAL_EN_STABLE_VOLUME = "ChEKBWFjb250EghvcmlnaW5hbAoICgNkcmMSATEKCgoEbGFuZxICZW4";
    private static final String DUBBED_RU = "Cg8KBWFjb250EgZkdWJiZWQKCgoEbGFuZxICcnU";
    private static final String DUBBED_ES_419 = "Cg8KBWFjb250EgZkdWJiZWQKDgoEbGFuZxIGZXMtNDE5";
    private static final String DUBBED_AUTO_DE_DE = "ChQKBWFjb250EgtkdWJiZWQtYXV0bwoNCgRsYW5nEgVkZS1ERQ";

    private static AudioTrackTags tags(String... keyValues) {
        StreamTags.Builder builder = StreamTags.newBuilder();
        for (int i = 0; i < keyValues.length; i += 2) {
            builder.addTags(StreamTag.newBuilder().setKey(keyValues[i]).setValue(keyValues[i + 1]));
        }
        return AudioTrackTags.parse(Base64.getUrlEncoder().withoutPadding()
                .encodeToString(builder.build().toByteArray()));
    }

    @Test
    public void readsTagsOfPlayerResponse() {
        AudioTrackTags stableVolume = AudioTrackTags.parse(STABLE_VOLUME);
        assertEquals("drc=1", stableVolume.toString());
        assertTrue(stableVolume.isStableVolume());
        assertNull(stableVolume.getLanguage());
        assertEquals("drc=1", AudioTrackTags.parse(STABLE_VOLUME + "==").toString());

        AudioTrackTags original = AudioTrackTags.parse(ORIGINAL_EN_STABLE_VOLUME);
        assertEquals("acont=original drc=1 lang=en", original.toString());
        assertEquals("en", original.getLanguage());
        assertTrue(original.isStableVolume());
        assertFalse(AudioTrackTags.parse(ORIGINAL_EN).isStableVolume());

        assertEquals("ru", AudioTrackTags.parse(DUBBED_RU).getLanguage());
        assertEquals("es-419", AudioTrackTags.parse(DUBBED_ES_419).getLanguage());
        assertEquals("acont=dubbed-auto lang=de-DE", AudioTrackTags.parse(DUBBED_AUTO_DE_DE).toString());
    }

    @Test
    public void streamsWithoutTagsHaveNoLanguage() {
        assertNull(AudioTrackTags.parse(null).getLanguage());
        assertNull(AudioTrackTags.parse("").getLanguage());
        assertEquals("", AudioTrackTags.parse(null).toString());
        assertFalse(AudioTrackTags.parse(null).isLanguage("en"));
    }

    @Test
    public void invalidTagsThrow() {
        assertThrows(IllegalArgumentException.class, () -> AudioTrackTags.parse("%%% not tags %%%"));
        assertThrows(IllegalArgumentException.class, () -> AudioTrackTags.parse("CgsK"));
    }

    @Test
    public void matchesLanguages() {
        assertTrue(AudioTrackTags.parse(DUBBED_RU).isLanguage("ru"));
        assertTrue(AudioTrackTags.parse(DUBBED_RU).isLanguage("RU"));
        assertTrue(AudioTrackTags.parse(DUBBED_RU).isLanguage("ru-RU"));
        assertTrue(AudioTrackTags.parse(DUBBED_RU).isLanguage("ru_RU"));
        assertFalse(AudioTrackTags.parse(DUBBED_RU).isLanguage("en"));
        assertFalse(AudioTrackTags.parse(DUBBED_RU).isLanguage("rue"));
        assertFalse(AudioTrackTags.parse(DUBBED_RU).isLanguage(""));

        assertTrue(AudioTrackTags.parse(DUBBED_AUTO_DE_DE).isLanguage("de"));
        assertTrue(AudioTrackTags.parse(DUBBED_AUTO_DE_DE).isLanguage("de-de"));
        assertFalse(AudioTrackTags.parse(DUBBED_AUTO_DE_DE).isLanguage("de-AT"));

        assertTrue(AudioTrackTags.parse(DUBBED_ES_419).isLanguage("es"));
        assertTrue(AudioTrackTags.parse(DUBBED_ES_419).isLanguage("es-419"));
        assertFalse(AudioTrackTags.parse(DUBBED_ES_419).isLanguage("es-ES"));

        assertTrue(tags("lang", "zh-Hans").isLanguage("zh"));
        assertTrue(tags("lang", "zh-Hans").isLanguage("zh-hans"));
        assertFalse(tags("lang", "zh-Hans").isLanguage("zh-Hant"));

        // Hebrew tracks have the old code.
        assertTrue(tags("lang", "iw").isLanguage("he"));
        assertTrue(tags("lang", "iw").isLanguage("iw"));
    }

    @Test
    public void prefersOriginalThenDubsAndDescriptiveLast() {
        int original = AudioTrackTags.parse(ORIGINAL_EN).getContentRank();
        int dubbed = AudioTrackTags.parse(DUBBED_RU).getContentRank();
        int auto = AudioTrackTags.parse(DUBBED_AUTO_DE_DE).getContentRank();
        int descriptive = tags("acont", "descriptive", "lang", "en").getContentRank();
        assertTrue(original > dubbed);
        assertTrue(dubbed > auto);
        assertTrue(auto > descriptive);
    }
}
