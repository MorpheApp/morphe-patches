/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.view.View;
import android.view.ViewGroup;
import android.widget.Space;

/**
 * Buttons that patches add to the top bar of the player, next to the collapse button.
 */
public final class PlayerTopBar {

    private PlayerTopBar() {
    }

    /**
     * Shows or hides a button. The app has a spacer as wide as a button there, which only keeps the
     * audio and video switch centered. A shown button takes its place, so the switch keeps its width.
     *
     * @param button Button that is attached to the top bar.
     */
    public static void setButtonShown(View button, boolean isShown) {
        button.setVisibility(isShown ? View.VISIBLE : View.GONE);
        if (!isShown) return;

        ViewGroup topBar = (ViewGroup) button.getParent();
        for (int i = 0, count = topBar.getChildCount(); i < count; i++) {
            if (topBar.getChildAt(i) instanceof Space spacer) {
                spacer.setVisibility(View.GONE);
                return;
            }
        }
    }
}
