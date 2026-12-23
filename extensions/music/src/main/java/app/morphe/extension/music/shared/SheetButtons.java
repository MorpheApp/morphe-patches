/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;

import androidx.annotation.ColorInt;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Buttons at the bottom of a sheet.
 */
public final class SheetButtons {
    private static final int RIPPLE_ALPHA = 0x29;

    private SheetButtons() {
    }

    /**
     * @return A button with the shape of a pill, if it is as high as the buttons of {@link #addRow}.
     */
    public static Button create(Context context, String label, @ColorInt int textColor,
                                @ColorInt int background, Runnable action) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(textColor);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPaddingRelative(Dim.dp8, 0, Dim.dp8, 0);
        button.setStateListAnimator(null);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(Dim.dp(24));
        shape.setColor(background);
        ColorStateList ripple = ColorStateList.valueOf(Utils.withAlpha(textColor, RIPPLE_ALPHA));
        button.setBackground(new RippleDrawable(ripple, shape, null));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    /**
     * Adds a row of buttons that share its width.
     */
    public static void addRow(LinearLayout sheet, int topMargin, Button... buttons) {
        LinearLayout row = new LinearLayout(sheet.getContext());
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        for (int i = 0; i < buttons.length; i++) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, Dim.dp(48), 1);
            if (i < buttons.length - 1) {
                params.setMarginEnd(Dim.dp8);
            }
            row.addView(buttons[i], params);
        }

        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = topMargin;
        sheet.addView(row, rowParams);
    }
}
