package app.morphe.extension.youtube.patches.liquidglass;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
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
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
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
 * Interactive Studio for choosing a custom image/PNG photo that fills the red liked heart
 * ONLY on YouTube Shorts. Tap the heart in the live preview to toggle unliked vs liked!
 */
@SuppressWarnings({"unused", "deprecation"})
public final class ShortsLikePhotoStudio {

    private ShortsLikePhotoStudio() {
    }

    public static void show(Activity activity, Runnable onDismissCallback) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        ShortsLikePhotoSettings.ensureLoaded(activity);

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
        heading.setText("Shorts liked heart");
        heading.setTextColor(titleColor);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView hint = new TextView(activity);
        hint.setText("Tap heart to test");
        hint.setTextColor(subColor);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        header.addView(hint);
        root.addView(header);

        // Live preview card
        FrameLayout previewWrap = new FrameLayout(activity);
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(dp(density, 168)));
        previewLp.topMargin = Math.round(dp(density, 10));
        previewWrap.setClipToOutline(true);
        GradientDrawable previewBg = new GradientDrawable();
        previewBg.setCornerRadius(dp(density, 22));
        previewBg.setColor(0xFF101319);
        previewWrap.setBackground(previewBg);

        HeartPreviewView preview = new HeartPreviewView(activity);
        previewWrap.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(previewWrap, previewLp);

        // Pick / Remove photo row
        LinearLayout photoBtns = new LinearLayout(activity);
        photoBtns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pbLp.topMargin = Math.round(dp(density, 12));

        TextView pickBtn = new TextView(activity);
        pickBtn.setText(ShortsLikePhotoSettings.hasPhoto(activity) ? "Change photo / PNG" : "Pick photo / PNG");
        pickBtn.setGravity(Gravity.CENTER);
        pickBtn.setTextColor(onAccent);
        pickBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        pickBtn.setTypeface(Typeface.DEFAULT_BOLD);
        int bp = Math.round(dp(density, 11));
        pickBtn.setPadding(0, bp, 0, bp);
        pickBtn.setBackground(MorpheSettingsHelper.makeRoundedRect(
                accent, dp(density, MorpheSettingsHelper.PILL_CORNER_DP), 0, 0
        ));
        photoBtns.addView(pickBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.5f));

        TextView clearBtn = new TextView(activity);
        clearBtn.setText("Remove");
        clearBtn.setGravity(Gravity.CENTER);
        clearBtn.setTextColor(theme.secondaryText);
        clearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        clearBtn.setTypeface(Typeface.DEFAULT_BOLD);
        clearBtn.setPadding(0, bp, 0, bp);
        clearBtn.setBackground(MorpheSettingsHelper.makeRoundedRect(
                theme.secondaryBg, dp(density, MorpheSettingsHelper.PILL_CORNER_DP), 0, 0
        ));
        clearBtn.setVisibility(ShortsLikePhotoSettings.hasPhoto(activity) ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f);
        clp.leftMargin = Math.round(dp(density, 8));
        photoBtns.addView(clearBtn, clp);
        root.addView(photoBtns, pbLp);

        // Scrollable controls
        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout controls = new LinearLayout(activity);
        controls.setOrientation(LinearLayout.VERTICAL);

        // Fill mode chips
        TextView modeLbl = makeSectionLabel(activity, density, "FILL SHAPE", subColor);
        controls.addView(modeLbl);
        LinearLayout chipRow = new LinearLayout(activity);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView chipHeart = makeChip(activity, density, "Heart fill");
        TextView chipOrig = makeChip(activity, density, "Original PNG");
        Runnable syncChips = () -> {
            styleChip(chipHeart, density, ShortsLikePhotoSettings.heartMask, theme);
            styleChip(chipOrig, density, !ShortsLikePhotoSettings.heartMask, theme);
        };
        chipHeart.setOnClickListener(v -> {
            ShortsLikePhotoSettings.heartMask = true;
            ShortsLikePhotoSettings.saveAll();
            ShortsLikePhotoSettings.invalidateRenderCache();
            syncChips.run();
            preview.invalidate();
        });
        chipOrig.setOnClickListener(v -> {
            ShortsLikePhotoSettings.heartMask = false;
            ShortsLikePhotoSettings.saveAll();
            ShortsLikePhotoSettings.invalidateRenderCache();
            syncChips.run();
            preview.invalidate();
        });
        syncChips.run();
        chipRow.addView(chipHeart);
        LinearLayout.LayoutParams c2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        c2Lp.leftMargin = Math.round(dp(density, 8));
        chipRow.addView(chipOrig, c2Lp);
        controls.addView(chipRow);

        // Options card
        controls.addView(makeSectionLabel(activity, density, "OPTIONS", subColor));
        LinearLayout card = makeCard(activity, density, cardBg, strokeColor);

        Switch enabledSw = addSwitchRow(activity, density, card,
                "Show on Shorts", "Replaces the liked heart only on Shorts",
                ShortsLikePhotoSettings.enabled, titleColor, subColor, accent, true,
                checked -> {
                    ShortsLikePhotoSettings.enabled = checked;
                    ShortsLikePhotoSettings.saveAll();
                    ShortsCustomLikePatch.invalidateAll();
                    preview.invalidate();
                });

        addSwitchRow(activity, density, card,
                "Fill big heart too", "Also fills the big heart when you double-tap a Short",
                ShortsLikePhotoSettings.bigHeartEnabled, titleColor, subColor, accent, true,
                checked -> {
                    ShortsLikePhotoSettings.bigHeartEnabled = checked;
                    ShortsLikePhotoSettings.saveAll();
                    ShortsCustomLikePatch.invalidateAll();
                });

        // Size slider
        LinearLayout sizeBlock = new LinearLayout(activity);
        sizeBlock.setOrientation(LinearLayout.VERTICAL);
        int ph = Math.round(dp(density, 14));
        int pv = Math.round(dp(density, 10));
        sizeBlock.setPadding(ph, pv, ph, pv);
        LinearLayout top = new LinearLayout(activity);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView st = new TextView(activity);
        st.setText("Photo size");
        st.setTextColor(titleColor);
        st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        st.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(st, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView sval = new TextView(activity);
        sval.setText(ShortsLikePhotoSettings.sizePercent + "%");
        sval.setTextColor(accent);
        sval.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sval.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(sval);
        sizeBlock.addView(top);
        TextView sd = new TextView(activity);
        sd.setText("Bigger covers the red edges completely");
        sd.setTextColor(subColor);
        sd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sizeBlock.addView(sd);
        SeekBar sb = new SeekBar(activity);
        sb.setMax(145 - 80);
        sb.setProgress(ShortsLikePhotoSettings.sizePercent - 80);
        sb.setProgressTintList(ColorStateList.valueOf(accent));
        sb.setThumbTintList(ColorStateList.valueOf(accent));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int v = 80 + progress;
                sval.setText(v + "%");
                if (fromUser) {
                    ShortsLikePhotoSettings.sizePercent = v;
                    ShortsCustomLikePatch.invalidateAll();
                    preview.invalidate();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                ShortsLikePhotoSettings.saveAll();
            }
        });
        sizeBlock.addView(sb);
        card.addView(sizeBlock);
        card.addView(makeDivider(activity, density, titleColor));

        addSwitchRow(activity, density, card,
                "Thin white rim", "Adds a subtle outline around Heart fill photos",
                ShortsLikePhotoSettings.borderEnabled, titleColor, subColor, accent, false,
                checked -> {
                    ShortsLikePhotoSettings.borderEnabled = checked;
                    ShortsLikePhotoSettings.saveAll();
                    ShortsLikePhotoSettings.invalidateRenderCache();
                    preview.invalidate();
                });

        controls.addView(card);
        scroll.addView(controls);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = Math.round(dp(density, 4));
        root.addView(scroll, scrollLp);

        pickBtn.setOnClickListener(v -> ShortsLikePhotoSettings.launchPicker(activity, () -> {
            pickBtn.setText("Change photo / PNG");
            clearBtn.setVisibility(View.VISIBLE);
            enabledSw.setChecked(true);
            preview.liked = true;
            preview.invalidate();
        }));
        clearBtn.setOnClickListener(v -> {
            ShortsLikePhotoSettings.clearPhoto(activity);
            pickBtn.setText("Pick photo / PNG");
            clearBtn.setVisibility(View.GONE);
            preview.invalidate();
        });

        // Done button
        TextView doneBtn = new TextView(activity);
        doneBtn.setText("Done");
        doneBtn.setGravity(Gravity.CENTER);
        doneBtn.setTextColor(onAccent);
        doneBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        doneBtn.setTypeface(Typeface.DEFAULT_BOLD);
        int dpPad = Math.round(dp(density, 11));
        doneBtn.setPadding(0, dpPad, 0, dpPad);
        doneBtn.setBackground(MorpheSettingsHelper.makeRoundedRect(
                accent, dp(density, MorpheSettingsHelper.PILL_CORNER_DP), 0, 0
        ));
        doneBtn.setOnClickListener(v -> {
            ShortsLikePhotoSettings.saveAll();
            ShortsCustomLikePatch.invalidateAll();
            dialog.dismiss();
        });
        LinearLayout.LayoutParams doneLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        doneLp.topMargin = Math.round(dp(density, 10));
        root.addView(doneBtn, doneLp);

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            ShortsLikePhotoSettings.saveAll();
            ShortsCustomLikePatch.invalidateAll();
            if (onDismissCallback != null) onDismissCallback.run();
        });

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = Math.round(Math.min(dm.widthPixels, dm.heightPixels) * MorpheSettingsHelper.DIALOG_WIDTH_FRACTION);
            window.setLayout(width, Math.round(dm.heightPixels * 0.80f));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.55f);
        }
        dialog.show();
    }

    private interface BoolSetter {
        void set(boolean value);
    }

    private static Switch addSwitchRow(
            Context ctx, float density, LinearLayout parent,
            String title, String desc, boolean initial,
            int titleColor, int subColor, int accent,
            boolean dividerBelow, BoolSetter setter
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
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t);
        TextView d = new TextView(ctx);
        d.setText(desc);
        d.setTextColor(subColor);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        texts.addView(d);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(ctx);
        sw.setChecked(initial);
        MorpheSettingsHelper.applySwitchTheme(sw, MorpheSettingsHelper.resolveTheme(ctx));
        sw.setOnCheckedChangeListener((b, c) -> setter.set(c));
        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        row.addView(sw);
        parent.addView(row);
        if (dividerBelow) parent.addView(makeDivider(ctx, density, titleColor));
        return sw;
    }

    private static TextView makeChip(Context ctx, float density, String label) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(Math.round(dp(density, 16)), Math.round(dp(density, 8)),
                Math.round(dp(density, 16)), Math.round(dp(density, 8)));
        return tv;
    }

    private static void styleChip(TextView tv, float density, boolean active, MorpheSettingsHelper.ThemeColors theme) {
        if (active) {
            tv.setBackground(MorpheSettingsHelper.makeRoundedRect(
                    theme.accent, dp(density, MorpheSettingsHelper.PILL_CORNER_DP), 0, 0
            ));
            tv.setTextColor(theme.onAccent);
        } else {
            tv.setBackground(MorpheSettingsHelper.makeRoundedRect(
                    theme.secondaryBg, dp(density, MorpheSettingsHelper.PILL_CORNER_DP),
                    Math.max(1, Math.round(density * 0.7f)), theme.strokeColor
            ));
            tv.setTextColor(theme.secondaryText);
        }
    }

    private static TextView makeSectionLabel(Context ctx, float density, String text, int color) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setLetterSpacing(0.06f);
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

    private static float dp(float density, float v) {
        return v * density;
    }

    /** Interactive preview showing unliked vs liked Shorts heart filled with the chosen photo. */
    private static final class HeartPreviewView extends View {
        boolean liked = true;
        private final DisplayMetrics dm;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF dst = new RectF();

        HeartPreviewView(Context context) {
            super(context);
            this.dm = context.getResources().getDisplayMetrics();
            text.setColor(0xDDFFFFFF);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setTextSize(dp(dm.density, 12));
            setOnClickListener(v -> {
                liked = !liked;
                invalidate();
            });
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            paint.setShader(new LinearGradient(
                    0, 0, w, h,
                    new int[]{0xFF1F2430, 0xFF3E2235, 0xFF1C2B3D},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP
            ));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);

            float heartBox = dp(dm.density, 74f);
            float cx = w * 0.5f;
            float cy = h * 0.44f;

            // Default outline heart when unliked, or custom photo / default red heart when liked.
            if (!liked) {
                Path p = ShortsLikePhotoSettings.createHeartPath(heartBox, heartBox * 0.04f);
                canvas.save();
                canvas.translate(cx - heartBox * 0.5f, cy - heartBox * 0.5f);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(dm.density, 3.2f));
                paint.setColor(Color.WHITE);
                canvas.drawPath(p, paint);
                canvas.restore();
                paint.setStyle(Paint.Style.FILL);
                canvas.drawText("Unliked • Tap to like", cx, h - dp(dm.density, 20), text);
                return;
            }

            Bitmap bm = ShortsLikePhotoSettings.getRenderBitmap(getContext());
            if (bm != null && ShortsLikePhotoSettings.enabled) {
                float scaled = heartBox * (ShortsLikePhotoSettings.sizePercent / 112f);
                dst.set(cx - scaled * 0.5f, cy - scaled * 0.5f,
                        cx + scaled * 0.5f, cy + scaled * 0.5f);
                canvas.drawBitmap(bm, null, dst, paint);
                canvas.drawText("Liked (custom) • Tap to unlike", cx, h - dp(dm.density, 20), text);
            } else {
                Path p = ShortsLikePhotoSettings.createHeartPath(heartBox, heartBox * 0.04f);
                canvas.save();
                canvas.translate(cx - heartBox * 0.5f, cy - heartBox * 0.5f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xFFFF0033);
                canvas.drawPath(p, paint);
                canvas.restore();
                String msg = bm == null
                        ? "Liked (default) • Pick a photo below"
                        : "Liked (default) • Turned off";
                canvas.drawText(msg, cx, h - dp(dm.density, 20), text);
            }
        }
    }
}
