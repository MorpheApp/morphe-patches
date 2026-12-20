/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Interactive Liquid Glass customizer with a real-time AGSL shader preview pinned at the top,
 * one-tap presets, plain-English descriptions, and instant live sliders (no nested popups).
 */
@SuppressWarnings({"unused", "deprecation"})
public final class LiquidGlassStudio {

    private interface IntSetter {
        void set(int value);
    }

    private interface BoolSetter {
        void set(boolean value);
    }

    private interface BoolGetter {
        boolean get();
    }

    private LiquidGlassStudio() {
    }

    public static void show(Activity activity, Runnable onDismissCallback) {
        if (activity == null || activity.isFinishing()) {
            return;
        }

        MorpheSettingsHelper.ThemeColors theme = MorpheSettingsHelper.resolveTheme(activity);
        boolean uiDark = theme.isDark;
        float density = activity.getResources().getDisplayMetrics().density;

        int sheetBg = theme.dialogBg;
        int cardBg = theme.cardBg;
        int titleColor = theme.titleColor;
        int subColor = theme.subColor;
        int accent = theme.accent;
        int onAccent = theme.onAccent;
        int strokeColor = theme.strokeColor;

        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable rootBg = MorpheSettingsHelper.makeRoundedRect(
                sheetBg, dp(density, MorpheSettingsHelper.DIALOG_CORNER_DP),
                Math.max(1, Math.round(density * 0.8f)), strokeColor
        );
        root.setBackground(rootBg);
        int outerPad = Math.round(dp(density, 18));
        root.setPadding(outerPad, Math.round(dp(density, 16)), outerPad, Math.round(dp(density, 18)));

        // --- Header row ---
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = new TextView(activity);
        heading.setText(str("morphe_liquid_glass_studio_title"));
        heading.setTextColor(titleColor);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams headingLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(heading, headingLp);

        TextView hint = new TextView(activity);
        hint.setText(str("morphe_liquid_glass_studio_hint"));
        hint.setTextColor(subColor);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        header.addView(hint);
        root.addView(header);

        // --- Pinned Live Preview Card ---
        FrameLayout previewWrap = new FrameLayout(activity);
        LinearLayout.LayoutParams previewWrapLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(dp(density, 188)));
        previewWrapLp.topMargin = Math.round(dp(density, 10));
        previewWrap.setClipToOutline(true);
        GradientDrawable previewOutline = new GradientDrawable();
        previewOutline.setCornerRadius(dp(density, 22));
        previewOutline.setColor(Color.TRANSPARENT);
        previewWrap.setBackground(previewOutline);

