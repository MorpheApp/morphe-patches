/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.ghostplay;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * The cards, rows and icons the Ghost mode dialogs are made of.
 */
final class GhostViews {

    private static final int ICON_SIZE_DP = 22;

    private GhostViews() {
    }

    /**
     * @return Row with its views in the middle of its height.
     */
    static LinearLayout createRow(Context context) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    static LinearLayout createColumn(Context context) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    /**
     * Shows the row or column as a card that is as wide as its parent.
     *
     * @return The same view.
     */
    static LinearLayout toCard(LinearLayout view, int topMargin, int bottomMargin) {
        CustomDialog.styleCard(view);
        setFullWidth(view, topMargin, bottomMargin);
        return view;
    }

    static void setFullWidth(View view, int topMargin, int bottomMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = topMargin;
        params.bottomMargin = bottomMargin;
        view.setLayoutParams(params);
    }

    /**
     * The view gets the width of its row that the other views do not use.
     */
    static void setRemainingWidth(View view, int leftMargin, int rightMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.leftMargin = leftMargin;
        params.rightMargin = rightMargin;
        view.setLayoutParams(params);
    }

    /**
     * @return Texts below each other, with the width of the row that the other views do not use.
     */
    static LinearLayout createTexts(Context context, int leftMargin, int rightMargin, View... texts) {
        LinearLayout column = createColumn(context);
        setRemainingWidth(column, leftMargin, rightMargin);
        for (View text : texts) {
            column.addView(text);
        }
        return column;
    }

    /**
     * @return Icon in the color of the dialog text, without a drawable.
     */
    static ImageView createIcon(Context context) {
        ImageView icon = new ImageView(context);
        icon.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(ICON_SIZE_DP), Dim.dp(ICON_SIZE_DP)));
        icon.setColorFilter(ThemeUtils.getDialogTextColor());
        return icon;
    }

    static ImageView createIcon(Context context, String drawableName) {
        ImageView icon = createIcon(context);
        setDrawable(icon, drawableName);
        return icon;
    }

    static void setDrawable(ImageView view, String name) {
        final int id = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, name);
        if (id != 0) {
            view.setImageResource(id);
        }
    }
}
