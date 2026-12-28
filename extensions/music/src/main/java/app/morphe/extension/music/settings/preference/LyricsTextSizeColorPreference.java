/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsFontManager;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SliderMoved;
import app.morphe.extension.shared.utils.ActivityUtils;

/** Lyrics text size and color settings for panel and fullscreen, with live preview. */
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

    public LyricsTextSizeColorPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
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
        String summary = sizeSummary() + " · " + colorSummary();
        String font = fontLabel(Settings.LYRICS_CUSTOM_FONT.get());
        if (!font.isEmpty()) {
            summary += " · " + font;
        }
        setSummary(summary);
    }

    private static String fontLabel(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "";
        }
        int sep = raw.indexOf('|');
        return (sep >= 0 ? raw.substring(sep + 1) : raw).trim();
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
        if (dialogOpen || !ActivityUtils.canShowDialog(context)) {
            return;
        }
        dialogOpen = true;
        Context appContext = context.getApplicationContext();

        SeekBarConfig sizeConfig = SeekBarPreference.configFor(Settings.LYRICS_TEXT_SIZE);
        if (sizeConfig == null) {
            dialogOpen = false;
            return;
        }
        final int sizeDefault = sizeConfig.setting().defaultValue;

        int[] panelSize = {Settings.LYRICS_TEXT_SIZE.get()};
        int[] fullscreenSize = {Settings.LYRICS_FULLSCREEN_TEXT_SIZE.get()};
        final boolean initialSeparate = Settings.LYRICS_TEXT_COLOR_SEPARATE.get();
        boolean[] draftSeparate = {initialSeparate};
        boolean[] draftTabFullscreen = {false};
        boolean[] seededFullscreen = {initialSeparate};

        ColorDraft panelDraft = new ColorDraft(false);
        ColorDraft fullscreenDraft = new ColorDraft(true);
        String[] panelFont = {Settings.LYRICS_CUSTOM_FONT.get()};
        String[] fullscreenFont = {Settings.LYRICS_FULLSCREEN_CUSTOM_FONT.get()};

        int fg = ThemeUtils.getDialogTextColor();
        int dialogBg = ThemeUtils.getDialogBackgroundColor();

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp4, 0, Dim.dp4);

        Runnable[] refreshRef = new Runnable[1];
        TextView[] fontStatusRef = new TextView[1];
        Button[] fontResetButtonRef = new Button[1];
        LyricsAppearanceUi.SurfaceTabs surfaceTabs = LyricsAppearanceUi.createSurfaceTabs(
                context,
                str("morphe_music_lyrics_text_color_separate_summary"),
                draftSeparate,
                draftTabFullscreen,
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

        container.addView(CustomDialog.createSectionTitle(
                context, str("morphe_music_lyrics_text_size_section_label")));

        SeekBar sizeSeek = SeekBarPreference.createSlider(context, sizeConfig, panelSize[0]);
        sizeSeek.setContentDescription(str("morphe_music_lyrics_text_size_section_label"));

        LinearLayout sizeRow = new LinearLayout(context);
        sizeRow.setOrientation(LinearLayout.HORIZONTAL);
        sizeRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView currentSizeLabel = CustomDialog.createText(context, String.valueOf(panelSize[0]), 14);
        sizeRow.addView(currentSizeLabel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        seekLp.setMarginStart(Dim.dp8);
        seekLp.setMarginEnd(Dim.dp8);
        seekLp.topMargin = Dim.dp8;
        seekLp.bottomMargin = Dim.dp8;
        sizeRow.addView(sizeSeek, seekLp);

        TextView maxLabel = CustomDialog.createText(context, String.valueOf(sizeConfig.max()), 14);
        sizeRow.addView(maxLabel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        container.addView(sizeRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        container.addView(CustomDialog.createSectionTitle(
                context, str("morphe_music_lyrics_text_color_swatch_label")));
        LinearLayout swatchRow = LyricsAppearanceUi.createHorizontalSwatchRow(context, container);

        int[] slots = LyricsAppearanceUi.buildTextColorSlots(LyricsBackgroundStyle.textColorPresetCount());
        List<LyricsAppearanceUi.SwatchHolder> swatches = new ArrayList<>();
        LyricsAppearanceUi.SwatchHolder customSwatch = LyricsAppearanceUi.createSwatchCell(
                context, "+", fg, str("morphe_settings_name_custom_item"), true);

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
            currentSizeLabel.setText(String.valueOf(activeSize));
            previewCard.updateTextSize(activeSize);

            for (int i = 0; i < slots.length; i++) {
                int slot = slots[i];
                int color = LyricsBackgroundStyle.resolveTextColor(slot, null, false);
                LyricsAppearanceUi.styleSwatchHolder(
                        swatches.get(i), color, activeDraft.slot == slot, fg, dialogBg,
                        colorNameForSlot(slot, activeDraft.customHex));
            }
            int customResolved = LyricsBackgroundStyle.resolveTextColor(-1, activeDraft.customHex, false);
            LyricsAppearanceUi.styleSwatchHolder(
                    customSwatch,
                    activeDraft.slot == -1 ? customResolved : Utils.withAlpha(fg, 0x22),
                    activeDraft.slot == -1, fg, dialogBg,
                    colorNameForSlot(-1, activeDraft.customHex));

            int inkColor = LyricsBackgroundStyle.resolveTextColor(
                    activeDraft.slot, activeDraft.customHex, previewBg.lightSolidBackground());
            String badgeText = colorNameForSlot(activeDraft.slot, activeDraft.customHex)
                    + " · " + LyricsAppearanceUi.activeSurfaceBadgeSuffix(draftSeparate[0], editingFullscreen);
            previewCard.updateFont(
                    LyricsFontManager.mainTypeface(editingFullscreen),
                    LyricsFontManager.regularOrMainTypeface(editingFullscreen),
                    LyricsFontManager.mainFontVariation(editingFullscreen));
            previewCard.update(
                    previewBg.useDynamicBlur(), previewBg.animateBlur(),
                    previewBg.drawable(), inkColor, badgeText);
            String fontLabel = LyricsFontManager.activeFontSummaryName(editingFullscreen);
            fontStatusRef[0].setText(fontLabel.isEmpty()
                    ? str("morphe_music_lyrics_custom_font_summary_default")
                    : str("morphe_music_lyrics_custom_font_summary_active", fontLabel));
            fontResetButtonRef[0].setVisibility(fontLabel.isEmpty() ? View.GONE : View.VISIBLE);
        };
        refreshRef[0] = refreshUi;

        sizeSeek.setOnSeekBarChangeListener((SliderMoved) (bar, progress, fromUser) -> {
            if (!fromUser) {
                return;
            }
            int value = SeekBarPreference.progressToValue(sizeConfig, progress);
            if (surfaceTabs.isEditingFullscreen()) {
                fullscreenSize[0] = value;
            } else {
                panelSize[0] = value;
            }
            currentSizeLabel.setText(String.valueOf(value));
            refreshUi.run();
        });

        int swatchCellPx = Dim.dp(44);
        for (int slot : slots) {
            LyricsAppearanceUi.SwatchHolder swatch = LyricsAppearanceUi.createSwatchCell(
                    context, slot == 1 ? "A" : null, fg,
                    str("morphe_music_lyrics_share_color_swatch", slot + 1), true);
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

        container.addView(CustomDialog.createSectionTitle(
                context, str("morphe_music_lyrics_custom_font_title")));
        TextView fontStatus = new TextView(context);
        fontStatus.setTextColor(ThemeUtils.getDialogSecondaryTextColor());
        fontStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        fontStatus.setPadding(0, 0, 0, Dim.dp8);
        fontStatusRef[0] = fontStatus;
        container.addView(fontStatus);
        Button fontButton = CustomDialog.createButton(
                context, str("morphe_music_lyrics_custom_font_choose"), null);
        Button fontResetButton = CustomDialog.createButton(
                context, str("morphe_music_lyrics_custom_font_reset"), null);
        fontResetButtonRef[0] = fontResetButton;
        LinearLayout fontRow = new LinearLayout(context);
        fontRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams fontChooseLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams fontResetLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fontResetLp.setMarginStart(Dim.dp8);
        fontRow.addView(fontButton, fontChooseLp);
        fontRow.addView(fontResetButton, fontResetLp);
        container.addView(fontRow);

        Runnable fontChanged = () -> {
            boolean editingFullscreen = surfaceTabs.isEditingFullscreen();
            if (editingFullscreen) {
                fullscreenFont[0] = Settings.LYRICS_FULLSCREEN_CUSTOM_FONT.get();
            } else {
                panelFont[0] = Settings.LYRICS_CUSTOM_FONT.get();
            }
            refreshUi.run();
            updateSummary();
        };
        fontButton.setOnClickListener(v ->
                LyricsCustomFontPreference.startFontPick(surfaceTabs.isEditingFullscreen(), fontChanged));
        fontResetButton.setOnClickListener(v ->
                LyricsCustomFontPreference.resetFont(
                        appContext, surfaceTabs.isEditingFullscreen(), fontChanged));

        Runnable photoLoadedListener = () -> {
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
                    currentSizeLabel.setText(String.valueOf(sizeDefault));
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
