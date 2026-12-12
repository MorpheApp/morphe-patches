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
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.function.Consumer;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsSpanBuilder;
import app.morphe.extension.music.patches.lyrics.ui.LyricsViewSupport;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.ColorPickerView;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Shared dialog controls, color swatches, surface tabs, and live preview cards
 * used by {@link LyricsBackgroundPreference} and {@link LyricsTextSizeColorPreference}.
 */
@SuppressWarnings("deprecation")
final class LyricsAppearanceUi {

    private LyricsAppearanceUi() {
    }

    record ToggleRow(LinearLayout row, Switch toggle) {
    }

    record SwatchHolder(
            FrameLayout hitBox,
            View ring,
            View disc,
            @Nullable TextView badge) {
    }

    static final class SurfaceTabs {
        final LinearLayout root;
        private final LinearLayout tabRow;
        private final TextView panelBtn;
        private final TextView fullscreenBtn;
        private final boolean[] separateHolder;
        private final boolean[] fullscreenTabHolder;
        private final int fg;

        SurfaceTabs(
                LinearLayout root,
                LinearLayout tabRow,
                TextView panelBtn,
                TextView fullscreenBtn,
                boolean[] separateHolder,
                boolean[] fullscreenTabHolder,
                int fg) {
            this.root = root;
            this.tabRow = tabRow;
            this.panelBtn = panelBtn;
            this.fullscreenBtn = fullscreenBtn;
            this.separateHolder = separateHolder;
            this.fullscreenTabHolder = fullscreenTabHolder;
            this.fg = fg;
        }

        boolean isEditingFullscreen() {
            return separateHolder[0] && fullscreenTabHolder[0];
        }

