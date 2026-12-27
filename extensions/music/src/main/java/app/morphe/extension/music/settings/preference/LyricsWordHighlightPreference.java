/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.ui.LoopingPreviewView;
import app.morphe.extension.music.patches.lyrics.ui.WordHighlightPreviewView;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.Settings.WordHighlightMode;

/**
 * How the sung word is highlighted.
 */
@SuppressWarnings("unused")
public class LyricsWordHighlightPreference extends LyricsAnimationStylePreference<WordHighlightMode> {

    private static final List<Option<WordHighlightMode>> OPTIONS = List.of(
            new Option<>(
                    WordHighlightMode.SMOOTH,
                    "morphe_music_lyrics_word_anim_smooth",
                    "morphe_music_lyrics_word_anim_smooth_desc"),
            new Option<>(
                    WordHighlightMode.SHARP,
                    "morphe_music_lyrics_word_anim_sharp",
                    "morphe_music_lyrics_word_anim_sharp_desc"),
            new Option<>(
                    WordHighlightMode.CHARACTER,
                    "morphe_music_lyrics_word_anim_character",
                    "morphe_music_lyrics_word_anim_character_desc"),
            new Option<>(
                    WordHighlightMode.KARAOKE,
                    "morphe_music_lyrics_word_anim_karaoke",
                    "morphe_music_lyrics_word_anim_karaoke_desc"));

    public LyricsWordHighlightPreference(Context context, AttributeSet attrs) {
        super(context, attrs, "morphe_music_lyrics_word_animation_mode_title",
                "morphe_music_lyrics_word_anim_style_label", OPTIONS);
    }

    @Override
    WordHighlightMode savedStyle() {
        return Settings.wordHighlightMode();
    }

    @Override
    void saveStyle(WordHighlightMode style) {
        Settings.LYRICS_WORD_ANIMATION_MODE.save(style.value);
    }

    @Override
    void resetStyle() {
        Settings.LYRICS_WORD_ANIMATION_MODE.resetToDefault();
    }

    @Override
    LoopingPreviewView<WordHighlightMode> createPreview(Context context, WordHighlightMode style) {
        return new WordHighlightPreviewView(context, style);
    }

    @Override
    int previewHeightDp() {
        return 104;
    }

    @Override
    int previewTopMarginDp() {
        return 14;
    }
}
