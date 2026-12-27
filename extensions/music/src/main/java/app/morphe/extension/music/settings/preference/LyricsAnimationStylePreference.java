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

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import app.morphe.extension.music.patches.lyrics.ui.LoopingPreviewView;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.utils.ActivityUtils;

/**
 * Chooses an animation style of the lyrics in a dialog with a looping live preview.
 *
 * @param <T> The style to choose.
 */
@SuppressWarnings("deprecation")
abstract class LyricsAnimationStylePreference<T> extends Preference {

    record Option<T>(T style, String titleKey, String descriptionKey) {
    }

    private final String titleKey;
    private final String styleLabelKey;
    private final List<Option<T>> options;
    private boolean dialogOpen;

    LyricsAnimationStylePreference(Context context, AttributeSet attrs, String titleKey,
                                   String styleLabelKey, List<Option<T>> options) {
        super(context, attrs);
        this.titleKey = titleKey;
        this.styleLabelKey = styleLabelKey;
        this.options = options;
        setTitle(str(titleKey));
        updateSummary();
        setOnPreferenceClickListener(preference -> {
            showStyleDialog(getContext());
            return true;
        });
    }

    abstract T savedStyle();

    abstract void saveStyle(T style);

    abstract void resetStyle();

    abstract LoopingPreviewView<T> createPreview(Context context, T style);

    abstract int previewHeightDp();

    /** Space above the preview, which the name of the style is drawn over. */
    abstract int previewTopMarginDp();

    private void updateSummary() {
        setSummary(str(optionOf(savedStyle()).titleKey()));
    }

    private void showStyleDialog(Context context) {
        if (dialogOpen || !ActivityUtils.canShowDialog(context)) {
            return;
        }

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp4, 0, Dim.dp4);

        // Dark contrast preview card consistent with LyricsAppearanceUi's preview framing.
        FrameLayout previewRoot = LyricsAppearanceUi.createRoundedPreviewFrame(context, previewHeightDp());
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF1A1D24, 0xFF12141A});
        cardBg.setCornerRadius(Dim.dp(14));
        previewRoot.setBackground(cardBg);
        container.addView(previewRoot);

        LoopingPreviewView<T> previewView = createPreview(context, savedStyle());
        FrameLayout.LayoutParams previewViewLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        previewViewLp.topMargin = Dim.dp(previewTopMarginDp());
        previewRoot.addView(previewView, previewViewLp);

        TextView badge = LyricsAppearanceUi.addPreviewBadge(previewRoot);
        LyricsAppearanceUi.addPreviewBorder(previewRoot, ThemeUtils.getDialogTextColor());

        TextView descriptionView = new TextView(context);
        descriptionView.setTextColor(ThemeUtils.getDialogSecondaryTextColor());
        descriptionView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        descriptionView.setPadding(Dim.dp(2), 0, Dim.dp(2), Dim.dp8);
        container.addView(descriptionView);

        container.addView(CustomDialog.createSectionTitle(context, str(styleLabelKey)));

        AtomicReference<Option<T>> selected = new AtomicReference<>(optionOf(savedStyle()));
        TextView[] optionChips = new TextView[options.size()];
        Runnable refreshUi = () -> {
            Option<T> option = selected.get();
            badge.setText(str(option.titleKey()));
            descriptionView.setText(str(option.descriptionKey()));
            previewView.setStyle(option.style());
            for (int i = 0; i < optionChips.length; i++) {
                CustomDialog.setButtonColors(optionChips[i], options.get(i) == option);
            }
        };

        for (int i = 0; i < optionChips.length; i++) {
            Option<T> option = options.get(i);
            TextView chip = CustomDialog.createButton(context, str(option.titleKey()), null);
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i < optionChips.length - 1) {
                chipLp.bottomMargin = Dim.dp8;
            }
            chip.setOnClickListener(v -> {
                selected.set(option);
                refreshUi.run();
            });
            optionChips[i] = chip;
            container.addView(chip, chipLp);
        }

        refreshUi.run();

        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(str(titleKey))
                .addScrollableContent(container)
                .setOkButton(str("morphe_settings_save"), () -> {
                    saveStyle(selected.get().style());
                    updateSummary();
                })
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset"), () -> {
                    resetStyle();
                    updateSummary();
                })
                .build();
        dialog.getDialog().setOnDismissListener(d -> dialogOpen = false);
        dialog.show();
        dialogOpen = true;
    }

    private Option<T> optionOf(T style) {
        for (Option<T> option : options) {
            if (option.style() == style) {
                return option;
            }
        }
        throw new IllegalStateException("No option for style: " + style);
    }
}
