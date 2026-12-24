/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7044
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.CharacterStyle;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.ReplacementSpan;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.translation.TextTranslator;

/**
 * Translates the comments of YouTube and YouTube Music as they are shown.
 * <p>
 * The body of a comment is a Litho text, recognized by the path of its component the same way
 * the copy text patch of YouTube recognizes it. A comment that is not translated yet gets a
 * {@link PendingCommentSpan}. The comments on screen are translated in the background with one
 * request, and {@link LithoRelayoutPatch} then lays the comment out again, which loads the text
 * again as the translated comment. A comment that is still not translated a while after it is
 * loaded is only translated while it is on screen, as scrolling can load many comments that are
 * never shown.
 * <p>
 * Only Litho texts are translated. Comments drawn by RenderNext give only the identifier of
 * the whole element, so their body cannot be told apart from the author and the buttons.
 */
@SuppressWarnings("unused")
public final class BaseCommentTranslatePatch {

    public enum TranslationStyle {
        /** The original, then the translation in parentheses on its own line. */
        ORIGINAL_AND_TRANSLATED,
        /** Only the translation is shown. */
        TRANSLATED_ONLY,
    }

    /**
     * Makes the translation requests of an app, with its provider and settings.
     */
    public interface Translator {
        List<TextTranslator.Translation> translate(List<String> texts, String language)
                throws Exception;

        /**
         * @return Milliseconds until requests are made again after a failure, or 0 or less
         * if they can be made now.
         */
        default long getBackoffRemaining(long now) {
            return 0;
        }
    }

    /**
     * The settings of an app, read again for every comment so changes apply to new comments.
     *
     * @param language The target language setting value, such as {@code default} or {@code it}.
     * @param excludedLanguages Comma separated language codes that are not translated.
     */
    public record Config(boolean enabled, TranslationStyle style, String language,
                         String excludedLanguages, Translator translator) {
        int configHash() {
            return Objects.hash(style, language, excludedLanguages);
        }
    }

    /**
     * The comment text is nested deeper in the comment than the time and the "Pinned by" text.
     */
    private static final Pattern COMMENT_TEXT_PATH_PATTERN =
            Pattern.compile("^(ContainerType\\|){7,}TextType\\|$");

    private static final int MIN_TEXT_LENGTH = 2;
    /**
     * Longer comments are shown untranslated, as one comment must not fill a whole request.
     */
    private static final int MAX_TEXT_LENGTH = 2_000;

    private static final int MAX_TRANSLATIONS = 1_000;
    private static final int MAX_ROW_RESULTS = 512;
    /** Value of {@link #translations} for a comment that is shown as it is. */
    private static final String NOT_TRANSLATED = "";

    /**
     * Comments translated with one request. The comments on screen are translated together,
     * as one request per comment would be rate limited while scrolling.
     */
    private static final int MAX_BATCH_MESSAGES = 20;
    private static final long WORKER_KEEP_ALIVE_SECONDS = 30;
    /**
     * A request usually takes less than a second. A request that takes longer than this, such
     * as on a slow connection that waits for the timeout, does not keep the comments that
     * arrive meanwhile from being translated, so another request is made for them.
     */
    private static final long SLOW_REQUEST_MILLISECONDS = 2_000;
    /** Requests made at the same time, the slow requests and the request made after them. */
    private static final int MAX_REQUESTS_IN_FLIGHT = 2;
    /**
     * A comment is shown about a second after its text is loaded. A comment loaded longer ago
     * than this that is still not translated is only translated while it is on screen.
     */
    private static final long LOADED_ROW_MAX_AGE_MILLISECONDS = 3_000;
    /**
     * The comments loaded or mounted at about the same time, such as in one frame, are scanned together.
     */
    private static final long VISIBLE_SCAN_DELAY_MILLISECONDS = 20;

