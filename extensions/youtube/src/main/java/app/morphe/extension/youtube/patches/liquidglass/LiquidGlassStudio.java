/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.settings.preference.PreviewSettingsDialog;

/**
 * Liquid glass settings dialog, with a live preview of the glass and one-tap presets.
 */
public final class LiquidGlassStudio {

    private static final int PREVIEW_HEIGHT_DP = 188;
    private static final float OVERLAY_CHIP_TEXT_SIZE = 11;
    private static final int OVERLAY_CHIP_COLOR = 0x7A0F131A;
    private static final int OVERLAY_CHIP_RADIUS_DP = 999;

    private LiquidGlassStudio() {
    }

    public static void show(Activity activity, Runnable onDismissed) {
        LiquidGlassPreview preview = new LiquidGlassPreview(activity, Utils.isDarkModeEnabled());
        PreviewSettingsDialog dialog = new PreviewSettingsDialog(activity,
                str("morphe_liquid_glass_studio_title"), createPreviewFrame(activity, preview),
                Dim.dp(PREVIEW_HEIGHT_DP));
        // Refreshes the controls after a preset or a reset changes the settings.
        List<Runnable> syncControls = new ArrayList<>();

        List<Integer> presets = List.of(
                LiquidGlassSettings.PRESET_CLEAR, LiquidGlassSettings.PRESET_LENS,
                LiquidGlassSettings.PRESET_PASTEL, LiquidGlassSettings.PRESET_FROSTED);
        ChoiceGroup<Integer> presetChips = dialog.addChips(presets, LiquidGlassStudio::presetName, null,
                preset -> {
                    LiquidGlassSettings.applyPreset(preset);
                    for (Runnable sync : syncControls) sync.run();
                    preview.invalidate();
                });

        dialog.addSectionTitle(str("morphe_liquid_glass_studio_section_where"));
        addSwitch(dialog, syncControls, preview, "morphe_liquid_glass_studio_title",
                "morphe_liquid_glass_studio_enabled_summary",
                () -> LiquidGlassSettings.enabled, v -> LiquidGlassSettings.enabled = v);
        addSwitch(dialog, syncControls, preview, "morphe_liquid_glass_navigation_bar_title",
                "morphe_liquid_glass_navigation_bar_summary",
                () -> LiquidGlassSettings.applyNavbar, v -> LiquidGlassSettings.applyNavbar = v);
        addSwitch(dialog, syncControls, preview, "morphe_liquid_glass_miniplayer_title",
                "morphe_liquid_glass_miniplayer_summary",
                () -> LiquidGlassSettings.applyMiniplayer, v -> LiquidGlassSettings.applyMiniplayer = v);
        addSwitch(dialog, syncControls, preview, "morphe_liquid_glass_menus_title",
                "morphe_liquid_glass_menus_summary",
                () -> LiquidGlassSettings.applyMenus, v -> LiquidGlassSettings.applyMenus = v);
        addSwitch(dialog, syncControls, preview, "morphe_liquid_glass_badges_title",
                "morphe_liquid_glass_badges_summary",
                () -> LiquidGlassSettings.applyBadges, v -> LiquidGlassSettings.applyBadges = v);

        dialog.addSectionTitle(str("morphe_liquid_glass_studio_section_look"));
        addSlider(dialog, syncControls, preview, "morphe_liquid_glass_studio_refraction_title",
                "morphe_liquid_glass_studio_refraction_summary", 0, LiquidGlassSettings.REFRACTION_MAX, "%d%%",
                () -> LiquidGlassSettings.refractionPercent, v -> LiquidGlassSettings.refractionPercent = v);
        addSlider(dialog, syncControls, preview, "morphe_liquid_glass_studio_dispersion_title",
                "morphe_liquid_glass_studio_dispersion_summary", 0, LiquidGlassSettings.DISPERSION_MAX, "%d%%",
                () -> LiquidGlassSettings.dispersionPercent, v -> LiquidGlassSettings.dispersionPercent = v);
        addSlider(dialog, syncControls, preview, "morphe_liquid_glass_studio_blur_title",
                "morphe_liquid_glass_studio_blur_summary", 0, LiquidGlassSettings.BLUR_MAX_DP, "%d dp",
                () -> LiquidGlassSettings.blurDp, v -> LiquidGlassSettings.blurDp = v);
        addSlider(dialog, syncControls, preview, "morphe_liquid_glass_studio_gloss_title",
                "morphe_liquid_glass_studio_gloss_summary", 0, LiquidGlassSettings.GLOSS_MAX, "%d%%",
                () -> LiquidGlassSettings.glossPercent, v -> LiquidGlassSettings.glossPercent = v);
        addSlider(dialog, syncControls, preview, "morphe_liquid_glass_studio_tint_title",
                "morphe_liquid_glass_studio_tint_summary", 0, LiquidGlassSettings.TINT_OPACITY_MAX, "%d%%",
                () -> LiquidGlassSettings.tintOpacityPercent, v -> LiquidGlassSettings.tintOpacityPercent = v);
        addSlider(dialog, syncControls, preview, "morphe_liquid_glass_studio_vibrance_title",
                "morphe_liquid_glass_studio_vibrance_summary",
                LiquidGlassSettings.VIBRANCE_MIN, LiquidGlassSettings.VIBRANCE_MAX, "%d%%",
                () -> LiquidGlassSettings.vibrancePercent, v -> LiquidGlassSettings.vibrancePercent = v);

        dialog.addSectionTitle(str("morphe_liquid_glass_studio_section_navigation_bar"));
        addSwitch(dialog, syncControls, preview, "morphe_liquid_glass_studio_detached_search_title",
                "morphe_liquid_glass_studio_detached_search_summary",
                () -> LiquidGlassSettings.detachedSearch, v -> LiquidGlassSettings.detachedSearch = v);
        addSwitch(dialog, syncControls, preview, "morphe_liquid_glass_studio_hold_drag_title",
                "morphe_liquid_glass_studio_hold_drag_summary",
                () -> LiquidGlassSettings.holdDragTabs, v -> LiquidGlassSettings.holdDragTabs = v);
        addSwitch(dialog, syncControls, preview, "morphe_liquid_glass_studio_tab_bubble_title",
                "morphe_liquid_glass_studio_tab_bubble_summary",
                () -> LiquidGlassSettings.bubbleIndicator, v -> LiquidGlassSettings.bubbleIndicator = v);
        addSwitch(dialog, syncControls, preview, "morphe_liquid_glass_studio_tab_bubble_zoom_title",
                "morphe_liquid_glass_studio_tab_bubble_zoom_summary",
                () -> LiquidGlassSettings.bubbleZoom, v -> LiquidGlassSettings.bubbleZoom = v);

        dialog.addNote(str("morphe_liquid_glass_studio_hint"));
        dialog.addNote(str("morphe_liquid_glass_studio_note"));

        dialog.setResetButton(() -> {
            LiquidGlassSettings.resetDefaults();
            presetChips.setChecked(null);
            for (Runnable sync : syncControls) sync.run();
            preview.invalidate();
        });
        dialog.show(() -> {
            LiquidGlassSettings.saveAll();
            LiquidGlassSettings.notifyChanged();
            onDismissed.run();
        });
    }

