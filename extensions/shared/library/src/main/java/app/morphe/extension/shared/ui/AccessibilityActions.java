/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.view.accessibility.AccessibilityNodeInfo;

/**
 * Actions that a view offers to screen readers in addition to the actions of Android.
 */
public final class AccessibilityActions {
    /**
     * The first id that can be used for an own action. Ids without a bit in the highest byte are
     * reserved for the actions of Android, and Android 10 throws an exception if one is used here.
     */
    public static final int FIRST_ID = 0x10000000;

    private AccessibilityActions() {
    }

    /**
     * @param id    {@link #FIRST_ID} or higher.
     * @param label What the screen reader calls the action.
     */
    public static void add(AccessibilityNodeInfo info, int id, String label) {
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(id, label));
    }
}
