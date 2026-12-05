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
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle.AppearanceScope;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.BackgroundMode;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Dedicated settings preference for customizing the lyrics text color and whether it applies
 * to both panel and fullscreen, panel only, or fullscreen only, with live preview.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LyricsTextColorPreference extends Preference {

    private boolean dialogOpen;

    public LyricsTextColorPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        initialize();
    }

    public LyricsTextColorPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize();
    }

    public LyricsTextColorPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    public LyricsTextColorPreference(Context context) {
        super(context);
        initialize();
    }

    private void initialize() {
        setTitle(str("morphe_music_lyrics_text_color_title"));
        updateSummary();
        setOnPreferenceClickListener(preference -> {
            showTextColorDialog(getContext());
            return true;
        });
    }

    public void updateSummary() {
        int slot = normalizeSlot(Settings.LYRICS_TEXT_COLOR_SLOT.get());
        if (slot == 0) {
            setSummary(str("morphe_settings_name_default_item"));
            return;
        }
        String colorLabel = colorNameForSlot(slot, Settings.LYRICS_FULLSCREEN_TEXT_COLOR.get());
        String scopeLabel = LyricsAppearanceUi.scopeSummaryLabel(Settings.LYRICS_TEXT_COLOR_SCOPE.get());
        setSummary(colorLabel + " · " + scopeLabel);
    }

    private void showTextColorDialog(Context context) {
        if (dialogOpen || context == null
                || (context instanceof Activity activity
                && (activity.isFinishing() || activity.isDestroyed()))) {
            return;
        }
        dialogOpen = true;
        Context appContext = context.getApplicationContext();

        final int[] draftSlot = {normalizeSlot(Settings.LYRICS_TEXT_COLOR_SLOT.get())};
        final String[] draftCustom = {Settings.LYRICS_FULLSCREEN_TEXT_COLOR.get()};
        final AppearanceScope[] draftScope = {Settings.LYRICS_TEXT_COLOR_SCOPE.get()};

        int fg = ThemeUtils.getDialogTextColor();
        int dialogBg = ThemeUtils.getDialogBackgroundColor();

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp4, 0, Dim.dp4);

        LyricsAppearanceUi.PreviewCard previewCard = LyricsAppearanceUi.createPreviewCard(context, fg);
        container.addView(previewCard.root);

        container.addView(LyricsAppearanceUi.createSectionHeader(
                context, str("morphe_music_lyrics_text_color_swatch_label"), fg));
        LinearLayout swatchRow = LyricsAppearanceUi.createHorizontalSwatchRow(context, container);

        int[] slots = LyricsAppearanceUi.buildTextColorSlots(LyricsBackgroundStyle.textColorPresetCount());
        List<LyricsAppearanceUi.SwatchHolder> swatches = new ArrayList<>();
        LyricsAppearanceUi.SwatchHolder customSwatch = LyricsAppearanceUi.createSwatchCell(
                context, "+", fg, str("morphe_settings_name_custom_item"));

        final Runnable[] refreshRef = new Runnable[1];
        // Scope selector: Both vs Panel only vs Fullscreen only (hidden for Default)
        LyricsAppearanceUi.ScopePicker scopePicker = LyricsAppearanceUi.createScopePicker(
                context,
                str("morphe_music_lyrics_text_color_scope_label"),
                draftScope,
                fg,
                () -> {
                    if (refreshRef[0] != null) {
                        refreshRef[0].run();
                    }
                });
        container.addView(scopePicker.panel);

        BackgroundMode activeBgMode = LyricsBackgroundStyle.savedPanelMode();
        boolean activeDynamicBlur = Settings.LYRICS_DYNAMIC_BACKGROUND.get();
        boolean activeAnimateBlur = Settings.LYRICS_DYNAMIC_BACKGROUND_ANIMATED.get();
        boolean useDynamicBlur = activeBgMode == BackgroundMode.BLUR_MESH && activeDynamicBlur;

        Runnable refreshUi = () -> {
            int activeSolidArgb = Settings.LYRICS_PANEL_BG_COLOR_SLOT.get() == 0
                    ? LyricsBackgroundStyle.albumBackgroundColor()
                    : LyricsBackgroundStyle.panelSolidColor(LyricsBackgroundStyle.albumBackgroundColor());
            boolean lightSolidActive = activeBgMode == BackgroundMode.SOLID_COLOR
                    && LyricsBackgroundStyle.isLightColor(activeSolidArgb);
            Bitmap savedPhoto = LyricsBackgroundStyle.getCachedPanelPhoto(appContext);
            Drawable previewBg = useDynamicBlur
                    ? null
                    : LyricsBackgroundStyle.createPanelPreviewDrawable(
                            activeBgMode, activeDynamicBlur, activeSolidArgb, savedPhoto);

            for (int i = 0; i < slots.length; i++) {
                int slot = slots[i];
                int color = slot == 0
                        ? 0xFFFFFFFF
                        : (slot == 1 ? LyricsBackgroundStyle.autoTextColor() : LyricsBackgroundStyle.textColorPreset(slot));
                LyricsAppearanceUi.styleSwatchHolder(
                        swatches.get(i), color, draftSlot[0] == slot, fg, dialogBg);
            }
            int customResolved = LyricsBackgroundStyle.resolveTextColor(-1, draftCustom[0]);
            LyricsAppearanceUi.styleSwatchHolder(
                    customSwatch,
                    draftSlot[0] == -1 ? customResolved : LyricsAppearanceUi.withAlpha(fg, 0x22),
                    draftSlot[0] == -1, fg, dialogBg);

            boolean isDefault = draftSlot[0] == 0;
            scopePicker.panel.setVisibility(isDefault ? View.GONE : View.VISIBLE);
            scopePicker.refresh();

            int inkColor = draftSlot[0] == 1
                    ? LyricsBackgroundStyle.autoTextColor()
                    : LyricsBackgroundStyle.resolveTextColor(draftSlot[0], draftCustom[0]);
            if (isDefault && lightSolidActive) {
                inkColor = 0xFF141416;
            }
            String badgeText = isDefault
                    ? str("morphe_settings_name_default_item")
                    : colorNameForSlot(draftSlot[0], draftCustom[0]) + " · "
                            + LyricsAppearanceUi.scopeShortLabel(draftScope[0]);
            previewCard.update(useDynamicBlur, activeAnimateBlur, previewBg, inkColor, badgeText);
        };
        refreshRef[0] = refreshUi;

        int swatchCellPx = Dim.dp(44);
        for (int slot : slots) {
            LyricsAppearanceUi.SwatchHolder swatch = LyricsAppearanceUi.createSwatchCell(
                    context, slot == 1 ? "A" : null, fg,
                    str("morphe_music_lyrics_share_color_swatch", slot + 1));
            swatches.add(swatch);
            swatch.hitBox().setOnClickListener(v -> {
                draftSlot[0] = slot;
                refreshUi.run();
            });
            swatchRow.addView(swatch.hitBox(), new LinearLayout.LayoutParams(swatchCellPx, swatchCellPx));
        }
        customSwatch.hitBox().setOnClickListener(v -> LyricsAppearanceUi.showColorPickerDialog(
                context,
                str("morphe_music_lyrics_text_color_swatch_label"),
                LyricsBackgroundStyle.resolveTextColor(-1, draftCustom[0]),
                chosenColor -> {
                    draftCustom[0] = String.format(Locale.US, "#%06X", chosenColor & 0x00FFFFFF);
                    draftSlot[0] = -1;
                    refreshUi.run();
                }));
        swatchRow.addView(customSwatch.hitBox(), new LinearLayout.LayoutParams(swatchCellPx, swatchCellPx));

        final Runnable photoLoadedListener = () -> {
            if (dialogOpen) {
                refreshUi.run();
            }
        };
        LyricsBackgroundStyle.addPanelPhotoLoadedListener(photoLoadedListener);
        refreshUi.run();

        LyricsAppearanceUi.showSettingsDialog(
                context,
                str("morphe_music_lyrics_text_color_title"),
                container,
                () -> {
                    Settings.LYRICS_TEXT_COLOR_SLOT.save(draftSlot[0]);
                    Settings.LYRICS_FULLSCREEN_TEXT_COLOR.save(draftCustom[0]);
                    Settings.LYRICS_TEXT_COLOR_SCOPE.save(draftScope[0]);
                    LyricsBackgroundStyle.notifyStyleChanged();
                    updateSummary();
                },
                () -> {
                    LyricsBackgroundStyle.resetPanelTextColor();
                    updateSummary();
                },
                () -> {
                    dialogOpen = false;
                    LyricsBackgroundStyle.removePanelPhotoLoadedListener(photoLoadedListener);
                },
                "Could not show lyrics text color dialog"
        );
    }

    private static int normalizeSlot(int slot) {
        return slot == 2 ? 0 : slot;
    }

    public static String colorNameKeyForSlot(int slot) {
        if (slot == 0) {
            return "morphe_settings_name_default_item";
        }
        if (slot == 1) {
            return "morphe_video_quality_default_entry_1";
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
