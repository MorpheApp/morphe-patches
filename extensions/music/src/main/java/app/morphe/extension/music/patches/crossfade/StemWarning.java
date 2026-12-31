/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

import app.morphe.extension.shared.ui.SinglePaintDrawable;
import app.morphe.extension.shared.Utils;

/** tells the user when stems turn off because the phone is too slow, or on again, and lets them check again */
public final class StemWarning {
    private static volatile boolean pending;
    private static volatile boolean pendingOn;
    private static volatile double load;
    private static boolean showing;

    private StemWarning() {
    }

    static void show(double measuredLoad) {
        show(measuredLoad, false);
    }

    static void showOn(double measuredLoad) {
        show(measuredLoad, true);
    }

    private static void show(double measuredLoad, boolean on) {
        load = measuredLoad;
        pendingOn = on;
        pending = true;
        Utils.runOnMainThread(StemWarning::tryShow);
    }

    public static void onActivityStart() {
        if (pending) Utils.runOnMainThread(StemWarning::tryShow);
    }

    public static String speed(double load) {
        double speed = Engine.stemSpeed(load);
        if (Double.isInfinite(speed)) return "∞";
        return String.format(Locale.US, speed < 10 ? "%.1f" : "%.0f", speed);
    }

    private static void tryShow() {
        if (!pending) return;
        // one at a time, a result while one shows isnt shown later
        if (showing) {
            pending = false;
            return;
        }
        Activity activity = Utils.getActivity();
        // stays pending till the app is in front again
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        pending = false;
        showing = true;
        try {
            boolean on = pendingOn;
            Dialog dialog = on ? buildOn(activity) : build(activity);
            dialog.setOnDismissListener(d -> showing = false);
            dialog.show();
            CrossfadeLog.info(on ? "stems on dialog shown" : "stem warning shown");
        } catch (Exception ex) {
            showing = false;
            CrossfadeLog.warn("stem warning failed", ex);
        }
    }

    static void toastOn(double measuredLoad) {
        Utils.runOnMainThread(() -> Utils.showToastShort(str("morphe_music_crossfade_stems_still_on", speed(measuredLoad))));
    }

    private static void runAgain() {
        CrossfadeLog.info("stem check run again by the user");
        Utils.showToastShort(str("morphe_music_crossfade_stems_slow_running"));
        Utils.runOnBackgroundThread(Engine::measureStemsAgain);
    }

    /** material 3 roles, dynamic colors on android 12 and up */
    private static final class Palette {
        final int surface, onSurface, onSurfaceVariant, primary, onPrimary, iconContainer, onIconContainer;

