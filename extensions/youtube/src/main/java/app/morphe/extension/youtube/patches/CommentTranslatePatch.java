/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7044
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.shared.patches.BaseCommentTranslatePatch;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.translation.TextTranslator;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Translates comments as they are shown, with the translation provider and language
 * of the general translation settings. See {@link BaseCommentTranslatePatch}.
 */
@SuppressWarnings("unused")
public final class CommentTranslatePatch {

    private static final BaseCommentTranslatePatch.Translator TRANSLATOR =
            new BaseCommentTranslatePatch.Translator() {
                @Override
                public List<TextTranslator.Translation> translate(List<String> texts, String language)
                        throws Exception {
                    return ChatTranslator.translate(texts, language);
                }

                @Override
                public long getBackoffRemaining(long now) {
                    return ChatTranslator.getBackoffRemaining(now);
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
        if (!Settings.COMMENT_TRANSLATE.get()) {
            return text;
        }
        return BaseCommentTranslatePatch.onLithoTextLoaded(contextInterface, text,
                new BaseCommentTranslatePatch.Config(
                        true,
                        Settings.COMMENT_TRANSLATE_STYLE.get(),
                        Settings.TRANSLATE_LANGUAGE.get(),
                        Settings.TRANSLATE_EXCLUDE.get(),
                        TRANSLATOR));
    }
}
