/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Colors and views of the dark purple design of Ask Music.
 */
final class AskMusicStyle {

    static final int BACKGROUND = 0xFF0B0A10;
    static final int CARD = 0xFF161221;
    static final int CARD_BORDER = 0xFF4C1D95;
    static final int ROW = 0xFF1E182D;
    static final int ROW_BORDER = 0xFF34284D;
    static final int INPUT = 0xFF0E0B14;
    static final int THUMBNAIL = 0xFF271F3A;
    static final int PURPLE = 0xFF9333EA;
    static final int PURPLE_DARK = 0xFF6D28D9;
    static final int VIOLET = 0xFF7C3AED;
    static final int PINK = 0xFFEC4899;
    static final int PINK_LIGHT = 0xFFF472B6;
    static final int TEXT = 0xFFFFFFFF;
    static final int TEXT_SOFT = 0xFFF5F3FF;
    static final int TEXT_LAVENDER = 0xFFC4B5FD;
    static final int TEXT_LILAC = 0xFFD8B4FE;
    static final int TEXT_MUTED = 0xFFA193B8;
    static final int TEXT_HINT = 0xFF8B7AA8;
    static final int TEXT_DANGER = 0xFFFCA5A5;

    private static final int BUTTON_HEIGHT_DP = 40;

    private AskMusicStyle() {
    }

    static GradientDrawable rounded(int color, float radiusDp, @Nullable Integer strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(Dim.dp(radiusDp));
        if (strokeColor != null) drawable.setStroke(Dim.dp1, strokeColor);
        return drawable;
    }

    /**
     * @return The purple to pink gradient of the main buttons.
     */
    static GradientDrawable gradient(float radiusDp) {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{PURPLE, PINK});
        drawable.setCornerRadius(Dim.dp(radiusDp));
        return drawable;
    }

    static TextView text(Context context, CharSequence text, int color, float sizeSp, boolean bold) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(sizeSp);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    static TextView singleLine(TextView view, int maxLines) {
        view.setMaxLines(maxLines);
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }

    /**
     * @return A small rounded label button, such as of the drawer.
     */
    static TextView chip(Context context, String text) {
        TextView chip = text(context, text, TEXT_SOFT, 12, false);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(Dim.dp10, Dim.dp8, Dim.dp10, Dim.dp8);
        chip.setBackground(rounded(0xFF1E1830, 12, CARD_BORDER));
        return chip;
    }

    static Button gradientButton(Context context, String text, Runnable onClick) {
        Button button = button(context, text, onClick);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setBackground(gradient(18));
        return button;
    }

    static Button secondaryButton(Context context, String text, Runnable onClick) {
        Button button = button(context, text, onClick);
        button.setBackground(rounded(0xFF261D38, 18, PURPLE_DARK));
        return button;
    }

    private static Button button(Context context, String text, Runnable onClick) {
        Button button = new Button(context);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(12);
        button.setTextColor(TEXT);
        button.setOnClickListener(v -> {
            haptic(v);
            onClick.run();
        });
        return button;
    }

    static ImageView icon(Context context, String drawable, int tint, String description) {
        ImageView icon = new ImageView(context);
        icon.setImageResource(ResourceUtils.getDrawableIdentifier(drawable));
        icon.setImageTintList(ColorStateList.valueOf(tint));
        icon.setContentDescription(description);
        icon.setPadding(Dim.dp6, Dim.dp6, Dim.dp6, Dim.dp6);
        return icon;
    }

    static EditText input(Context context, String hint, float sizeSp) {
        EditText input = new EditText(context);
        input.setHint(hint);
        input.setHintTextColor(TEXT_HINT);
        input.setTextColor(TEXT);
        input.setTextSize(sizeSp);
        input.setPadding(Dim.dp12, Dim.dp10, Dim.dp12, Dim.dp10);
        input.setBackground(rounded(INPUT, 10, CARD_BORDER));
        return input;
    }

    /**
     * @return A rounded card with a border, as the chat shows the replies in.
     */
    static LinearLayout card(Context context) {
        LinearLayout card = vertical(context);
        card.setBackground(rounded(CARD, 18, CARD_BORDER));
        card.setPadding(Dim.dp(14), Dim.dp(14), Dim.dp(14), Dim.dp(14));
        return card;
    }

    static LinearLayout vertical(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    static LinearLayout horizontal(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    static LinearLayout.LayoutParams matchWidth(int topMarginDp, int bottomMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Dim.dp(topMarginDp);
        params.bottomMargin = Dim.dp(bottomMarginDp);
        return params;
    }

    static LinearLayout.LayoutParams weight(float weight, int leftMarginDp, int rightMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        params.leftMargin = Dim.dp(leftMarginDp);
        params.rightMargin = Dim.dp(rightMarginDp);
        return params;
    }

    /**
     * @return Layout of a button of a row of buttons.
     */
    static LinearLayout.LayoutParams buttonWeight(float weight, int leftMarginDp, int rightMarginDp) {
        LinearLayout.LayoutParams params = weight(weight, leftMarginDp, rightMarginDp);
        params.height = Dim.dp(BUTTON_HEIGHT_DP);
        return params;
    }

    static void haptic(View view) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
    }
}
