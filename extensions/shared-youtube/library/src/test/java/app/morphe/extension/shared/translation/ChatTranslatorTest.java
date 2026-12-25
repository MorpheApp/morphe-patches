/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6129
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.translation;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.morphe.extension.shared.translation.TextTranslator.Translation;

public class ChatTranslatorTest {
    @Test
    public void matchesLanguagesAndRegionalVariants() {
        assertTrue(ChatTranslator.languagesMatch("en", "EN-US"));
        assertTrue(ChatTranslator.languagesMatch("pt-BR", "pt"));
        assertTrue(ChatTranslator.languagesMatch("zh_TW", "zh-tw"));
        assertFalse(ChatTranslator.languagesMatch("zh-TW", "zh-CN"));
        assertFalse(ChatTranslator.languagesMatch("en", "es"));
        assertTrue(ChatTranslator.isExcludedLanguage("ja", "en, ja"));
        assertTrue(ChatTranslator.isExcludedLanguage("zh-CN", "zh"));
        assertFalse(ChatTranslator.isExcludedLanguage("ko", "en, ja"));
        assertFalse(ChatTranslator.isExcludedLanguage("ko", ""));
    }

    @Test
    public void showsOnlyTranslationsOfForeignMessages() {
        assertTrue(ChatTranslator.isTranslated("おはよう", new Translation("Good morning", "ja"), "en", ""));
        assertTrue(ChatTranslator.isTranslated("おはよう", new Translation("Good morning", null), "en", ""));
        assertFalse(ChatTranslator.isTranslated("Hello", new Translation("hello", "en"), "en", ""));
        assertFalse(ChatTranslator.isTranslated("Hi there", new Translation("Hello there", "en"), "en-US", ""));
        assertFalse(ChatTranslator.isTranslated("おはよう", new Translation("Good morning", "ja"), "en", "ko, ja"));
        assertFalse(ChatTranslator.isTranslated("おはよう", new Translation("  ", "ja"), "en", ""));
    }
}