        Palette(Context c, boolean dark) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                surface = color(c, dark ? android.R.color.system_neutral1_800 : android.R.color.system_neutral1_10);
                onSurface = color(c, dark ? android.R.color.system_neutral1_100 : android.R.color.system_neutral1_900);
                onSurfaceVariant = color(c, dark ? android.R.color.system_neutral2_200 : android.R.color.system_neutral2_700);
                primary = color(c, dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600);
                onPrimary = color(c, dark ? android.R.color.system_accent1_800 : android.R.color.system_accent1_0);
                iconContainer = color(c, dark ? android.R.color.system_accent2_700 : android.R.color.system_accent2_100);
                onIconContainer = color(c, dark ? android.R.color.system_accent2_100 : android.R.color.system_accent2_900);
            } else {
                surface = dark ? 0xFF2B2930 : 0xFFF3EDF7;
                onSurface = dark ? 0xFFE6E0E9 : 0xFF1D1B20;
                onSurfaceVariant = dark ? 0xFFCAC4D0 : 0xFF49454F;
                primary = dark ? 0xFFD0BCFF : 0xFF6750A4;
                onPrimary = dark ? 0xFF381E72 : 0xFFFFFFFF;
                iconContainer = dark ? 0xFF4A4458 : 0xFFE8DEF8;
                onIconContainer = dark ? 0xFFE8DEF8 : 0xFF1D192B;
            }
        }

        private static int color(Context c, int id) {
            return c.getResources().getColor(id, c.getTheme());
        }
    }

    private static int dp(Context c, float dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, c.getResources().getDisplayMetrics()));
    }

    private static Typeface font(String family, int weight) {
        Typeface base = Typeface.create(family, Typeface.NORMAL);
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? Typeface.create(base, weight, false) : base;
    }

    private static GradientDrawable rounded(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    private static Dialog build(Activity activity) {
        return build(activity, false, str("morphe_music_crossfade_stems_slow_title"),
                str("morphe_music_crossfade_stems_slow_message"),
                str("morphe_music_crossfade_stems_slow_detail", speed(load)),
                str("morphe_music_crossfade_stems_slow_hint"),
                str("morphe_music_crossfade_stems_slow_retry"), str("morphe_music_crossfade_stems_slow_ok"));
    }

    private static Dialog buildOn(Activity activity) {
        return build(activity, true, str("morphe_music_crossfade_stems_on_title"),
                str("morphe_music_crossfade_stems_on_message"),
                str("morphe_music_crossfade_stems_slow_detail", speed(load)), null,
                null, str("morphe_music_crossfade_stems_on_ok"));
    }

    private static Dialog build(Activity activity, boolean good, CharSequence titleText, CharSequence messageText,
                                CharSequence detailText, @Nullable CharSequence hintText,
                                @Nullable CharSequence retryText, CharSequence okText) {
        boolean dark = Utils.isDarkModeEnabled();
        Palette p = new Palette(activity, dark);
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(rounded(p.surface, dp(activity, 28)));
        root.setClipToOutline(true);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(dp(activity, 24));
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        // weighted so this part gives way when nothing fits
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setPadding(dp(activity, 24), dp(activity, 24), dp(activity, 24), 0);
        scroll.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        FrameLayout iconBox = new FrameLayout(activity);
        iconBox.setBackground(rounded(p.iconContainer, dp(activity, 28)));
        View icon = new View(activity);
        icon.setBackground(good ? new CheckIcon(p.onIconContainer, dp(activity, 2.4f))
                : new GaugeIcon(p.onIconContainer, dp(activity, 2.2f)));
        iconBox.addView(icon, new FrameLayout.LayoutParams(dp(activity, 28), dp(activity, 28), Gravity.CENTER));
        content.addView(iconBox, new LinearLayout.LayoutParams(dp(activity, 56), dp(activity, 56)));

        text(content, titleText, 24, font("google-sans", 400), p.onSurface, 16);
        text(content, messageText, 14, font("google-sans-text", 400), p.onSurfaceVariant, 16)
                .setLineSpacing(dp(activity, 2), 1f);
        text(content, detailText, 12, font("google-sans-text", 500), p.onSurfaceVariant, 12).setAlpha(0.8f);
        if (hintText != null) {
            text(content, hintText, 11, font("google-sans-text", 400), p.onSurfaceVariant, 2).setAlpha(0.7f);
        }

        ActionRow actions = new ActionRow(activity, dp(activity, 8));
        actions.setPadding(dp(activity, 24), dp(activity, 24), dp(activity, 24), dp(activity, 20));
        root.addView(actions, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        if (retryText != null) {
            TextView retry = button(activity, p, retryText, false);
            retry.setOnClickListener(v -> {
                dialog.dismiss();
                runAgain();
            });
            actions.addView(retry);
        }
        TextView ok = button(activity, p, okText, true);
        ok.setOnClickListener(v -> dialog.dismiss());
        actions.addView(ok);

        dialog.setContentView(root);
        // only a button closes it, not a tap beside it
        dialog.setCanceledOnTouchOutside(false);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int screen = activity.getResources().getDisplayMetrics().widthPixels;
            int margin = screen < dp(activity, 360) ? dp(activity, 16) : dp(activity, 24);
            int width = Math.min(screen - 2 * margin, dp(activity, 400));
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.32f);
        }
        return dialog;
    }

    private static TextView text(LinearLayout to, CharSequence text, float sp, Typeface font, int color, float topMarginDp) {
        TextView t = new TextView(to.getContext());
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(font);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(to.getContext(), topMarginDp);
        to.addView(t, params);
        return t;
    }

    private static TextView button(Context c, Palette p, CharSequence text, boolean filled) {
        TextView b = new TextView(c);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(font("google-sans-text", 500));
        b.setTextColor(filled ? p.onPrimary : p.primary);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setMinHeight(dp(c, 48));
        b.setMinimumHeight(dp(c, 48));
        b.setPadding(dp(c, filled ? 24 : 16), dp(c, 6), dp(c, filled ? 24 : 16), dp(c, 6));
        b.setClickable(true);
        b.setFocusable(true);
        GradientDrawable shape = rounded(filled ? p.primary : Color.TRANSPARENT, dp(c, 28));
        GradientDrawable mask = rounded(Color.WHITE, dp(c, 28));
        int ripple = (filled ? p.onPrimary : p.primary) & 0x00FFFFFF | 0x29000000;
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), shape, mask));
        return b;
    }

    /** buttons side by side at the end, stacked full width when they dont fit */
    private static final class ActionRow extends LinearLayout {
        private final int gap;
        private Boolean stacked;

        ActionRow(Context context, int gap) {
            super(context);
            this.gap = gap;
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int available = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            int needed = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                child.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                needed += child.getMeasuredWidth() + (i > 0 ? gap : 0);
            }
            boolean stack = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED && needed > available;
            if (stacked == null || stacked != stack) arrange(stack);
            super.onMeasure(widthSpec, heightSpec);
        }

        private void arrange(boolean stack) {
            stacked = stack;
            setOrientation(stack ? VERTICAL : HORIZONTAL);
            setGravity(stack ? Gravity.CENTER_HORIZONTAL : Gravity.END | Gravity.CENTER_VERTICAL);
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                LayoutParams lp = new LayoutParams(stack ? LayoutParams.MATCH_PARENT : LayoutParams.WRAP_CONTENT,
                        LayoutParams.WRAP_CONTENT);
                if (stack) lp.topMargin = i > 0 ? gap : 0;
                else lp.leftMargin = i > 0 ? gap : 0;
                child.setLayoutParams(lp);
                if (child instanceof TextView) ((TextView) child).setSingleLine(!stack);
            }
        }
    }

    private abstract static class Icon extends SinglePaintDrawable {
        Icon(int color, float stroke) {
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }
    }

    private static final class CheckIcon extends Icon {
        CheckIcon(int color, float stroke) {
            super(color, stroke);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            float l = getBounds().left, t = getBounds().top, w = getBounds().width(), h = getBounds().height();
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(l + w * 0.18f, t + h * 0.52f);
            path.lineTo(l + w * 0.40f, t + h * 0.74f);
            path.lineTo(l + w * 0.82f, t + h * 0.30f);
            canvas.drawPath(path, paint);
        }
    }

    private static final class GaugeIcon extends Icon {
        GaugeIcon(int color, float stroke) {
            super(color, stroke);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            float w = getBounds().width(), h = getBounds().height();
            float s = paint.getStrokeWidth();
            float cx = getBounds().left + w / 2, cy = getBounds().top + h * 0.6f, r = Math.min(w, h) / 2 - s;
            canvas.drawArc(new RectF(cx - r, cy - r, cx + r, cy + r), 150, 240, false, paint);
            double a = Math.toRadians(205);
            canvas.drawLine(cx, cy, cx + (float) Math.cos(a) * r * 0.62f, cy + (float) Math.sin(a) * r * 0.62f, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy, s * 1.1f, paint);
            paint.setStyle(Paint.Style.STROKE);
        }
    }

}