        void refresh() {
            boolean separate = separateHolder[0];
            tabRow.setVisibility(separate ? View.VISIBLE : View.GONE);
            if (separate) {
                styleModeChip(panelBtn, !fullscreenTabHolder[0], fg);
                styleModeChip(fullscreenBtn, fullscreenTabHolder[0], fg);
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
            float secondarySp = textSizeSp * LyricsSpanBuilder.TRANSLATION_RELATIVE_SIZE;
            int backgroundMainSp = LyricsViewSupport.lineTextSizeSp(true, textSizeSp);
            float backgroundSecondarySp = backgroundMainSp * LyricsSpanBuilder.TRANSLATION_RELATIVE_SIZE;
            activeLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
            subLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, secondarySp);
            nextLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
            backgroundLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, backgroundMainSp);
            backgroundSubLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, backgroundSecondarySp);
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
            subLine.setTextColor(withAlpha(inkColor, 0xCC));
            nextLine.setTextColor(withAlpha(inkColor, 0x59));
            backgroundLine.setTextColor(inkColor | 0xFF000000);
            backgroundSubLine.setTextColor(withAlpha(inkColor, 0xCC));
            if (badgeText != null && !badgeText.isEmpty()) {
                badge.setText(badgeText);
                badge.setVisibility(View.VISIBLE);
            } else {
                badge.setVisibility(View.GONE);
            }
        }
    }

    static FrameLayout createRoundedPreviewFrame(Context context, int heightDp, int bottomMarginPx) {
        int radiusPx = Dim.dp(14);
        FrameLayout root = new FrameLayout(context);
        root.setClipToOutline(true);
        root.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });
        LinearLayout.LayoutParams rootLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp(heightDp));
        rootLp.bottomMargin = bottomMarginPx;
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
        border.setStroke(Dim.dp(1), withAlpha(fg, 0x2C));
        borderOverlay.setBackground(border);
        root.addView(borderOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    static PreviewCard createPreviewCard(Context context, int fg) {
        FrameLayout root = createRoundedPreviewFrame(context, 224, Dim.dp8);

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
            int fg,
            int mutedFg,
            Consumer<Boolean> onSeparateToggled,
            Runnable onChanged) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);

        final SurfaceTabs[] holder = new SurfaceTabs[1];
        ToggleRow toggleRow = createToggleRow(
                context,
                str("morphe_music_lyrics_appearance_separate_title"),
                separateSummary,
                separateHolder[0],
                fg,
                mutedFg,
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

        TextView panelBtn = createTabChip(context, str("morphe_music_lyrics_surface_panel"));
        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        panelLp.setMarginEnd(Dim.dp6);

        TextView fullscreenBtn = createTabChip(context, str("morphe_music_lyrics_surface_fullscreen"));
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
                root, tabRow, panelBtn, fullscreenBtn, separateHolder, fullscreenTabHolder, fg);
        holder[0] = tabs;
        tabs.refresh();
        return tabs;
    }

    private static TextView createTabChip(Context context, String label) {
        TextView btn = createModeChip(context, label);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        btn.setPadding(Dim.dp8, Dim.dp8, Dim.dp8, Dim.dp8);
        return btn;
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

    static void showColorPickerDialog(
            Context context, String title, int initialColor, Consumer<Integer> onPicked) {
        ColorPickerView pickerView = new ColorPickerView(context);
        pickerView.setOpacitySliderEnabled(false);
        pickerView.setColor(0xFF000000 | (initialColor & 0x00FFFFFF));

        LinearLayout wrap = new LinearLayout(context);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, Dim.dp8, 0, Dim.dp8);
        wrap.addView(pickerView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp(220)));

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(wrap);
        int maxH = Math.min(Dim.dp(320), context.getResources().getDisplayMetrics().heightPixels * 2 / 3);

        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(title)
                .addContent(scroll, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, maxH))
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
        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(content);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f);
        scrollParams.bottomMargin = Dim.dp12;

        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(title)
                .addContent(scroll, scrollParams)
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

    static TextView createSectionHeader(Context context, String text, int fg) {
        TextView label = new TextView(context);
        label.setText(text);
        label.setTextColor(fg);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        label.setTypeface(null, Typeface.BOLD);
        label.setPadding(0, Dim.dp10, 0, Dim.dp8);
        return label;
    }

    static TextView createModeChip(Context context, String label) {
        TextView btn = new TextView(context);
        btn.setText(label);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setMinimumHeight(Dim.dp(46));
        btn.setPadding(Dim.dp8, Dim.dp8, Dim.dp8, Dim.dp8);
        btn.setFocusable(true);
        return btn;
    }

    static TextView createActionChip(Context context, String text, int fg) {
        TextView btn = new TextView(context);
        btn.setText(text);
        btn.setTextColor(fg);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setMinimumHeight(Dim.dp(44));
        btn.setPadding(Dim.dp12, Dim.dp8, Dim.dp12, Dim.dp8);
        btn.setFocusable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(Dim.dp(10));
        bg.setColor(withAlpha(fg, 0x16));
        bg.setStroke(Dim.dp(1), withAlpha(fg, 0x38));
        btn.setBackground(bg);
        return btn;
    }

    static void styleModeChip(TextView btn, boolean selected, int fg) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(Dim.dp(10));
        if (selected) {
            bg.setColor(fg);
            bg.setStroke(Dim.dp(1.5f), fg);
            btn.setTextColor(ThemeUtils.getDialogBackgroundColor());
        } else {
            bg.setColor(withAlpha(fg, 0x10));
            bg.setStroke(Dim.dp(1), withAlpha(fg, 0x30));
            btn.setTextColor(fg);
        }
        btn.setBackground(bg);
    }

    static ToggleRow createToggleRow(
            Context context,
            String title,
            String summary,
            boolean initialChecked,
            int fg,
            int mutedFg,
            Consumer<Boolean> onChanged) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Dim.dp(52));
        row.setPadding(0, Dim.dp8, 0, Dim.dp8);

        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(0, 0, Dim.dp8, 0);
        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextColor(fg);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        titleView.setTypeface(null, Typeface.BOLD);
        TextView subView = new TextView(context);
        subView.setText(summary);
        subView.setTextColor(mutedFg);
        subView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        labels.addView(titleView);
        labels.addView(subView);
        row.addView(labels, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch toggle = new Switch(context);
        toggle.setChecked(initialChecked);
        toggle.setOnCheckedChangeListener((buttonView, isChecked) -> onChanged.accept(isChecked));
        row.setOnClickListener(v -> toggle.setChecked(!toggle.isChecked()));
        row.addView(toggle);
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
        FrameLayout hitBox = new FrameLayout(context);
        hitBox.setFocusable(true);
        hitBox.setContentDescription(description);

        View ring = new View(context);
        hitBox.addView(ring, new FrameLayout.LayoutParams(
                Dim.dp(38), Dim.dp(38), Gravity.CENTER));

        View disc = new View(context);
        hitBox.addView(disc, new FrameLayout.LayoutParams(
                Dim.dp(28), Dim.dp(28), Gravity.CENTER));

        TextView badge = null;
        if (badgeText != null) {
            badge = new TextView(context);
            badge.setText(badgeText);
            badge.setTextColor(fg);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            badge.setTypeface(null, Typeface.BOLD);
            badge.setGravity(Gravity.CENTER);
            hitBox.addView(badge, new FrameLayout.LayoutParams(
                    Dim.dp(28), Dim.dp(28), Gravity.CENTER));
        }
        return new SwatchHolder(hitBox, ring, disc, badge);
    }

    static void styleSwatchHolder(
            SwatchHolder holder, int color, boolean active, int fg, int dialogBg) {
        GradientDrawable ringDrawable = new GradientDrawable();
        ringDrawable.setShape(GradientDrawable.OVAL);
        ringDrawable.setColor(Color.TRANSPARENT);
        ringDrawable.setStroke(Dim.dp(2), active ? fg : Color.TRANSPARENT);
        holder.ring.setBackground(ringDrawable);

        GradientDrawable discDrawable = new GradientDrawable();
        discDrawable.setShape(GradientDrawable.OVAL);
        discDrawable.setColor(color);
        discDrawable.setStroke(Dim.dp(1), active ? withAlpha(dialogBg, 0xFF) : withAlpha(fg, 0x38));
        holder.disc.setBackground(discDrawable);

        if (holder.badge != null) {
            boolean opaqueLight = Color.alpha(color) >= 200 && LyricsBackgroundStyle.isLightColor(color);
            boolean opaqueDark = Color.alpha(color) >= 200 && !LyricsBackgroundStyle.isLightColor(color);
            holder.badge.setTextColor(opaqueLight
                    ? LyricsBackgroundStyle.DARK_TEXT_COLOR : (opaqueDark ? Color.WHITE : fg));
        }
    }

    static int withAlpha(int argb, int alpha) {
        return (alpha << 24) | (argb & 0x00FFFFFF);
    }
}
