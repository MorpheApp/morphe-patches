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
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ColorMix;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewTree;

final class CaptionEditorViews {
    private CaptionEditorViews() {}

    static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    static int tone(float amount) {
        return ColorMix.mix(ThemeUtils.getAppBackgroundColor(), ThemeUtils.getAppForegroundColor(), amount);
    }

    static GradientDrawable surface(int color, int radius, int border) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(Dim.dp(radius));
        if (border != Color.TRANSPARENT) drawable.setStroke(Dim.dp1, border);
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
        view.setMinHeight(Dim.dp48);
        view.setPaddingRelative(Dim.dp8, Dim.dp4, Dim.dp8, Dim.dp4);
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
                surface(fill, 8, border), null));
        view.setSelected(selected);
    }

    static LinearLayout segments(Context context) {
        return new LinearLayout(context);
    }

    static void segment(LinearLayout row, CharSequence title, boolean selected, Runnable click) {
        if (row.getChildCount() == 0) {
            row.setBackground(surface(tone(.07f), 10, Color.TRANSPARENT));
            int inset = Dim.dp4;
            row.setPadding(inset, 0, inset, 0);
            row.setGravity(Gravity.CENTER_VERTICAL);
        }
        TextView item = action(row.getContext(), title, selected, click);
        item.setTextSize(13);
        final boolean scrollable = row.getParent() instanceof HorizontalScrollView;
        final int inset = scrollable ? Dim.dp8 : Dim.dp2;
        item.setPaddingRelative(inset, Dim.dp(5), inset, Dim.dp(5));
        item.setMinHeight(Dim.dp48);
        // A tab can change in place without replacing the focused view.
        var normal = item.getBackground();
        item.setBackground(null);
        var background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_selected}, new android.graphics.drawable.InsetDrawable(
                surface(tone(.19f), 8, tone(.30f)), 0, Dim.dp(3), 0, Dim.dp(3)));
        background.addState(android.util.StateSet.WILD_CARD, normal);
        item.setBackground(background);
        item.setMinWidth(Dim.dp48);
        final int width = scrollable ? LinearLayout.LayoutParams.WRAP_CONTENT : 0;
        row.addView(item, new LinearLayout.LayoutParams(width, -1, 1));
        if (scrollable && selected) {
            item.post(() -> item.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, item.getWidth(), item.getHeight()), true));
        }
    }

    static View divider(LinearLayout column) {
        View rule = new View(column.getContext());
        rule.setBackgroundColor(tone(.15f));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, Dim.dp1);
        params.topMargin = Dim.dp8;
        params.bottomMargin = Dim.dp8;
        column.addView(rule, params);
        return rule;
    }

    record Focus(Object accessibilityTag, Object keyboardTag) {}

    static Focus rememberFocus(View root) {
        View focused = ViewTree.find(root, View::isAccessibilityFocused);
        View keyboard = root.findFocus();
        return new Focus(focused == null ? null : focused.getTag(), keyboard == null ? null : keyboard.getTag());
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
}
