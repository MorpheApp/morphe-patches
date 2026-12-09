/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6129
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.niconicocomments;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.translation.TextTranslator;
import app.morphe.extension.youtube.patches.ChatTranslator;
import app.morphe.extension.youtube.patches.LiveChatTranslatePatch.TranslationProvider;
import app.morphe.extension.youtube.patches.LiveChatTranslatePatch.TranslationStyle;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Translates foreign-language scrolling comments in batches while preserving custom emojis.
 */
final class NiconicoCommentTranslator {
    private static final int MAX_CACHE_ENTRIES = 2000;
    /** DeepL takes at most 50 texts per request. */
    private static final int MAX_BATCH_MESSAGES = 50;
    private static final int MAX_REQUESTS_IN_FLIGHT = 2;
    private static final int MAX_QUEUED_BATCHES = 16;
    private static final long WORKER_KEEP_ALIVE_SECONDS = 30;

    private static final Map<String, TextTranslator.Translation> CACHE =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(MAX_CACHE_ENTRIES, true));

    private static final ThreadPoolExecutor EXECUTOR = createExecutor();

    interface Backend {
        List<TextTranslator.Translation> translate(List<String> texts, String targetLanguage) throws Exception;
    }

    record Config(
            String targetLanguage,
            String excludedLanguages,
            TranslationProvider provider,
            String deepLApiKey,
            TranslationStyle style
    ) {
    }

    private NiconicoCommentTranslator() {
    }

    private static ThreadPoolExecutor createExecutor() {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                MAX_REQUESTS_IN_FLIGHT,
                MAX_REQUESTS_IN_FLIGHT,
                WORKER_KEEP_ALIVE_SECONDS,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(MAX_QUEUED_BATCHES));
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    /**
     * Translates a batch of comments off the caller thread and invokes {@code onReady} with the result.
     * Falls back to cached/original comments immediately when nothing needs a network call,
     * during failure backoff, or if the worker queue is full.
     */
    static void translateBatchAsync(List<NiconicoComment> comments, Consumer<List<NiconicoComment>> onReady) {
        if (comments.isEmpty()) {
            onReady.accept(comments);
            return;
        }

        final Config config = currentConfig();
        final Set<String> missing = collectUncachedTexts(comments, config, CACHE);
        if (missing.isEmpty() || ChatTranslator.getBackoffRemaining(System.currentTimeMillis()) > 0) {
            onReady.accept(applyCachedTranslations(comments, config, CACHE));
            return;
        }

        try {
            EXECUTOR.execute(() -> {
                List<NiconicoComment> translated = translateBatch(
                        comments, config, CACHE,
                        (texts, language) -> ChatTranslator.translate(
                                texts, language, config.provider(), config.deepLApiKey()));
                onReady.accept(translated);
            });
        } catch (RejectedExecutionException ex) {
            Logger.printDebug(() -> "Translation queue full, showing original comments");
            onReady.accept(applyCachedTranslations(comments, config, CACHE));
        }
    }

    private static Config currentConfig() {
        return new Config(
                TextTranslator.resolveLanguage(Settings.NICONICO_COMMENTS_TRANSLATE_LANGUAGE.get()),
                Settings.NICONICO_COMMENTS_TRANSLATE_EXCLUDE.get(),
                Settings.NICONICO_COMMENTS_TRANSLATE_PROVIDER.get(),
                Settings.NICONICO_COMMENTS_TRANSLATE_DEEPL_API_KEY.get().trim(),
                Settings.NICONICO_COMMENTS_TRANSLATE_STYLE.get()
        );
    }

    /**
     * Translates any uncached comments in {@code comments} using {@code backend} and updates {@code cache}.
     */
    static List<NiconicoComment> translateBatch(
            List<NiconicoComment> comments,
            Config config,
            Map<String, TextTranslator.Translation> cache,
            Backend backend
    ) {
        Set<String> missing = collectUncachedTexts(comments, config, cache);
        if (!missing.isEmpty()) {
            List<List<String>> chunks = splitBatches(new ArrayList<>(missing));
            for (List<String> chunk : chunks) {
                try {
                    List<TextTranslator.Translation> results = backend.translate(chunk, config.targetLanguage());
                    for (int i = 0, size = Math.min(chunk.size(), results.size()); i < size; i++) {
                        cache.put(cacheKey(config, chunk.get(i)), results.get(i));
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    Logger.printInfo(() -> "Comment translation was interrupted", ex);
                    break;
                } catch (Exception ex) {
                    Logger.printInfo(() -> "Could not translate comments to: " + config.targetLanguage(), ex);
                    break;
                }
            }
        }
        return applyCachedTranslations(comments, config, cache);
    }

    private static Set<String> collectUncachedTexts(
            List<NiconicoComment> comments,
            Config config,
            Map<String, TextTranslator.Translation> cache
    ) {
        Set<String> missing = new LinkedHashSet<>();
        for (NiconicoComment comment : comments) {
            String text = extractTranslatableText(comment);
            if (text != null && !cache.containsKey(cacheKey(config, text))) {
                missing.add(text);
            }
        }
        return missing;
    }

    private static List<NiconicoComment> applyCachedTranslations(
            List<NiconicoComment> comments,
            Config config,
            Map<String, TextTranslator.Translation> cache
    ) {
        List<NiconicoComment> result = new ArrayList<>(comments.size());
        for (NiconicoComment comment : comments) {
            String sourceText = extractTranslatableText(comment);
            if (sourceText == null) {
                result.add(comment);
                continue;
            }
            TextTranslator.Translation translation = cache.get(cacheKey(config, sourceText));
            if (translation != null && ChatTranslator.isTranslated(
                    sourceText, translation, config.targetLanguage(), config.excludedLanguages())) {
                result.add(applyTranslation(comment, translation.text().trim(), config.style()));
            } else {
                result.add(comment);
            }
        }
        return result;
    }

    private static String cacheKey(Config config, String text) {
        return config.provider().name() + ':' + config.targetLanguage() + ':' + text;
    }

    /**
     * Extracts the plain text of a comment for translation, excluding custom emoji segments.
     *
     * @return The text to translate, or null if the comment has no translatable words.
     */
    @Nullable
    static String extractTranslatableText(NiconicoComment comment) {
        String text = NiconicoCommentFilter.getText(comment);
        if (text.isEmpty() || (text.startsWith("http") && text.indexOf(' ') < 0)) {
            return null;
        }
        String withoutEmojis = NiconicoCommentFilter.stripUnicodeEmojis(text);
        return hasLetter(withoutEmojis) ? text : null;
    }

    private static boolean hasLetter(String text) {
        for (int i = 0, length = text.length(); i < length; ) {
            int cp = text.codePointAt(i);
            if (Character.isLetter(cp)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    /**
     * Builds a translated comment while preserving custom emoji image segments.
     */
    static NiconicoComment applyTranslation(
            NiconicoComment original,
            String translatedText,
            TranslationStyle style
    ) {
        List<NiconicoComment.Segment> segments = new ArrayList<>();
        if (style == TranslationStyle.ORIGINAL_AND_TRANSLATED) {
            segments.addAll(original.segments());
            segments.add(NiconicoComment.Segment.text(" (" + translatedText + ")"));
        } else if (style == TranslationStyle.TRANSLATED_AND_ORIGINAL) {
            segments.add(NiconicoComment.Segment.text("(" + translatedText + ") "));
            segments.addAll(original.segments());
        } else {
            List<NiconicoComment.Segment> leadingEmojis = new ArrayList<>();
            List<NiconicoComment.Segment> trailingEmojis = new ArrayList<>();
            boolean seenText = false;
            for (NiconicoComment.Segment segment : original.segments()) {
                if (segment.isEmoji()) {
                    if (seenText) {
                        trailingEmojis.add(segment);
                    } else {
                        leadingEmojis.add(segment);
                    }
                } else if (!segment.text.trim().isEmpty()) {
                    seenText = true;
                }
            }
            segments.addAll(leadingEmojis);
            if (!leadingEmojis.isEmpty()) {
                segments.add(NiconicoComment.Segment.text(" " + translatedText));
            } else {
                segments.add(NiconicoComment.Segment.text(translatedText));
            }
            if (!trailingEmojis.isEmpty()) {
                segments.add(NiconicoComment.Segment.text(" "));
                segments.addAll(trailingEmojis);
            }
        }

        StringBuilder fullText = new StringBuilder();
        for (NiconicoComment.Segment segment : segments) {
            fullText.append(segment.text);
        }
        return new NiconicoComment(
                original.id(),
                fullText.toString(),
                segments,
                original.membership(),
                original.backgroundColor(),
                original.videoOffsetMs()
        );
    }

    private static List<List<String>> splitBatches(List<String> texts) {
        List<List<String>> batches = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int currentChars = 0;
        for (String text : texts) {
            final int length = text.length() + 1;
            if (!current.isEmpty() && (current.size() >= MAX_BATCH_MESSAGES
                    || currentChars + length > TextTranslator.MAXIMUM_BATCH_CHARACTERS)) {
                batches.add(current);
                current = new ArrayList<>();
                currentChars = 0;
            }
            current.add(text);
            currentChars += length;
        }
        if (!current.isEmpty()) {
            batches.add(current);
        }
        return batches;
    }
}