    private static String presetName(int preset) {
        return switch (preset) {
            case LiquidGlassSettings.PRESET_CLEAR -> str("morphe_liquid_glass_studio_preset_clear");
            case LiquidGlassSettings.PRESET_LENS -> str("morphe_liquid_glass_studio_preset_lens");
            case LiquidGlassSettings.PRESET_PASTEL -> str("morphe_liquid_glass_studio_preset_pastel");
            default -> str("morphe_liquid_glass_studio_preset_frosted");
        };
    }

    private static void addSwitch(PreviewSettingsDialog dialog, List<Runnable> syncControls, View preview,
                                  String titleKey, String summaryKey,
                                  Supplier<Boolean> getter, Consumer<Boolean> setter) {
        Switch view = dialog.addSwitch(str(titleKey), str(summaryKey), getter.get(), checked -> {
            setter.accept(checked);
            LiquidGlassSettings.saveAll();
            LiquidGlassSettings.notifyChanged();
            preview.invalidate();
        });
        syncControls.add(() -> view.setChecked(getter.get()));
    }

    private static void addSlider(PreviewSettingsDialog dialog, List<Runnable> syncControls, View preview,
                                  String titleKey, String summaryKey, int min, int max, String format,
                                  IntSupplier getter, IntConsumer setter) {
        PreviewSettingsDialog.Slider slider = dialog.addSlider(str(titleKey), str(summaryKey),
                min, max, getter.getAsInt(), format,
                value -> {
                    setter.accept(value);
                    LiquidGlassSettings.notifyChanged();
                    preview.invalidate();
                }, () -> {
                    LiquidGlassSettings.saveAll();
                    LiquidGlassSettings.notifyChanged();
                });
        syncControls.add(() -> slider.setValue(getter.getAsInt()));
    }

    /**
     * The preview with chips over it, that switch it between light and dark and pause its movement.
     */
    private static View createPreviewFrame(Context context, LiquidGlassPreview preview) {
        FrameLayout frame = new FrameLayout(context);
        frame.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout chipBar = new LinearLayout(context);
        TextView themeChip = createOverlayChip(context, themeChipText(preview));
        themeChip.setOnClickListener(v -> {
            preview.setDark(!preview.isDark());
            themeChip.setText(themeChipText(preview));
        });
        chipBar.addView(themeChip);

        TextView panChip = createOverlayChip(context, str("morphe_liquid_glass_studio_preview_pause"));
        panChip.setOnClickListener(v -> {
            preview.setMoving(!preview.isMoving());
            panChip.setText(preview.isMoving()
                    ? str("morphe_liquid_glass_studio_preview_pause")
                    : str("morphe_liquid_glass_studio_preview_move"));
        });
        LinearLayout.LayoutParams panParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        panParams.setMarginStart(Dim.dp6);
        chipBar.addView(panChip, panParams);

        FrameLayout.LayoutParams chipBarParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        chipBarParams.setMargins(Dim.dp10, Dim.dp10, Dim.dp10, Dim.dp10);
        frame.addView(chipBar, chipBarParams);
        return frame;
    }

    private static String themeChipText(LiquidGlassPreview preview) {
        return preview.isDark()
                ? str("morphe_liquid_glass_studio_preview_dark")
                : str("morphe_liquid_glass_studio_preview_light");
    }

    private static TextView createOverlayChip(Context context, String text) {
        TextView chip = CustomDialog.createBoldText(context, text, OVERLAY_CHIP_TEXT_SIZE);
        chip.setTextColor(Color.WHITE);
        chip.setPadding(Dim.dp10, Dim.dp4, Dim.dp10, Dim.dp4);
        chip.setBackground(CustomDialog.createRoundedBackground(OVERLAY_CHIP_RADIUS_DP, OVERLAY_CHIP_COLOR));
        return chip;
    }
}
