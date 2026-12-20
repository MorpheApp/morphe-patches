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
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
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
 * Dialog that places the seekbar of the Shorts player.
 * The seekbar in the preview can be dragged up and down, from the bottom (0%) to the top (100%).
 */
@SuppressWarnings({"unused", "deprecation"})
public final class SeekbarStudio {

    private interface IntGetter {
        int get();
    }

    private interface IntSetter {
        void set(int value);
    }

    private SeekbarStudio() {
    }

    public static void show(Activity activity, Runnable onDismissCallback) {
        if (activity == null || activity.isFinishing()) {
            return;
        }

        MorpheSettingsHelper.ThemeColors theme = MorpheSettingsHelper.resolveTheme(activity);
        boolean uiDark = theme.isDark;
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        float density = dm.density;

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
        root.setBackground(MorpheSettingsHelper.makeRoundedRect(
                sheetBg, dp(density, MorpheSettingsHelper.DIALOG_CORNER_DP),
                Math.max(1, Math.round(density * 0.8f)), strokeColor
        ));
        int outerPad = Math.round(dp(density, 18));
        root.setPadding(outerPad, Math.round(dp(density, 16)), outerPad, Math.round(dp(density, 18)));

        // Header
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = new TextView(activity);
        heading.setText(str("morphe_shorts_seekbar_studio_title"));
        heading.setTextColor(titleColor);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView hint = new TextView(activity);
        hint.setText(str("morphe_shorts_seekbar_studio_hint"));
        hint.setTextColor(subColor);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        header.addView(hint);
        root.addView(header);

        // Tall portrait preview simulating the real Shorts Y-axis from bottom (0%) to top (100%).
        FrameLayout previewOuter = new FrameLayout(activity);
        int previewHeight = Math.round(Math.min(dp(density, 320), dm.heightPixels * 0.42f));
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, previewHeight);
        previewLp.topMargin = Math.round(dp(density, 10));

        int phoneWidth = Math.round(previewHeight * 0.56f);
        FrameLayout previewWrap = new FrameLayout(activity);
        previewWrap.setClipToOutline(true);
        GradientDrawable previewShape = new GradientDrawable();
        previewShape.setCornerRadius(dp(density, 24));
        previewShape.setColor(0xFF0E1117);
        previewShape.setStroke(Math.max(1, Math.round(density)), uiDark ? 0x33FFFFFF : 0x22000000);
        previewWrap.setBackground(previewShape);

        Runnable[] syncYHolder = new Runnable[1];
        ShortsYPreviewView preview = new ShortsYPreviewView(activity, () -> {
            if (syncYHolder[0] != null) syncYHolder[0].run();
            ShortsSeekbarPositionPatch.refreshShortsSeekbar();
        });
        previewWrap.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout.LayoutParams phoneLp = new FrameLayout.LayoutParams(
                phoneWidth, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL);
        previewOuter.addView(previewWrap, phoneLp);
        root.addView(previewOuter, previewLp);

        // Scrollable minimal controls
        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout controls = new LinearLayout(activity);
        controls.setOrientation(LinearLayout.VERTICAL);

        controls.addView(makeSectionLabel(activity, density, str("morphe_shorts_seekbar_studio_section_position"), subColor));
        LinearLayout posCard = makeCard(activity, density, cardBg, strokeColor);

        Runnable syncY = addSliderRow(activity, density, posCard,
                str("morphe_shorts_seekbar_studio_height_title"), str("morphe_shorts_seekbar_studio_height_summary"),
                0, 100, "%", () -> ShortsSeekbarSettings.yOffsetPercent,
                v -> {
                    ShortsSeekbarSettings.yOffsetPercent = v;
                    ShortsSeekbarPositionPatch.refreshShortsSeekbar();
                }, titleColor, subColor, accent, preview, true);
        syncYHolder[0] = syncY;

        Runnable syncMargin = addSliderRow(activity, density, posCard,
                str("morphe_shorts_seekbar_studio_side_margin_title"), str("morphe_shorts_seekbar_studio_side_margin_summary"),
                0, ShortsSeekbarSettings.SIDE_MARGIN_MAX_DP, " dp", () -> ShortsSeekbarSettings.sideMarginDp,
                v -> {
                    ShortsSeekbarSettings.sideMarginDp = v;
                    ShortsSeekbarPositionPatch.refreshShortsSeekbar();
                }, titleColor, subColor, accent, preview, true);

