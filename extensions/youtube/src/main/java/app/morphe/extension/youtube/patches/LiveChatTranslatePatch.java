/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4222
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.text.style.ReplacementSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.LithoTextTranslator;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.translation.ChatTranslator;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewParents;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Translates live chat and live chat replay messages.
 * <p>
 * Chat rows are Litho or RenderNext texts that combine the author name, the badges and the message.
 * This class finds the message of a row and builds the translated row, and {@link LithoTextTranslator}
 * translates the messages.
 */
@SuppressWarnings("unused")
public final class LiveChatTranslatePatch {

    public enum TranslationStyle {
        /** Only the translation is shown. */
        TRANSLATED_ONLY,
        /** The original, then the translation in parentheses: {@code original (translated)}. */
        ORIGINAL_AND_TRANSLATED,
        /** The translation in parentheses, then the original: {@code (translated) original}. */
        TRANSLATED_AND_ORIGINAL,
    }

    /** Included in the start of the component path of every chat row. */
    private static final String LIVE_CHAT = "live_chat";
    /** A chat row has it at the start of the path, so a match deeper in the path is not a chat row. */
    private static final int LIVE_CHAT_MAX_PATH_INDEX = 160;

    /**
     * Chat components whose texts are not messages. Everything else in the chat is a candidate, so a
     * row is not missed because its component is not known. {@code live_chat_header} is the header
     * of the chat, while {@code live_chat_item_header} is an ancestor of every Super Chat card.
     */
    private static final String[] SKIPPED_PATHS = {
            "ticker",
            "live_chat_header",
            "filter_mode",
            "filter_menu",
            "input_panel",
            "input_action",
            "context_menu",
            "dialog",
            "overlay",
            "button_inner",
            "avatar.e",
            "emoji_picker",
            "super_chat_item_header_subtext",
    };

    /**
     * Inside a Super Chat card {@link #ATTRIBUTED_TEXT} holds the author name, and the message is
     * the text of the card itself.
     */
    private static final String SUPER_CHAT_ITEM = "super_chat_item.e";
    private static final String ATTRIBUTED_TEXT = "live_chat_attributed_text";

    private static final int MIN_TEXT_LENGTH = 2;
    /** Letters a row without an author and body structure needs to not be a lone author name. */
    private static final int MIN_NOTICE_LETTERS = 16;

    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");

    private static final String COPY_ICON = "yt_outline_copy_black_24";
    private static final int COPY_ICON_SIZE_DP = 14;
    private static final int COPY_ICON_COLOR = 0xFFAAAAAA;
    /** Replaced by the copy icon when drawn. */
    private static final char COPY_ICON_PLACEHOLDER = '-';

    /** Resource id -> if its name is a live chat view. Used only on the main thread. */
    private static final Map<Integer, Boolean> liveChatIds = new HashMap<>();

    @Nullable
    private static volatile Drawable copyIcon;

    private static final LithoTextTranslator translator = new LithoTextTranslator() {
        @Override
        protected boolean isEnabled() {
            return Settings.LIVE_CHAT_TRANSLATE.get();
        }

        @Override
        protected int styleHash() {
            return Objects.hash(
                    Settings.LIVE_CHAT_TRANSLATE_COPY_BUTTON.get(),
                    Settings.LIVE_CHAT_TRANSLATE_STYLE.get(),
                    Settings.LIVE_CHAT_TRANSLATE_BOLD.get(),
                    Settings.LIVE_CHAT_TRANSLATE_TEXT_COLOR.get(),
                    Settings.LIVE_CHAT_TRANSLATE_COLOR.get(),
                    Settings.LIVE_CHAT_TRANSLATE_MAX_LENGTH.get()
            );
        }

        @Nullable
        @Override
        protected Message findMessage(CharSequence row) {
            int messageStart = 0;
            if (row instanceof Spanned spanned) {
                if (spanned.getSpans(0, spanned.length(), CopyMessageSpan.class).length > 0) {
                    // Already handled, and shown as it is.
                    return null;
                }
                messageStart = findMessageStart(spanned);
            }
            return messageStart < 0 ? null : new Message(messageStart, extractMessage(row, messageStart));
        }

        @Override
        protected boolean shouldTranslate(Message message) {
            return LiveChatTranslatePatch.shouldTranslate(message.words(), message.start() > 0);
        }

        @Override
        protected SpannableStringBuilder buildTranslatedText(CharSequence originalText, Message message,
                                                             String translation) {
            return buildTranslatedRow(originalText, message.start(), message.words(), translation);
        }

        @Override
        protected CharSequence buildUntranslatedText(CharSequence originalText, Message message) {
            return addCopyButton(originalText, message.words());
        }

        @Override
        protected boolean canRelayoutHost(View host) {
            return super.canRelayoutHost(host) && isInLiveChat(host);
        }
    };

