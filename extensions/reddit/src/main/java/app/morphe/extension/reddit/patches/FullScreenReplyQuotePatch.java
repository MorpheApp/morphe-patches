/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5568
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import kotlin.jvm.functions.Function2;

/**
 * Quote button under the comment you are replying to, in the full-screen reply editor.
 */
@SuppressWarnings("unused")
public final class FullScreenReplyQuotePatch {

    private static final int QUOTE_LABEL_ID = ResourceUtils.getIdentifierOrThrow(
            ResourceType.STRING, "action_quote");

    private static final float BUTTON_TOP_PADDING_DP = 8;

    /**
     * Injection point. Called right after the comment text is drawn, with the same arguments.
     *
     * @param body     Text of the comment.
     * @param onQuote  Quote action of the editor, the same one used when quoting selected text.
     * @param composer Compose composer.
     */
    public static void drawQuoteButton(String body, Function1<String, ?> onQuote,
                                       @Nullable Object modifier, @Nullable Object style,
                                       long color, Object composer, int changed, int defaults) {
        try {
            if (!Settings.FULL_SCREEN_REPLY.get()) {
                return;
            }

            String label = Utils.getContext().getString(QUOTE_LABEL_ID);
            Object buttonModifier = ((ComposeUtils.Modifier) ComposeUtils.getEmptyModifier())
                    .patch_padding(0, BUTTON_TOP_PADDING_DP, 0, 0);

            // noinspection Convert2Lambda
            Function0<Object> onClick = new Function0<>() {
                @Override
                public Object invoke() {
                    try {
                        onQuote.invoke(body);
                    } catch (Exception ex) {
                        Logger.printException(() -> "Quote button click failure", ex);
                    }
                    return null;
                }
            };

            // noinspection Convert2Lambda
            Function2<Object, Object, Object> leadingIcon = new Function2<>() {
                @Override
                public Object invoke(Object iconComposer, Object iconChanged) {
                    drawQuoteIcon(iconComposer);
                    return null;
                }
            };

            // noinspection Convert2Lambda
            Function2<Object, Object, Object> content = new Function2<>() {
                @Override
                public Object invoke(Object textComposer, Object textChanged) {
                    drawText(label, textComposer);
                    return null;
                }
            };

            drawButton(onClick, buttonModifier, content, leadingIcon, composer);
        } catch (Exception ex) {
            Logger.printException(() -> "drawQuoteButton failure", ex);
        }
    }

    /**
     * Draws the quote icon of the app. Not private, so the nested class calls it directly
     * and not through a synthetic accessor.
     */
    static void drawQuoteIcon(Object composer) {
        // Modified during patching.
    }

    /**
     * Draws a text with the style of the surrounding content.
     */
    static void drawText(String text, Object composer) {
        // Modified during patching.
    }

    /**
     * Draws a small secondary button of the app.
     */
    private static void drawButton(Object onClick, Object modifier, Object content,
                                   Object leadingIcon, Object composer) {
        // Modified during patching.
    }
}
