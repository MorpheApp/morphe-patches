/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7134
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.LyricsScrollAnimation;
import app.morphe.extension.music.patches.lyrics.ui.LoopingPreviewView;
import app.morphe.extension.music.patches.lyrics.ui.ScrollAnimationPreviewView;
import app.morphe.extension.music.settings.Settings;

/**
 * How the lyrics scroll to the next line.
 */
@SuppressWarnings("unused")
public class LyricsScrollAnimationPreference extends LyricsAnimationStylePreference<LyricsScrollAnimation> {

    private static final List<Option<LyricsScrollAnimation>> OPTIONS = List.of(
            new Option<>(
                    LyricsScrollAnimation.SIMPLE,
                    "morphe_music_lyrics_scroll_animation_entry_simple",
                    "morphe_music_lyrics_scroll_animation_simple_desc"),
            new Option<>(
                    LyricsScrollAnimation.SPRING,
                    "morphe_music_lyrics_scroll_animation_entry_spring",
                    "morphe_music_lyrics_scroll_animation_spring_desc"),
            new Option<>(
                    LyricsScrollAnimation.RELAXED,
                    "morphe_music_lyrics_scroll_animation_entry_relaxed",
                    "morphe_music_lyrics_scroll_animation_relaxed_desc"));

    public LyricsScrollAnimationPreference(Context context, AttributeSet attrs) {
        super(context, attrs, "morphe_music_lyrics_scroll_animation_title",
                "morphe_music_lyrics_scroll_animation_style_label", OPTIONS);
    }

    @Override
    LyricsScrollAnimation savedStyle() {
        return Settings.LYRICS_SCROLL_ANIMATION.get();
    }

    @Override
    void saveStyle(LyricsScrollAnimation style) {
        Settings.LYRICS_SCROLL_ANIMATION.save(style);
    }

    @Override
    void resetStyle() {
        Settings.LYRICS_SCROLL_ANIMATION.resetToDefault();
    }

    @Override
    LoopingPreviewView<LyricsScrollAnimation> createPreview(Context context, LyricsScrollAnimation style) {
        return new ScrollAnimationPreviewView(context, style);
    }

    @Override
    int previewHeightDp() {
        return 128;
    }

    @Override
    int previewTopMarginDp() {
        return 18;
    }
}
