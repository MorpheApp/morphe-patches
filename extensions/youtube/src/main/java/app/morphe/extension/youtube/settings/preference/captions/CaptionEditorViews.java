/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import app.morphe.extension.shared.theme.ThemeUtils;

final class CaptionEditorViews {
    enum Icon { CHEVRON, RESET, GRIP, REMOVE, ADD, CHECK }

    private CaptionEditorViews() {}

    static int dp(Context context, int value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }

    static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    static int tone(float amount) {
        int base = ThemeUtils.getAppBackgroundColor();
        int ink = ThemeUtils.getAppForegroundColor();
        return Color.rgb(mix(Color.red(base), Color.red(ink), amount),
                mix(Color.green(base), Color.green(ink), amount),
                mix(Color.blue(base), Color.blue(ink), amount));
    }

    private static int mix(int from, int to, float amount) {
        return Math.round(from + (to - from) * amount);
    }

    static GradientDrawable surface(Context context, int color, int radius, int border) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radius));
        if (border != Color.TRANSPARENT) drawable.setStroke(dp(context, 1), border);
        return drawable;
    }

    static void medium(TextView text) {
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    static TextView label(Context context, CharSequence title) {
        TextView text = new TextView(context);
        text.setTextColor(ThemeUtils.getAppForegroundColor());
        text.setTextSize(16);
        text.setText(title);
        return text;
    }

    static TextView secondaryLabel(Context context, CharSequence title) {
        TextView text = label(context, title);
        text.setTextSize(13);
        text.setTextColor(tone(.69f));
        return text;
    }

    static TextView action(Context context, CharSequence title, boolean selected, Runnable click) {
        TextView view = label(context, title);
        medium(view);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(context, 48));
        view.setPaddingRelative(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4));
        int background = ThemeUtils.getThemeResourceId(context, android.R.attr.selectableItemBackground);
        if (background != 0) view.setBackgroundResource(background);
        view.setFocusable(true);
        view.setSelected(selected);
        view.setTag("action:" + title);
        view.setOnClickListener(ignored -> click.run());
        return view;
    }

    static void tile(View view, boolean selected) {
        int fill = tone(selected ? .14f : .035f);
        int border = tone(selected ? .65f : .15f);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(tone(.20f)),
                surface(view.getContext(), fill, 8, border), null));
        view.setSelected(selected);
    }

    static LinearLayout segments(Context context) {
        return new LinearLayout(context);
    }

    static void segment(LinearLayout row, CharSequence title, boolean selected, Runnable click) {
        if (row.getChildCount() == 0) {
            row.setBackground(surface(row.getContext(), tone(.07f), 10, Color.TRANSPARENT));
            int inset = dp(row.getContext(), 4);
            row.setPadding(inset, 0, inset, 0);
            row.setGravity(Gravity.CENTER_VERTICAL);
        }
        TextView item = action(row.getContext(), title, selected, click);
        item.setTextSize(13);
        item.setPaddingRelative(dp(row.getContext(), 2), dp(row.getContext(), 5),
                dp(row.getContext(), 2), dp(row.getContext(), 5));
        item.setMinHeight(dp(row.getContext(), 48));
        if (selected) item.setBackground(new android.graphics.drawable.InsetDrawable(
                surface(row.getContext(), tone(.19f), 8, tone(.30f)), 0, dp(row.getContext(), 3),
                0, dp(row.getContext(), 3)));
        row.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
    }

    static void divider(LinearLayout column) {
        View rule = new View(column.getContext());
        rule.setBackgroundColor(tone(.15f));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(column.getContext(), 1));
        params.topMargin = dp(column.getContext(), 8);
        params.bottomMargin = dp(column.getContext(), 8);
        column.addView(rule, params);
    }

    static Switch toggle(Context context, CharSequence title, boolean checked) {
        Switch view = new Switch(context);
        view.setText(title);
        view.setTextSize(16);
        view.setTextColor(ThemeUtils.getAppForegroundColor());
        view.setMinHeight(dp(context, 48));
        view.setChecked(checked);
        return view;
    }

    record Focus(Object accessibilityTag, Object keyboardTag) {}

    static Focus rememberFocus(View root) {
        View keyboard = root.findFocus();
        return new Focus(accessibilityTag(root), keyboard == null ? null : keyboard.getTag());
    }

    private static Object accessibilityTag(View view) {
        if (view.isAccessibilityFocused()) return view.getTag();
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                Object tag = accessibilityTag(group.getChildAt(i));
                if (tag != null) return tag;
            }
        }
        return null;
    }

    // The accessibility focus is put back where the user had it before the views were built again.
    @SuppressLint("AccessibilityFocus")
    static void restoreScrollAndFocus(ScrollView scroll, View root, int y, Focus focus) {
        scroll.post(() -> {
            if (focus.keyboardTag() != null) {
                View keyboard = root.findViewWithTag(focus.keyboardTag());
                if (keyboard != null && !keyboard.hasFocus()) keyboard.requestFocus();
            }
            if (focus.accessibilityTag() != null) {
                View accessible = root.findViewWithTag(focus.accessibilityTag());
                if (accessible != null && !accessible.isAccessibilityFocused()) {
                    accessible.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
                }
            }
            scroll.scrollTo(0, y);
        });
    }

    static Drawable icon(Context context, Icon glyph, int color, int size) {
        var drawable = new Glyph(glyph, color, dp(context, size));
        drawable.setBounds(0, 0, drawable.size, drawable.size);
        return drawable;
    }

    private static final class Glyph extends Drawable {
        private final Icon icon;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int size;

        Glyph(Icon icon, int color, int size) {
            this.icon = icon;
            this.size = size;
            paint.setColor(color);
            paint.setStrokeWidth(1.8f);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override public void draw(Canvas canvas) {
            int saved = canvas.save();
            canvas.translate(getBounds().left, getBounds().top);
            canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
            paint.setStyle(Paint.Style.STROKE);
            switch (icon) {
                case CHEVRON -> {
                    if (getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) {
                        canvas.translate(24, 0);
                        canvas.scale(-1, 1);
                    }
                    line(canvas, 9, 6, 15, 12);
                    line(canvas, 15, 12, 9, 18);
                }
                case RESET -> {
                    canvas.drawArc(5, 5, 19, 19, -140, 298, false, paint);
                    line(canvas, 4, 5, 4, 10);
                    line(canvas, 4, 10, 9, 10);
                }
                case REMOVE -> {
                    line(canvas, 7, 7, 17, 17);
                    line(canvas, 17, 7, 7, 17);
                }
                case ADD -> {
                    line(canvas, 6, 12, 18, 12);
                    line(canvas, 12, 6, 12, 18);
                }
                case CHECK -> {
                    line(canvas, 6, 12, 10, 16);
                    line(canvas, 10, 16, 18, 8);
                }
                case GRIP -> {
                    paint.setStyle(Paint.Style.FILL);
                    for (int x = 9; x <= 15; x += 6) for (int y = 6; y <= 18; y += 6) {
                        canvas.drawCircle(x, y, 1.6f, paint);
                    }
                }
            }
            canvas.restoreToCount(saved);
        }

        private void line(Canvas canvas, float x, float y, float endX, float endY) {
            canvas.drawLine(x, y, endX, endY, paint);
        }

        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
