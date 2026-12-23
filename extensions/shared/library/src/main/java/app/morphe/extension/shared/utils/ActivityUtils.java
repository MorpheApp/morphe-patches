/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */


package app.morphe.extension.shared.utils;

import android.app.Activity;
import android.content.Context;

import androidx.annotation.Nullable;

public final class ActivityUtils {

    private ActivityUtils() {
    }

    /**
     * @return If the activity is not closing or closed. A dialog of a closed activity fails to show.
     */
    public static boolean isActive(@Nullable Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    /**
     * @return If a dialog can be shown with the context, which may not be an activity itself.
     */
    public static boolean canShowDialog(@Nullable Context context) {
        return context instanceof Activity activity ? isActive(activity) : context != null;
    }
}
