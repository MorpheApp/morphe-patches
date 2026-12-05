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
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.BackgroundMode;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Dedicated settings preference for customizing lyrics text color (shared or per-surface for panel
 * and fullscreen) with live preview.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LyricsTextColorPreference extends Preference {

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
        if (!Settings.LYRICS_TEXT_COLOR_SEPARATE.get()) {
            int slot = normalizeSlot(LyricsBackgroundStyle.savedTextColorSlot(false));
            if (slot == 0) {
                setSummary(str("morphe_settings_name_default_item"));
                return;
            }
            String colorLabel = colorNameForSlot(slot, LyricsBackgroundStyle.savedCustomTextColor(false));
            setSummary(colorLabel + " · " + str("morphe_music_lyrics_panel_bg_scope_both"));
            return;
        }
        String panelLabel = colorNameForSlot(
                normalizeSlot(LyricsBackgroundStyle.savedTextColorSlot(false)),
                LyricsBackgroundStyle.savedCustomTextColor(false));
        String fullscreenLabel = colorNameForSlot(
                normalizeSlot(LyricsBackgroundStyle.savedTextColorSlot(true)),
                LyricsBackgroundStyle.savedCustomTextColor(true));
        setSummary(LyricsAppearanceUi.formatPairSummary(panelLabel, fullscreenLabel));
    }

    private void showTextColorDialog(Context context) {
        if (dialogOpen || context == null
                || (context instanceof Activity activity
                && (activity.isFinishing() || activity.isDestroyed()))) {
            return;
        }
        dialogOpen = true;
        Context appContext = context.getApplicationContext();

        final boolean initialSeparate = Settings.LYRICS_TEXT_COLOR_SEPARATE.get();
        final boolean[] draftSeparate = {initialSeparate};
        final boolean[] draftTabFullscreen = {false};
        final boolean[] seededFullscreen = {initialSeparate};

        final ColorDraft panelDraft = new ColorDraft(false);
        final ColorDraft fullscreenDraft = new ColorDraft(true);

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
                context, str("morphe_music_lyrics_text_color_swatch_label"), fg));
        LinearLayout swatchRow = LyricsAppearanceUi.createHorizontalSwatchRow(context, container);

        int[] slots = LyricsAppearanceUi.buildTextColorSlots(LyricsBackgroundStyle.textColorPresetCount());
        List<LyricsAppearanceUi.SwatchHolder> swatches = new ArrayList<>();
        LyricsAppearanceUi.SwatchHolder customSwatch = LyricsAppearanceUi.createSwatchCell(
                context, "+", fg, str("morphe_settings_name_custom_item"));

        Runnable refreshUi = () -> {
            boolean editingFullscreen = surfaceTabs.isEditingFullscreen();
            ColorDraft activeDraft = editingFullscreen ? fullscreenDraft : panelDraft;

            BackgroundMode activeBgMode = LyricsBackgroundStyle.savedSurfaceMode(editingFullscreen);
            boolean activeDynamicBlur = LyricsBackgroundStyle.isDynamicBlurEnabled(editingFullscreen);
            boolean activeAnimateBlur = LyricsBackgroundStyle.isDynamicBlurAnimated(editingFullscreen);
            boolean useDynamicBlur = activeDynamicBlur
                    && (activeBgMode == BackgroundMode.BLUR_MESH
                            || (activeBgMode == BackgroundMode.ALBUM_COVER
                                    && !LyricsBackgroundStyle.hasAvailableArtwork()));
            int activeSolidArgb = LyricsBackgroundStyle.savedSurfaceColorSlot(editingFullscreen) == 0
                    ? LyricsBackgroundStyle.albumBackgroundColor()
                    : LyricsBackgroundStyle.surfaceSolidColor(
                            editingFullscreen, LyricsBackgroundStyle.albumBackgroundColor());
            boolean lightSolidActive = activeBgMode == BackgroundMode.SOLID_COLOR
                    && LyricsBackgroundStyle.isLightColor(activeSolidArgb);
            Bitmap savedPhoto = LyricsBackgroundStyle.getCachedSurfacePhoto(appContext, editingFullscreen);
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
                        swatches.get(i), color, activeDraft.slot == slot, fg, dialogBg);
            }
            int customResolved = LyricsBackgroundStyle.resolveTextColor(-1, activeDraft.customHex);
            LyricsAppearanceUi.styleSwatchHolder(
                    customSwatch,
                    activeDraft.slot == -1 ? customResolved : LyricsAppearanceUi.withAlpha(fg, 0x22),
                    activeDraft.slot == -1, fg, dialogBg);

            boolean isDefault = activeDraft.slot == 0;
            int inkColor = activeDraft.slot == 1
                    ? LyricsBackgroundStyle.autoTextColor()
                    : LyricsBackgroundStyle.resolveTextColor(activeDraft.slot, activeDraft.customHex);
            if (isDefault && lightSolidActive) {
                inkColor = 0xFF141416;
            }
            String badgeText = colorNameForSlot(activeDraft.slot, activeDraft.customHex)
                    + " · " + LyricsAppearanceUi.activeSurfaceBadgeSuffix(draftSeparate[0], editingFullscreen);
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
                    LyricsBackgroundStyle.resolveTextColor(-1, targetDraft.customHex),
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
                str("morphe_music_lyrics_text_color_title"),
                container,
                () -> {
                    Settings.LYRICS_TEXT_COLOR_SEPARATE.save(draftSeparate[0]);
                    LyricsBackgroundStyle.saveSurfaceTextColor(
                            false, panelDraft.slot, panelDraft.customHex);
                    if (draftSeparate[0]) {
                        LyricsBackgroundStyle.saveSurfaceTextColor(
                                true, fullscreenDraft.slot, fullscreenDraft.customHex);
                    }
                    LyricsBackgroundStyle.notifyStyleChanged();
                    updateSummary();
                },
                () -> {
                    LyricsBackgroundStyle.resetPanelTextColor();
                    updateSummary();
                },
                () -> {
                    dialogOpen = false;
                    LyricsBackgroundStyle.removePhotoLoadedListener(photoLoadedListener);
                },
                "Could not show lyrics text color dialog"
        );
    }

    private static int normalizeSlot(int slot) {
        return slot == 2 ? 0 : slot;
    }

    public static String colorNameKeyForSlot(int slot) {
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
