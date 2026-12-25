/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6129
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.translation;

import android.graphics.Color;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.ColorListPreference;

/**
 * Translation requests for chat messages and comments, used by live chat translation, comment translation
 * and Niconico comments. They keep making requests while a chat plays or the comments are scrolled,
 * so the requests are paced and failures back off.
 * Also has the color of the translated text, which live chat and Niconico comments have a setting for.
 */
public final class ChatTranslator {

    public enum TranslationProvider {
        GOOGLE,
        /** Needs an API key of the user. Google is used if it fails. */
        DEEPL,
    }

    /** The translated text keeps the color of the message. */
    public static final String TEXT_COLOR_MESSAGE = "none";
    /** The translated text has the custom color of the settings. */
    public static final String TEXT_COLOR_CUSTOM = ColorListPreference.CUSTOM_COLOR;

    /**
     * Minimum time between the requests to DeepL and to the gtx endpoint the shared translator
     * falls back to, which answers 429 above about one request per second. The endpoint of the
     * website translator answers bursts of requests, so its requests are not paced.
     */
    private static final long MIN_REQUEST_INTERVAL_MILLISECONDS = 700;
    /** Doubles per rate limited failure, and resets after a success. */
    private static final long MIN_BACKOFF_MILLISECONDS = 5_000;
    private static final long MAX_BACKOFF_MILLISECONDS = 120_000;

    private static final Object requestLock = new Object();
    /** Guarded by {@link #requestLock}. */
    private static long nextRequestTime;
    private static volatile long retryAfterFailureTime;
    private static volatile long backoffMilliseconds = MIN_BACKOFF_MILLISECONDS;

    private ChatTranslator() {
    }

    /**
     * @param textColor   A preset hex color, {@link #TEXT_COLOR_MESSAGE} or {@link #TEXT_COLOR_CUSTOM}.
     * @param customColor The color of {@link #TEXT_COLOR_CUSTOM}.
     * @return The opaque color of the translated text, or transparent if it keeps the color of the message.
     */
    @ColorInt
    public static int getTextColor(StringSetting textColor, StringSetting customColor) {
        String value = textColor.get();
        if (TEXT_COLOR_MESSAGE.equals(value)) {
            return Color.TRANSPARENT;
        }
        StringSetting setting = TEXT_COLOR_CUSTOM.equals(value) ? customColor : textColor;
        try {
            return Color.parseColor(setting.get()) | 0xFF000000;
        } catch (IllegalArgumentException ex) {
            // Such as an imported color that is not valid.
            Logger.printException(() -> "Invalid translated text color: " + setting.get(), ex);
            setting.resetToDefault();
            return getTextColor(textColor, customColor);
        }
    }

    /**
     * @return Milliseconds until requests are made again after a failure, or 0 or less if they can be made now.
     */
    public static long getBackoffRemaining(long now) {
        return retryAfterFailureTime - now;
    }

    /**
     * Translates the texts with the provider of the settings, and falls back to Google if DeepL fails.
     * A failure starts a backoff, see {@link #getBackoffRemaining(long)}.
     */
    public static List<TextTranslator.Translation> translate(List<String> texts, String language)
            throws Exception {
        try {
            List<TextTranslator.Translation> results = request(texts, language,
                    SharedYouTubeSettings.TRANSLATE_PROVIDER.get(),
                    SharedYouTubeSettings.TRANSLATE_DEEPL_API_KEY.get().trim());
            backoffMilliseconds = MIN_BACKOFF_MILLISECONDS;
            return results;
        } catch (InterruptedException ex) {
            throw ex;
        } catch (Exception ex) {
            recordFailure(ex);
            throw ex;
        }
    }

    private static List<TextTranslator.Translation> request(List<String> texts, String language,
                                                            TranslationProvider provider, String deepLApiKey)
            throws Exception {
        if (provider == TranslationProvider.DEEPL && !deepLApiKey.isEmpty()) {
            waitForRequestSlot();
            try {
                return DeepLClient.translateTexts(texts, language, deepLApiKey);
            } catch (Exception ex) {
                // Such as the monthly character limit of the key being used up.
                Logger.printInfo(() -> "DeepL failed, using Google", ex);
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
        synchronized (requestLock) {
            requestTime = Math.max(now, nextRequestTime);
            nextRequestTime = requestTime + MIN_REQUEST_INTERVAL_MILLISECONDS;
        }
        if (requestTime > now) {
            Thread.sleep(requestTime - now);
        }
    }

    /**
     * The shared translator retries on its own, which suits a patch that asks once.
     * Chats keep asking, so a rate limit backs off for longer.
     */
    private static void recordFailure(Exception ex) {
        final boolean rateLimited = isRateLimited(ex);
        final long now = System.currentTimeMillis();
        synchronized (requestLock) {
            if (now >= retryAfterFailureTime) {
                backoffMilliseconds = Math.min(
                        rateLimited ? backoffMilliseconds * 2 : backoffMilliseconds,
                        MAX_BACKOFF_MILLISECONDS);
                retryAfterFailureTime = now + backoffMilliseconds;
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

    /**
     * @param excludedLanguages Comma separated language codes that are not translated.
     * @return If the translation differs from the message, and the message is not in the
     *         target language or an excluded language.
     */
    public static boolean isTranslated(String message, TextTranslator.Translation result,
                                       String targetLanguage, String excludedLanguages) {
        String translation = result.text().trim();
        if (translation.isEmpty() || translation.equalsIgnoreCase(message)) {
            return false;
        }
        String detected = result.detectedLanguage();
        return detected == null || detected.isEmpty()
                || !(languagesMatch(detected, targetLanguage) || isExcludedLanguage(detected, excludedLanguages));
    }

    static boolean isExcludedLanguage(String language, String excludedLanguages) {
        for (String excluded : excludedLanguages.split(",")) {
            String trimmed = excluded.trim();
            if (!trimmed.isEmpty() && languagesMatch(language, trimmed)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return If the languages are the same, or one is a regional variant of the other, such as
     *         {@code pt} and {@code pt-BR}. Variants of the same language, such as
     *         {@code zh-CN} and {@code zh-TW}, do not match.
     */
    static boolean languagesMatch(String first, String second) {
        String a = normalizeLanguage(first);
        String b = normalizeLanguage(second);
        return a.equals(b) || b.startsWith(a + '-') || a.startsWith(b + '-');
    }

    private static String normalizeLanguage(String language) {
        return language.trim().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
