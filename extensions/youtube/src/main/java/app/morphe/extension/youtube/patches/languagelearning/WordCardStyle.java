/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

/**
 * How the card a tapped word opens is shown.
 */
public enum WordCardStyle {
    /**
     * Slides up from the bottom over a darkened screen, and is closed before anything else can be
     * touched. Room for a long definition, at the cost of reading a line one word at a time.
     */
    SHEET,

    /**
     * A bubble pointing at the word, over the upper part of the picture and clear of the
     * subtitles. Nothing is darkened and nothing is blocked, so the next word can be tapped
     * without closing this one first.
     */
    BUBBLE
}
