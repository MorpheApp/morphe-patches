/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7134
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.morphe.extension.music.patches.lyrics.model.LyricsScrollAnimation;
import app.morphe.extension.music.patches.lyrics.ui.ScrollAnimationPreviewView;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.utils.ActivityUtils;

/**
 * Settings preference for choosing the lyrics scroll animation with a looping live preview.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LyricsScrollAnimationPreference extends Preference {

    private record ModeOption(LyricsScrollAnimation mode, String titleKey, String descriptionKey) {
    }

    private static final ModeOption[] OPTIONS = {
            new ModeOption(
                    LyricsScrollAnimation.SIMPLE,
                    "morphe_music_lyrics_scroll_animation_entry_simple",
                    "morphe_music_lyrics_scroll_animation_simple_desc"),
            new ModeOption(
                    LyricsScrollAnimation.SPRING,
                    "morphe_music_lyrics_scroll_animation_entry_spring",
                    "morphe_music_lyrics_scroll_animation_spring_desc"),
            new ModeOption(
                    LyricsScrollAnimation.RELAXED,
                    "morphe_music_lyrics_scroll_animation_entry_relaxed",
                    "morphe_music_lyrics_scroll_animation_relaxed_desc")
    };

    private boolean dialogOpen;

    public LyricsScrollAnimationPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    private void initialize() {
        setTitle(str("morphe_music_lyrics_scroll_animation_title"));
        updateSummary();
        setOnPreferenceClickListener(preference -> {
            showScrollDialog(getContext());
            return true;
        });
    }

    public void updateSummary() {
        setSummary(str(optionFor(Settings.LYRICS_SCROLL_ANIMATION.get()).titleKey()));
    }

    private void showScrollDialog(Context context) {
        if (dialogOpen || !ActivityUtils.canShowDialog(context)) {
            return;
        }

        LyricsScrollAnimation[] draftMode = {Settings.LYRICS_SCROLL_ANIMATION.get()};
        int fg = ThemeUtils.getDialogTextColor();

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp4, 0, Dim.dp4);

        FrameLayout previewRoot = LyricsAppearanceUi.createRoundedPreviewFrame(context, 128);
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF1A1D24, 0xFF12141A});
        cardBg.setCornerRadius(Dim.dp(14));
        previewRoot.setBackground(cardBg);
        container.addView(previewRoot);

        ScrollAnimationPreviewView previewView = new ScrollAnimationPreviewView(context);
        FrameLayout.LayoutParams previewViewLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        previewViewLp.topMargin = Dim.dp(18);
        previewRoot.addView(previewView, previewViewLp);

        TextView badge = LyricsAppearanceUi.addPreviewBadge(previewRoot);
        LyricsAppearanceUi.addPreviewBorder(previewRoot, fg);

        TextView descriptionView = new TextView(context);
        descriptionView.setTextColor(ThemeUtils.getDialogSecondaryTextColor());
        descriptionView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        descriptionView.setPadding(Dim.dp(2), 0, Dim.dp(2), Dim.dp8);
        container.addView(descriptionView);

        container.addView(CustomDialog.createSectionTitle(
                context, str("morphe_music_lyrics_scroll_animation_style_label")));

        TextView[] optionChips = new TextView[OPTIONS.length];
        Runnable refreshUi = () -> {
            ModeOption selected = optionFor(draftMode[0]);
            badge.setText(str(selected.titleKey()));
            descriptionView.setText(str(selected.descriptionKey()));
            previewView.setScrollMode(draftMode[0]);
            for (int i = 0; i < OPTIONS.length; i++) {
                CustomDialog.setButtonColors(optionChips[i], OPTIONS[i].mode() == draftMode[0]);
            }
        };

        for (int i = 0; i < OPTIONS.length; i++) {
            LyricsScrollAnimation optionMode = OPTIONS[i].mode();
            TextView chip = CustomDialog.createButton(context, str(OPTIONS[i].titleKey()), null);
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

        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_lyrics_scroll_animation_title"))
                .addScrollableContent(container)
                .setOkButton(str("morphe_settings_save"), () -> {
                    Settings.LYRICS_SCROLL_ANIMATION.save(draftMode[0]);
                    updateSummary();
                })
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset"), () -> {
                    Settings.LYRICS_SCROLL_ANIMATION.resetToDefault();
                    updateSummary();
                })
                .build();
        dialog.getDialog().setOnDismissListener(d -> dialogOpen = false);
        dialog.show();
        dialogOpen = true;
    }

    private static ModeOption optionFor(LyricsScrollAnimation mode) {
        for (ModeOption option : OPTIONS) {
            if (option.mode() == mode) {
                return option;
            }
        }
        return OPTIONS[1];
    }
}
