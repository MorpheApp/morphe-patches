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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.translation.DeepLClient;
import app.morphe.extension.shared.translation.TextTranslator;
import app.morphe.extension.youtube.patches.LiveChatTranslatePatch.TranslationProvider;
import app.morphe.extension.youtube.patches.LiveChatTranslatePatch.TranslationStyle;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Translates foreign-language scrolling comments in batches while preserving custom emojis.
 */
final class NiconicoCommentTranslator {
    private static final int MAX_CACHE_ENTRIES = 2000;
    private static final int MAX_BATCH_MESSAGES = 50;
    private static final int MAX_REQUESTS_IN_FLIGHT = 2;
    private static final int MAX_QUEUED_BATCHES = 16;
    private static final long WORKER_KEEP_ALIVE_SECONDS = 30;
    private static final long MIN_REQUEST_INTERVAL_MS = 700;
    private static final long MIN_BACKOFF_MS = 5_000;
    private static final long MAX_BACKOFF_MS = 120_000;

    private static final Map<String, TextTranslator.Translation> CACHE =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(MAX_CACHE_ENTRIES, true));

    private static final ThreadPoolExecutor EXECUTOR = createExecutor();

    private static final Object REQUEST_LOCK = new Object();
    private static long nextRequestTimeMs;
    private static volatile long retryAfterFailureTimeMs;
    private static volatile long backoffMs = MIN_BACKOFF_MS;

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
        if (missing.isEmpty() || System.currentTimeMillis() < retryAfterFailureTimeMs) {
            onReady.accept(applyCachedTranslations(comments, config, CACHE));
            return;
        }

        try {
            EXECUTOR.execute(() -> {
                List<NiconicoComment> translated = translateBatch(
                        comments, config, CACHE,
                        (texts, language) -> requestTranslations(texts, language, config));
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
     * Pure-Java entry point shared by the async worker and JVM unit tests.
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
                    backoffMs = MIN_BACKOFF_MS;
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    Logger.printInfo(() -> "Comment translation was interrupted", ex);
                    break;
                } catch (Exception ex) {
                    recordFailure(ex);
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
            if (translation != null && shouldShowTranslation(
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
        StringBuilder builder = new StringBuilder();
        for (NiconicoComment.Segment segment : comment.segments()) {
            if (segment.isEmoji()) {
                if (builder.length() > 0) {
                    builder.append(' ');
                }
                continue;
            }
            builder.append(segment.text);
        }
        String text = NiconicoCommentFilter.collapseWhitespace(builder);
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

    static boolean shouldShowTranslation(
            String originalText,
            TextTranslator.Translation translation,
            String targetLanguage,
            String excludedLanguages
    ) {
        String translated = translation.text().trim();
        if (translated.isEmpty() || translated.equalsIgnoreCase(originalText)) {
            return false;
        }
        String detected = translation.detectedLanguage();
        if (detected != null && !detected.isEmpty()) {
            if (languagesMatch(detected, targetLanguage) || isExcludedLanguage(detected, excludedLanguages)) {
                return false;
            }
        }
        return true;
    }

    static boolean isExcludedLanguage(String detectedLanguage, String excludedLanguages) {
        if (excludedLanguages == null || excludedLanguages.isEmpty()) {
            return false;
        }
        for (String excluded : excludedLanguages.split(",")) {
            String trimmed = excluded.trim();
            if (!trimmed.isEmpty() && languagesMatch(detectedLanguage, trimmed)) {
                return true;
            }
        }
        return false;
    }

    static boolean languagesMatch(String first, String second) {
        String a = normalizeLanguage(first);
        String b = normalizeLanguage(second);
        if (a.equals(b)) {
            return true;
        }
        // Keep Simplified and Traditional Chinese distinct.
        if (isChineseScriptVariant(a) && isChineseScriptVariant(b)) {
            return isTraditionalChinese(a) == isTraditionalChinese(b);
        }
        int aDash = a.indexOf('-');
        int bDash = b.indexOf('-');
        if (aDash < 0 && bDash > 0) {
            return b.startsWith(a + '-');
        }
        if (bDash < 0 && aDash > 0) {
            return a.startsWith(b + '-');
        }
        return false;
    }

    private static String normalizeLanguage(String language) {
        String lower = language.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        return switch (lower) {
            case "in" -> "id";
            case "iw" -> "he";
            case "ji" -> "yi";
            case "fil" -> "tl";
            case "nb", "nn" -> "no";
            default -> lower;
        };
    }

    private static boolean isChineseScriptVariant(String lang) {
        return lang.equals("zh-cn") || lang.equals("zh-hans") || lang.equals("zh-sg")
                || lang.equals("zh-tw") || lang.equals("zh-hant") || lang.equals("zh-hk") || lang.equals("zh-mo");
    }

    private static boolean isTraditionalChinese(String lang) {
        return lang.equals("zh-tw") || lang.equals("zh-hant") || lang.equals("zh-hk") || lang.equals("zh-mo");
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

    private static List<TextTranslator.Translation> requestTranslations(
            List<String> texts,
            String language,
            Config config
    ) throws Exception {
        if (config.provider() == TranslationProvider.DEEPL && !config.deepLApiKey().isEmpty()) {
            waitForRequestSlot();
            try {
                return DeepLClient.translateTexts(texts, language, config.deepLApiKey());
            } catch (Exception ex) {
                Logger.printInfo(() -> "DeepL failed, falling back to Google Translate", ex);
            }
        }
        try {
            return TextTranslator.translateTexts(texts, language);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Website translator endpoint failed, using gtx", ex);
        }
        waitForRequestSlot();
        return TextTranslator.translateTextsWithGtx(texts, language);
    }

    private static void waitForRequestSlot() throws InterruptedException {
        final long now = System.currentTimeMillis();
        final long requestTime;
        synchronized (REQUEST_LOCK) {
            requestTime = Math.max(now, nextRequestTimeMs);
            nextRequestTimeMs = requestTime + MIN_REQUEST_INTERVAL_MS;
        }
        if (requestTime > now) {
            Thread.sleep(requestTime - now);
        }
    }

    private static void recordFailure(Throwable throwable) {
        final boolean rateLimited = isRateLimited(throwable);
        final long now = System.currentTimeMillis();
        synchronized (REQUEST_LOCK) {
            if (now >= retryAfterFailureTimeMs) {
                backoffMs = Math.min(rateLimited ? backoffMs * 2 : backoffMs, MAX_BACKOFF_MS);
                retryAfterFailureTimeMs = now + backoffMs;
            }
        }
    }

    private static boolean isRateLimited(@Nullable Throwable throwable) {
        for (Throwable t = throwable; t != null; t = t.getCause()) {
            if (t instanceof TextTranslator.TranslationHttpException httpException
                    && httpException.statusCode == Requester.HTTP_STATUS_CODE_TOO_MANY_REQUESTS) {
                return true;
            }
        }
        return false;
    }
}
