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
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.translation.ChatTranslator;
import app.morphe.extension.shared.translation.TextTranslator;

/**
 * Translates the Litho and RenderNext texts of a list as they are shown, such as chat rows and comments.
 * <p>
 * A text that is not translated yet gets a {@link PendingTextSpan}. The texts are translated in the
 * background as soon as they are loaded, which is a moment before they are shown, and
 * {@link LithoRelayoutPatch} then lays out the text again, which loads it again as the translated text.
 * All the texts waiting are translated with one request. A text that is still not translated a while after
 * it's loaded is only translated while it's on screen, as scrolling, a replay or a seek can load many texts
 * that are never shown.
 */
public abstract class LithoTextTranslator {

    /**
     * The part of a text that is translated.
     *
     * @param start Start of the message in the text, such as after the name of the author.
     * @param words The words to translate.
     */
    public record Message(int start, String words) {
    }

    /** The digits of a timestamp such as 1:23:45 are not a shortcode. */
    private static final Pattern EMOTE_SHORTCODE = Pattern.compile(":(?!\\d+:)[^:\\s]{1,20}:");

    private static final int MAX_TRANSLATIONS = 2000;
    private static final int MAX_TEXT_RESULTS = 1024;

    /**
     * Messages translated with one request. A busy chat shows more rows than one request per message
     * can keep up with, so all the rows on screen are translated together. DeepL takes at most 50 texts.
     */
    private static final int MAX_BATCH_MESSAGES = 50;
    private static final long WORKER_KEEP_ALIVE_SECONDS = 30;
    /**
     * A request usually takes less than a second. A request that takes longer than this, such as on a slow
     * connection that waits for the timeout, does not keep the texts that arrive meanwhile from being translated,
     * so another request is made for them.
     */
    private static final long SLOW_REQUEST_MILLISECONDS = 2_000;
    /** Requests made at the same time, the slow requests and the request made after them. */
    private static final int MAX_REQUESTS_IN_FLIGHT = 2;
    /**
     * A text is shown about a second after it's loaded. A text loaded longer ago than this that is
     * still not translated is only translated while it's on screen.
     */
    private static final long LOADED_TEXT_MAX_AGE_MILLISECONDS = 3_000;
    /**
     * The texts loaded or mounted at about the same time, such as in one frame, are scanned together.
     */
    private static final long VISIBLE_SCAN_DELAY_MILLISECONDS = 20;

