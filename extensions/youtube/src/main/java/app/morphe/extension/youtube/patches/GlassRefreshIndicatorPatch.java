/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Canvas;
import android.graphics.RectF;
import android.os.Build;
import android.view.View;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;
import app.morphe.extension.shared.ui.glass.GlassStyle;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassNavBar;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassSettings;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Draws the circle that is shown when a feed is pulled down to refresh it as glass.
 */
@SuppressWarnings("unused")
public final class GlassRefreshIndicatorPatch {

    private static final boolean GLASS = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            && GlassStyle.isShown(Settings.REFRESH_INDICATOR_GLASS);

    /**
     * Injection point.
     * <p>
     * Called when a layout that can be pulled down to refresh is created.
     */
    public static void onRefreshIndicatorCreated(View circle) {
        try {
            if (!GLASS) return;
            // The app only changes the color of the background it has set, so it does not change the glass.
            // The glass has no outline, so the shadow of the app is not drawn through it.
            circle.setBackground(new GlassCapsuleDrawable(circle, new PageGlassHost(circle, true) {
                @Override
                public boolean hasShadow() {
                    return false;
                }

                @Override
                public boolean drawCapsule(GlassCapsuleDrawable drawable, Canvas canvas, RectF capsule) {
                    return LiquidGlassNavBar.draw(LiquidGlassSettings.REFRESH_INDICATOR, drawable, this, canvas, capsule);
                }
            }, 1));
        } catch (Exception ex) {
            Logger.printException(() -> "onRefreshIndicatorCreated failure", ex);
        }
    }
}
