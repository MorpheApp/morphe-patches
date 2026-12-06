/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import android.text.StaticLayout;

/**
 * Interface to use obfuscated fields of one drawn line of subtitles.
 *
 * <p>The line is a plain {@link android.view.View} that draws its own text through a
 * {@link StaticLayout} rather than a text view, so there is no span or movement method to hang a
 * tap on. The layout is what makes a tap locatable anyway: it maps a point back to the character
 * drawn there.
 */
public interface SubtitleLineView {
    // Methods are added during patching.

    /**
     * @return The text of this line.
     */
    CharSequence patch_getSubtitleText();

    /**
     * @return The layout the text is drawn with, or null before the line has been measured.
     */
    StaticLayout patch_getSubtitleLayout();

    /**
     * Replaces the line's text through the same method the subtitle renderer uses.
     */
    void patch_setSubtitleText(CharSequence text);
}
