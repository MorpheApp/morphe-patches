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
import android.content.res.ColorStateList;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Combined settings preference for lyrics text size and text color (shared or per-surface for
 * panel and fullscreen), adjusted together in one dialog with a live preview.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LyricsTextSizeColorPreference extends Preference {

    private static final class ColorDraft {
        int slot;
        String customHex;

        ColorDraft(boolean fullscreen) {
            this.slot = normalizeSlot(LyricsBackgroundStyle.savedTextColorSlot(fullscreen));
            this.customHex = LyricsBackgroundStyle.savedCustomTextColor(fullscreen);
        }

        void copyFrom(ColorDraft source) {
            this.slot = source.slot;
            this.customHex = source.customHex;
        }
    }

    private boolean dialogOpen;

    public LyricsTextSizeColorPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        initialize();
    }

    public LyricsTextSizeColorPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize();
    }

    public LyricsTextSizeColorPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    public LyricsTextSizeColorPreference(Context context) {
        super(context);
        initialize();
    }

    private void initialize() {
        setTitle(str("morphe_music_lyrics_text_size_title"));
        updateSummary();
        setOnPreferenceClickListener(preference -> {
            showDialog(getContext());
            return true;
        });
    }

    public void updateSummary() {
        setSummary(sizeSummary() + " · " + colorSummary());
    }

    private static String sizeSummary() {
        SeekBarConfig config = SeekBarPreference.configFor(Settings.LYRICS_TEXT_SIZE);
        String panelLabel = formatSize(Settings.LYRICS_TEXT_SIZE.get(), config);
        if (!Settings.LYRICS_TEXT_COLOR_SEPARATE.get()) {
            return panelLabel;
        }
        String fullscreenLabel = formatSize(Settings.LYRICS_FULLSCREEN_TEXT_SIZE.get(), config);
        return LyricsAppearanceUi.formatPairSummary(panelLabel, fullscreenLabel);
    }

    private static String formatSize(int value, @Nullable SeekBarConfig config) {
        return config != null ? SeekBarPreference.formatLabel(value, config) : String.valueOf(value);
    }

    private static String colorSummary() {
        if (!Settings.LYRICS_TEXT_COLOR_SEPARATE.get()) {
            int slot = normalizeSlot(LyricsBackgroundStyle.savedTextColorSlot(false));
            if (slot == 0) {
                return str("morphe_settings_name_default_item");
            }
            return colorNameForSlot(slot, LyricsBackgroundStyle.savedCustomTextColor(false));
        }
        String panelLabel = colorNameForSlot(
                normalizeSlot(LyricsBackgroundStyle.savedTextColorSlot(false)),
                LyricsBackgroundStyle.savedCustomTextColor(false));
        String fullscreenLabel = colorNameForSlot(
                normalizeSlot(LyricsBackgroundStyle.savedTextColorSlot(true)),
                LyricsBackgroundStyle.savedCustomTextColor(true));
        return LyricsAppearanceUi.formatPairSummary(panelLabel, fullscreenLabel);
    }

    private void showDialog(Context context) {
        if (dialogOpen || context == null
                || (context instanceof Activity activity
                && (activity.isFinishing() || activity.isDestroyed()))) {
            return;
        }
        dialogOpen = true;
        Context appContext = context.getApplicationContext();

        final SeekBarConfig sizeConfig = SeekBarPreference.configFor(Settings.LYRICS_TEXT_SIZE);
        if (sizeConfig == null) {
            dialogOpen = false;
            return;
        }
        final int sizeMin = sizeConfig.min();
        final int sizeMax = sizeConfig.max();
        final int sizeDefault = sizeConfig.setting().defaultValue;

        final int[] panelSize = {Settings.LYRICS_TEXT_SIZE.get()};
        final int[] fullscreenSize = {Settings.LYRICS_FULLSCREEN_TEXT_SIZE.get()};
        final boolean initialSeparate = Settings.LYRICS_TEXT_COLOR_SEPARATE.get();
        final boolean[] draftSeparate = {initialSeparate};
        final boolean[] draftTabFullscreen = {false};
        final boolean[] seededFullscreen = {initialSeparate};

        final ColorDraft panelDraft = new ColorDraft(false);
        final ColorDraft fullscreenDraft = new ColorDraft(true);

        TypedValue tv = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.colorAccent, tv, true);
        int colorAccent = tv.data;
        int fg = ThemeUtils.getDialogTextColor();
        int mutedFg = LyricsAppearanceUi.withAlpha(fg, 0xA8);
        int dialogBg = ThemeUtils.getDialogBackgroundColor();

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp4, 0, Dim.dp4);

        final Runnable[] refreshRef = new Runnable[1];
        LyricsAppearanceUi.SurfaceTabs surfaceTabs = LyricsAppearanceUi.createSurfaceTabs(
                context,
                str("morphe_music_lyrics_text_color_separate_summary"),
                draftSeparate,
                draftTabFullscreen,
                fg,
                mutedFg,
                checked -> {
                    if (checked && !seededFullscreen[0]) {
                        seededFullscreen[0] = true;
                        if (!LyricsBackgroundStyle.hasSavedFullscreenTextColor()) {
                            fullscreenDraft.copyFrom(panelDraft);
                        }
                        if (!hasSavedFullscreenTextSize()) {
                            fullscreenSize[0] = panelSize[0];
                        }
                    }
                },
                () -> {
                    if (refreshRef[0] != null) {
                        refreshRef[0].run();
                    }
                });
        container.addView(surfaceTabs.root);

        LyricsAppearanceUi.PreviewCard previewCard = LyricsAppearanceUi.createPreviewCard(context, fg);
        container.addView(previewCard.root);

        container.addView(LyricsAppearanceUi.createSectionHeader(
                context, str("morphe_music_lyrics_text_size_section_label"), fg));

        TextView sizeLabel = new TextView(context);
        sizeLabel.setGravity(Gravity.CENTER);
        sizeLabel.setTextColor(colorAccent);
        sizeLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        updateSizeLabel(sizeLabel, panelSize[0], sizeConfig);

        SeekBar sizeSeek = new SeekBar(context);
        sizeSeek.setMax((sizeMax - sizeMin) / sizeConfig.step());
        sizeSeek.setProgress(SeekBarPreference.valueToProgress(sizeConfig, panelSize[0]));
        sizeSeek.setProgressTintList(ColorStateList.valueOf(colorAccent));
        sizeSeek.setThumbTintList(ColorStateList.valueOf(colorAccent));

        LinearLayout seekCenter = new LinearLayout(context);
        seekCenter.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = Dim.dp8;
        labelLp.bottomMargin = Dim.dp8;
        seekCenter.addView(sizeLabel, labelLp);
        seekCenter.addView(sizeSeek, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout sizeRow = new LinearLayout(context);
        sizeRow.setOrientation(LinearLayout.HORIZONTAL);
        sizeRow.setGravity(Gravity.BOTTOM);

        TextView minLabel = new TextView(context);
        minLabel.setText(String.valueOf(sizeMin));
        minLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        sizeRow.addView(minLabel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams centerLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        centerLp.setMarginStart(Dim.dp8);
        centerLp.setMarginEnd(Dim.dp8);
        sizeRow.addView(seekCenter, centerLp);

        TextView maxLabel = new TextView(context);
        maxLabel.setText(String.valueOf(sizeMax));
        maxLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        sizeRow.addView(maxLabel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        container.addView(sizeRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        container.addView(LyricsAppearanceUi.createSectionHeader(
                context, str("morphe_music_lyrics_text_color_swatch_label"), fg));
        LinearLayout swatchRow = LyricsAppearanceUi.createHorizontalSwatchRow(context, container);

        int[] slots = LyricsAppearanceUi.buildTextColorSlots(LyricsBackgroundStyle.textColorPresetCount());
        List<LyricsAppearanceUi.SwatchHolder> swatches = new ArrayList<>();
        LyricsAppearanceUi.SwatchHolder customSwatch = LyricsAppearanceUi.createSwatchCell(
                context, "+", fg, str("morphe_settings_name_custom_item"));

        Runnable refreshUi = () -> {
            boolean editingFullscreen = surfaceTabs.isEditingFullscreen();
            ColorDraft activeDraft = editingFullscreen ? fullscreenDraft : panelDraft;
            int activeSize = editingFullscreen ? fullscreenSize[0] : panelSize[0];
            LyricsBackgroundStyle.PreviewBackground previewBg =
                    LyricsBackgroundStyle.resolvePreviewBackground(appContext, editingFullscreen);

            int activeProgress = SeekBarPreference.valueToProgress(sizeConfig, activeSize);
            if (sizeSeek.getProgress() != activeProgress) {
                sizeSeek.setProgress(activeProgress);
            }
            updateSizeLabel(sizeLabel, activeSize, sizeConfig);
            previewCard.updateTextSize(activeSize);

            for (int i = 0; i < slots.length; i++) {
                int slot = slots[i];
                int color = LyricsBackgroundStyle.resolveTextColor(slot, null, false);
                LyricsAppearanceUi.styleSwatchHolder(
                        swatches.get(i), color, activeDraft.slot == slot, fg, dialogBg);
            }
            int customResolved = LyricsBackgroundStyle.resolveTextColor(-1, activeDraft.customHex, false);
            LyricsAppearanceUi.styleSwatchHolder(
                    customSwatch,
                    activeDraft.slot == -1 ? customResolved : LyricsAppearanceUi.withAlpha(fg, 0x22),
                    activeDraft.slot == -1, fg, dialogBg);

            int inkColor = LyricsBackgroundStyle.resolveTextColor(
                    activeDraft.slot, activeDraft.customHex, previewBg.lightSolidBackground());
            String badgeText = colorNameForSlot(activeDraft.slot, activeDraft.customHex)
                    + " · " + LyricsAppearanceUi.activeSurfaceBadgeSuffix(draftSeparate[0], editingFullscreen);
            previewCard.update(
                    previewBg.useDynamicBlur(), previewBg.animateBlur(),
                    previewBg.drawable(), inkColor, badgeText);
        };
        refreshRef[0] = refreshUi;

        sizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) {
                    return;
                }
                int value = SeekBarPreference.progressToValue(sizeConfig, progress);
                if (surfaceTabs.isEditingFullscreen()) {
                    fullscreenSize[0] = value;
                } else {
                    panelSize[0] = value;
                }
                updateSizeLabel(sizeLabel, value, sizeConfig);
                refreshUi.run();
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });

        int swatchCellPx = Dim.dp(44);
        for (int slot : slots) {
            LyricsAppearanceUi.SwatchHolder swatch = LyricsAppearanceUi.createSwatchCell(
                    context, slot == 1 ? "A" : null, fg,
                    str("morphe_music_lyrics_share_color_swatch", slot + 1));
            swatches.add(swatch);
            swatch.hitBox().setOnClickListener(v -> {
                (surfaceTabs.isEditingFullscreen() ? fullscreenDraft : panelDraft).slot = slot;
                refreshUi.run();
            });
            swatchRow.addView(swatch.hitBox(), new LinearLayout.LayoutParams(swatchCellPx, swatchCellPx));
        }
        customSwatch.hitBox().setOnClickListener(v -> {
            ColorDraft targetDraft = surfaceTabs.isEditingFullscreen() ? fullscreenDraft : panelDraft;
            LyricsAppearanceUi.showColorPickerDialog(
                    context,
                    str("morphe_music_lyrics_text_color_swatch_label"),
                    LyricsBackgroundStyle.resolveTextColor(-1, targetDraft.customHex, false),
                    chosenColor -> {
                        targetDraft.customHex = String.format(Locale.US, "#%06X", chosenColor & 0x00FFFFFF);
                        targetDraft.slot = -1;
                        refreshUi.run();
                    });
        });
        swatchRow.addView(customSwatch.hitBox(), new LinearLayout.LayoutParams(swatchCellPx, swatchCellPx));

        final Runnable photoLoadedListener = () -> {
            if (dialogOpen) {
                refreshUi.run();
            }
        };
        LyricsBackgroundStyle.addPhotoLoadedListener(photoLoadedListener);
        refreshUi.run();

        LyricsAppearanceUi.showSettingsDialog(
                context,
                str("morphe_music_lyrics_text_size_title"),
                container,
                () -> {
                    if (panelSize[0] != Settings.LYRICS_TEXT_SIZE.get()) {
                        Settings.LYRICS_TEXT_SIZE.save(panelSize[0]);
                    }
                    Settings.LYRICS_TEXT_COLOR_SEPARATE.save(draftSeparate[0]);
                    LyricsBackgroundStyle.saveSurfaceTextColor(
                            false, panelDraft.slot, panelDraft.customHex);
                    if (draftSeparate[0]) {
                        if (fullscreenSize[0] != Settings.LYRICS_FULLSCREEN_TEXT_SIZE.get()) {
                            Settings.LYRICS_FULLSCREEN_TEXT_SIZE.save(fullscreenSize[0]);
                        }
                        LyricsBackgroundStyle.saveSurfaceTextColor(
                                true, fullscreenDraft.slot, fullscreenDraft.customHex);
                    }
                    LyricsBackgroundStyle.notifyStyleChanged();
                    updateSummary();
                },
                () -> {
                    panelSize[0] = sizeDefault;
                    fullscreenSize[0] = sizeDefault;
                    sizeSeek.setProgress(SeekBarPreference.valueToProgress(sizeConfig, sizeDefault));
                    updateSizeLabel(sizeLabel, sizeDefault, sizeConfig);
                    LyricsBackgroundStyle.resetPanelTextColor();
                    panelDraft.slot = 0;
                    panelDraft.customHex = null;
                    fullscreenDraft.slot = 0;
                    fullscreenDraft.customHex = null;
                    refreshUi.run();
                    updateSummary();
                },
                () -> {
                    dialogOpen = false;
                    LyricsBackgroundStyle.removePhotoLoadedListener(photoLoadedListener);
                },
                "Could not show lyrics text size and color dialog"
        );
    }

    private static boolean hasSavedFullscreenTextSize() {
        return app.morphe.extension.shared.settings.Setting.preferences.preferences
                .contains(Settings.LYRICS_FULLSCREEN_TEXT_SIZE.key);
    }

    private static void updateSizeLabel(TextView label, int value, SeekBarConfig config) {
        label.setText(SeekBarPreference.formatLabel(value, config));
    }

    private static int normalizeSlot(int slot) {
        return LyricsBackgroundStyle.isDefaultTextColorSlot(slot) ? 0 : slot;
    }

    public static String colorNameKeyForSlot(int slot) {
        if (slot == 1) {
            return "morphe_music_lyrics_text_color_auto";
        }
        int maxPresetSlot = LyricsBackgroundStyle.textColorPresetCount() + 1;
        if (slot >= 3 && slot <= maxPresetSlot) {
            return "morphe_music_lyrics_text_color_preset_" + (slot - 2);
        }
        if (slot == -1) {
            return "morphe_settings_name_custom_item";
        }
        return "morphe_settings_name_default_item";
    }

    private static String colorNameForSlot(int slot, String customHex) {
        String label = str(colorNameKeyForSlot(slot));
        if (slot == -1) {
            String hex = customHex != null ? customHex.toUpperCase(Locale.US) : "";
            if (!hex.isEmpty()) {
                return label + " (" + hex + ")";
            }
        }
        return label;
    }
}