        LivePreviewView previewView = new LivePreviewView(activity, uiDark);
        previewWrap.addView(previewView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Top-right quick chips: Light/Dark preview + Auto-move toggle
        LinearLayout chipBar = new LinearLayout(activity);
        chipBar.setOrientation(LinearLayout.HORIZONTAL);
        FrameLayout.LayoutParams chipBarLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        int chipMargin = Math.round(dp(density, 10));
        chipBarLp.setMargins(chipMargin, chipMargin, chipMargin, chipMargin);

        TextView themeChip = makeOverlayChip(activity, density, previewView.previewDark ? str("morphe_liquid_glass_studio_preview_dark") : str("morphe_liquid_glass_studio_preview_light"));
        themeChip.setOnClickListener(v -> {
            previewView.previewDark = !previewView.previewDark;
            themeChip.setText(previewView.previewDark ? str("morphe_liquid_glass_studio_preview_dark") : str("morphe_liquid_glass_studio_preview_light"));
            previewView.invalidate();
        });
        chipBar.addView(themeChip);

        TextView panChip = makeOverlayChip(activity, density, str("morphe_liquid_glass_studio_preview_pause"));
        LinearLayout.LayoutParams panLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        panLp.leftMargin = Math.round(dp(density, 6));
        panChip.setOnClickListener(v -> {
            previewView.autoPan = !previewView.autoPan;
            panChip.setText(previewView.autoPan ? str("morphe_liquid_glass_studio_preview_pause") : str("morphe_liquid_glass_studio_preview_move"));
            if (previewView.autoPan) {
                previewView.lastTickMs = SystemClock.uptimeMillis();
                previewView.postInvalidateOnAnimation();
            }
        });
        chipBar.addView(panChip, panLp);
        previewWrap.addView(chipBar, chipBarLp);
        root.addView(previewWrap, previewWrapLp);

        // --- Scrollable controls below the pinned preview ---
        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout controls = new LinearLayout(activity);
        controls.setOrientation(LinearLayout.VERTICAL);
        int scrollGap = Math.round(dp(density, 10));

        // Holder for refreshing all inline widgets after preset/reset.
        Runnable[] syncControlsHolder = new Runnable[1];

        // Preset strip
        LinearLayout presetRow = new LinearLayout(activity);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams presetRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        presetRowLp.topMargin = scrollGap;
        String[] presetNames = {
                str("morphe_liquid_glass_studio_preset_clear"),
                str("morphe_liquid_glass_studio_preset_lens"),
                str("morphe_liquid_glass_studio_preset_pastel"),
                str("morphe_liquid_glass_studio_preset_frosted")
        };
        TextView[] presetButtons = new TextView[presetNames.length];
        for (int i = 0; i < presetNames.length; i++) {
            final int idx = i;
            TextView btn = new TextView(activity);
            btn.setText(presetNames[i]);
            btn.setGravity(Gravity.CENTER);
            btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            int pv = Math.round(dp(density, 9));
            btn.setPadding(0, pv, 0, pv);
            stylePresetChip(btn, density, false, theme);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = Math.round(dp(density, 6));
            btn.setOnClickListener(v -> {
                LiquidGlassSettings.applyPreset(idx);
                for (int j = 0; j < presetButtons.length; j++) {
                    stylePresetChip(presetButtons[j], density, j == idx, theme);
                }
                if (syncControlsHolder[0] != null) syncControlsHolder[0].run();
                previewView.invalidate();
            });
            presetButtons[i] = btn;
            presetRow.addView(btn, lp);
        }
        controls.addView(presetRow, presetRowLp);

        // Card 1: Where to apply
        controls.addView(makeSectionLabel(activity, density, str("morphe_liquid_glass_studio_section_where"), subColor));
        LinearLayout whereCard = makeCard(activity, density, cardBg, strokeColor);
        Runnable syncMaster = addSwitchRow(activity, density, whereCard,
                str("morphe_liquid_glass_studio_title"), str("morphe_liquid_glass_studio_enabled_summary"),
                () -> LiquidGlassSettings.enabled,
                v -> LiquidGlassSettings.enabled = v,
                titleColor, subColor, accent, previewView, true);
        Runnable syncNav = addSwitchRow(activity, density, whereCard,
                str("morphe_liquid_glass_navigation_bar_title"), str("morphe_liquid_glass_navigation_bar_summary"),
                () -> LiquidGlassSettings.applyNavbar,
                v -> LiquidGlassSettings.applyNavbar = v,
                titleColor, subColor, accent, previewView, true);
        Runnable syncMini = addSwitchRow(activity, density, whereCard,
                str("morphe_liquid_glass_miniplayer_title"), str("morphe_liquid_glass_miniplayer_summary"),
                () -> LiquidGlassSettings.applyMiniplayer,
                v -> LiquidGlassSettings.applyMiniplayer = v,
                titleColor, subColor, accent, previewView, true);
        Runnable syncMenus = addSwitchRow(activity, density, whereCard,
                str("morphe_liquid_glass_menus_title"), str("morphe_liquid_glass_menus_summary"),
                () -> LiquidGlassSettings.applyMenus,
                v -> LiquidGlassSettings.applyMenus = v,
                titleColor, subColor, accent, previewView, true);
        Runnable syncBadges = addSwitchRow(activity, density, whereCard,
                str("morphe_liquid_glass_badges_title"), str("morphe_liquid_glass_badges_summary"),
                () -> LiquidGlassSettings.applyBadges,
                v -> LiquidGlassSettings.applyBadges = v,
                titleColor, subColor, accent, previewView, false);
        controls.addView(whereCard);

        // Card 2: Look sliders (plain English.)
        controls.addView(makeSectionLabel(activity, density, str("morphe_liquid_glass_studio_section_look"), subColor));
        LinearLayout lookCard = makeCard(activity, density, cardBg, strokeColor);
        Runnable syncBend = addSliderRow(activity, density, lookCard,
                str("morphe_liquid_glass_studio_refraction_title"), str("morphe_liquid_glass_studio_refraction_summary"),
                0, LiquidGlassSettings.REFRACTION_MAX, "%", () -> LiquidGlassSettings.refractionPercent,
                v -> LiquidGlassSettings.refractionPercent = v,
                titleColor, subColor, accent, previewView, true);
        Runnable syncPrism = addSliderRow(activity, density, lookCard,
                str("morphe_liquid_glass_studio_dispersion_title"), str("morphe_liquid_glass_studio_dispersion_summary"),
                0, LiquidGlassSettings.DISPERSION_MAX, "%", () -> LiquidGlassSettings.dispersionPercent,
                v -> LiquidGlassSettings.dispersionPercent = v,
                titleColor, subColor, accent, previewView, true);
        Runnable syncBlur = addSliderRow(activity, density, lookCard,
                str("morphe_liquid_glass_studio_blur_title"), str("morphe_liquid_glass_studio_blur_summary"),
                0, LiquidGlassSettings.BLUR_MAX_DP, " dp", () -> LiquidGlassSettings.blurDp,
                v -> LiquidGlassSettings.blurDp = v,
                titleColor, subColor, accent, previewView, true);
        Runnable syncShine = addSliderRow(activity, density, lookCard,
                str("morphe_liquid_glass_studio_gloss_title"), str("morphe_liquid_glass_studio_gloss_summary"),
                0, LiquidGlassSettings.GLOSS_MAX, "%", () -> LiquidGlassSettings.glossPercent,
                v -> LiquidGlassSettings.glossPercent = v,
                titleColor, subColor, accent, previewView, true);
        Runnable syncTint = addSliderRow(activity, density, lookCard,
                str("morphe_liquid_glass_studio_tint_title"), str("morphe_liquid_glass_studio_tint_summary"),
                0, LiquidGlassSettings.TINT_OPACITY_MAX, "%", () -> LiquidGlassSettings.tintOpacityPercent,
                v -> LiquidGlassSettings.tintOpacityPercent = v,
                titleColor, subColor, accent, previewView, true);
        Runnable syncPop = addSliderRow(activity, density, lookCard,
                str("morphe_liquid_glass_studio_vibrance_title"), str("morphe_liquid_glass_studio_vibrance_summary"),
                LiquidGlassSettings.VIBRANCE_MIN, LiquidGlassSettings.VIBRANCE_MAX, "%", () -> LiquidGlassSettings.vibrancePercent,
                v -> LiquidGlassSettings.vibrancePercent = v,
                titleColor, subColor, accent, previewView, false);
        controls.addView(lookCard);

        // Card 3: Navigation bar features
        controls.addView(makeSectionLabel(activity, density, str("morphe_liquid_glass_studio_section_navigation_bar"), subColor));
        LinearLayout tabCard = makeCard(activity, density, cardBg, strokeColor);
        Runnable syncSearch = addSwitchRow(activity, density, tabCard,
                str("morphe_liquid_glass_studio_detached_search_title"), str("morphe_liquid_glass_studio_detached_search_summary"),
                () -> LiquidGlassSettings.detachedSearch,
                v -> LiquidGlassSettings.detachedSearch = v,
                titleColor, subColor, accent, previewView, true);
        Runnable syncHoldDrag = addSwitchRow(activity, density, tabCard,
                str("morphe_liquid_glass_studio_hold_drag_title"), str("morphe_liquid_glass_studio_hold_drag_summary"),
                () -> LiquidGlassSettings.holdDragTabs,
                v -> LiquidGlassSettings.holdDragTabs = v,
                titleColor, subColor, accent, previewView, true);
        Runnable syncBubble = addSwitchRow(activity, density, tabCard,
                str("morphe_liquid_glass_studio_tab_bubble_title"), str("morphe_liquid_glass_studio_tab_bubble_summary"),
                () -> LiquidGlassSettings.bubbleIndicator,
                v -> LiquidGlassSettings.bubbleIndicator = v,
                titleColor, subColor, accent, previewView, true);
        Runnable syncZoom = addSwitchRow(activity, density, tabCard,
                str("morphe_liquid_glass_studio_tab_bubble_zoom_title"), str("morphe_liquid_glass_studio_tab_bubble_zoom_summary"),
                () -> LiquidGlassSettings.bubbleZoom,
                v -> LiquidGlassSettings.bubbleZoom = v,
                titleColor, subColor, accent, previewView, false);
        controls.addView(tabCard);

        TextView note = new TextView(activity);
        note.setText(str("morphe_liquid_glass_studio_note"));
        note.setTextColor(subColor);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        note.setPadding(Math.round(dp(density, 6)), Math.round(dp(density, 10)),
                Math.round(dp(density, 6)), Math.round(dp(density, 4)));
        controls.addView(note);

        syncControlsHolder[0] = () -> {
            syncMaster.run();
            syncNav.run();
            syncMini.run();
            syncMenus.run();
            syncBadges.run();
            syncBend.run();
            syncPrism.run();
            syncBlur.run();
            syncShine.run();
            syncTint.run();
            syncPop.run();
            syncSearch.run();
            syncHoldDrag.run();
            syncBubble.run();
            syncZoom.run();
        };

        scroll.addView(controls);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = Math.round(dp(density, 4));
        root.addView(scroll, scrollLp);

        // --- Footer buttons ---
        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerLp.topMargin = Math.round(dp(density, 10));

        TextView resetBtn = new TextView(activity);
        resetBtn.setText(str("morphe_settings_reset"));
        resetBtn.setGravity(Gravity.CENTER);
        resetBtn.setTextColor(theme.secondaryText);
        resetBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        resetBtn.setTypeface(Typeface.DEFAULT_BOLD);
        int bp = Math.round(dp(density, 11));
        resetBtn.setPadding(0, bp, 0, bp);
        resetBtn.setBackground(MorpheSettingsHelper.makeRoundedRect(
                theme.secondaryBg, dp(density, MorpheSettingsHelper.PILL_CORNER_DP), 0, 0
        ));
        resetBtn.setOnClickListener(v -> {
            LiquidGlassSettings.resetDefaults();
            for (TextView pb : presetButtons) {
                stylePresetChip(pb, density, false, theme);
            }
            syncControlsHolder[0].run();
            previewView.invalidate();
        });
        footer.addView(resetBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView doneBtn = new TextView(activity);
        doneBtn.setText(str("morphe_liquid_glass_studio_done"));
        doneBtn.setGravity(Gravity.CENTER);
        doneBtn.setTextColor(onAccent);
        doneBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        doneBtn.setTypeface(Typeface.DEFAULT_BOLD);
        doneBtn.setPadding(0, bp, 0, bp);
        doneBtn.setBackground(MorpheSettingsHelper.makeRoundedRect(
                accent, dp(density, MorpheSettingsHelper.PILL_CORNER_DP), 0, 0
        ));
        doneBtn.setOnClickListener(v -> {
            LiquidGlassSettings.saveAll();
            LiquidGlassSettings.notifyChanged();
            dialog.dismiss();
        });
        LinearLayout.LayoutParams doneLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f);
        doneLp.leftMargin = Math.round(dp(density, 8));
        footer.addView(doneBtn, doneLp);
        root.addView(footer, footerLp);

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            LiquidGlassSettings.saveAll();
            LiquidGlassSettings.notifyChanged();
            if (onDismissCallback != null) {
                onDismissCallback.run();
            }
        });

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            DisplayMetrics dm = activity.getResources().getDisplayMetrics();
            int width = Math.round(Math.min(dm.widthPixels, dm.heightPixels) * MorpheSettingsHelper.DIALOG_WIDTH_FRACTION);
            int maxHeight = Math.round(dm.heightPixels * 0.86f);
            window.setLayout(width, maxHeight);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.55f);
        }
        dialog.show();
    }

    private static TextView makeOverlayChip(Context ctx, float density, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        int ph = Math.round(dp(density, 10));
        int pv = Math.round(dp(density, 5));
        tv.setPadding(ph, pv, ph, pv);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x7A0F131A);
        bg.setCornerRadius(dp(density, 999));
        bg.setStroke(Math.max(1, Math.round(density * 0.8f)), 0x44FFFFFF);
        tv.setBackground(bg);
        return tv;
    }

    private static void stylePresetChip(TextView btn, float density, boolean active, MorpheSettingsHelper.ThemeColors theme) {
        if (active) {
            btn.setBackground(MorpheSettingsHelper.makeRoundedRect(
                    theme.accent, dp(density, MorpheSettingsHelper.PILL_CORNER_DP), 0, 0
            ));
            btn.setTextColor(theme.onAccent);
        } else {
            btn.setBackground(MorpheSettingsHelper.makeRoundedRect(
                    theme.secondaryBg, dp(density, MorpheSettingsHelper.PILL_CORNER_DP),
                    Math.max(1, Math.round(density * 0.7f)), theme.strokeColor
            ));
            btn.setTextColor(theme.secondaryText);
        }
    }

    private static TextView makeSectionLabel(Context ctx, float density, String text, int color) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setLetterSpacing(0.06f);
        tv.setAllCaps(true);
        tv.setPadding(Math.round(dp(density, 6)), Math.round(dp(density, 14)), 0, Math.round(dp(density, 6)));
        return tv;
    }

    private static LinearLayout makeCard(Context ctx, float density, int bgColor, int strokeColor) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = MorpheSettingsHelper.makeRoundedRect(
                bgColor, dp(density, MorpheSettingsHelper.CARD_CORNER_DP),
                Math.max(1, Math.round(density * 0.7f)), strokeColor
        );
        card.setBackground(bg);
        return card;
    }

    private static View makeDivider(Context ctx, float density, int titleColor) {
        View d = new View(ctx);
        d.setBackgroundColor(LiquidGlassEngine.withAlpha(titleColor, 0.08f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(density * 0.7f)));
        int m = Math.round(dp(density, 14));
        lp.setMargins(m, 0, m, 0);
        d.setLayoutParams(lp);
        return d;
    }

    private static Runnable addSwitchRow(
            Context ctx,
            float density,
            LinearLayout parent,
            String title,
            String desc,
            BoolGetter getter,
            BoolSetter setter,
            int titleColor,
            int subColor,
            int accent,
            LivePreviewView preview,
            boolean dividerBelow
    ) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int ph = Math.round(dp(density, 14));
        int pv = Math.round(dp(density, 10));
        row.setPadding(ph, pv, ph, pv);

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextColor(titleColor);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t);

        TextView d = new TextView(ctx);
        d.setText(desc);
        d.setTextColor(subColor);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        texts.addView(d);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(ctx);
        sw.setChecked(getter.get());
        MorpheSettingsHelper.applySwitchTheme(sw, MorpheSettingsHelper.resolveTheme(ctx));
        sw.setOnCheckedChangeListener((btn, checked) -> {
            setter.set(checked);
            LiquidGlassSettings.saveAll();
            LiquidGlassSettings.notifyChanged();
            preview.invalidate();
        });
        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        row.addView(sw);

        parent.addView(row);
        if (dividerBelow) {
            parent.addView(makeDivider(ctx, density, titleColor));
        }
        return () -> sw.setChecked(getter.get());
    }

    private interface IntGetter {
        int get();
    }

    private static Runnable addSliderRow(
            Context ctx,
            float density,
            LinearLayout parent,
            String title,
            String desc,
            int min,
            int max,
            String unit,
            IntGetter getter,
            IntSetter setter,
            int titleColor,
            int subColor,
            int accent,
            LivePreviewView preview,
            boolean dividerBelow
    ) {
        LinearLayout block = new LinearLayout(ctx);
        block.setOrientation(LinearLayout.VERTICAL);
        int ph = Math.round(dp(density, 14));
        int pv = Math.round(dp(density, 10));
        block.setPadding(ph, pv, ph, pv);

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextColor(titleColor);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView val = new TextView(ctx);
        val.setText(getter.get() + unit);
        val.setTextColor(accent);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(val);
        block.addView(top);

        TextView d = new TextView(ctx);
        d.setText(desc);
        d.setTextColor(subColor);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        block.addView(d);

        SeekBar bar = new SeekBar(ctx);
        bar.setMax(max - min);
        bar.setProgress(getter.get() - min);
        bar.setProgressTintList(ColorStateList.valueOf(accent));
        bar.setThumbTintList(ColorStateList.valueOf(accent));
        bar.setPadding(Math.round(dp(density, 6)), Math.round(dp(density, 8)),
                Math.round(dp(density, 6)), Math.round(dp(density, 2)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                int current = min + progress;
                val.setText(current + unit);
                if (fromUser) {
                    setter.set(current);
                    preview.invalidate();
                    LiquidGlassSettings.notifyChanged();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                LiquidGlassSettings.saveAll();
                LiquidGlassSettings.notifyChanged();
            }
        });
        block.addView(bar);

        parent.addView(block);
        if (dividerBelow) {
            parent.addView(makeDivider(ctx, density, titleColor));
        }
        return () -> {
            int c = getter.get();
            bar.setProgress(c - min);
            val.setText(c + unit);
        };
    }

    private static float dp(float density, float v) {
        return v * density;
    }

    /**
     * Live interactive preview rendering the exact same {@link LiquidGlassEngine} AGSL shader
     * over a vibrant draggable autumnand pastel card scene, with tappable navbar tabs and badge.
     */
    private static final class LivePreviewView extends View {
        boolean previewDark;
        boolean autoPan = true;
        long lastTickMs = SystemClock.uptimeMillis();

        private final float density;
        private final LiquidGlassEngine.Surface navSurface = new LiquidGlassEngine.Surface("preview_nav");
        private final LiquidGlassEngine.Surface searchSurface = new LiquidGlassEngine.Surface("preview_search");
        private final LiquidGlassEngine.Surface lensSurface = new LiquidGlassEngine.Surface("preview_lens");
        private final LiquidGlassEngine.Surface badgeSurface = new LiquidGlassEngine.Surface("preview_badge");
        private final LiquidGlassEngine.Params params = new LiquidGlassEngine.Params();

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path iconPath = new Path();
        private final RectF navRect = new RectF();
        private final RectF searchRect = new RectF();
        private final RectF badgeRect = new RectF();
        private final RectF indRect = new RectF();
        private final RectF lensRect = new RectF();
        private final RectF tmpRect = new RectF();

        private float panX;
        private float panY;
        private float phase;
        private float touchStartX;
        private float touchStartY;
        private float panStartX;
        private float panStartY;
        private boolean dragging;
        private boolean draggingNav;
        private boolean moved;
        private float dragLensX;
        private float dragLensLift;

        private int selectedTab;
        private float indLeft = Float.NaN;
        private float indRight = Float.NaN;
        private float indVelL;
        private float indVelR;
        private float indStretch;
        private long lastSpringMs;

        private static final String[] TAB_LABELS = {
                str("morphe_liquid_glass_studio_preview_tab_home"),
                str("morphe_liquid_glass_studio_preview_tab_shorts"),
                str("morphe_liquid_glass_studio_preview_tab_subscriptions"),
                str("morphe_liquid_glass_studio_preview_tab_you")
        };

        LivePreviewView(Context context, boolean dark) {
            super(context);
            this.previewDark = dark;
            this.density = context.getResources().getDisplayMetrics().density;
            setLayerType(LAYER_TYPE_HARDWARE, null);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeCap(Paint.Cap.ROUND);
            iconPaint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float x = event.getX();
            float y = event.getY();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    touchStartX = x;
                    touchStartY = y;
                    panStartX = panX;
                    panStartY = panY;
                    dragging = true;
                    draggingNav = LiquidGlassSettings.holdDragTabs && navRect.contains(x, y);
                    dragLensX = x;
                    moved = false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                case MotionEvent.ACTION_MOVE -> {
                    float dx = x - touchStartX;
                    float dy = y - touchStartY;
                    if (Math.hypot(dx, dy) > dp(density, 6)) {
                        moved = true;
                    }
                    if (draggingNav) {
                        dragLensX = LiquidGlassEngine.clamp(x, navRect.left + dp(density, 28), navRect.right - dp(density, 28));
                        int idx = (int) ((x - navRect.left) / (navRect.width() / 4f));
                        selectedTab = Math.max(0, Math.min(3, idx));
                        lastSpringMs = SystemClock.uptimeMillis();
                        invalidate();
                    } else if (moved) {
                        autoPan = false;
                        panX = LiquidGlassEngine.clamp(panStartX + dx, -dp(density, 90), dp(density, 90));
                        panY = LiquidGlassEngine.clamp(panStartY + dy, -dp(density, 40), dp(density, 40));
                        invalidate();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false;
                    draggingNav = false;
                    getParent().requestDisallowInterceptTouchEvent(false);
                    if (!moved && navRect.contains(x, y)) {
                        int idx = (int) ((x - navRect.left) / (navRect.width() / 4f));
                        selectedTab = Math.max(0, Math.min(3, idx));
                        lastSpringMs = SystemClock.uptimeMillis();
                        invalidate();
                    }
                    return true;
                }
            }
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            long now = SystemClock.uptimeMillis();
            if (autoPan && !dragging) {
                float dt = Math.min(0.05f, Math.max(0f, (now - lastTickMs) / 1000f));
                phase += dt * 0.72f;
                panX = (float) Math.sin(phase) * dp(density, 38);
                panY = (float) Math.cos(phase * 0.7f) * dp(density, 12);
            }
            lastTickMs = now;

            // 1) Draw vibrant background scene.
            drawScene(canvas, w, h);

            // 2) Position live bottom navbar capsule (+ optional detached search circle!).
            float marginH = dp(density, 14);
            float navH = dp(density, 60);
            float navBottom = h - dp(density, 20);
            if (LiquidGlassSettings.detachedSearch) {
                float gap = dp(density, 8);
                float circleSize = navH;
                float mainW = w - marginH * 2f - gap - circleSize;
                navRect.set(marginH, navBottom - navH, marginH + mainW, navBottom);
                searchRect.set(navRect.right + gap, navBottom - navH,
                        navRect.right + gap + circleSize, navBottom);
            } else {
                navRect.set(marginH, navBottom - navH, w - marginH, navBottom);
                searchRect.setEmpty();
            }
            float navR = navH * 0.5f;

            // Animate lifted drag-lens progress smoothly.
            float liftDt = Math.min(0.05f, Math.max(0.001f, (now - lastSpringMs) / 1000f));
            if (draggingNav && LiquidGlassSettings.holdDragTabs) {
                dragLensLift = Math.min(1f, dragLensLift + liftDt * 8f);
            } else {
                dragLensLift = Math.max(0f, dragLensLift - liftDt * 7f);
            }

            // Update spring bubble indicator.
            updateSpring(now);

            // 3) Render live thumbnail badge (12:34) in top-left.
            float badgeW = dp(density, 52);
            float badgeH = dp(density, 24);
            badgeRect.set(dp(density, 14), dp(density, 14), dp(density, 14) + badgeW, dp(density, 14) + badgeH);
            if (LiquidGlassSettings.isBadgesActive() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                float bRefr = LiquidGlassSettings.refractionPercent / 100f;
                float bDisp = LiquidGlassSettings.dispersionPercent / 100f;
                float bFrost = Math.min(8f * density, Math.max(0.8f * density, LiquidGlassSettings.blurDp * 0.9f * density));
                float bShift = (bRefr <= 0.001f ? 0f : (1.5f + 5.5f * bRefr)) * density;
                int pad = (int) Math.ceil(bShift + 1.5f * bDisp * density + bFrost + dp(density, 3));
                int nl = (int) Math.floor(badgeRect.left) - pad;
                int nt = (int) Math.floor(badgeRect.top) - pad;
                int nw = (int) Math.ceil(badgeRect.right) + pad - nl;
                int nh = (int) Math.ceil(badgeRect.bottom) + pad - nt;

                params.topRadius = badgeH * 0.35f;
                params.bottomRadius = badgeH * 0.35f;
                params.dockedBottom = false;
                params.isDark = true;
                params.badgeMode = true;
                params.tintColor = 0xFF0B0E14;
                params.tintAlpha = LiquidGlassEngine.clamp(
                        0.26f + (LiquidGlassSettings.tintOpacityPercent / 100f) * 0.42f, 0.24f, 0.56f);
                params.frostPx = bFrost;
                params.glossScale = (LiquidGlassSettings.glossPercent / 100f) * 0.85f;
                params.rimScale = 1f;
                params.vibrance = LiquidGlassSettings.vibrancePercent / 100f;
                params.shiftPx = bShift;
                params.bandPx = Math.min(badgeH * 0.45f, (6f + 4f * bRefr) * density);
                params.dispPx = 1.5f * bDisp * density;
                params.shadowAlpha = 0f;
                params.dimAmount = 0f;
                params.alphaMul = 1f;
                params.indicator = null;
                badgeSurface.render(canvas, badgeRect, nl, nt, nw, nh, density, params, rec -> {
                    rec.translate(-nl, -nt);
                    drawScene(rec, w, h);
                    return true;
                });
            } else {
                paint.setShader(null);
                paint.setColor(0x99000000);
                canvas.drawRoundRect(badgeRect, badgeH * 0.35f, badgeH * 0.35f, paint);
            }
            textPaint.setColor(Color.WHITE);
            textPaint.setTextSize(dp(density, 11));
            canvas.drawText("12:34", badgeRect.centerX(), badgeRect.centerY() + dp(density, 4), textPaint);

            // 4) Render live Liquid Glass navbar capsule.
            boolean useGlass = LiquidGlassSettings.isNavbarActive()
                    && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;
            if (useGlass) {
                float refr = LiquidGlassSettings.refractionPercent / 100f;
                float disp = LiquidGlassSettings.dispersionPercent / 100f;
                float frost = LiquidGlassSettings.blurDp * density;
                float shift = (refr <= 0.001f ? 0f : (4f + 16f * refr)) * density;
                float dispPx = 3.4f * disp * density;
                float sBlur = dp(density, 11);
                float sOff = dp(density, 3);
                int pad = (int) Math.ceil(Math.max(shift + dispPx + frost + dp(density, 4), sBlur + sOff + dp(density, 4)));
                int nl = (int) Math.floor(navRect.left) - pad;
                int nt = (int) Math.floor(navRect.top) - pad;
                int nw = (int) Math.ceil(navRect.right) + pad - nl;
                int nh = (int) Math.ceil(navRect.bottom) + pad - nt;

                params.topRadius = navR;
                params.bottomRadius = navR;
                params.dockedBottom = false;
                params.isDark = previewDark;
                params.badgeMode = false;
                params.tintColor = previewDark ? 0xFF161B24 : 0xFFF7FAFF;
                params.tintAlpha = LiquidGlassEngine.clamp(LiquidGlassSettings.tintOpacityPercent / 100f, 0.04f, 0.78f);
                params.frostPx = frost;
                params.glossScale = LiquidGlassSettings.glossPercent / 100f;
                params.rimScale = 1f;
                params.vibrance = LiquidGlassSettings.vibrancePercent / 100f;
                params.shiftPx = shift;
                params.bandPx = Math.min(navH * 0.48f, (16f + 10f * refr) * density);
                params.dispPx = dispPx;
                params.shadowAlpha = previewDark ? 0.28f : 0.14f;
                params.shadowBlurPx = sBlur;
                params.shadowOffsetY = sOff;
                params.dimAmount = 0f;
                params.alphaMul = 1f;
                if (LiquidGlassSettings.bubbleIndicator) {
                    params.indicator = indRect;
                    params.indRadius = indRect.height() * 0.5f;
                    params.indZoom = LiquidGlassSettings.bubbleZoom;
                    params.stretchHint = indStretch;
                } else {
                    params.indicator = null;
                }

                navSurface.render(canvas, navRect, nl, nt, nw, nh, density, params, rec -> {
                    rec.translate(-nl, -nt);
                    drawScene(rec, w, h);
                    return true;
                });
            } else {
                paint.setShader(null);
                paint.setColor(previewDark ? 0xCC181C24 : 0xDDF4F6FB);
                canvas.drawRoundRect(navRect, navR, navR, paint);
                if (LiquidGlassSettings.bubbleIndicator) {
                    paint.setColor(previewDark ? 0x33FFFFFF : 0x1F000000);
                    canvas.drawRoundRect(indRect, indRect.height() * 0.5f, indRect.height() * 0.5f, paint);
                }
            }

            // 5) Draw crisp icons & labels inside the preview capsule.
            drawTabIcons(canvas);

            // 6) Draw detached round search button.
            if (!searchRect.isEmpty()) {
                float sr = searchRect.height() * 0.5f;
                if (useGlass) {
                    float refr = LiquidGlassSettings.refractionPercent / 100f;
                    float disp = LiquidGlassSettings.dispersionPercent / 100f;
                    float frost = LiquidGlassSettings.blurDp * density;
                    float shift = (refr <= 0.001f ? 0f : (4f + 16f * refr)) * density;
                    float dispPx = 3.4f * disp * density;
                    float sBlur = dp(density, 11);
                    float sOff = dp(density, 3);
                    int pad = (int) Math.ceil(Math.max(shift + dispPx + frost + dp(density, 4), sBlur + sOff + dp(density, 4)));
                    int nl = (int) Math.floor(searchRect.left) - pad;
                    int nt = (int) Math.floor(searchRect.top) - pad;
                    int nw = (int) Math.ceil(searchRect.right) + pad - nl;
                    int nh = (int) Math.ceil(searchRect.bottom) + pad - nt;
                    params.topRadius = sr;
                    params.bottomRadius = sr;
                    params.indicator = null;
                    searchSurface.render(canvas, searchRect, nl, nt, nw, nh, density, params, rec -> {
                        rec.translate(-nl, -nt);
                        drawScene(rec, w, h);
                        return true;
                    });
                } else {
                    paint.setShader(null);
                    paint.setColor(previewDark ? 0xCC181C24 : 0xDDF4F6FB);
                    canvas.drawRoundRect(searchRect, sr, sr, paint);
                }
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPaint.setColor(previewDark ? 0xFFFFFFFF : 0xFF0F172A);
                iconPaint.setStrokeWidth(dp(density, 2.1f));
                float gr = dp(density, 7.5f);
                float ocx = searchRect.centerX() - gr * 0.22f;
                float ocy = searchRect.centerY() - gr * 0.22f;
                canvas.drawCircle(ocx, ocy, gr, iconPaint);
                canvas.drawLine(ocx + gr * 0.72f, ocy + gr * 0.72f,
                        ocx + gr * 1.48f, ocy + gr * 1.48f, iconPaint);
            }

            // 7) Draw lifted floating magnifying lens while dragging across preview tabs.
            if (dragLensLift > 0.02f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                float lw = dp(density, 86) * (0.9f + 0.16f * dragLensLift);
                float lh = navH * (0.95f + 0.42f * dragLensLift);
                float lx = LiquidGlassEngine.clamp(dragLensX, navRect.left + lw * 0.36f, navRect.right - lw * 0.36f);
                lensRect.set(lx - lw * 0.5f, navRect.centerY() - lh * 0.5f,
                        lx + lw * 0.5f, navRect.centerY() + lh * 0.5f);
                float lr = lh * 0.40f;
                float shift = dp(density, 20);
                int pad = (int) Math.ceil(shift + dp(density, 14));
                int nl = (int) Math.floor(lensRect.left) - pad;
                int nt = (int) Math.floor(lensRect.top) - pad;
                int nw = (int) Math.ceil(lensRect.right) + pad - nl;
                int nh = (int) Math.ceil(lensRect.bottom) + pad - nt;
                params.topRadius = lr;
                params.bottomRadius = lr;
                params.tintColor = previewDark ? 0xFF0A0D12 : 0xFFFDFEFF;
                params.tintAlpha = previewDark ? 0.14f : 0.12f;
                params.frostPx = dp(density, 0.8f);
                params.glossScale = 1f;
                params.rimScale = 1.15f;
                params.shiftPx = shift;
                params.bandPx = lh * 0.42f;
                params.dispPx = dp(density, 3.6f);
                params.shadowAlpha = previewDark ? 0.38f : 0.22f;
                params.alphaMul = dragLensLift;
                params.indicator = null;
                lensSurface.render(canvas, lensRect, nl, nt, nw, nh, density, params, rec -> {
                    rec.translate(-nl, -nt);
                    drawScene(rec, w, h);
                    return true;
                });
                // Draw magnified icon + label inside lifted lens.
                float iconY = lensRect.centerY() - dp(density, 8);
                int fg = previewDark ? Color.WHITE : 0xFF0F172A;
                drawSingleTabIcon(canvas, selectedTab, lensRect.centerX(), iconY, dp(density, 10.5f), fg, true);
                textPaint.setColor(fg);
                textPaint.setTextSize(dp(density, 12.5f));
                canvas.drawText(TAB_LABELS[selectedTab], lensRect.centerX(),
                        lensRect.centerY() + dp(density, 17), textPaint);
            }

            boolean animatingSpring = Math.abs(indVelL) >= 0.5f || Math.abs(indVelR) >= 0.5f || indStretch > 0.002f;
            boolean animatingLens = (draggingNav && dragLensLift < 1f) || (!draggingNav && dragLensLift > 0.02f);
            if ((autoPan && !dragging) || animatingSpring || animatingLens) {
                postInvalidateOnAnimation();
            }
        }

        private void drawScene(Canvas canvas, int w, int h) {
            // Sky gradient (warm cheerful pastel in light mode, rich dreamy dusk in dark mode).
            paint.setShader(new LinearGradient(
                    0, 0, w, h,
                    previewDark
                            ? new int[]{0xFF171E30, 0xFF2B2240, 0xFF182C34}
                            : new int[]{0xFFFFE5D4, 0xFFFFF5E8, 0xFFD9EEFF},
                    new float[]{0f, 0.52f, 1f},
                    Shader.TileMode.CLAMP
            ));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);

            canvas.save();
            canvas.translate(panX, panY);

            // Soft pastel sun & bokeh orbs.
            paint.setColor(previewDark ? 0x55FF8E53 : 0xCCFFE29F);
            canvas.drawCircle(w * 0.24f, h * 0.34f, dp(density, 44), paint);
            paint.setColor(previewDark ? 0x4466B3FF : 0xAA9ED8FF);
            canvas.drawCircle(w * 0.80f, h * 0.26f, dp(density, 54), paint);

            // Rounded pastel mini-card shapes simulating scrolling YouTube feed thumbnails.
            paint.setColor(previewDark ? 0xFF22293B : 0xFFFFFFFF);
            tmpRect.set(-dp(density, 20), dp(density, 62), w * 0.48f, h * 0.88f);
            canvas.drawRoundRect(tmpRect, dp(density, 16), dp(density, 16), paint);
            paint.setColor(previewDark ? 0xFFFB7185 : 0xFFFF8E72);
            tmpRect.set(-dp(density, 12), dp(density, 70), w * 0.44f, h * 0.72f);
            canvas.drawRoundRect(tmpRect, dp(density, 12), dp(density, 12), paint);
            // Crisp dark/light text lines right behind the navbar to reveal optical clarity & refraction.
            paint.setColor(previewDark ? 0xFFCBD5E1 : 0xFF1E293B);
            canvas.drawRoundRect(new RectF(dp(density, 6), h * 0.76f, w * 0.38f, h * 0.79f), dp(density, 4), dp(density, 4), paint);

            // Emerald grass hill right behind the navbar curve.
            paint.setColor(previewDark ? 0xFF235D3A : 0xFF56B847);
            canvas.drawCircle(w * 0.16f, h * 1.12f, dp(density, 130), paint);
            paint.setColor(previewDark ? 0xFF2B7A4B : 0xFF7AD659);
            canvas.drawCircle(w * 0.56f, h * 1.24f, dp(density, 145), paint);

            // Vibrant autumn tree canopy on the right.
            paint.setColor(previewDark ? 0xFF4A2E1B : 0xFF5E3A22);
            canvas.drawRoundRect(new RectF(w * 0.72f, h * 0.44f, w * 0.76f, h * 0.98f), dp(density, 6), dp(density, 6), paint);
            int[] foliage = previewDark
                    ? new int[]{0xFFD96B27, 0xFFB8471E, 0xFFEA9C31, 0xFFE35D2E, 0xFFC76E1F}
                    : new int[]{0xFFFF8C2B, 0xFFE85D1A, 0xFFFFB627, 0xFFFF6B35, 0xFFD97706};
            float[][] blobs = {
                    {0.66f, 0.56f, 38f}, {0.78f, 0.46f, 44f}, {0.88f, 0.60f, 36f},
                    {0.62f, 0.72f, 34f}, {0.75f, 0.68f, 42f}, {0.86f, 0.78f, 32f},
                    {0.54f, 0.64f, 24f}, {0.94f, 0.70f, 28f}, {0.70f, 0.80f, 30f}
            };
            for (int i = 0; i < blobs.length; i++) {
                paint.setColor(foliage[i % foliage.length]);
                canvas.drawCircle(w * blobs[i][0], h * blobs[i][1], dp(density, blobs[i][2]), paint);
            }
            // Extra bold vertical stripes behind the bottom edge so refraction warping is instantly unmistakable.
            paint.setColor(previewDark ? 0xFF5CE1E6 : 0xFF0EA5E9);
            canvas.drawRoundRect(new RectF(w * 0.42f, h * 0.55f, w * 0.46f, h * 1.05f), dp(density, 6), dp(density, 6), paint);
            paint.setColor(previewDark ? 0xFFF472B6 : 0xFFEC4899);
            canvas.drawRoundRect(new RectF(w * 0.49f, h * 0.55f, w * 0.53f, h * 1.05f), dp(density, 6), dp(density, 6), paint);

            canvas.restore();
        }

        private void updateSpring(long now) {
            float inset = dp(density, 4);
            float tabW = navRect.width() / 4f;
            float tL = navRect.left + selectedTab * tabW + inset;
            float tR = tL + tabW - inset * 2f;
            if (Float.isNaN(indLeft)) {
                indLeft = tL;
                indRight = tR;
                lastSpringMs = now;
            } else {
                float dt = Math.min(0.033f, Math.max(0.001f, (now - lastSpringMs) / 1000f));
                lastSpringMs = now;
                boolean right = tL > indLeft;
                float kL = right ? 250f : 420f;
                float dL = right ? 24f : 29f;
                float kR = right ? 420f : 250f;
                float dR = right ? 29f : 24f;
                indVelL += ((tL - indLeft) * kL - indVelL * dL) * dt;
                indVelR += ((tR - indRight) * kR - indVelR * dR) * dt;
                indLeft = LiquidGlassEngine.clamp(indLeft + indVelL * dt, navRect.left + inset * 0.5f, navRect.right - inset * 0.5f);
                indRight = LiquidGlassEngine.clamp(indRight + indVelR * dt, indLeft + dp(density, 8), navRect.right - inset * 0.5f);
                indStretch = LiquidGlassEngine.clamp((Math.abs(indVelL) + Math.abs(indVelR)) / (900f * density), 0f, 1f);
                if (Math.abs(tL - indLeft) < 0.35f && Math.abs(tR - indRight) < 0.35f
                        && Math.abs(indVelL) < 2f && Math.abs(indVelR) < 2f) {
                    indLeft = tL;
                    indRight = tR;
                    indVelL = 0f;
                    indVelR = 0f;
                    indStretch = 0f;
                }
            }
            float squash = indStretch * dp(density, 2.2f);
            indRect.set(indLeft, navRect.top + inset + squash, indRight, navRect.bottom - inset - squash);
        }

        private void drawTabIcons(Canvas canvas) {
            float tabW = navRect.width() / 4f;
            textPaint.setTextSize(dp(density, 10.5f));
            iconPaint.setStrokeWidth(dp(density, 1.9f));

            for (int i = 0; i < 4; i++) {
                float cx = navRect.left + tabW * (i + 0.5f);
                float cy = navRect.centerY() - dp(density, 7);
                boolean active = i == selectedTab;
                int fg = previewDark
                        ? (active ? 0xFFFFFFFF : 0xCCEEF2FF)
                        : (active ? 0xFF0F172A : 0xB81E293B);
                drawSingleTabIcon(canvas, i, cx, cy, dp(density, 8.5f), fg, active);
                textPaint.setColor(fg);
                canvas.drawText(TAB_LABELS[i], cx, navRect.bottom - dp(density, 11), textPaint);
            }
        }

        private void drawSingleTabIcon(Canvas canvas, int idx, float cx, float cy, float r, int fg, boolean active) {
            iconPaint.setColor(fg);
            iconPaint.setStyle(active ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
            iconPath.reset();
            switch (idx) {
                case 0 -> {
                    iconPath.moveTo(cx, cy - r);
                    iconPath.lineTo(cx + r, cy - r * 0.1f);
                    iconPath.lineTo(cx + r * 0.72f, cy - r * 0.1f);
                    iconPath.lineTo(cx + r * 0.72f, cy + r * 0.85f);
                    iconPath.lineTo(cx - r * 0.72f, cy + r * 0.85f);
                    iconPath.lineTo(cx - r * 0.72f, cy - r * 0.1f);
                    iconPath.lineTo(cx - r, cy - r * 0.1f);
                    iconPath.close();
                    canvas.drawPath(iconPath, iconPaint);
                }
                case 1 -> {
                    iconPath.moveTo(cx - r * 0.35f, cy - r * 0.65f);
                    iconPath.lineTo(cx + r * 0.62f, cy);
                    iconPath.lineTo(cx - r * 0.35f, cy + r * 0.65f);
                    iconPath.close();
                    canvas.drawPath(iconPath, iconPaint);
                }
                case 2 -> {
                    iconPaint.setStyle(Paint.Style.STROKE);
                    canvas.drawRoundRect(new RectF(cx - r * 0.85f, cy - r * 0.45f, cx + r * 0.85f, cy + r * 0.85f),
                            dp(density, 3), dp(density, 3), iconPaint);
                    canvas.drawLine(cx - r * 0.55f, cy - r * 0.82f, cx + r * 0.55f, cy - r * 0.82f, iconPaint);
                }
                default -> {
                    canvas.drawCircle(cx, cy - r * 0.25f, r * 0.38f, iconPaint);
                    iconPaint.setStyle(Paint.Style.STROKE);
                    canvas.drawArc(new RectF(cx - r * 0.75f, cy + r * 0.22f, cx + r * 0.75f, cy + r * 1.35f),
                            200, 140, false, iconPaint);
                }
            }
        }
    }
}
