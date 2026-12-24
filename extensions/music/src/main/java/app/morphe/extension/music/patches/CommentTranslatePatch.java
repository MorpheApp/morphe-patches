/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7044
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.patches.BaseCommentTranslatePatch;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.translation.TextTranslator;

/**
 * Translates comments as they are shown, with Google Translate and the language of the
 * comment translation settings. See {@link BaseCommentTranslatePatch}.
 */
@SuppressWarnings("unused")
public final class CommentTranslatePatch {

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
                        Settings.COMMENT_TRANSLATE_LANGUAGE.get(),
                        "",
                        TextTranslator::translateTexts));
    }
}
