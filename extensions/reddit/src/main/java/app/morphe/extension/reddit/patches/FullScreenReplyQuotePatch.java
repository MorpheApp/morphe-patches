/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5568
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils.Modifier;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import kotlin.jvm.functions.Function2;

@SuppressWarnings("unused")
public final class FullScreenReplyQuotePatch {

    private static final String QUOTE_TEXT_RESOURCE = "action_quote";
    private static final String QUOTE_FALLBACK_TEXT = "Quote";
    private static final float BUTTON_TOP_PADDING_DP = 8f;

    @Nullable
    private static volatile String cachedQuoteText;

    private FullScreenReplyQuotePatch() {
    }

    /**
     * Injection point.
     */
    public static void drawQuoteButton(@Nullable String body, @Nullable Object onQuote, @Nullable Object composer) {
        try {
            if (!Settings.FULL_SCREEN_REPLY.get()
                    || body == null
                    || body.trim().isEmpty()
                    || composer == null
                    || !(onQuote instanceof Function1)) {
                return;
            }

            Object icon = getQuoteIcon();
            Object modifier = getButtonModifier();
            if (icon == null || modifier == null) {
                return;
            }

            @SuppressWarnings("unchecked")
            Function1<Object, Object> quoteCallback = (Function1<Object, Object>) onQuote;

            // Anonymous classes must be used instead of lambdas (see ComposeUtils).
            // noinspection Convert2Lambda
            Function0<Object> onClick = new Function0<>() {
                @Override
                public Object invoke() {
                    try {
                        quoteCallback.invoke(body);
                    } catch (Exception ex) {
                        Logger.printException(() -> "drawQuoteButton onClick failure", ex);
                    }
                    return null;
                }
            };

            // noinspection Convert2Lambda
            Function2<Object, Object, Object> leadingIcon = new Function2<>() {
                @Override
                public Object invoke(Object composer2, Object changed) {
                    try {
                        drawIcon(icon, getEmptyModifier(), composer2);
                    } catch (Exception ex) {
                        Logger.printException(() -> "drawQuoteButton leadingIcon failure", ex);
                    }
                    return null;
                }
            };

            // noinspection Convert2Lambda
            Function2<Object, Object, Object> content = new Function2<>() {
                @Override
                public Object invoke(Object composer2, Object changed) {
                    try {
                        drawText(getQuoteText(), composer2);
                    } catch (Exception ex) {
                        Logger.printException(() -> "drawQuoteButton content failure", ex);
                    }
                    return null;
                }
            };

            drawButton(onClick, modifier, content, leadingIcon, composer);
        } catch (Exception ex) {
            Logger.printException(() -> "drawQuoteButton failure", ex);
        }
    }

    @Nullable
    private static Object getButtonModifier() {
        Object emptyModifier = getEmptyModifier();
        if (emptyModifier == null) {
            return null;
        }
        return ((Modifier) emptyModifier).patch_padding(0f, BUTTON_TOP_PADDING_DP, 0f, 0f);
    }

    private static String getQuoteText() {
        String cached = cachedQuoteText;
        if (cached != null) {
            return cached;
        }

        String text = ResourceUtils.getStringIdentifier(QUOTE_TEXT_RESOURCE) != 0
                ? ResourceUtils.getString(QUOTE_TEXT_RESOURCE)
                : QUOTE_FALLBACK_TEXT;
        if (text.isEmpty()) {
            text = QUOTE_FALLBACK_TEXT;
        }
        cachedQuoteText = text;
        return text;
    }

    @SuppressWarnings("SameReturnValue")
    @Nullable
    public static Object getQuoteIcon() {
        return null; // Modified during patching.
    }

    @SuppressWarnings("SameReturnValue")
    @Nullable
    public static Object getEmptyModifier() {
        return null; // Modified during patching.
    }

    public static void drawIcon(Object icon, Object modifier, Object composer) {
        // Modified during patching.
    }

    public static void drawText(String text, Object composer) {
        // Modified during patching.
    }

    public static void drawButton(
            Object onClick, Object modifier, Object content, Object leadingIcon, Object composer) {
        // Modified during patching.
    }
}