    /** Doubles per failed request, and resets after a success. */
    private static final long MIN_BACKOFF_MILLISECONDS = 5_000;
    private static final long MAX_BACKOFF_MILLISECONDS = 120_000;

    private static final Pattern EMOTE_SHORTCODE = Pattern.compile(":[^:\\s]{1,20}:");
    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");

    /** Language and comment text -> the translation, or {@link #NOT_TRANSLATED}. Oldest are removed first. */
    private static final Map<String, String> translations =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(MAX_TRANSLATIONS, true));

    /**
     * Results for the exact text instances Litho loads again, so a comment is parsed once and
     * keeps showing the same text instance.
     */
    private static final Map<CharSequence, RowResult> rowResults =
            Collections.synchronizedMap(new IdentityHashMap<>());

    /**
     * Message key -> the comment that is not translated yet, in the order they are loaded.
     */
    private static final Map<String, LoadedRow> loadedRows =
            Collections.synchronizedMap(new LinkedHashMap<>());

    private static final ThreadPoolExecutor executor = createExecutor();

    /**
     * Requests queued or being fetched. One request is made at a time, and the comments that
     * arrive meanwhile are translated by the next one, unless the request is slow
     * (see {@link #SLOW_REQUEST_MILLISECONDS}).
     */
    private static final AtomicInteger requestsInFlight = new AtomicInteger();
    /** Start time of the last request. */
    private static volatile long lastRequestStartTime;
    /** Message keys of the requests in flight, which are not requested again meanwhile. */
    private static final Set<String> requestedKeys = Collections.synchronizedSet(new HashSet<>());

    private static final AtomicBoolean visibleScanScheduled = new AtomicBoolean();

    /** The config of the last comment, which the visible scan translates with. */
    private static volatile Config lastConfig;

    private static volatile long retryAfterFailureTime;
    private static volatile long backoffMilliseconds = MIN_BACKOFF_MILLISECONDS;

    private record RowResult(int configHash, CharSequence text) {
    }

    private record LoadedRow(String message, String language, long loadTime) {
    }

    private static ThreadPoolExecutor createExecutor() {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                MAX_REQUESTS_IN_FLIGHT,
                MAX_REQUESTS_IN_FLIGHT,
                WORKER_KEEP_ALIVE_SECONDS,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    /**
     * Span of a comment this patch has handled, with what is needed to build it again.
     */
    private abstract static class CommentSpan implements LithoRelayoutPatch.RelayoutSpan {
        final CharSequence originalText;
        final String message;
        final Config config;

        CommentSpan(CharSequence originalText, String message, Config config) {
            this.originalText = originalText;
            this.message = message;
            this.config = config;
        }

        /**
         * A text drawable is registered globally, so a view recycled into another screen
         * can still hold this span. Laying out that view changes the other screen.
         */
        @Override
        public boolean canRelayoutHost(View host) {
            return host.isShown();
        }
    }

    /**
     * A comment whose translation is not resolved yet.
     */
    private static final class PendingCommentSpan extends CommentSpan {
        final String language;
        final String key;

        PendingCommentSpan(CharSequence originalText, String message, Config config,
                           String language, String key) {
            super(originalText, message, config);
            this.language = language;
            this.key = key;
        }

        boolean isResolved() {
            return translations.containsKey(key);
        }

        /**
         * Also called when the comment is mounted, which is when it can be on screen.
         * This includes a comment scrolled back on screen, whose text is not loaded again.
         */
        @Override
        public boolean isOutdated() {
            if (isResolved()) {
                return true;
            }
            lastConfig = config;
            scheduleVisibleScan();
            return false;
        }
    }

    /**
     * A translated comment, which is built again if the settings change.
     */
    private static final class TranslatedCommentSpan extends CommentSpan {
        final int configHash;

        TranslatedCommentSpan(CharSequence originalText, String message, Config config) {
            super(originalText, message, config);
            this.configHash = config.configHash();
        }

        @Override
        public boolean isOutdated() {
            Config current = lastConfig;
            return current != null && (!current.enabled() || configHash != current.configHash());
        }
    }

    private BaseCommentTranslatePatch() {
    }

    // region Texts

    /**
     * Injection point of the apps, which check their setting before calling this.
     * <p>
     * Called for every Litho text when it is created and when it is reused.
     */
    public static CharSequence onLithoTextLoaded(@Nullable ContextInterface contextInterface,
                                                 @Nullable CharSequence text, Config config) {
        if (!config.enabled() || contextInterface == null
                || text == null || text.length() < MIN_TEXT_LENGTH) {
            return text;
        }

        try {
            StringBuilder path = contextInterface.patch_getPathBuilder();
            if (path == null || !isCommentTextPath(path)) {
                return text;
            }
            lastConfig = config;

            final int configHash = config.configHash();
            RowResult cached = rowResults.get(text);
            if (cached != null && cached.configHash() == configHash && !isResolvedPending(cached.text())) {
                return cached.text();
            }

            CharSequence result = loadComment(text, config);
            if (rowResults.size() >= MAX_ROW_RESULTS) {
                rowResults.clear();
            }
            rowResults.put(text, new RowResult(configHash, result));
            return result;
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
            return text;
        }
    }

    /**
     * Comments, replies and the comment above the replies all nest the same comment component.
     *
     * @return If the path is of the body text of a comment, and not of its author or buttons.
     */
    static boolean isCommentTextPath(CharSequence path) {
        String pathString = path.toString();
        final int commentStart = pathString.lastIndexOf("|comment.e");
        if (commentStart < 0) {
            return false;
        }
        // Skip the name and the hash of the comment component.
        final int nameEnd = pathString.indexOf('|', commentStart + 1);
        final int hashEnd = nameEnd < 0 ? -1 : pathString.indexOf('|', nameEnd + 1);
        return hashEnd >= 0
                && COMMENT_TEXT_PATH_PATTERN.matcher(pathString.substring(hashEnd + 1)).matches();
    }

    private static boolean isResolvedPending(CharSequence text) {
        if (text instanceof Spanned spanned) {
            PendingCommentSpan[] spans = spanned.getSpans(0, spanned.length(), PendingCommentSpan.class);
            return spans.length > 0 && spans[0].isResolved();
        }
        return false;
    }

    /**
     * @return The comment to show for the text.
     */
    private static CharSequence loadComment(CharSequence text, Config config) {
        // The text can be a comment built by this patch, as the app stores and reuses the returned text.
        CommentSpan commentSpan = null;
        if (text instanceof Spanned spanned) {
            CommentSpan[] spans = spanned.getSpans(0, spanned.length(), CommentSpan.class);
            if (spans.length > 0) {
                commentSpan = spans[0];
            }
        }

        final CharSequence originalText;
        final String message;
        if (commentSpan == null) {
            originalText = text;
            message = extractMessage(text);
            if (!shouldTranslate(message)) {
                return text;
            }
        } else {
            if (commentSpan instanceof TranslatedCommentSpan translatedSpan
                    && translatedSpan.configHash == config.configHash()) {
                return text;
            }
            originalText = commentSpan.originalText;
            message = commentSpan.message;
        }

        final String language = TextTranslator.resolveLanguage(config.language());
        final String key = language + ':' + message;
        final String translation = translations.get(key);
        if (translation == null) {
            if (commentSpan instanceof PendingCommentSpan pendingSpan && pendingSpan.key.equals(key)) {
                return text;
            }
            // The pending comment is the original with its spans, so it is shown as it is
            // until the translation arrives.
            SpannableString pending = new SpannableString(originalText);
            loadedRows.putIfAbsent(key, new LoadedRow(message, language, System.currentTimeMillis()));
            pending.setSpan(new PendingCommentSpan(originalText, message, config, language, key),
                    0, pending.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            scheduleVisibleScan();
            return pending;
        }
        if (translation.equals(NOT_TRANSLATED)) {
            return originalText;
        }
        return buildTranslatedComment(originalText, message, translation, config);
    }

    static boolean shouldTranslate(String message) {
        if (message.length() < MIN_TEXT_LENGTH || message.length() > MAX_TEXT_LENGTH
                || !hasLetter(message)) {
            return false;
        }
        // A lone link has nothing to translate.
        return !(message.startsWith("http") && message.indexOf(' ') < 0);
    }

    private static boolean hasLetter(String text) {
        for (int i = 0, length = text.length(); i < length; i++) {
            if (Character.isLetter(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return The words of the comment, without custom emojis that are drawn with
     * {@link ReplacementSpan}s, emote shortcodes and Unicode emojis.
     */
    static String extractMessage(CharSequence text) {
        String message = text.toString();
        if (!(text instanceof Spanned spanned)) {
            return stripEmojis(message);
        }

        final int length = text.length();
        ReplacementSpan[] emojis = spanned.getSpans(0, length, ReplacementSpan.class);
        if (emojis.length == 0) {
            return stripEmojis(message);
        }

        StringBuilder words = new StringBuilder(length);
        int i = 0;
        while (i < length) {
            final int emojiEnd = findReplacementEnd(spanned, emojis, i);
            if (emojiEnd > i) {
                // A space keeps the words around the emoji apart.
                words.append(' ');
                i = emojiEnd;
            } else {
                words.append(text.charAt(i++));
            }
        }
        String stripped = stripEmojis(words.toString());
        // Emoji spans can cover more than the emoji. If they cover everything, the words are in the text.
        return hasLetter(stripped) ? stripped : stripEmojis(message);
    }

    private static int findReplacementEnd(Spanned text, ReplacementSpan[] spans, int position) {
        int end = -1;
        for (ReplacementSpan span : spans) {
            if (position >= text.getSpanStart(span) && position < text.getSpanEnd(span)) {
                end = Math.max(end, text.getSpanEnd(span));
            }
        }
        return end;
    }

    private static String stripEmojis(String text) {
        String noShortcodes = EMOTE_SHORTCODE.matcher(text).replaceAll(" ");
        StringBuilder words = new StringBuilder(noShortcodes.length());
        for (int i = 0; i < noShortcodes.length(); ) {
            final int codePoint = noShortcodes.codePointAt(i);
            i += Character.charCount(codePoint);
            if (isEmoji(codePoint)) {
                words.append(' ');
            } else {
                words.appendCodePoint(codePoint);
            }
        }
        return WHITESPACE_RUN.matcher(words).replaceAll(" ").trim();
    }

    private static boolean isEmoji(int codePoint) {
        return codePoint == 0x200D || codePoint == 0x20E3
                || (codePoint >= 0xFE00 && codePoint <= 0xFE0F)
                || (codePoint >= 0x1F000 && codePoint <= 0x1FAFF)
                || (codePoint >= 0x2600 && codePoint <= 0x27BF)
                || (codePoint >= 0xE0020 && codePoint <= 0xE007F)
                // Membership emojis are private use characters.
                || Character.getType(codePoint) == Character.PRIVATE_USE
                || (Character.getType(codePoint) == Character.OTHER_SYMBOL && codePoint > 0x2000);
    }

    // endregion

    // region Building comments

    /**
     * @return The comment with its translation in the configured style. The original keeps its
     * spans, such as links, mentions and custom emojis, as the spans are copied after the text
     * is added: appending parts of a text with its spans cuts the spans that draw custom emojis.
     * The translation gets the style of the original, as the app gives the color and the size
     * of the text as spans and not to the paint, so a translation without them is drawn with
     * the default paint, which is black in the dark theme.
     */
    static CharSequence buildTranslatedComment(CharSequence originalText, String message,
                                               String translation, Config config) {
        SpannableStringBuilder comment = new SpannableStringBuilder(
                buildTranslatedText(originalText.toString(), translation, config.style()));
        final int translationStart = config.style() == TranslationStyle.TRANSLATED_ONLY
                ? 0 : originalText.length();
        copySpans(originalText, comment, config.style());
        applyMissingTextStyle(originalText, comment, translationStart);
        comment.setSpan(new TranslatedCommentSpan(originalText, message, config),
                0, comment.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        // A builder is a scratch buffer, and Litho can clear it or use it again.
        return new SpannableString(comment);
    }

    static String buildTranslatedText(String original, String translation, TranslationStyle style) {
        return style == TranslationStyle.TRANSLATED_ONLY
                ? translation
                : original + "\n\n(" + translation + ')';
    }

    /**
     * Copies the spans of the original comment to the built comment. The spans of the original
     * text go where the original text is, and the style spans of the whole original, such as
     * its color and size, cover the translation as well. Only the style spans are copied to a
     * comment that shows only the translation, as its links and custom emojis are not in the
     * translation. Spans of this patch are not copied, as the built comment has its own.
     */
    private static void copySpans(CharSequence source, SpannableStringBuilder destination,
                                  TranslationStyle style) {
        if (!(source instanceof Spanned spanned)) {
            return;
        }
        final int length = source.length();
        for (Object span : spanned.getSpans(0, length, Object.class)) {
            if (span instanceof CommentSpan) {
                continue;
            }
            final int start = Math.max(spanned.getSpanStart(span), 0);
            final int end = Math.min(spanned.getSpanEnd(span), length);
            if (start >= end) {
                continue;
            }
            final int[] range = copiedSpanRange(start, end, length, destination.length(),
                    isWholeTextStyle(span, start, end, length), style);
            if (range != null) {
                destination.setSpan(span, range[0], range[1], spanned.getSpanFlags(span));
            }
        }
    }

    /**
     * @return If the span styles the whole text, such as its color and size. Links and images
     *         are not style, as they are not in the translation.
     */
    private static boolean isWholeTextStyle(Object span, int start, int end, int length) {
        return span instanceof CharacterStyle
                && !(span instanceof ClickableSpan)
                && !(span instanceof ReplacementSpan)
                && start <= 0 && end >= length;
    }

    /**
     * @return The range a span of the original gets in the built comment, or null if the span
     *         is not copied. The style of the whole original covers the translation as well.
     */
    @Nullable
    static int[] copiedSpanRange(int start, int end, int sourceLength, int destinationLength,
                                 boolean wholeTextStyle, TranslationStyle style) {
        if (wholeTextStyle) {
            return new int[]{0, destinationLength};
        }
        if (style == TranslationStyle.TRANSLATED_ONLY) {
            return null;
        }
        return new int[]{start, end};
    }

    /**
     * Gives the translation the color and the size of the original, if the style spans of the
     * whole original do not have them. A comment made of many parts, such as a comment with
     * links, has the size of the text in each part and not in the paint, so the color and the
     * size of its first letter are used, like the translation of a post does.
     */
    private static void applyMissingTextStyle(CharSequence source, SpannableStringBuilder destination,
                                              int translationStart) {
        if (!(source instanceof Spanned spanned) || translationStart >= destination.length()) {
            return;
        }
        final int length = source.length();
        boolean hasColor = false;
        boolean hasSize = false;
        for (CharacterStyle span : spanned.getSpans(0, length, CharacterStyle.class)) {
            final int start = spanned.getSpanStart(span);
            final int end = spanned.getSpanEnd(span);
            if (isWholeTextStyle(span, start, end, length)) {
                hasColor |= span instanceof ForegroundColorSpan;
                hasSize |= span instanceof MetricAffectingSpan;
            }
        }
        if (hasColor && hasSize) {
            return;
        }
        for (int i = 0; i < length; i++) {
            if (!Character.isLetter(spanned.charAt(i))) {
                continue;
            }
            for (CharacterStyle span : spanned.getSpans(i, i + 1, CharacterStyle.class)) {
                if (span instanceof ClickableSpan || span instanceof ReplacementSpan) {
                    continue;
                }
                if ((!hasColor && span instanceof ForegroundColorSpan)
                        || (!hasSize && span instanceof MetricAffectingSpan)) {
                    // A copy of the span, as the span itself is already used in the built
                    // comment where the original text is, and a span has only one range.
                    destination.setSpan(CharacterStyle.wrap(span), translationStart,
                            destination.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            break;
        }
    }

    /**
     * @param excludedLanguages Comma separated language codes that are not translated.
     * @return If the translation differs from the comment, and the comment is not in the
     * target language or an excluded language.
     */
    static boolean isTranslated(String message, TextTranslator.Translation result,
                                String targetLanguage, String excludedLanguages) {
        final String translation = result.text().trim();
        if (translation.isEmpty() || translation.equalsIgnoreCase(message)) {
            return false;
        }
        final String detected = result.detectedLanguage();
        return detected == null || detected.isEmpty()
                || !(languagesMatch(detected, targetLanguage)
                || isExcludedLanguage(detected, excludedLanguages));
    }

    static boolean isExcludedLanguage(String language, String excludedLanguages) {
        for (String excluded : excludedLanguages.split(",")) {
            final String trimmed = excluded.trim();
            if (!trimmed.isEmpty() && languagesMatch(language, trimmed)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return If the languages are the same, or one is a regional variant of the other, such as
     * {@code pt} and {@code pt-BR}. Variants of the same language, such as
     * {@code zh-CN} and {@code zh-TW}, do not match.
     */
    static boolean languagesMatch(String first, String second) {
        final String a = normalizeLanguage(first);
        final String b = normalizeLanguage(second);
        return a.equals(b) || b.startsWith(a + '-') || a.startsWith(b + '-');
    }

    private static String normalizeLanguage(String language) {
        return language.trim().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    // endregion

    // region Translating

    /**
     * Can be called on any thread.
     */
    private static void scheduleVisibleScan() {
        scheduleVisibleScan(VISIBLE_SCAN_DELAY_MILLISECONDS);
    }

    private static void scheduleVisibleScan(long delayMilliseconds) {
        if (visibleScanScheduled.compareAndSet(false, true)) {
            Utils.runOnMainThreadDelayed(BaseCommentTranslatePatch::runVisibleScan, delayMilliseconds);
        }
    }

    /**
     * Translates the comments waiting with one request: the comments on screen first, and then
     * the comments loaded a moment ago, which are about to be shown. Comments that arrive while
     * a request is made are translated by the next request, which starts when this one is done,
     * or now if this one is slow.
     */
    private static void runVisibleScan() {
        visibleScanScheduled.set(false);
        try {
            final Config config = lastConfig;
            if (config == null || !config.enabled()) {
                return;
            }
            final int inFlight = requestsInFlight.get();
            if (inFlight >= MAX_REQUESTS_IN_FLIGHT || (inFlight > 0
                    && System.currentTimeMillis() - lastRequestStartTime < SLOW_REQUEST_MILLISECONDS)) {
                // Scanned again when a request is done, or when a comment arrives after the request is slow.
                return;
            }

            // Message key -> message. All the messages of a request are translated to one language,
            // which differs only for comments loaded before the language setting changed.
            Map<String, String> messages = new LinkedHashMap<>();
            String[] language = {null};
            int[] characters = {0};
            boolean rowsWaiting = false;
            for (PendingCommentSpan span : LithoRelayoutPatch.findShownSpans(PendingCommentSpan.class)) {
                if (!span.isResolved()) {
                    rowsWaiting = true;
                    addToRequest(messages, language, characters, span.key, span.message, span.language);
                }
            }
            final long now = System.currentTimeMillis();
            synchronized (loadedRows) {
                Iterator<Map.Entry<String, LoadedRow>> iterator = loadedRows.entrySet().iterator();
                while (iterator.hasNext()) {
                    Map.Entry<String, LoadedRow> entry = iterator.next();
                    LoadedRow row = entry.getValue();
                    if (translations.containsKey(entry.getKey())
                            || now - row.loadTime() > LOADED_ROW_MAX_AGE_MILLISECONDS) {
                        iterator.remove();
                        continue;
                    }
                    rowsWaiting = true;
                    addToRequest(messages, language, characters, entry.getKey(), row.message(), row.language());
                }
            }
            if (!rowsWaiting || messages.isEmpty()) {
                // The comments waiting are all in the requests in flight.
                return;
            }

            // A request that failed is retried by a later scan, so the comments recover on their own
            // after the backoff instead of staying untranslated for the rest of the session.
            final long backoffRemaining = Math.max(retryAfterFailureTime - now,
                    config.translator().getBackoffRemaining(now));
            if (backoffRemaining > 0) {
                scheduleVisibleScan(backoffRemaining);
                return;
            }

            requestedKeys.addAll(messages.keySet());
            requestsInFlight.incrementAndGet();
            lastRequestStartTime = now;
            final String requestLanguage = language[0];
            executor.execute(() -> fetchTranslations(config, requestLanguage, messages));
        } catch (Exception ex) {
            Logger.printException(() -> "runVisibleScan failure", ex);
        }
    }

    /**
     * Adds the message to the request, if it fits and has the language of the request.
     *
     * @param language   The language of the request, set by the first message.
     * @param characters The characters of the request.
     */
    private static void addToRequest(Map<String, String> messages, String[] language, int[] characters,
                                     String key, String message, String messageLanguage) {
        if (language[0] == null) {
            language[0] = messageLanguage;
        }
        if (!messageLanguage.equals(language[0]) || messages.containsKey(key) || requestedKeys.contains(key)
                || messages.size() >= MAX_BATCH_MESSAGES
                || (!messages.isEmpty() && characters[0] + message.length() > TextTranslator.MAXIMUM_BATCH_CHARACTERS)) {
            return;
        }
        messages.put(key, message);
        characters[0] += message.length();
    }

    /**
     * Runs on a worker thread.
     *
     * @param messages Message key -> message.
     */
    private static void fetchTranslations(Config config, String language, Map<String, String> messages) {
        try {
            List<String> keys = new ArrayList<>(messages.keySet());
            List<String> texts = new ArrayList<>(messages.values());
            List<TextTranslator.Translation> results = config.translator().translate(texts, language);
            backoffMilliseconds = MIN_BACKOFF_MILLISECONDS;
            for (int i = 0, size = keys.size(); i < size; i++) {
                String message = texts.get(i);
                TextTranslator.Translation result = results.get(i);
                translations.put(keys.get(i),
                        isTranslated(message, result, language, config.excludedLanguages())
                                ? result.text().trim()
                                : NOT_TRANSLATED);
            }
            LithoRelayoutPatch.relayoutOutdatedTexts();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            Logger.printInfo(() -> "Translation was interrupted", ex);
        } catch (Exception ex) {
            recordFailure();
            Logger.printInfo(() -> "Could not translate the comments to: " + language, ex);
        } finally {
            requestedKeys.removeAll(messages.keySet());
            requestsInFlight.decrementAndGet();
            // The comments that arrived meanwhile.
            scheduleVisibleScan();
        }
    }

    private static void recordFailure() {
        final long now = System.currentTimeMillis();
        if (now >= retryAfterFailureTime) {
            backoffMilliseconds = Math.min(backoffMilliseconds * 2, MAX_BACKOFF_MILLISECONDS);
            retryAfterFailureTime = now + backoffMilliseconds;
        }
    }

    // endregion
}
