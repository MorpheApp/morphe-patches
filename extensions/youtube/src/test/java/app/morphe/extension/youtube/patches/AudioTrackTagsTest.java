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

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import app.morphe.extension.shared.patches.AudioTrackTags;

public class AudioTrackTagsTest {

    /** Tags as the player response gives them: base64url of repeated field 1 {1: key, 2: value}. */
    private static String protoTags(String... keyValues) {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        for (int i = 0; i < keyValues.length; i += 2) {
            ByteArrayOutputStream pair = new ByteArrayOutputStream();
            writeString(pair, 1, keyValues[i]);
            writeString(pair, 2, keyValues[i + 1]);
            byte[] bytes = pair.toByteArray();
            message.write(0x0A);
            message.write(bytes.length);
            message.write(bytes, 0, bytes.length);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(message.toByteArray());
    }

    private static void writeString(ByteArrayOutputStream out, int field, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        out.write(field << 3 | 2);
        out.write(bytes.length);
        out.write(bytes, 0, bytes.length);
    }

    @Test
    public void readsTheKnownPlayerResponseExample() {
        // "drc=1", the tag of the stable volume streams.
        Map<String, String> tags = AudioTrackTags.parse("CggKA2RyYxIBMQ");
        assertEquals(Map.of("drc", "1"), tags);
        assertEquals(tags, AudioTrackTags.parse("CggKA2RyYxIBMQ=="));
    }

    @Test
    public void readsLanguageAndKindFromProtoTags() {
        String xtags = protoTags("acont", "dubbed", "lang", "ru");
        assertEquals("ru", AudioTrackTags.language(xtags));
        assertEquals("acont=dubbed lang=ru", AudioTrackTags.describe(xtags));
    }

    @Test
    public void readsLanguageFromUrlTags() {
        assertEquals("ru", AudioTrackTags.language("acont=dubbed:lang=ru"));
        assertEquals("en-US", AudioTrackTags.language("acont=original:lang=en-US"));
        assertEquals("de", AudioTrackTags.language("lang=de"));
    }

    @Test
    public void streamsWithoutTagsHaveNoLanguage() {
        assertNull(AudioTrackTags.language(null));
        assertNull(AudioTrackTags.language(""));
        assertNull(AudioTrackTags.language("CggKA2RyYxIBMQ"));
        assertEquals("-", AudioTrackTags.describe(null));
    }

    @Test
    public void tagsInNeitherFormThrow() {
        assertThrows(IllegalArgumentException.class, () -> AudioTrackTags.parse("%%% not tags %%%"));
        assertThrows(IllegalArgumentException.class, () -> AudioTrackTags.parse("CgsK"));
    }

    @Test
    public void matchesLanguages() {
        assertTrue(AudioTrackTags.matchesLanguage("ru", "ru"));
        assertTrue(AudioTrackTags.matchesLanguage("ru-RU", "ru"));
        assertTrue(AudioTrackTags.matchesLanguage("ru", "RU"));
        assertTrue(AudioTrackTags.matchesLanguage("ru", "ru_RU"));
        assertTrue(AudioTrackTags.matchesLanguage("pt-BR", "pt-br"));
        assertFalse(AudioTrackTags.matchesLanguage("pt-PT", "pt-BR"));
        assertFalse(AudioTrackTags.matchesLanguage("en", "ru"));
        assertFalse(AudioTrackTags.matchesLanguage("rue", "ru"));
        assertFalse(AudioTrackTags.matchesLanguage(null, "ru"));
        assertFalse(AudioTrackTags.matchesLanguage("ru", " "));
    }

    @Test
    public void prefersOriginalThenDubsAndDescriptiveLast() {
        int original = AudioTrackTags.contentRank(protoTags("acont", "original", "lang", "ru"));
        int dubbed = AudioTrackTags.contentRank(protoTags("acont", "dubbed", "lang", "ru"));
        int auto = AudioTrackTags.contentRank(protoTags("acont", "dubbed-auto", "lang", "ru"));
        int descriptive = AudioTrackTags.contentRank(protoTags("acont", "descriptive", "lang", "ru"));
        assertTrue(original > dubbed);
        assertTrue(dubbed > auto);
        assertTrue(auto > descriptive);
    }
}
