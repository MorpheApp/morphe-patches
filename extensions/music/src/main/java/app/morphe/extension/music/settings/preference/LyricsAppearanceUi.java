/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;

import app.morphe.extension.music.patches.lyrics.derive.LyricsTuningConfig;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle.PreviewBackground;
import app.morphe.extension.music.patches.lyrics.ui.LyricsFontManager;
import app.morphe.extension.music.patches.lyrics.ui.LyricsViewSupport;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.ColorPickerView;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.RoundedCorners;

/** Shared dialog controls, swatches, surface tabs, and preview cards for appearance preferences. */
public final class LyricsAppearanceUi {

    private static final int SWATCH_SIZE = Dim.dp(44);
    private static final float SWATCH_LABEL_SP = 12f;

    private LyricsAppearanceUi() {
    }

    record ToggleRow(LinearLayout row, Switch toggle) {
    }

    record SwatchHolder(
            FrameLayout hitBox,
            View ring,
            View disc,
            @Nullable TextView badge,
            View labelBackground,
            TextView label) {
    }

    /** Unsaved color of the text or background: the slot of a preset, or the custom color. */
    static final class ColorDraft {
        private static final int CUSTOM_SLOT = -1;

        private final IntegerSetting slotSetting;
        private final StringSetting customColorSetting;
        private int slot;
        private String customColor;

        ColorDraft(IntegerSetting slotSetting, StringSetting customColorSetting) {
            this.slotSetting = slotSetting;
            this.customColorSetting = customColorSetting;
            slot = slotSetting.get();
            customColor = customColorSetting.get();
        }

        int slot() {
            return slot;
        }

        String customColor() {
            return customColor;
        }

        void copyFrom(ColorDraft source) {
            slot = source.slot;
            customColor = source.customColor;
        }

        void reset() {
            slot = slotSetting.defaultValue;
            customColor = customColorSetting.defaultValue;
        }

        void save() {
            // The color first, so the slot never shows the old one.
            customColorSetting.save(customColor);
            slotSetting.save(slot);
        }
    }

    interface ColorResolver {
        int resolve(int slot, String customColor);
    }

    private static int[] colorSlots(String arrayName) {
        return Arrays.stream(ResourceUtils.getStringArray(arrayName + "_entry_values"))
                .mapToInt(Integer::parseInt).toArray();
    }

