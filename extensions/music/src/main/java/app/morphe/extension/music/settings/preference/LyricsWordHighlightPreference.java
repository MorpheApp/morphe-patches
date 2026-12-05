/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.morphe.extension.music.patches.lyrics.ui.WordHighlightPreviewView;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.Settings.WordHighlightMode;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Settings preference for choosing the word highlight animation style with a looping live preview.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LyricsWordHighlightPreference extends Preference {

    private record ModeOption(WordHighlightMode mode, String titleKey, String descriptionKey) {
    }

    private static final ModeOption[] OPTIONS = {
            new ModeOption(
                    WordHighlightMode.SMOOTH,
                    "morphe_music_lyrics_word_anim_smooth",
                    "morphe_music_lyrics_word_anim_smooth_desc"),
            new ModeOption(
                    WordHighlightMode.SHARP,
                    "morphe_music_lyrics_word_anim_sharp",
                    "morphe_music_lyrics_word_anim_sharp_desc"),
            new ModeOption(
                    WordHighlightMode.CHARACTER,
                    "morphe_music_lyrics_word_anim_character",
                    "morphe_music_lyrics_word_anim_character_desc"),
            new ModeOption(
                    WordHighlightMode.KARAOKE,
                    "morphe_music_lyrics_word_anim_karaoke",
                    "morphe_music_lyrics_word_anim_karaoke_desc")
    };

    private boolean dialogOpen;

    public LyricsWordHighlightPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        initialize();
    }

    public LyricsWordHighlightPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize();
    }

    public LyricsWordHighlightPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    public LyricsWordHighlightPreference(Context context) {
        super(context);
        initialize();
    }

    private void initialize() {
        setTitle(str("morphe_music_lyrics_word_animation_mode_title"));
        updateSummary();
        setOnPreferenceClickListener(preference -> {
            showHighlightDialog(getContext());
            return true;
        });
    }

    public void updateSummary() {
        setSummary(str(optionFor(Settings.wordHighlightMode()).titleKey()));
    }

    private void showHighlightDialog(Context context) {
        if (dialogOpen || context == null
                || (context instanceof Activity activity
                && (activity.isFinishing() || activity.isDestroyed()))) {
            return;
        }
        dialogOpen = true;

        final WordHighlightMode[] draftMode = {Settings.wordHighlightMode()};
        int fg = ThemeUtils.getDialogTextColor();
        int mutedFg = LyricsAppearanceUi.withAlpha(fg, 0xAA);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp4, 0, Dim.dp4);

        // Dark contrast preview card consistent with LyricsAppearanceUi's preview framing.
        FrameLayout previewRoot = LyricsAppearanceUi.createRoundedPreviewFrame(context, 104, Dim.dp8);
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF1A1D24, 0xFF12141A});
        cardBg.setCornerRadius(Dim.dp(14));
        previewRoot.setBackground(cardBg);
        container.addView(previewRoot);

        WordHighlightPreviewView previewView = new WordHighlightPreviewView(context);
        FrameLayout.LayoutParams previewViewLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        previewViewLp.topMargin = Dim.dp(14);
        previewRoot.addView(previewView, previewViewLp);

        TextView badge = LyricsAppearanceUi.addPreviewBadge(previewRoot);
        LyricsAppearanceUi.addPreviewBorder(previewRoot, fg);

        TextView descriptionView = new TextView(context);
        descriptionView.setTextColor(mutedFg);
        descriptionView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        descriptionView.setPadding(Dim.dp(2), 0, Dim.dp(2), Dim.dp8);
        container.addView(descriptionView);

        container.addView(LyricsAppearanceUi.createSectionHeader(
                context, str("morphe_music_lyrics_word_anim_style_label"), fg));

        TextView[] optionChips = new TextView[OPTIONS.length];
        Runnable refreshUi = () -> {
            ModeOption selected = optionFor(draftMode[0]);
            badge.setText(str(selected.titleKey()));
            descriptionView.setText(str(selected.descriptionKey()));
            previewView.setHighlightMode(draftMode[0]);
            for (int i = 0; i < OPTIONS.length; i++) {
                LyricsAppearanceUi.styleModeChip(optionChips[i], OPTIONS[i].mode() == draftMode[0], fg);
            }
        };

        for (int i = 0; i < OPTIONS.length; i++) {
            final WordHighlightMode optionMode = OPTIONS[i].mode();
            TextView chip = LyricsAppearanceUi.createModeChip(context, str(OPTIONS[i].titleKey()));
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i < OPTIONS.length - 1) {
                chipLp.bottomMargin = Dim.dp8;
            }
            chip.setOnClickListener(v -> {
                draftMode[0] = optionMode;
                refreshUi.run();
            });
            optionChips[i] = chip;
            container.addView(chip, chipLp);
        }

        refreshUi.run();

        LyricsAppearanceUi.showSettingsDialog(
                context,
                str("morphe_music_lyrics_word_animation_mode_title"),
                container,
                () -> {
                    Settings.LYRICS_WORD_ANIMATION_MODE.save(draftMode[0].value);
                    updateSummary();
                },
                () -> {
                    Settings.LYRICS_WORD_ANIMATION_MODE.resetToDefault();
                    updateSummary();
                },
                () -> dialogOpen = false,
                "Could not show lyrics word highlight dialog"
        );
    }

    private static ModeOption optionFor(WordHighlightMode mode) {
        for (ModeOption option : OPTIONS) {
            if (option.mode() == mode) {
                return option;
            }
        }
        return OPTIONS[0];
    }
}