    /**
     * Copies the message when tapped. Text views handle clickable spans themselves, so this
     * does not conflict with the long press and tap actions the app gives to chat rows.
     */
    private static final class CopyMessageSpan extends ClickableSpan {
        private final String message;

        CopyMessageSpan(String message) {
            this.message = message;
        }

        @Override
        public void onClick(@NonNull View widget) {
            Utils.setClipboard(message);
            Utils.showToastShort(str("morphe_live_chat_translate_copied"));
        }

        @Override
        public void updateDrawState(@NonNull TextPaint paint) {
            paint.setColor(COPY_ICON_COLOR);
            paint.setUnderlineText(false);
        }
    }

    private LiveChatTranslatePatch() {
    }

    // region Texts

    /**
     * Injection point.
     * <p>
     * Called for every Litho and RenderNext text when it is created and when it is reused.
     * The path of a RenderNext text is the identifier of its element, such as 'live_chat_text_message.eml-fe|'.
     */
    public static CharSequence onLithoTextLoaded(@Nullable ContextInterface contextInterface,
                                                 @Nullable CharSequence text) {
        if (!Settings.LIVE_CHAT_TRANSLATE.get() || contextInterface == null
                || text == null || text.length() < MIN_TEXT_LENGTH) {
            return text;
        }

        try {
            StringBuilder path = contextInterface.patch_getPathBuilder();
            return path == null || !isMessagePath(path) ? text : translator.loadText(text);
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
            return text;
        }
    }

    private static boolean isMessagePath(StringBuilder path) {
        final int index = path.indexOf(LIVE_CHAT);
        if (index < 0 || index > LIVE_CHAT_MAX_PATH_INDEX) {
            return false;
        }
        for (String skipped : SKIPPED_PATHS) {
            if (path.indexOf(skipped) >= 0) {
                return false;
            }
        }
        return path.indexOf(SUPER_CHAT_ITEM) < 0 || path.indexOf(ATTRIBUTED_TEXT) < 0;
    }

    private static boolean shouldTranslate(String message, boolean isKnownMessage) {
        if (message.isEmpty() || !LithoTextTranslator.hasLetter(message)) {
            return false;
        }
        final int maxLength = Settings.LIVE_CHAT_TRANSLATE_MAX_LENGTH.get();
        if (maxLength < Settings.LIVE_CHAT_TRANSLATE_MAX_LENGTH_NO_LIMIT && message.length() > maxLength) {
            return false;
        }
        if (message.startsWith("http") && message.indexOf(' ') < 0) {
            return false;
        }
        if (isKnownMessage || message.length() >= MIN_TEXT_LENGTH) {
            return true;
        }
        // Without a known message the row might be an author name. A single letter is only a word
        // on its own in languages such as Chinese, and not when it is a Latin letter.
        return message.charAt(0) >= 0x80;
    }

