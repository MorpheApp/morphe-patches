/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6129
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.niconicocomments;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.shared.translation.ChatTranslator.TranslationProvider;
import app.morphe.extension.shared.translation.TextTranslator.Translation;
import app.morphe.extension.youtube.patches.LiveChatTranslatePatch.TranslationStyle;

public class NiconicoCommentTranslatorTest {
    private static NiconicoCommentTranslator.Config config(String excluded, TranslationStyle style) {
        return new NiconicoCommentTranslator.Config("en", excluded, TranslationProvider.GOOGLE, style);
    }

    @Test
    public void skipsNonTranslatableComments() {
        assertNull(NiconicoCommentTranslator.extractTranslatableText(
                new NiconicoComment("1", "😂😂", false, 0, 0)));
        assertNull(NiconicoCommentTranslator.extractTranslatableText(
                new NiconicoComment("2", "88888", false, 0, 0)));
        assertNull(NiconicoCommentTranslator.extractTranslatableText(
                new NiconicoComment("3", "https://example.com", false, 0, 0)));
        assertNull(NiconicoCommentTranslator.extractTranslatableText(
                new NiconicoComment("4", ":smile:", List.of(
                        NiconicoComment.Segment.emoji(":smile:", "https://example.com/1.png")
                ), false, 0, 0)));
        assertEquals("おはよう", NiconicoCommentTranslator.extractTranslatableText(
                new NiconicoComment("5", "おはよう:smile:", List.of(
                        NiconicoComment.Segment.text("おはよう"),
                        NiconicoComment.Segment.emoji(":smile:", "https://example.com/1.png")
                ), false, 0, 0)));
    }

    @Test
    public void translatesForeignCommentsCachesResultsAndSkipsSameOrExcludedLanguage() {
        Map<String, Translation> cache = new HashMap<>();
        AtomicInteger calls = new AtomicInteger();
        NiconicoCommentTranslator.Backend backend = (texts, target) -> {
            calls.incrementAndGet();
            return texts.stream().map(text -> switch (text) {
                case "おはよう" -> new Translation("Good morning", "ja");
                case "Hello" -> new Translation("Hello", "en");
                case "안녕하세요" -> new Translation("Hello", "ko");
                default -> new Translation(text, "en");
            }).toList();
        };

        List<NiconicoComment> comments = List.of(
                new NiconicoComment("1", "おはよう", false, 0, 1000),
                new NiconicoComment("2", "Hello", false, 0, 2000),
                new NiconicoComment("3", "안녕하세요", false, 0, 3000),
                new NiconicoComment("4", "😂😂", false, 0, 4000)
        );

        NiconicoCommentTranslator.Config cfg = config("ko", TranslationStyle.TRANSLATED_ONLY);
        List<NiconicoComment> first = NiconicoCommentTranslator.translateBatch(comments, cfg, cache, backend);
        assertEquals(1, calls.get());
        assertEquals("Good morning", first.get(0).text());
        assertEquals("Hello", first.get(1).text());
        // Korean is excluded, so it stays untranslated.
        assertEquals("안녕하세요", first.get(2).text());
        assertEquals("😂😂", first.get(3).text());

        // Second call uses cache with no extra backend calls, even when style changes.
        NiconicoCommentTranslator.Config originalAndTranslated =
                config("ko", TranslationStyle.ORIGINAL_AND_TRANSLATED);
        List<NiconicoComment> second = NiconicoCommentTranslator.translateBatch(
                comments, originalAndTranslated, cache, backend);
        assertEquals(1, calls.get());
        assertEquals("おはよう (Good morning)", second.get(0).text());
    }

    @Test
    public void preservesCustomEmojisWhenTranslating() {
        NiconicoComment comment = new NiconicoComment("1", ":wave:おはよう:heart:", List.of(
                NiconicoComment.Segment.emoji(":wave:", "https://example.com/wave.png"),
                NiconicoComment.Segment.text("おはよう"),
                NiconicoComment.Segment.emoji(":heart:", "https://example.com/heart.png")
        ), true, 0xFF112233, 5000);

        NiconicoComment translatedOnly = NiconicoCommentTranslator.applyTranslation(
                comment, "Good morning", TranslationStyle.TRANSLATED_ONLY);
        assertTrue(translatedOnly.membership());
        assertEquals(0xFF112233, translatedOnly.backgroundColor());
        assertEquals(5000, translatedOnly.videoOffsetMs());
        assertEquals(4, translatedOnly.segments().size());
        assertTrue(translatedOnly.segments().get(0).isEmoji());
        assertEquals("https://example.com/wave.png", translatedOnly.segments().get(0).imageUrl);
        assertEquals(" Good morning", translatedOnly.segments().get(1).text);
        assertTrue(translatedOnly.segments().get(3).isEmoji());
        assertEquals("https://example.com/heart.png", translatedOnly.segments().get(3).imageUrl);

        NiconicoComment translatedAndOriginal = NiconicoCommentTranslator.applyTranslation(
                comment, "Good morning", TranslationStyle.TRANSLATED_AND_ORIGINAL);
        assertEquals("(Good morning) ", translatedAndOriginal.segments().get(0).text);
        assertEquals("https://example.com/wave.png", translatedAndOriginal.segments().get(1).imageUrl);
    }

    @Test
    public void marksOnlyTheTranslatedText() {
        NiconicoComment comment = new NiconicoComment("1", ":wave:おはよう", List.of(
                NiconicoComment.Segment.emoji(":wave:", "https://example.com/wave.png"),
                NiconicoComment.Segment.text("おはよう")
        ), false, 0, 1000);

        assertEquals(List.of(" Good morning"), translatedTexts(comment, TranslationStyle.TRANSLATED_ONLY));
        assertEquals(List.of(" (Good morning)"), translatedTexts(comment, TranslationStyle.ORIGINAL_AND_TRANSLATED));
        assertEquals(List.of("(Good morning) "), translatedTexts(comment, TranslationStyle.TRANSLATED_AND_ORIGINAL));
    }

    private static List<String> translatedTexts(NiconicoComment comment, TranslationStyle style) {
        List<String> texts = new ArrayList<>();
        for (NiconicoComment.Segment segment
                : NiconicoCommentTranslator.applyTranslation(comment, "Good morning", style).segments()) {
            if (segment.translated) texts.add(segment.text);
        }
        return texts;
    }

    @Test
    public void fallsBackToOriginalCommentsOnBackendFailure() {
        Map<String, Translation> cache = new HashMap<>();
        NiconicoComment comment = new NiconicoComment("1", "おはよう", false, 0, 1000);
        List<NiconicoComment> result = NiconicoCommentTranslator.translateBatch(
                List.of(comment),
                config("", TranslationStyle.TRANSLATED_ONLY),
                cache,
                (texts, target) -> {
                    throw new IOException("offline");
                }
        );
        assertEquals(List.of(comment), result);
    }
}
