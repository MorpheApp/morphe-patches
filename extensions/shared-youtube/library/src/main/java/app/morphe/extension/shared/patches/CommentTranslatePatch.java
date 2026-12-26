/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7044
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import android.text.SpannableStringBuilder;

import androidx.annotation.Nullable;

import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;

/**
 * Translates the comments of YouTube and YouTube Music as they are shown, see {@link LithoTextTranslator}.
 * <p>
 * Only Litho texts are translated. Comments drawn by RenderNext give only the identifier of
 * the whole element, so their body cannot be told apart from the author and the buttons.
 */
@SuppressWarnings("unused")
public final class CommentTranslatePatch {

    public enum TranslationStyle {
        /** The original, then the translation in parentheses on its own line. */
        ORIGINAL_AND_TRANSLATED,
        /** Only the translation is shown. */
        TRANSLATED_ONLY,
    }

    private static final String COMMENT_PATH = "|comment.e";
    /**
     * The comment text is nested deeper in the comment than the time and the "Pinned by" text.
     */
    private static final Pattern COMMENT_TEXT_PATH_PATTERN =
            Pattern.compile("^(ContainerType\\|){7,}TextType\\|$");

    private static final Pattern LINK = Pattern.compile("https?://\\S+");

    private static final int MIN_TEXT_LENGTH = 2;
    /**
     * Longer comments are shown untranslated, as one comment must not fill a whole request.
     */
    private static final int MAX_TEXT_LENGTH = 2_000;

    private static final LithoTextTranslator translator = new LithoTextTranslator() {
        @Override
        protected boolean isEnabled() {
            return SharedYouTubeSettings.COMMENT_TRANSLATE.get();
        }

        @Override
        protected int styleHash() {
            return SharedYouTubeSettings.COMMENT_TRANSLATE_STYLE.get().hashCode();
        }

        @Override
        protected Message findMessage(CharSequence text) {
            // Unlike a chat message, a comment keeps its line breaks and Unicode emojis,
            // as they are missing from the comment if only the translation is shown.
            return new Message(0, extractWords(text, 0).trim());
        }

        @Override
        protected boolean shouldTranslate(Message message) {
            return CommentTranslatePatch.shouldTranslate(message.words());
        }

        @Override
        protected SpannableStringBuilder buildTranslatedText(CharSequence originalText, Message message,
                                                             String translation) {
            return buildTranslatedComment(originalText, translation);
        }
    };

    private CommentTranslatePatch() {
    }

    /**
     * Injection point.
     * <p>
     * Called for every Litho text when it is created and when it is reused.
     */
    public static CharSequence onLithoTextLoaded(@Nullable ContextInterface contextInterface,
                                                 @Nullable CharSequence text) {
        if (!SharedYouTubeSettings.COMMENT_TRANSLATE.get() || contextInterface == null
                || text == null || text.length() < MIN_TEXT_LENGTH) {
            return text;
        }

        try {
            return isCommentTextPath(contextInterface.patch_getPathBuilder())
                    ? translator.loadText(text)
                    : text;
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
    public static boolean isCommentTextPath(@Nullable StringBuilder path) {
        if (path == null) {
            return false;
        }
        final int commentStart = path.lastIndexOf(COMMENT_PATH);
        if (commentStart < 0) {
            return false;
        }
        // Skip the name and the hash of the comment component.
        final int nameEnd = path.indexOf("|", commentStart + 1);
        final int hashEnd = nameEnd < 0 ? -1 : path.indexOf("|", nameEnd + 1);
        return hashEnd >= 0 && COMMENT_TEXT_PATH_PATTERN.matcher(path.substring(hashEnd + 1)).matches();
    }

    /**
     * @return The whole text of a shown comment, which can be a collapsed comment,
     *         or null if the comment is not translated.
     */
    @Nullable
    public static String getTranslatedComment(CharSequence shownText) {
        return translator.getTranslatedText(shownText);
    }

    static boolean shouldTranslate(String message) {
        return message.length() >= MIN_TEXT_LENGTH && message.length() <= MAX_TEXT_LENGTH
                && LithoTextTranslator.hasLetter(message)
                // A lone link has nothing to translate.
                && !LINK.matcher(message).matches();
    }

    /**
     * @return The comment with its translation in the configured style. The original keeps its
     *         spans, such as links, mentions and custom emojis.
     */
    private static SpannableStringBuilder buildTranslatedComment(CharSequence originalText, String translation) {
        SpannableStringBuilder comment = new SpannableStringBuilder();
        int translationStart = 0;
        if (SharedYouTubeSettings.COMMENT_TRANSLATE_STYLE.get() == TranslationStyle.TRANSLATED_ONLY) {
            comment.append(translation);
        } else {
            final int length = originalText.length();
            // Without the spans of the original, which are copied once the text is complete.
            comment.append(originalText.toString()).append("\n\n");
            translationStart = comment.length();
            comment.append('(').append(translation).append(')');
            LithoTextTranslator.copySpans(originalText, 0, length, comment, 0);
        }
        TextComponentPatch.copyTextStyle(originalText, comment, translationStart, comment.length());
        return comment;
    }
}
