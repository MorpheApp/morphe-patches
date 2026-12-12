/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.view.View;

import app.morphe.extension.shared.Utils;

/**
 * Layout direction of the host app, which places views by the language of the app.
 * The text of Morphe itself follows the Morphe language instead, see {@link LanguageDirection}.
 */
public final class ViewDirection {

    private ViewDirection() {
    }

    /**
     * @return If the view is laid out right to left. A view resolves its direction only once it
     *         is attached, so before that this is the direction the app lays its views out in.
     */
    // Lint does not match the layout direction against the platform constant it is compared with.
    @SuppressLint("WrongConstant")
    public static boolean isRightToLeft(View view) {
        if (view.isLayoutDirectionResolved()) {
            return view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        }
        return isRightToLeft(view.getContext());
    }

    /**
     * @return If the app lays its views out right to left, which it does for a right to left
     *         language only if it declares right to left support, as a view resolves it.
     */
    public static boolean isRightToLeft(Context context) {
        return (context.getApplicationInfo().flags & ApplicationInfo.FLAG_SUPPORTS_RTL) != 0
                && context.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
    }

    /**
     * @return If the app lays its views out right to left, for code with no view at hand.
     */
    public static boolean isRightToLeft() {
        return isRightToLeft(Utils.getContext());
    }
}