    /**
     * Finds where the message starts in a row, which is the author name in a medium font,
     * then badges and spacers as {@link ReplacementSpan}s, then the message in a regular font.
     * The message can end with custom emojis, which are not covered by the font span of the words.
     *
     * @return The start of the message, or -1 if the row has no message.
     */
    private static int findMessageStart(Spanned row) {
        final int length = row.length();

        int authorEnd = -1;
        int regularStart = -1;
        int plainStart = -1;
        for (TypefaceSpan typeface : row.getSpans(0, length, TypefaceSpan.class)) {
            final int start = row.getSpanStart(typeface);
            final int end = row.getSpanEnd(typeface);
            String family = typeface.getFamily();
            final boolean isRegular = family != null && family.contains("regular");
            // Rows with custom emojis use the plain font family instead of the regular one.
            final boolean isPlain = "sans-serif".equals(family);

            if (start == 0) {
                // The whole text is the message, such as in a Super Chat card
                // where the author name and the amount are separate components.
                if (isRegular || isPlain) {
                    return 0;
                }
                if (end < length && end > authorEnd) {
                    authorEnd = end;
                }
            } else if (isRegular) {
                if (regularStart < 0 || start < regularStart) {
                    regularStart = start;
                }
            } else if (isPlain && plainStart < 0) {
                plainStart = start;
            }
        }

        final int bodyStart = regularStart > 0 ? regularStart : plainStart;
        if (bodyStart <= 0 && authorEnd <= 0) {
            // No author and message structure, such as gift and membership notices.
            return hasWords(row) ? 0 : -1;
        }

        final int messageStart = skipLeadingDecorations(row, bodyStart > 0 ? bodyStart : authorEnd);
        // An author without a message after it must not be translated as if it were the message.
        return messageStart < length ? messageStart : -1;
    }

    /**
     * @return If a row without an author and message structure is a notice or a message,
     *         and not a lone author name or badge.
     */
    private static boolean hasWords(Spanned row) {
        final int length = row.length();
        int letters = 0;
        for (int i = 0; i < length; ) {
            final int codePoint = Character.codePointAt(row, i);
            i += Character.charCount(codePoint);
            // An author name can not have emojis, and a badge can not have spaces.
            if (codePoint == ' ' || isEmoji(codePoint)
                    || (Character.isLetter(codePoint) && ++letters >= MIN_NOTICE_LETTERS)) {
                return true;
            }
        }
        return row.getSpans(0, length, ReplacementSpan.class).length > 0
                || LithoTextTranslator.hasShortcode(row);
    }

    private static int skipLeadingDecorations(Spanned row, int start) {
        final int length = row.length();
        ReplacementSpan[] decorations = row.getSpans(0, length, ReplacementSpan.class);
        int position = start;
        while (position < length) {
            final int decorationEnd = LithoTextTranslator.findReplacementEnd(row, decorations, position);
            if (decorationEnd > position) {
                position = decorationEnd;
            } else if (row.charAt(position) == ' ') {
                position++;
            } else {
                break;
            }
        }
        return position;
    }