        // Full-screen Shorts toggle
        LinearLayout edgeRow = new LinearLayout(activity);
        edgeRow.setOrientation(LinearLayout.HORIZONTAL);
        edgeRow.setGravity(Gravity.CENTER_VERTICAL);
        int ph = Math.round(dp(density, 14));
        int pv = Math.round(dp(density, 12));
        edgeRow.setPadding(ph, pv, ph, pv);
        LinearLayout edgeTexts = new LinearLayout(activity);
        edgeTexts.setOrientation(LinearLayout.VERTICAL);
        TextView et = new TextView(activity);
        et.setText(str("morphe_shorts_seekbar_studio_full_screen_title"));
        et.setTextColor(titleColor);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        et.setTypeface(Typeface.DEFAULT_BOLD);
        edgeTexts.addView(et);
        TextView ed = new TextView(activity);
        ed.setText(str("morphe_shorts_seekbar_studio_full_screen_summary"));
        ed.setTextColor(subColor);
        ed.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        edgeTexts.addView(ed);
        edgeRow.addView(edgeTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch edgeSw = new Switch(activity);
        edgeSw.setChecked(ShortsSeekbarSettings.fullScreenShorts);
        MorpheSettingsHelper.applySwitchTheme(edgeSw, theme);
        edgeSw.setOnCheckedChangeListener((b, c) -> {
            ShortsSeekbarSettings.fullScreenShorts = c;
            ShortsSeekbarSettings.saveAll();
            ShortsSeekbarPositionPatch.refreshShortsSeekbar();
        });
        edgeRow.setOnClickListener(v -> edgeSw.setChecked(!edgeSw.isChecked()));
        edgeRow.addView(edgeSw);
        posCard.addView(edgeRow);
        controls.addView(posCard);

        TextView note = new TextView(activity);
        note.setText(str("morphe_shorts_seekbar_studio_note"));
        note.setTextColor(subColor);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = Math.round(dp(density, 10));
        noteLp.leftMargin = Math.round(dp(density, 6));
        noteLp.rightMargin = Math.round(dp(density, 6));
        controls.addView(note, noteLp);

        scroll.addView(controls);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = Math.round(dp(density, 6));
        root.addView(scroll, scrollLp);

        // Footer
        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerLp.topMargin = Math.round(dp(density, 10));
        int bp = Math.round(dp(density, 12));

        TextView resetBtn = new TextView(activity);
        resetBtn.setText(str("morphe_settings_reset"));
        resetBtn.setGravity(Gravity.CENTER);
        resetBtn.setTextColor(theme.secondaryText);
        resetBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        resetBtn.setTypeface(Typeface.DEFAULT_BOLD);
        resetBtn.setPadding(0, bp, 0, bp);
        resetBtn.setBackground(MorpheSettingsHelper.makeRoundedRect(
                theme.secondaryBg, dp(density, MorpheSettingsHelper.PILL_CORNER_DP), 0, 0
        ));
        resetBtn.setOnClickListener(v -> {
            ShortsSeekbarSettings.resetDefaults();
            syncY.run();
            syncMargin.run();
            edgeSw.setChecked(ShortsSeekbarSettings.fullScreenShorts);
            preview.invalidate();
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
            ShortsSeekbarSettings.saveAll();
            ShortsSeekbarPositionPatch.refreshShortsSeekbar();
            dialog.dismiss();
        });
        LinearLayout.LayoutParams doneLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f);
        doneLp.leftMargin = Math.round(dp(density, 8));
        footer.addView(doneBtn, doneLp);
        root.addView(footer, footerLp);

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            ShortsSeekbarSettings.saveAll();
            ShortsSeekbarPositionPatch.refreshShortsSeekbar();
            if (onDismissCallback != null) onDismissCallback.run();
        });

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = Math.round(Math.min(dm.widthPixels, dm.heightPixels) * MorpheSettingsHelper.DIALOG_WIDTH_FRACTION);
            window.setLayout(width, Math.round(dm.heightPixels * 0.86f));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.55f);
        }
        dialog.show();
    }

    private static TextView makeSectionLabel(Context ctx, float density, String text, int color) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setLetterSpacing(0.06f);
        tv.setAllCaps(true);
        tv.setPadding(Math.round(dp(density, 6)), Math.round(dp(density, 12)), 0, Math.round(dp(density, 6)));
        return tv;
    }

    private static LinearLayout makeCard(Context ctx, float density, int bgColor, int strokeColor) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(MorpheSettingsHelper.makeRoundedRect(
                bgColor, dp(density, MorpheSettingsHelper.CARD_CORNER_DP),
                Math.max(1, Math.round(density * 0.7f)), strokeColor
        ));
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
            View preview,
            boolean dividerBelow
    ) {
        LinearLayout block = new LinearLayout(ctx);
        block.setOrientation(LinearLayout.VERTICAL);
        int ph = Math.round(dp(density, 14));
        int pv = Math.round(dp(density, 9));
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
        bar.setPadding(Math.round(dp(density, 6)), Math.round(dp(density, 6)),
                Math.round(dp(density, 6)), Math.round(dp(density, 2)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                int c = min + progress;
                val.setText(c + unit);
                if (fromUser) {
                    setter.set(c);
                    preview.invalidate();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                ShortsSeekbarSettings.saveAll();
            }
        });
        block.addView(bar);

        parent.addView(block);
        if (dividerBelow) parent.addView(makeDivider(ctx, density, titleColor));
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
     * Portrait Shorts mockup where the default YouTube seekbar can be freely dragged
     * anywhere along the Y-axis (0% bottom edge to 100% top edge).
     */
    private static final class ShortsYPreviewView extends View {
        private final Runnable onYChanged;
        private final DisplayMetrics dm;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint guide = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF pill = new RectF();
        private float fraction = 0.56f;
        private long lastMs = SystemClock.uptimeMillis();
        private boolean draggingY;

        ShortsYPreviewView(Context context, Runnable onYChanged) {
            super(context);
            this.onYChanged = onYChanged;
            this.dm = context.getResources().getDisplayMetrics();
            guide.setStyle(Paint.Style.STROKE);
            guide.setStrokeWidth(dp(dm.density, 1f));
            guide.setColor(0x66FFFFFF);
            guide.setPathEffect(new DashPathEffect(new float[]{dp(dm.density, 4), dp(dm.density, 4)}, 0f));
            text.setColor(0xFFFFFFFF);
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setTextSize(dp(dm.density, 11));
            text.setTextAlign(Paint.Align.CENTER);
        }

        private float topSafePx() {
            return dp(dm.density, 28);
        }

        private float bottomSafePx() {
            return dp(dm.density, 18);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float top = topSafePx();
            float bottom = getHeight() - bottomSafePx();
            float span = Math.max(1f, bottom - top);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    draggingY = true;
                    float y = Math.max(top, Math.min(bottom, event.getY()));
                    int pct = Math.round(((bottom - y) / span) * 100f);
                    ShortsSeekbarSettings.yOffsetPercent = Math.max(0, Math.min(100, pct));
                    getParent().requestDisallowInterceptTouchEvent(true);
                    onYChanged.run();
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    draggingY = false;
                    ShortsSeekbarSettings.saveAll();
                    getParent().requestDisallowInterceptTouchEvent(false);
                    invalidate();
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
            float dt = Math.min(0.05f, Math.max(0f, (now - lastMs) / 1000f));
            lastMs = now;
            if (!draggingY) {
                fraction += dt * 0.06f;
                if (fraction > 1f) fraction = 0.08f;
            }

            // Soft colorful Shorts background gradient with smooth radial bokeh (no hard circles).
            paint.setShader(new LinearGradient(
                    0, 0, w, h,
                    new int[]{0xFF1A2233, 0xFF3E1F2A, 0xFF141821},
                    new float[]{0f, 0.52f, 1f},
                    Shader.TileMode.CLAMP
            ));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(new RadialGradient(
                    w * 0.25f, h * 0.28f, w * 0.6f,
                    0x44FF7A59, 0x00FF7A59, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(new RadialGradient(
                    w * 0.78f, h * 0.62f, w * 0.55f,
                    0x385AA9FF, 0x005AA9FF, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);

            // Subtle Shorts action button silhouettes at the right side.
            float bx = w - dp(dm.density, 20);
            paint.setColor(0x38FFFFFF);
            for (int i = 0; i < 4; i++) {
                float by = h * (0.48f + i * 0.11f);
                canvas.drawCircle(bx, by, dp(dm.density, 8.5f), paint);
            }

            // Subtle bottom-left title placeholder bars.
            paint.setColor(0x35FFFFFF);
            canvas.drawRoundRect(dp(dm.density, 12), h - dp(dm.density, 52),
                    w * 0.55f, h - dp(dm.density, 44), dp(dm.density, 4), dp(dm.density, 4), paint);
            paint.setColor(0x25FFFFFF);
            canvas.drawRoundRect(dp(dm.density, 12), h - dp(dm.density, 38),
                    w * 0.40f, h - dp(dm.density, 32), dp(dm.density, 3), dp(dm.density, 3), paint);

            // Compute seekbar position on full vertical range (0% bottom to 100% top).
            float top = topSafePx();
            float bottom = h - bottomSafePx();
            float pct = ShortsSeekbarSettings.yOffsetPercent / 100f;
            float barY = bottom - (bottom - top) * pct;

            if (draggingY) {
                canvas.drawLine(0, barY, w, barY, guide);
            }

            // Default YouTube seekbar scaled to the phone preview width.
            float side = Math.max(dp(dm.density, 6), dp(dm.density, ShortsSeekbarSettings.sideMarginDp * 0.45f));
            SeekbarRenderer.drawDefaultYouTube(canvas, dm, side, w - side, barY, fraction, draggingY);

            // Height readout pill at top of phone mockup.
            int approxDp = ShortsSeekbarSettings.currentOffsetDp(getContext());
            String label = str("morphe_shorts_seekbar_studio_preview_label",
                    ShortsSeekbarSettings.yOffsetPercent, approxDp);
            float pw = text.measureText(label) + dp(dm.density, 18);
            float ph = dp(dm.density, 20);
            pill.set((w - pw) * 0.5f, dp(dm.density, 8), (w + pw) * 0.5f, dp(dm.density, 8) + ph);
            paint.setColor(draggingY ? 0xCCFF0033 : 0x77000000);
            canvas.drawRoundRect(pill, ph * 0.5f, ph * 0.5f, paint);
            canvas.drawText(label, pill.centerX(), pill.centerY() + dp(dm.density, 4), text);

            postInvalidateOnAnimation();
        }
    }
}