    /** @param arrayName Name of the list resource without the suffix of the entries and the values. */
    static String colorName(String arrayName, ColorDraft color) {
        String[] names = ResourceUtils.getStringArray(arrayName + "_entries");
        final int[] slots = colorSlots(arrayName);
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] == color.slot) {
                return color.slot == ColorDraft.CUSTOM_SLOT
                        ? names[i] + " (" + color.customColor.toUpperCase(Locale.US) + ")" : names[i];
            }
        }
        return names[0];
    }

    /** Row of the colors of a list resource, one of which is the custom color. */
    static final class ColorRow {
        private final String arrayName;
        private final int[] slots;
        private final List<SwatchHolder> swatches = new ArrayList<>();
        private final ColorResolver resolver;
        private final int fg = ThemeUtils.getDialogTextColor();
        private final int dialogBg = ThemeUtils.getDialogBackgroundColor();

        ColorRow(Context context, LinearLayout parent, String title, String arrayName,
                 ColorResolver resolver, Supplier<ColorDraft> draft, Runnable onChanged) {
            this.arrayName = arrayName;
            this.resolver = resolver;
            slots = colorSlots(arrayName);
            String[] names = ResourceUtils.getStringArray(arrayName + "_entries");

            parent.addView(CustomDialog.createSectionTitle(context, title));
            LinearLayout row = createSwipeRow(context, parent);
            for (int i = 0; i < slots.length; i++) {
                final int slot = slots[i];
                String badge = slot == ColorDraft.CUSTOM_SLOT ? "+"
                        : names[i].equals(str("morphe_music_lyrics_text_color_auto")) ? "A" : null;
                SwatchHolder swatch = createSwatchCell(context, badge, fg, names[i]);
                swatches.add(swatch);
                row.addView(swatch.hitBox(), new LinearLayout.LayoutParams(SWATCH_SIZE, SWATCH_SIZE));
                swatch.hitBox().setOnClickListener(v -> {
                    ColorDraft target = draft.get();
                    if (slot != ColorDraft.CUSTOM_SLOT) {
                        target.slot = slot;
                        onChanged.run();
                        return;
                    }
                    showColorPickerDialog(context, title, resolver.resolve(slot, target.customColor), color -> {
                        target.customColor = String.format(Locale.US, "#%06X", color & 0x00FFFFFF);
                        target.slot = slot;
                        onChanged.run();
                    });
                });
            }
        }

        void update(ColorDraft draft) {
            String name = colorName(arrayName, draft);
            for (int i = 0; i < slots.length; i++) {
                final boolean active = slots[i] == draft.slot;
                final int color = slots[i] == ColorDraft.CUSTOM_SLOT && !active
                        ? Utils.withAlpha(fg, 0x22) : resolver.resolve(slots[i], draft.customColor);
                styleSwatchHolder(swatches.get(i), color, active, fg, dialogBg, name);
            }
        }
    }

    /** Switch that gives fullscreen a style of its own, with a tab for each surface while it is on. */
    static final class SurfaceTabs {
        final LinearLayout root;
        private final LinearLayout tabRow;
        private final Switch separateSwitch;
        private final TextView panelTab;
        private final TextView fullscreenTab;
        private final Runnable onChanged;
        private boolean fullscreenTabSelected;

        /**
         * @param onSeparated Called before onChanged when the switch is turned on.
         */
        SurfaceTabs(Context context, String separateSummary, boolean separate,
                    Runnable onSeparated, Runnable onChanged) {
            this.onChanged = onChanged;
            root = new LinearLayout(context);
            root.setOrientation(LinearLayout.VERTICAL);

            ToggleRow toggleRow = createToggleRow(
                    context,
                    str("morphe_music_lyrics_appearance_separate_title"),
                    separateSummary,
                    separate,
                    checked -> {
                        if (checked) {
                            onSeparated.run();
                        }
                        update();
                        onChanged.run();
                    });
            separateSwitch = toggleRow.toggle();
            toggleRow.row().setPadding(0, 0, 0, Dim.dp6);
            root.addView(toggleRow.row());

            panelTab = createTab(context, "morphe_music_lyrics_surface_panel", false);
            fullscreenTab = createTab(context, "morphe_music_lyrics_surface_fullscreen", true);
            tabRow = new LinearLayout(context);
            LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            panelLp.setMarginEnd(Dim.dp6);
            tabRow.addView(panelTab, panelLp);
            tabRow.addView(fullscreenTab, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams tabRowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tabRowLp.bottomMargin = Dim.dp8;
            root.addView(tabRow, tabRowLp);
            update();
        }

        private TextView createTab(Context context, String titleKey, boolean fullscreen) {
            return CustomDialog.createButton(context, str(titleKey), () -> {
                fullscreenTabSelected = fullscreen;
                update();
                onChanged.run();
            });
        }

        private void update() {
            final boolean fullscreen = isEditingFullscreen();
            tabRow.setVisibility(isSeparate() ? View.VISIBLE : View.GONE);
            CustomDialog.setButtonColors(panelTab, !fullscreen);
            CustomDialog.setButtonColors(fullscreenTab, fullscreen);
        }

        boolean isSeparate() {
            return separateSwitch.isChecked();
        }

        boolean isEditingFullscreen() {
            return isSeparate() && fullscreenTabSelected;
        }

        void turnOffSeparate() {
            fullscreenTabSelected = false;
            separateSwitch.setChecked(false);
        }

        /** {@return what the preview shows, such as "Album cover - Fullscreen"} */
        String previewLabel(String style) {
            return style + " · " + str(!isSeparate()
                    ? "morphe_music_lyrics_panel_bg_scope_both_short"
                    : isEditingFullscreen()
                    ? "morphe_music_lyrics_surface_fullscreen"
                    : "morphe_music_lyrics_surface_panel");
        }
    }

    static final class PreviewCard {
        final FrameLayout root;
        private final View backgroundLayer;
        private final View dynamicBlurView;
        private final TextView activeLine;
        private final TextView subLine;
        private final TextView nextLine;
        private final TextView backgroundLine;
        private final TextView backgroundSubLine;
        private final TextView badge;

        PreviewCard(
                FrameLayout root,
                View backgroundLayer,
                View dynamicBlurView,
                TextView activeLine,
                TextView subLine,
                TextView nextLine,
                TextView backgroundLine,
                TextView backgroundSubLine,
                TextView badge) {
            this.root = root;
            this.backgroundLayer = backgroundLayer;
            this.dynamicBlurView = dynamicBlurView;
            this.activeLine = activeLine;
            this.subLine = subLine;
            this.nextLine = nextLine;
            this.backgroundLine = backgroundLine;
            this.backgroundSubLine = backgroundSubLine;
            this.badge = badge;
        }

        void updateTextSize(int textSizeSp) {
            final float secondaryRatio = LyricsTuningConfig.get().typography().translationRelativeSize();
            final int backgroundSp = LyricsViewSupport.lineTextSizeSp(true, textSizeSp);
            activeLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
            subLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp * secondaryRatio);
            nextLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
            backgroundLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, backgroundSp);
            backgroundSubLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, backgroundSp * secondaryRatio);
        }

        void updateFont(boolean fullscreenFont) {
            LyricsFontManager.applyPreviewFont(activeLine, fullscreenFont, true);
            LyricsFontManager.applyPreviewFont(nextLine, fullscreenFont, true);
            LyricsFontManager.applyPreviewFont(backgroundLine, fullscreenFont, true);
            LyricsFontManager.applyPreviewFont(subLine, fullscreenFont, false);
            LyricsFontManager.applyPreviewFont(backgroundSubLine, fullscreenFont, false);
        }

        void update(PreviewBackground background, int inkColor, String badgeText) {
            LyricsBackgroundStyle.updateDynamicPreviewView(
                    dynamicBlurView, background.useDynamicBlur(), background.animateBlur());
            backgroundLayer.setBackground(background.drawable());
            activeLine.setTextColor(inkColor | 0xFF000000);
            subLine.setTextColor(Utils.withAlpha(inkColor, 0xCC));
            nextLine.setTextColor(Utils.withAlpha(inkColor, 0x59));
            backgroundLine.setTextColor(inkColor | 0xFF000000);
            backgroundSubLine.setTextColor(Utils.withAlpha(inkColor, 0xCC));
            badge.setText(badgeText);
        }
    }

    static FrameLayout createRoundedPreviewFrame(Context context, int heightDp) {
        int radiusPx = Dim.dp(14);
        FrameLayout root = new FrameLayout(context);
        RoundedCorners.clip(root, radiusPx);
        LinearLayout.LayoutParams rootLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp(heightDp));
        rootLp.bottomMargin = Dim.dp8;
        root.setLayoutParams(rootLp);
        return root;
    }

    static TextView addPreviewBadge(FrameLayout root) {
        Context context = root.getContext();
        TextView badge = new TextView(context);
        badge.setTextColor(0xFFFFFFFF);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setPadding(Dim.dp8, Dim.dp(3), Dim.dp8, Dim.dp(3));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setShape(GradientDrawable.RECTANGLE);
        badgeBg.setCornerRadius(Dim.dp(999));
        badgeBg.setColor(0x99000000);
        badge.setBackground(badgeBg);
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        badgeLp.topMargin = Dim.dp8;
        badgeLp.setMarginEnd(Dim.dp10);
        root.addView(badge, badgeLp);
        return badge;
    }

    static void addPreviewBorder(FrameLayout root, int fg) {
        View borderOverlay = new View(root.getContext());
        GradientDrawable border = new GradientDrawable();
        border.setShape(GradientDrawable.RECTANGLE);
        border.setCornerRadius(Dim.dp(14));
        border.setColor(Color.TRANSPARENT);
        border.setStroke(Dim.dp(1), Utils.withAlpha(fg, 0x2C));
        borderOverlay.setBackground(border);
        root.addView(borderOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    static PreviewCard createPreviewCard(Context context) {
        FrameLayout root = createRoundedPreviewFrame(context, 224);

        View backgroundLayer = new View(context);
        root.addView(backgroundLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        View dynamicBlurView = LyricsBackgroundStyle.createDynamicPreviewView(context);
        dynamicBlurView.setVisibility(View.GONE);
        root.addView(dynamicBlurView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout textStack = new LinearLayout(context);
        textStack.setOrientation(LinearLayout.VERTICAL);
        textStack.setGravity(Gravity.CENTER_VERTICAL);
        textStack.setPadding(Dim.dp16, Dim.dp12, Dim.dp16, Dim.dp12);

        TextView activeLine = new TextView(context);
        activeLine.setText(str("morphe_music_lyrics_preview_line_active"));
        activeLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        activeLine.setTypeface(null, Typeface.BOLD);
        activeLine.setMaxLines(1);
        activeLine.setEllipsize(TextUtils.TruncateAt.END);

        TextView subLine = new TextView(context);
        subLine.setText(str("morphe_music_lyrics_preview_line_translation"));
        subLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        subLine.setMaxLines(1);
        subLine.setEllipsize(TextUtils.TruncateAt.END);
        subLine.setPadding(0, Dim.dp(2), 0, 0);

        TextView nextLine = new TextView(context);
        nextLine.setText(str("morphe_music_lyrics_preview_line_next"));
        nextLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        nextLine.setTypeface(null, Typeface.BOLD);
        nextLine.setMaxLines(1);
        nextLine.setEllipsize(TextUtils.TruncateAt.END);
        nextLine.setPadding(0, Dim.dp(6), 0, 0);

        TextView backgroundLine = new TextView(context);
        backgroundLine.setText(str("morphe_music_lyrics_preview_line_background"));
        backgroundLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        backgroundLine.setTypeface(null, Typeface.BOLD);
        backgroundLine.setMaxLines(1);
        backgroundLine.setEllipsize(TextUtils.TruncateAt.END);
        backgroundLine.setPadding(0, Dim.dp(6), 0, 0);

        TextView backgroundSubLine = new TextView(context);
        backgroundSubLine.setText(str("morphe_music_lyrics_preview_line_background_translation"));
        backgroundSubLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        backgroundSubLine.setMaxLines(1);
        backgroundSubLine.setEllipsize(TextUtils.TruncateAt.END);
        backgroundSubLine.setPadding(0, Dim.dp(2), 0, 0);

        textStack.addView(activeLine);
        textStack.addView(subLine);
        textStack.addView(nextLine);
        textStack.addView(backgroundLine);
        textStack.addView(backgroundSubLine);
        root.addView(textStack, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        TextView badge = addPreviewBadge(root);
        addPreviewBorder(root, ThemeUtils.getDialogTextColor());

        PreviewCard previewCard = new PreviewCard(root, backgroundLayer, dynamicBlurView,
                activeLine, subLine, nextLine, backgroundLine, backgroundSubLine, badge);
        previewCard.updateTextSize(Settings.LYRICS_TEXT_SIZE.get());
        previewCard.updateFont(false);
        return previewCard;
    }

    static String formatPairSummary(String panelLabel, String fullscreenLabel) {
        return str("morphe_music_lyrics_surface_pair_summary", panelLabel, fullscreenLabel);
    }

    public static void showColorPickerDialog(
            Context context, String title, int initialColor, Consumer<Integer> onPicked) {
        ColorPickerView pickerView = new ColorPickerView(context);
        pickerView.setOpacitySliderEnabled(false);
        pickerView.setColor(0xFF000000 | (initialColor & 0x00FFFFFF));

        LinearLayout wrap = new LinearLayout(context);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, Dim.dp8, 0, Dim.dp8);
        wrap.addView(pickerView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp(220)));

        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(title)
                .addScrollableContent(wrap)
                .setOkButton(str("morphe_settings_save"),
                        () -> onPicked.accept(0xFF000000 | (pickerView.getColor() & 0x00FFFFFF)))
                .setCancelButton()
                .build();
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException ex) {
            Logger.printDebug(() -> "Could not show color picker dialog", ex);
        }
    }

    static LinearLayout createSwipeRow(Context context, LinearLayout parent) {
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        scroll.addView(row);
        parent.addView(scroll);
        return row;
    }

    static TextView addSwipeCard(Context context, LinearLayout row, String label, Runnable onClick) {
        TextView card = CustomDialog.createButton(context, label, onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(Dim.dp8);
        row.addView(card, lp);
        return card;
    }

    /**
     * @param onReset   Resets the shown values, which are only saved with the save button.
     * @param onCleanup Called when the dialog is closed, or could not be shown.
     */
    static void showSettingsDialog(
            Context context,
            String title,
            View content,
            Runnable onSave,
            Runnable onReset,
            Runnable onCleanup) {
        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(title)
                .addScrollableContent(content)
                .setOkButton(str("morphe_settings_save"), onSave)
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset"), onReset)
                .keepOpenOnNeutralClick()
                .build();

        dialog.getDialog().setOnDismissListener(d -> onCleanup.run());
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException ex) {
            onCleanup.run();
            Logger.printDebug(() -> "Could not show dialog: " + title, ex);
        } catch (RuntimeException ex) {
            onCleanup.run();
            throw ex;
        }
    }

    static ToggleRow createToggleRow(
            Context context,
            String title,
            String summary,
            boolean initialChecked,
            Consumer<Boolean> onChanged) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);

        Switch toggle = CustomDialog.createSwitch(context, title, initialChecked);
        toggle.setOnCheckedChangeListener((buttonView, isChecked) -> onChanged.accept(isChecked));
        row.setOnClickListener(v -> toggle.setChecked(!toggle.isChecked()));
        row.addView(toggle);
        row.addView(CustomDialog.createSecondaryText(context, summary, 12));
        return new ToggleRow(row, toggle);
    }

    static int[] buildTextColorSlots(int presetCount) {
        int[] slots = new int[Math.max(0, presetCount - 1) + 2];
        slots[0] = 0; // Default white
        slots[1] = 1; // Auto (album sampled)
        int pos = 2;
        for (int s = 3; s < presetCount + 2 && pos < slots.length; s++) {
            slots[pos++] = s;
        }
        return slots;
    }

    private static SwatchHolder createSwatchCell(
            Context context, @Nullable String badgeText, int fg, String name) {
        FrameLayout hitBox = new FrameLayout(context);
        hitBox.setFocusable(true);
        hitBox.setContentDescription(name);

        View labelBackground = new View(context);
        GradientDrawable labelDrawable = new GradientDrawable();
        labelDrawable.setCornerRadius(Dim.dp(14));
        labelDrawable.setColor(Utils.withAlpha(fg, 0x1F));
        labelBackground.setBackground(labelDrawable);
        FrameLayout.LayoutParams backgroundLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Dim.dp(28), Gravity.CENTER_VERTICAL);
        backgroundLp.setMarginStart(Dim.dp(30));
        backgroundLp.setMarginEnd(Dim.dp(2));
        hitBox.addView(labelBackground, backgroundLp);

        TextView label = new TextView(context);
        label.setTextColor(fg);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, SWATCH_LABEL_SP);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams labelLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Dim.dp(28), Gravity.CENTER_VERTICAL);
        labelLp.setMarginStart(Dim.dp(40));
        labelLp.setMarginEnd(Dim.dp(8));
        hitBox.addView(label, labelLp);

        FrameLayout.LayoutParams circleLp = new FrameLayout.LayoutParams(
                Dim.dp(38), Dim.dp(38), Gravity.CENTER_VERTICAL);
        circleLp.setMarginStart(Dim.dp(3));
        View ring = new View(context);
        hitBox.addView(ring, circleLp);

        FrameLayout.LayoutParams discLp = new FrameLayout.LayoutParams(
                Dim.dp(28), Dim.dp(28), Gravity.CENTER_VERTICAL);
        discLp.setMarginStart(Dim.dp(8));
        View disc = new View(context);
        hitBox.addView(disc, discLp);

        TextView badge = null;
        if (badgeText != null) {
            badge = new TextView(context);
            badge.setText(badgeText);
            badge.setTextColor(fg);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            badge.setTypeface(null, Typeface.BOLD);
            badge.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                    Dim.dp(28), Dim.dp(28), Gravity.CENTER_VERTICAL);
            badgeLp.setMarginStart(Dim.dp(8));
            hitBox.addView(badge, badgeLp);
        }
        return new SwatchHolder(hitBox, ring, disc, badge, labelBackground, label);
    }

    /** @param labelText Name of the color, shown while it is selected. */
    private static void styleSwatchHolder(
            SwatchHolder holder, int color, boolean active, int fg, int dialogBg, String labelText) {
        GradientDrawable ringDrawable = new GradientDrawable();
        ringDrawable.setShape(GradientDrawable.OVAL);
        ringDrawable.setColor(Color.TRANSPARENT);
        ringDrawable.setStroke(Dim.dp(2), active ? fg : Color.TRANSPARENT);
        holder.ring.setBackground(ringDrawable);

        GradientDrawable discDrawable = new GradientDrawable();
        discDrawable.setShape(GradientDrawable.OVAL);
        discDrawable.setColor(color);
        discDrawable.setStroke(Dim.dp(1),
                active ? Utils.withAlpha(dialogBg, 0xFF) : Utils.withAlpha(fg, 0x38));
        holder.disc.setBackground(discDrawable);

        if (holder.badge != null) {
            boolean opaqueLight = Color.alpha(color) >= 200 && LyricsBackgroundStyle.isLightColor(color);
            boolean opaqueDark = Color.alpha(color) >= 200 && !LyricsBackgroundStyle.isLightColor(color);
            holder.badge.setTextColor(opaqueLight
                    ? LyricsBackgroundStyle.DARK_TEXT_COLOR : (opaqueDark ? Color.WHITE : fg));
        }

        holder.labelBackground.setVisibility(active ? View.VISIBLE : View.GONE);
        holder.label.setVisibility(active ? View.VISIBLE : View.GONE);
        holder.label.setText(labelText);
        ViewGroup.LayoutParams lp = holder.hitBox.getLayoutParams();
        lp.width = SWATCH_SIZE + (active ? measureLabelWidth(holder.label.getContext(), labelText) : 0);
        holder.hitBox.setLayoutParams(lp);
    }

    private static int measureLabelWidth(Context context, String text) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, SWATCH_LABEL_SP, context.getResources().getDisplayMetrics()));
        return (int) Math.ceil(paint.measureText(text)) + Dim.dp(20);
    }
}
