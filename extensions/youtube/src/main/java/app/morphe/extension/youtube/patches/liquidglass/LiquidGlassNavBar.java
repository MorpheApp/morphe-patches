/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.graphics.Canvas;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.SettingsChangeListener;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;

/**
 * Draws the glass navigation bar and the glass miniplayer ({@link GlassCapsuleDrawable}) as liquid glass.
 */
public final class LiquidGlassNavBar {

    /**
     * The views whose glass is or was drawn as liquid glass.
     */
    private static final Map<View, LiquidGlassCapsule> CAPSULES = new WeakHashMap<>();

    // The bar and the miniplayer are behind the settings while a setting changes.
    private static final SettingsChangeListener SETTINGS_LISTENER =
            new SettingsChangeListener(LiquidGlassNavBar::invalidateActive);

    static {
        SETTINGS_LISTENER.register();
    }

    private LiquidGlassNavBar() {
    }

    /**
     * @param capsule The capsule of the navigation bar. Changed to where the buttons are if they made room for the
     *                search button.
     * @return If the capsule was drawn. If not, the glass is drawn as usual.
     */
    public static boolean drawNavigationBar(GlassCapsuleDrawable drawable, GlassCapsuleDrawable.Host host,
                                            Canvas canvas, RectF capsule) {
        return LiquidGlassSettings.isNavbarActive() && draw(drawable, host, canvas, capsule, true);
    }

    /**
     * @return If the capsule was drawn. If not, the glass is drawn as usual.
     */
    public static boolean drawMiniplayer(GlassCapsuleDrawable drawable, GlassCapsuleDrawable.Host host,
                                         Canvas canvas, RectF capsule) {
        return LiquidGlassSettings.isMiniplayerActive() && draw(drawable, host, canvas, capsule, false);
    }

    private static boolean draw(GlassCapsuleDrawable drawable, GlassCapsuleDrawable.Host host, Canvas canvas,
                                RectF capsule, boolean navigationBar) {
        final int saveCount = canvas.save();
        try {
            View view = drawable.getView();
            LiquidGlassCapsule glass = CAPSULES.get(view);
            if (glass == null) {
                glass = new LiquidGlassCapsule(view, navigationBar);
                CAPSULES.put(view, glass);
            }
            glass.draw(drawable, host, canvas, capsule);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "Liquid glass capsule failure", ex);
            return false;
        } finally {
            canvas.restoreToCount(saveCount);
        }
    }

    private static void invalidateActive() {
        for (View view : CAPSULES.keySet()) {
            view.invalidate();
        }
    }

    /**
     * Handles the touches of the search button and of the lens over the buttons.
     *
     * @return The touch the navigation bar handles, or null if the bar does not get it.
     */
    @Nullable
    public static MotionEvent onNavigationBarTouch(View bar, MotionEvent event) {
        LiquidGlassCapsule glass = CAPSULES.get(bar);
        if (glass == null || !bar.isShown()) return event;

        try {
            return glass.lens.onTouch(bar, event);
        } catch (Exception ex) {
            Logger.printException(() -> "onNavigationBarTouch failure", ex);
            return event;
        }
    }
}
