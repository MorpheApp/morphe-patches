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
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.function.Consumer;

import app.morphe.extension.music.patches.lyrics.derive.LyricsTuningConfig;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsSpanBuilder;
import app.morphe.extension.music.patches.lyrics.ui.LyricsViewSupport;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.ColorPickerView;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.RoundedCorners;

/** Shared dialog controls, swatches, surface tabs, and preview cards for appearance preferences. */
public final class LyricsAppearanceUi {

    private LyricsAppearanceUi() {
    }

    record ToggleRow(LinearLayout row, Switch toggle) {
    }

    record SwatchHolder(
            FrameLayout hitBox,
            View ring,
            View disc,
            @Nullable TextView badge,
            @Nullable View tail,
            @Nullable TextView label) {
    }

    static final class SurfaceTabs {
        final LinearLayout root;
        private final LinearLayout tabRow;
        private final TextView panelBtn;
        private final TextView fullscreenBtn;
        private final boolean[] separateHolder;
        private final boolean[] fullscreenTabHolder;

        SurfaceTabs(
                LinearLayout root,
                LinearLayout tabRow,
                TextView panelBtn,
                TextView fullscreenBtn,
                boolean[] separateHolder,
                boolean[] fullscreenTabHolder) {
            this.root = root;
            this.tabRow = tabRow;
            this.panelBtn = panelBtn;
            this.fullscreenBtn = fullscreenBtn;
            this.separateHolder = separateHolder;
            this.fullscreenTabHolder = fullscreenTabHolder;
        }

        boolean isEditingFullscreen() {
            return separateHolder[0] && fullscreenTabHolder[0];
        }

