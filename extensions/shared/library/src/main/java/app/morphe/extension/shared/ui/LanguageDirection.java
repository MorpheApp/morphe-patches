/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.view.View;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * Text direction of the views Morphe draws, which follows the Morphe language.
 */
public final class LanguageDirection {

    private LanguageDirection() {
    }

    /**
     * @return If the Morphe language is written right to left. Its strings are what Morphe shows,
     *         so this can differ from the device language, which the host app follows.
     */
    public static boolean isRightToLeft() {
        return Utils.isRightToLeftLocale(BaseSettings.MORPHE_LANGUAGE.get().getLocale());
    }

    /**
     * Lays out every paragraph under the view right to left if the Morphe language is written so.
     * Otherwise, a paragraph takes the direction of its first letter, so a translated line that
     * starts with a Latin word, such as "H.264" or "@handle", would be aligned and ordered left
     * to right.
     */
    public static void apply(View root) {
        if (isRightToLeft()) {
            root.setTextDirection(View.TEXT_DIRECTION_RTL);
        }
    }
}