    /** Language and words of a message -> the translation. Oldest are removed first. */
    private final Map<String, TextTranslator.Translation> translations =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(MAX_TRANSLATIONS, true));

    /**
     * Results for the exact text instances Litho loads again, so a text is parsed once and
     * keeps showing the same text instance.
     */
    private final Map<CharSequence, TextResult> textResults =
            Collections.synchronizedMap(new IdentityHashMap<>());

    /**
     * Message key -> the message of a text that is not translated yet, in the order they are loaded.
     */
    private final Map<String, LoadedMessage> loadedMessages = Collections.synchronizedMap(new LinkedHashMap<>());

    private final ThreadPoolExecutor executor = createExecutor();

    /**
     * Requests queued or being fetched. One request is made at a time, and the texts that arrive meanwhile
     * are translated by the next one, unless the request is slow (see {@link #SLOW_REQUEST_MILLISECONDS}).
     */
    private final AtomicInteger requestsInFlight = new AtomicInteger();
    /** Start time of the last request. */
    private volatile long lastRequestStartTime;
    /** Message keys of the requests in flight, which are not requested again meanwhile. */
    private final Set<String> requestedKeys = Collections.synchronizedSet(new HashSet<>());

    private final AtomicBoolean visibleScanScheduled = new AtomicBoolean();

    private record TextResult(int configHash, CharSequence text) {
    }

    private record LoadedMessage(String words, String language, long loadTime) {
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
     * Span of a text this translator has handled, with what is needed to build the text again.
     */
    private abstract class HandledTextSpan implements LithoRelayoutPatch.RelayoutSpan {
        final CharSequence originalText;
        final Message message;

        HandledTextSpan(CharSequence originalText, Message message) {
            this.originalText = originalText;
            this.message = message;
        }

        /**
         * @return If the span is of this translator, and not of the texts of another patch.
         */
        boolean isOf(LithoTextTranslator translator) {
            return LithoTextTranslator.this == translator;
        }

        @Override
        public boolean canRelayoutHost(View host) {
            return LithoTextTranslator.this.canRelayoutHost(host);
        }

        /**
         * RenderNext does not load a text again, so the text is built here.
         */
        @Nullable
        @Override
        public CharSequence getUpdatedText(Spanned text) {
            try {
                return loadText(text, configHash());
            } catch (Exception ex) {
                Logger.printException(() -> "getUpdatedText failure", ex);
                return null;
            }
        }
    }

    /**
     * A text whose message is not resolved yet.
     */
    private final class PendingTextSpan extends HandledTextSpan {
        final String language;
        final String key;

        PendingTextSpan(CharSequence originalText, Message message, String language, String key) {
            super(originalText, message);
            this.language = language;
            this.key = key;
        }

        boolean isResolved() {
            return translations.containsKey(key);
        }

        /**
         * Also called when the text is mounted, which is when it can be on screen.
         * This includes a text scrolled back on screen, which is not loaded again.
         */
        @Override
        public boolean isOutdated() {
            if (!isEnabled()) {
                return false;
            }
            TextTranslator.Translation translation = translations.get(key);
            if (translation == null) {
                scheduleVisibleScan();
                return false;
            }
            // A text already in the language of the user looks the same, and is not laid out again.
            return isTranslated(message, translation, language)
                    || buildUntranslatedText(originalText, message) != originalText;
        }
    }

    /**
     * A translated text, which is built again if the settings change.
     */
    private final class TranslatedTextSpan extends HandledTextSpan {
        final String translatedText;
        final int configHash;

        TranslatedTextSpan(CharSequence originalText, Message message, String translatedText, int configHash) {
            super(originalText, message);
            this.translatedText = translatedText;
            this.configHash = configHash;
        }

        @Override
        public boolean isOutdated() {
            return isEnabled() && configHash != configHash();
        }
    }

    /**
     * @return If the setting of the patch is on. Nothing is requested or laid out again if it's off.
     */
    protected abstract boolean isEnabled();

    /**
     * @return Hash of the settings that change how a translated text is built.
     */
    protected abstract int styleHash();

    /**
     * @return The message of a text that was not handled yet, or null to show the text as it is.
     */
    @Nullable
    protected abstract Message findMessage(CharSequence text);

    protected abstract boolean shouldTranslate(Message message);

    /**
     * @return The text to show for a translated message.
     */
    protected abstract SpannableStringBuilder buildTranslatedText(CharSequence originalText, Message message,
                                                                  String translation);

    /**
     * @return The text to show for a message that is not translated, such as a message already in
     *         the language of the user. The same instance if the text does not change.
     */
    protected CharSequence buildUntranslatedText(CharSequence originalText, Message message) {
        return originalText;
    }

    /**
     * A text drawable is registered globally, so a view recycled into another screen
     * can still hold a text of this translator. Laying out that view changes the other screen.
     */
    protected boolean canRelayoutHost(View host) {
        return host.isShown();
    }

    private int configHash() {
        return Objects.hash(
                SharedYouTubeSettings.TRANSLATE_LANGUAGE.get(),
                SharedYouTubeSettings.TRANSLATE_EXCLUDE.get(),
                styleHash()
        );
    }

    // region Texts

    /**
     * Must only be called if the setting of the patch is on.
     *
     * @return The text to show for a text that was created or is used again.
     */
    public final CharSequence loadText(CharSequence text) {
        final int configHash = configHash();
        TextResult cached = textResults.get(text);
        if (cached != null && cached.configHash() == configHash && !isResolvedPending(cached.text())) {
            return cached.text();
        }

        CharSequence result = loadText(text, configHash);
        if (textResults.size() >= MAX_TEXT_RESULTS) {
            textResults.clear();
        }
        textResults.put(text, new TextResult(configHash, result));
        return result;
    }

    private CharSequence loadText(CharSequence text, int configHash) {
        // The text can be a text built by this translator, as the app stores and reuses the returned text.
        HandledTextSpan span = findSpan(text, HandledTextSpan.class);

        final CharSequence originalText;
        final Message message;
        if (span == null) {
            originalText = text;
            message = findMessage(text);
            if (message == null) {
                return text;
            }
            if (!shouldTranslate(message)) {
                return buildUntranslatedText(text, message);
            }
        } else {
            if (span instanceof TranslatedTextSpan translatedSpan && translatedSpan.configHash == configHash) {
                return text;
            }
            originalText = span.originalText;
            message = span.message;
        }

        String language = TextTranslator.resolveLanguage(SharedYouTubeSettings.TRANSLATE_LANGUAGE.get());
        String key = language + ':' + message.words();
        TextTranslator.Translation translation = translations.get(key);
        if (translation == null) {
            if (span instanceof PendingTextSpan pendingSpan && pendingSpan.key.equals(key)) {
                return text;
            }
            SpannableString pending = new SpannableString(originalText);
            pending.setSpan(new PendingTextSpan(originalText, message, language, key),
                    0, pending.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            loadedMessages.putIfAbsent(key, new LoadedMessage(message.words(), language, System.currentTimeMillis()));
            scheduleVisibleScan();
            return pending;
        }
        if (!isTranslated(message, translation, language)) {
            return buildUntranslatedText(originalText, message);
        }

        SpannableStringBuilder translated = buildTranslatedText(originalText, message, translation.text().trim());
        translated.setSpan(new TranslatedTextSpan(originalText, message, translated.toString(), configHash),
                0, translated.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        // A builder is a scratch buffer, and Litho can clear it or use it again.
        return new SpannableString(translated);
    }

    /**
     * @return The whole text of a shown translated text, which can be cut off by Litho,
     *         or null if the text was not translated by this translator.
     */
    @Nullable
    public final String getTranslatedText(CharSequence shownText) {
        TranslatedTextSpan span = findSpan(shownText, TranslatedTextSpan.class);
        return span == null ? null : span.translatedText;
    }

    @Nullable
    private <T extends HandledTextSpan> T findSpan(CharSequence text, Class<T> spanClass) {
        if (text instanceof Spanned spanned) {
            for (T span : spanned.getSpans(0, spanned.length(), spanClass)) {
                if (span.isOf(this)) {
                    return span;
                }
            }
        }
        return null;
    }

    private boolean isResolvedPending(CharSequence text) {
        PendingTextSpan span = findSpan(text, PendingTextSpan.class);
        return span != null && span.isResolved();
    }

    private static boolean isTranslated(Message message, TextTranslator.Translation translation, String language) {
        return ChatTranslator.isTranslated(message.words(), translation, language,
                SharedYouTubeSettings.TRANSLATE_EXCLUDE.get());
    }

    public static boolean hasLetter(String text) {
        for (int i = 0, length = text.length(); i < length; i++) {
            if (Character.isLetter(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return The text from the start, without custom emojis that are drawn with
     *         {@link ReplacementSpan}s and emote shortcodes.
     */
    public static String extractWords(CharSequence text, int start) {
        final int length = text.length();
        String message = text.subSequence(start, length).toString();
        if (text instanceof Spanned spanned) {
            ReplacementSpan[] emojis = spanned.getSpans(start, length, ReplacementSpan.class);
            if (emojis.length > 0) {
                StringBuilder builder = new StringBuilder(length - start);
                int i = start;
                while (i < length) {
                    final int emojiEnd = findReplacementEnd(spanned, emojis, i);
                    if (emojiEnd > i) {
                        // A space keeps the words around the emoji apart.
                        builder.append(' ');
                        i = emojiEnd;
                    } else {
                        builder.append(text.charAt(i++));
                    }
                }
                String words = removeShortcodes(builder.toString());
                // Emoji spans can cover more than the emoji. If they cover everything, the words are in the text.
                if (hasLetter(words)) {
                    return words;
                }
            }
        }
        return removeShortcodes(message);
    }

    private static String removeShortcodes(String text) {
        return EMOTE_SHORTCODE.matcher(text).replaceAll(" ");
    }

    public static boolean hasShortcode(CharSequence text) {
        return EMOTE_SHORTCODE.matcher(text).find();
    }

    /**
     * @return The end of the spans that cover the position, or -1 if none do.
     */
    public static int findReplacementEnd(Spanned text, ReplacementSpan[] spans, int position) {
        int end = -1;
        for (ReplacementSpan span : spans) {
            if (position >= text.getSpanStart(span) && position < text.getSpanEnd(span)) {
                end = Math.max(end, text.getSpanEnd(span));
            }
        }
        return end;
    }

    /**
     * Copies the spans of the source range to the destination, clipped to the range.
     * Must be called after the text is added, as appending parts of a text with its spans
     * cuts the spans that draw custom emojis.
     */
    public static void copySpans(CharSequence source, int sourceStart, int sourceEnd,
                                 SpannableStringBuilder destination, int destinationStart) {
        if (!(source instanceof Spanned spanned)) {
            return;
        }
        for (Object span : spanned.getSpans(sourceStart, sourceEnd, Object.class)) {
            final int start = Math.max(spanned.getSpanStart(span), sourceStart);
            final int end = Math.min(spanned.getSpanEnd(span), sourceEnd);
            if (start < end) {
                final int offset = destinationStart - sourceStart;
                destination.setSpan(span, start + offset, end + offset, spanned.getSpanFlags(span));
            }
        }
    }

    // endregion

    // region Translating

    /**
     * Can be called on any thread.
     */
    private void scheduleVisibleScan() {
        scheduleVisibleScan(VISIBLE_SCAN_DELAY_MILLISECONDS);
    }

    private void scheduleVisibleScan(long delayMilliseconds) {
        if (visibleScanScheduled.compareAndSet(false, true)) {
            Utils.runOnMainThreadDelayed(this::runVisibleScan, delayMilliseconds);
        }
    }

    /**
     * Translates the texts waiting with one request: the texts on screen first, and then the texts loaded
     * a moment ago, which are about to be shown. Texts that arrive while a request is made are translated
     * by the next request, which starts when this one is done, or now if this one is slow.
     */
    private void runVisibleScan() {
        visibleScanScheduled.set(false);
        try {
            if (!isEnabled()) {
                loadedMessages.clear();
                return;
            }

            final int inFlight = requestsInFlight.get();
            if (inFlight >= MAX_REQUESTS_IN_FLIGHT || (inFlight > 0
                    && System.currentTimeMillis() - lastRequestStartTime < SLOW_REQUEST_MILLISECONDS)) {
                // Scanned again when a request is done, or when a text arrives after the request is slow.
                return;
            }

            // Message key -> words. All the messages of a request are translated to one language,
            // which differs only for texts loaded before the language setting changed.
            Map<String, String> messages = new LinkedHashMap<>();
            String[] language = {null};
            int[] characters = {0};
            boolean textsWaiting = false;
            for (PendingTextSpan span : LithoRelayoutPatch.findShownSpans(PendingTextSpan.class)) {
                if (span.isOf(this) && !span.isResolved()) {
                    textsWaiting = true;
                    addToRequest(messages, language, characters, span.key, span.message.words(), span.language);
                }
            }
            final long now = System.currentTimeMillis();
            synchronized (loadedMessages) {
                Iterator<Map.Entry<String, LoadedMessage>> iterator = loadedMessages.entrySet().iterator();
                while (iterator.hasNext()) {
                    Map.Entry<String, LoadedMessage> entry = iterator.next();
                    LoadedMessage message = entry.getValue();
                    if (translations.containsKey(entry.getKey())
                            || now - message.loadTime() > LOADED_TEXT_MAX_AGE_MILLISECONDS) {
                        iterator.remove();
                        continue;
                    }
                    textsWaiting = true;
                    addToRequest(messages, language, characters, entry.getKey(), message.words(), message.language());
                }
            }
            if (!textsWaiting || messages.isEmpty()) {
                // The texts waiting are all in the requests in flight.
                return;
            }

            // A request that failed is retried by a later scan, so the texts recover on their own
            // after the backoff instead of staying untranslated for the rest of the session.
            final long backoffRemaining = ChatTranslator.getBackoffRemaining(now);
            if (backoffRemaining > 0) {
                scheduleVisibleScan(backoffRemaining);
                return;
            }

            requestedKeys.addAll(messages.keySet());
            requestsInFlight.incrementAndGet();
            lastRequestStartTime = now;
            String requestLanguage = language[0];
            executor.execute(() -> fetchTranslations(requestLanguage, messages));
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
    private void addToRequest(Map<String, String> messages, String[] language, int[] characters,
                              String key, String words, String messageLanguage) {
        if (language[0] == null) {
            language[0] = messageLanguage;
        }
        if (!messageLanguage.equals(language[0]) || messages.containsKey(key) || requestedKeys.contains(key)
                || messages.size() >= MAX_BATCH_MESSAGES
                || (!messages.isEmpty() && characters[0] + words.length() > TextTranslator.MAXIMUM_BATCH_CHARACTERS)) {
            return;
        }
        messages.put(key, words);
        characters[0] += words.length();
    }

    /**
     * Runs on a worker thread.
     *
     * @param messages Message key -> words.
     */
    private void fetchTranslations(String language, Map<String, String> messages) {
        try {
            List<String> keys = new ArrayList<>(messages.keySet());
            List<TextTranslator.Translation> results =
                    ChatTranslator.translate(new ArrayList<>(messages.values()), language);
            for (int i = 0, size = keys.size(); i < size; i++) {
                translations.put(keys.get(i), results.get(i));
            }
            LithoRelayoutPatch.relayoutOutdatedTexts();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            Logger.printInfo(() -> "Translation was interrupted", ex);
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not translate the texts to: " + language, ex);
        } finally {
            requestedKeys.removeAll(messages.keySet());
            requestsInFlight.decrementAndGet();
            // The texts that arrived meanwhile.
            scheduleVisibleScan();
        }
    }

    // endregion
}