        void refresh() {
            boolean separate = separateHolder[0];
            tabRow.setVisibility(separate ? View.VISIBLE : View.GONE);
            if (separate) {
                CustomDialog.setButtonColors(panelBtn, !fullscreenTabHolder[0]);
                CustomDialog.setButtonColors(fullscreenBtn, fullscreenTabHolder[0]);
            }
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
            float secondarySp = textSizeSp * LyricsTuningConfig.get().typography().translationRelativeSize();
            int backgroundMainSp = LyricsViewSupport.lineTextSizeSp(true, textSizeSp);
            float backgroundSecondarySp = backgroundMainSp * LyricsTuningConfig.get().typography().translationRelativeSize();
            activeLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
            subLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, secondarySp);
            nextLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
            backgroundLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, backgroundMainSp);
            backgroundSubLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, backgroundSecondarySp);
        }

        void updateFont(Typeface mainFont, Typeface subFont, @Nullable String fontVariation) {
            activeLine.setTypeface(mainFont);
            activeLine.setFontVariationSettings(fontVariation);
            nextLine.setTypeface(mainFont);
            nextLine.setFontVariationSettings(fontVariation);
            backgroundLine.setTypeface(mainFont);
            backgroundLine.setFontVariationSettings(fontVariation);
            subLine.setTypeface(subFont);
            backgroundSubLine.setTypeface(subFont);
        }

        void update(
                boolean useDynamicBlur,
                boolean animateBlur,
                @Nullable Drawable fallbackOrStaticBg,
                int inkColor,
                @Nullable String badgeText) {
            LyricsBackgroundStyle.updateDynamicPreviewView(dynamicBlurView, useDynamicBlur, animateBlur);
            backgroundLayer.setBackground(useDynamicBlur ? null : fallbackOrStaticBg);
            activeLine.setTextColor(inkColor | 0xFF000000);
            subLine.setTextColor(Utils.withAlpha(inkColor, 0xCC));
            nextLine.setTextColor(Utils.withAlpha(inkColor, 0x59));
            backgroundLine.setTextColor(inkColor | 0xFF000000);
            backgroundSubLine.setTextColor(Utils.withAlpha(inkColor, 0xCC));
            if (badgeText != null && !badgeText.isEmpty()) {
                badge.setText(badgeText);
                badge.setVisibility(View.VISIBLE);
            } else {
                badge.setVisibility(View.GONE);
            }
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

    static PreviewCard createPreviewCard(Context context, int fg) {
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
        addPreviewBorder(root, fg);

        PreviewCard previewCard = new PreviewCard(root, backgroundLayer, dynamicBlurView,
                activeLine, subLine, nextLine, backgroundLine, backgroundSubLine, badge);
        previewCard.updateTextSize(Settings.LYRICS_TEXT_SIZE.get());
        return previewCard;
    }

    static SurfaceTabs createSurfaceTabs(
            Context context,
            String separateSummary,
            boolean[] separateHolder,
            boolean[] fullscreenTabHolder,
            Consumer<Boolean> onSeparateToggled,
            Runnable onChanged) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);

        SurfaceTabs[] holder = new SurfaceTabs[1];
        ToggleRow toggleRow = createToggleRow(
                context,
                str("morphe_music_lyrics_appearance_separate_title"),
                separateSummary,
                separateHolder[0],
                checked -> {
                    separateHolder[0] = checked;
                    onSeparateToggled.accept(checked);
                    if (holder[0] != null) {
                        holder[0].refresh();
                    }
                    onChanged.run();
                });
        toggleRow.row().setPadding(0, 0, 0, Dim.dp6);
        root.addView(toggleRow.row());

        LinearLayout tabRow = new LinearLayout(context);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tabRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tabRowLp.bottomMargin = Dim.dp8;

        TextView panelBtn = CustomDialog.createButton(context, str("morphe_music_lyrics_surface_panel"), null);
        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        panelLp.setMarginEnd(Dim.dp6);

        TextView fullscreenBtn = CustomDialog.createButton(
                context, str("morphe_music_lyrics_surface_fullscreen"), null);
        LinearLayout.LayoutParams fullscreenLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);

        panelBtn.setOnClickListener(v -> {
            if (fullscreenTabHolder[0]) {
                fullscreenTabHolder[0] = false;
                if (holder[0] != null) {
                    holder[0].refresh();
                }
                onChanged.run();
            }
        });
        fullscreenBtn.setOnClickListener(v -> {
            if (!fullscreenTabHolder[0]) {
                fullscreenTabHolder[0] = true;
                if (holder[0] != null) {
                    holder[0].refresh();
                }
                onChanged.run();
            }
        });

        tabRow.addView(panelBtn, panelLp);
        tabRow.addView(fullscreenBtn, fullscreenLp);
        root.addView(tabRow, tabRowLp);

        SurfaceTabs tabs = new SurfaceTabs(
                root, tabRow, panelBtn, fullscreenBtn, separateHolder, fullscreenTabHolder);
        holder[0] = tabs;
        tabs.refresh();
        return tabs;
    }

    static String activeSurfaceBadgeSuffix(boolean separate, boolean editingFullscreen) {
        if (!separate) {
            return str("morphe_music_lyrics_panel_bg_scope_both_short");
        }
        return str(editingFullscreen
                ? "morphe_music_lyrics_surface_fullscreen"
                : "morphe_music_lyrics_surface_panel");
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

    static LinearLayout createSwipeCardRow(Context context, LinearLayout parent) {
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 0, Dim.dp4, 0);
        scroll.addView(row);
        parent.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }

    static TextView addSwipeCard(Context context, LinearLayout row, String label,
                                 @Nullable Runnable onClick) {
        TextView card = CustomDialog.createButton(context, label, null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(Dim.dp8);
        card.setOnClickListener(v -> {
            if (onClick != null) {
                onClick.run();
            }
        });
        row.addView(card, lp);
        return card;
    }

    static LinearLayout createHorizontalSwatchRow(Context context, LinearLayout parent) {
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        scroll.addView(row);
        parent.addView(scroll);
        return row;
    }

    static void showSettingsDialog(
            Context context,
            String title,
            View content,
            Runnable onSave,
            Runnable onReset,
            Runnable onCleanup,
            String errorLogMessage) {
        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(title)
                .addScrollableContent(content)
                .setOkButton(str("morphe_settings_save"), onSave)
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset"), onReset)
                .build();

        dialog.getDialog().setOnDismissListener(d -> onCleanup.run());
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException ex) {
            onCleanup.run();
            Logger.printDebug(() -> errorLogMessage, ex);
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

    static SwatchHolder createSwatchCell(
            Context context, @Nullable String badgeText, int fg, String description) {
        return createSwatchCell(context, badgeText, fg, description, false);
    }

    static SwatchHolder createSwatchCell(
            Context context, @Nullable String badgeText, int fg, String description, boolean withLabel) {
        FrameLayout hitBox = new FrameLayout(context);
        hitBox.setFocusable(true);
        hitBox.setContentDescription(description);

        View tail = null;
        TextView label = null;
        if (withLabel) {
            tail = new View(context);
            FrameLayout.LayoutParams tailLp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, Dim.dp(28),
                    Gravity.CENTER_VERTICAL);
            tailLp.setMarginStart(Dim.dp(30));
            tailLp.setMarginEnd(Dim.dp(2));
            hitBox.addView(tail, tailLp);

            label = new TextView(context);
            label.setTextColor(fg);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams labelLp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, Dim.dp(28),
                    Gravity.CENTER_VERTICAL);
            labelLp.setMarginStart(Dim.dp(40));
            labelLp.setMarginEnd(Dim.dp(8));
            hitBox.addView(label, labelLp);
        }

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
        return new SwatchHolder(hitBox, ring, disc, badge, tail, label);
    }

    static void styleSwatchHolder(
            SwatchHolder holder, int color, boolean active, int fg, int dialogBg) {
        styleSwatchHolder(holder, color, active, fg, dialogBg, null);
    }

    static void styleSwatchHolder(
            SwatchHolder holder, int color, boolean active, int fg, int dialogBg,
            @Nullable String labelText) {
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

        boolean showLabel = active && holder.tail != null && holder.label != null
                && labelText != null && !labelText.isEmpty();
        if (holder.tail != null && holder.label != null) {
            holder.tail.setVisibility(showLabel ? View.VISIBLE : View.GONE);
            holder.label.setVisibility(showLabel ? View.VISIBLE : View.GONE);
            if (showLabel) {
                GradientDrawable tailDrawable = new GradientDrawable();
                tailDrawable.setShape(GradientDrawable.RECTANGLE);
                tailDrawable.setCornerRadius(Dim.dp(14));
                tailDrawable.setColor(Utils.withAlpha(fg, 0x1F));
                holder.tail.setBackground(tailDrawable);
                holder.label.setText(labelText);
            }
            if (holder.hitBox.getLayoutParams() instanceof LinearLayout.LayoutParams lp) {
                lp.width = showLabel
                        ? Dim.dp(44) + measureLabelWidth(holder.label.getContext(), labelText)
                        : Dim.dp(44);
                holder.hitBox.setLayoutParams(lp);
            }
        }
    }

    private static int measureLabelWidth(Context context, String text) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 12f, context.getResources().getDisplayMetrics()));
        return (int) Math.ceil(paint.measureText(text)) + Dim.dp(20);
    }
}