    /**
     * @return The words of the message, without custom emojis, emote shortcodes and Unicode emojis.
     */
    private static String extractMessage(CharSequence row, int messageStart) {
        String text = LithoTextTranslator.extractWords(row, messageStart);
        StringBuilder words = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            final int codePoint = text.codePointAt(i);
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

    // region Building rows

    /**
     * @return The row with the translation in the configured style. The author and the badges keep
     *         their spans.
     */
    private static SpannableStringBuilder buildTranslatedRow(CharSequence originalText, int messageStart,
                                                             String message, String translation) {
        String original = originalText.toString();
        final int length = original.length();
        TranslationStyle style = Settings.LIVE_CHAT_TRANSLATE_STYLE.get();

        SpannableStringBuilder row = new SpannableStringBuilder();
        final int translationStart;
        final int translationEnd;
        if (style == TranslationStyle.TRANSLATED_ONLY) {
            row.append(original, 0, messageStart);
            translationStart = row.length();
            row.append(translation);
            translationEnd = row.length();
            LithoTextTranslator.copySpans(originalText, 0, messageStart, row, 0);
        } else if (style == TranslationStyle.TRANSLATED_AND_ORIGINAL) {
            row.append(original, 0, messageStart).append(' ');
            translationStart = row.length();
            row.append('(').append(translation).append(')');
            translationEnd = row.length();
            row.append(' ');
            final int originalMessageStart = row.length();
            row.append(original, messageStart, length);
            LithoTextTranslator.copySpans(originalText, 0, messageStart, row, 0);
            LithoTextTranslator.copySpans(originalText, messageStart, length, row, originalMessageStart);
        } else {
            row.append(original).append(' ');
            translationStart = row.length();
            row.append('(').append(translation).append(')');
            translationEnd = row.length();
            LithoTextTranslator.copySpans(originalText, 0, length, row, 0);
        }

        applyTranslationStyle(row, translationStart, translationEnd);
        if (Settings.LIVE_CHAT_TRANSLATE_COPY_BUTTON.get()) {
            appendCopyButton(row, message);
        }
        return row;
    }

    private static void applyTranslationStyle(SpannableStringBuilder row, int start, int end) {
        final int textColor = ChatTranslator.getTextColor(
                Settings.LIVE_CHAT_TRANSLATE_TEXT_COLOR, Settings.LIVE_CHAT_TRANSLATE_COLOR);
        if (textColor != Color.TRANSPARENT) {
            row.setSpan(new ForegroundColorSpan(textColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (Settings.LIVE_CHAT_TRANSLATE_BOLD.get()) {
            row.setSpan(new TypefaceSpan("sans-serif-bold"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            row.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    /**
     * @return The row with the copy button, if enabled. Only rows that do not change
     *         again have the button, as a pending row is built again when it is translated.
     */
    private static CharSequence addCopyButton(CharSequence row, String message) {
        if (!Settings.LIVE_CHAT_TRANSLATE_COPY_BUTTON.get() || message.isEmpty()) {
            return row;
        }
        SpannableStringBuilder builder = new SpannableStringBuilder(row);
        appendCopyButton(builder, message);
        return new SpannableString(builder);
    }

    @SuppressLint("InlinedApi")
    private static void appendCopyButton(SpannableStringBuilder row, String message) {
        row.append(' ');
        final int start = row.length();
        row.append(COPY_ICON_PLACEHOLDER);
        final int end = row.length();
        row.setSpan(new ImageSpan(getCopyIcon(), ImageSpan.ALIGN_CENTER), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        row.setSpan(new CopyMessageSpan(message), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static Drawable getCopyIcon() {
        Drawable icon = copyIcon;
        if (icon == null) {
            icon = Objects.requireNonNull(ResourceUtils.getDrawable(COPY_ICON)).mutate();
            icon.setTint(COPY_ICON_COLOR);
            final int size = Dim.dp(COPY_ICON_SIZE_DP);
            icon.setBounds(0, 0, size, size);
            copyIcon = icon;
        }
        return icon;
    }

    /**
     * @return If the view is inside the live chat. Must be called on the main thread.
     */
    private static boolean isInLiveChat(View view) {
        View current = view;
        while (current != null) {
            if (isLiveChatId(current)) {
                return true;
            }
            current = ViewParents.parentOf(current);
        }
        return false;
    }

    private static boolean isLiveChatId(View view) {
        final int id = view.getId();
        if (id == View.NO_ID) {
            return false;
        }
        Boolean isLiveChat = liveChatIds.get(id);
        if (isLiveChat == null) {
            try {
                isLiveChat = view.getResources().getResourceEntryName(id).contains(LIVE_CHAT);
            } catch (Resources.NotFoundException ex) {
                // Generated view ids are not resources.
                Logger.printDebug(() -> "View id is not a resource: " + id);
                isLiveChat = false;
            }
            liveChatIds.put(id, isLiveChat);
        }
        return isLiveChat;
    }

    // endregion
}
