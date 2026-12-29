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
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Objects;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle.PreviewBackground;
import app.morphe.extension.music.patches.lyrics.ui.LyricsFontManager;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.preference.LyricsAppearanceUi.ColorDraft;
import app.morphe.extension.music.settings.preference.LyricsAppearanceUi.ColorRow;
import app.morphe.extension.music.settings.preference.LyricsAppearanceUi.PreviewCard;
import app.morphe.extension.music.settings.preference.LyricsAppearanceUi.SurfaceTabs;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SliderMoved;
import app.morphe.extension.shared.utils.ActivityUtils;

/**
 * Text size, color and font of the lyrics panel and fullscreen, with a preview.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LyricsTextSizeColorPreference extends Preference {

    private static final String COLOR_ARRAY = "morphe_music_lyrics_text_color";

    private boolean dialogOpen;

    public LyricsTextSizeColorPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setTitle(str("morphe_music_lyrics_text_size_title"));
    }

    @Override
    public CharSequence getSummary() {
        return Settings.LYRICS_TEXT_COLOR_SEPARATE.get()
                ? LyricsAppearanceUi.formatPairSummary(surfaceSummary(false), surfaceSummary(true))
                : surfaceSummary(false);
    }

    private static String surfaceSummary(boolean fullscreen) {
        final int size = (fullscreen ? Settings.LYRICS_FULLSCREEN_TEXT_SIZE : Settings.LYRICS_TEXT_SIZE).get();
        String summary = SeekBarPreference.formatLabel(size, sizeConfig())
                + " · " + LyricsAppearanceUi.colorName(COLOR_ARRAY, colorDraft(fullscreen));
        String font = LyricsFontManager.fontName(fullscreen);
        return font.isEmpty() ? summary : summary + " · " + font;
    }

    private static SeekBarConfig sizeConfig() {
        return Objects.requireNonNull(SeekBarPreference.configFor(Settings.LYRICS_TEXT_SIZE));
    }

    private static ColorDraft colorDraft(boolean fullscreen) {
        return fullscreen
                ? new ColorDraft(Settings.LYRICS_FULLSCREEN_TEXT_COLOR_SLOT, Settings.LYRICS_FULLSCREEN_CUSTOM_TEXT_COLOR)
                : new ColorDraft(Settings.LYRICS_TEXT_COLOR_SLOT, Settings.LYRICS_FULLSCREEN_TEXT_COLOR);
    }

    @Override
    protected void onClick() {
        Context context = getContext();
        if (!dialogOpen && ActivityUtils.canShowDialog(context)) {
            dialogOpen = true;
            showDialog(context);
        }
    }

    private void showDialog(Context context) {
        Context appContext = context.getApplicationContext();
        SeekBarConfig sizeConfig = sizeConfig();
        int[] panelSize = {Settings.LYRICS_TEXT_SIZE.get()};
        int[] fullscreenSize = {Settings.LYRICS_FULLSCREEN_TEXT_SIZE.get()};
        ColorDraft panelColor = colorDraft(false);
        ColorDraft fullscreenColor = colorDraft(true);
        boolean[] wasReset = {false};
        Runnable[] refresh = new Runnable[1];

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp4, 0, Dim.dp4);

        SurfaceTabs tabs = new SurfaceTabs(
                context,
                str("morphe_music_lyrics_text_color_separate_summary"),
                Settings.LYRICS_TEXT_COLOR_SEPARATE.get(),
                () -> {
                    // Fullscreen starts with the style of the panel, unless it had one before.
                    if (!LyricsBackgroundStyle.hasSavedFullscreenTextColor()) {
                        fullscreenColor.copyFrom(panelColor);
                    }
                    if (Settings.LYRICS_FULLSCREEN_TEXT_SIZE.isSetToDefault()) {
                        fullscreenSize[0] = panelSize[0];
                    }
                },
                () -> refresh[0].run());
        container.addView(tabs.root);

        PreviewCard previewCard = LyricsAppearanceUi.createPreviewCard(context);
        container.addView(previewCard.root);

        container.addView(CustomDialog.createSectionTitle(
                context, str("morphe_music_lyrics_text_size_section_label")));
        SeekBar sizeSeek = SeekBarPreference.createSlider(context, sizeConfig, panelSize[0]);
        sizeSeek.setContentDescription(str("morphe_music_lyrics_text_size_section_label"));
        TextView currentSizeLabel = CustomDialog.createText(context, "", 14);
        TextView maxLabel = CustomDialog.createText(context, String.valueOf(sizeConfig.max()), 14);
        LinearLayout sizeRow = new LinearLayout(context);
        sizeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        seekLp.setMargins(Dim.dp8, Dim.dp8, Dim.dp8, Dim.dp8);
        sizeRow.addView(currentSizeLabel);
        sizeRow.addView(sizeSeek, seekLp);
        sizeRow.addView(maxLabel);
        container.addView(sizeRow);
        sizeSeek.setOnSeekBarChangeListener((SliderMoved) (bar, progress, fromUser) -> {
            if (fromUser) {
                (tabs.isEditingFullscreen() ? fullscreenSize : panelSize)[0] =
                        SeekBarPreference.progressToValue(sizeConfig, progress);
                refresh[0].run();
            }
        });

        ColorRow colors = new ColorRow(
                context, container, str("morphe_music_lyrics_text_color_swatch_label"), COLOR_ARRAY,
                (slot, customColor) -> LyricsBackgroundStyle.resolveTextColor(slot, customColor, false),
                () -> tabs.isEditingFullscreen() ? fullscreenColor : panelColor,
                () -> refresh[0].run());

        container.addView(CustomDialog.createSectionTitle(
                context, str("morphe_music_lyrics_custom_font_title")));
        TextView fontStatus = CustomDialog.createSecondaryText(context, "", 13);
        fontStatus.setPadding(0, 0, 0, Dim.dp8);
        container.addView(fontStatus);
        Button fontButton = CustomDialog.createButton(context, str("morphe_music_lyrics_custom_font_choose"),
                () -> LyricsFontPicker.open(tabs.isEditingFullscreen()));
        Button fontResetButton = CustomDialog.createButton(context, str("morphe_music_lyrics_custom_font_reset"),
                () -> LyricsFontPicker.reset(appContext, tabs.isEditingFullscreen()));
        LinearLayout fontRow = new LinearLayout(context);
        fontRow.addView(fontButton, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams fontResetLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fontResetLp.setMarginStart(Dim.dp8);
        fontRow.addView(fontResetButton, fontResetLp);
        container.addView(fontRow);

        refresh[0] = () -> {
            final boolean fullscreen = tabs.isEditingFullscreen();
            ColorDraft color = fullscreen ? fullscreenColor : panelColor;
            final int size = (fullscreen ? fullscreenSize : panelSize)[0];

            sizeSeek.setProgress(SeekBarPreference.valueToProgress(sizeConfig, size));
            currentSizeLabel.setText(String.valueOf(size));
            colors.update(color);

            String ownFont = LyricsFontManager.fontName(fullscreen);
            // Fullscreen without a font of its own uses the one of the panel.
            String shownFont = ownFont.isEmpty() ? LyricsFontManager.fontName(false) : ownFont;
            fontStatus.setText(shownFont.isEmpty()
                    ? str("morphe_music_lyrics_custom_font_summary_default")
                    : str("morphe_music_lyrics_custom_font_summary_active", shownFont));
            fontResetButton.setVisibility(ownFont.isEmpty() ? View.GONE : View.VISIBLE);

            PreviewBackground background =
                    LyricsBackgroundStyle.resolvePreviewBackground(appContext, fullscreen);
            previewCard.updateTextSize(size);
            previewCard.updateFont(fullscreen && !ownFont.isEmpty());
            previewCard.update(
                    background,
                    LyricsBackgroundStyle.resolveTextColor(
                            color.slot(), color.customColor(), background.lightSolidBackground()),
                    tabs.previewLabel(LyricsAppearanceUi.colorName(COLOR_ARRAY, color)));
        };
        refresh[0].run();

        // Also called after a font was picked or removed, which is saved at once.
        Runnable previewListener = () -> {
            refresh[0].run();
            notifyChanged();
        };
        LyricsBackgroundStyle.addPreviewListener(previewListener);

        LyricsAppearanceUi.showSettingsDialog(
                context,
                str("morphe_music_lyrics_text_size_title"),
                container,
                () -> {
                    Settings.LYRICS_TEXT_COLOR_SEPARATE.save(tabs.isSeparate());
                    Settings.LYRICS_TEXT_SIZE.save(panelSize[0]);
                    panelColor.save();
                    if (tabs.isSeparate() || wasReset[0]) {
                        Settings.LYRICS_FULLSCREEN_TEXT_SIZE.save(fullscreenSize[0]);
                        fullscreenColor.save();
                    }
                    LyricsBackgroundStyle.notifyStyleChanged();
                    notifyChanged();
                },
                () -> {
                    wasReset[0] = true;
                    panelSize[0] = Settings.LYRICS_TEXT_SIZE.defaultValue;
                    fullscreenSize[0] = Settings.LYRICS_FULLSCREEN_TEXT_SIZE.defaultValue;
                    panelColor.reset();
                    fullscreenColor.reset();
                    tabs.turnOffSeparate();
                    refresh[0].run();
                },
                () -> {
                    dialogOpen = false;
                    LyricsBackgroundStyle.removePreviewListener(previewListener);
                });
    }
}
