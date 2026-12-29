/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;
import app.morphe.extension.shared.ui.glass.GlassStyle;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassNavBar;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassSettings;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Draws the tab of a miniplayer that is hidden at a side of the screen as glass.
 */
@SuppressWarnings("unused")
public final class MiniplayerTabGlassPatch {

    private static final boolean GLASS = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            && GlassStyle.isShown(Settings.MINIPLAYER_TAB_GLASS);

    private static final int TAB_ID = ResourceUtils.getIdIdentifier("miniplayer_chevron_container");

    /**
     * Injection point.
     * <p>
     * Called when the layout that holds the player and the miniplayer is laid out, as when the miniplayer moves.
     * The tab is a child of it, inflated when the app first needs it.
     */
    public static void onWatchLayout(ViewGroup watchLayout) {
        try {
            if (!GLASS || TAB_ID == 0) return;

            for (int i = 0, count = watchLayout.getChildCount(); i < count; i++) {
                View tab = watchLayout.getChildAt(i);
                if (tab.getId() != TAB_ID) continue;

                if (tab.getBackground() instanceof GradientDrawable background) {
                    final float radius = background.getCornerRadius();
                    tab.setBackground(new GlassCapsuleDrawable(tab, new PageGlassHost(tab) {
                        private final int[] tabLocation = new int[2];

                        /**
                         * The tab is mostly beside the screen. The glass only goes on there as far as it is on the
                         * screen, so its center is at the edge of the screen. Otherwise the lens of the liquid glass
                         * shows what is beside the screen, which is black.
                         */
                        @Override
                        public void getCapsule(Rect bounds, RectF capsule) {
                            super.getCapsule(bounds, capsule);
                            tab.getLocationInWindow(tabLocation);
                            final int hiddenLeft = Math.max(0, -tabLocation[0]);
                            final int hiddenRight = Math.max(0,
                                    tabLocation[0] + tab.getWidth() - tab.getRootView().getWidth());
                            final int shown = Math.max(0, tab.getWidth() - hiddenLeft - hiddenRight);
                            capsule.left += Math.max(0, hiddenLeft - shown);
                            capsule.right -= Math.max(0, hiddenRight - shown);
                        }

                        @Override
                        public float getCornerRadius(RectF capsule) {
                            return Math.min(radius, capsule.height() / 2);
                        }

                        @Override
                        public boolean hasShadow() {
                            return false;
                        }

                        @Override
                        public boolean drawCapsule(GlassCapsuleDrawable drawable, Canvas canvas, RectF capsule) {
                            return LiquidGlassNavBar.draw(LiquidGlassSettings.MINIPLAYER_TAB, drawable, this, canvas, capsule);
                        }
                    }, 1));
                }
                return;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onWatchLayout failure", ex);
        }
    }
}
