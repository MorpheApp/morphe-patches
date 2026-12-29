/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SettingsChangeListener;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassCapsule.Kind;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Backdrop;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Params;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Style;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Surface;

/**
 * Draws the glass navigation bar, the glass miniplayer and the glass snackbar ({@link GlassCapsuleDrawable}), and the
 * glass top bar, as liquid glass.
 */
public final class LiquidGlassNavBar {

    /**
     * The views whose glass is or was drawn as liquid glass.
     */
    private static final Map<View, LiquidGlassCapsule> CAPSULES = new WeakHashMap<>();

    /**
     * The views the glass of the top bar is or was drawn in.
     */
    private static final Map<View, Surface> TOP_BARS = new WeakHashMap<>();
    private static final Params TOP_BAR_PARAMS = new Params();
    private static final RectF TOP_BAR_SHAPE = new RectF();
    private static final Rect TOP_BAR_AREA = new Rect();

    // The bars and the miniplayer are behind the settings while a setting changes.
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
        return draw(drawable, host, canvas, capsule, Kind.NAVIGATION_BAR);
    }

    /**
     * @return If the capsule was drawn. If not, the glass is drawn as usual.
     */
    public static boolean drawMiniplayer(GlassCapsuleDrawable drawable, GlassCapsuleDrawable.Host host,
                                         Canvas canvas, RectF capsule) {
        return draw(drawable, host, canvas, capsule, Kind.MINIPLAYER);
    }

    /**
     * @return If the capsule was drawn. If not, the glass is drawn as usual.
     */
    public static boolean drawSnackbar(GlassCapsuleDrawable drawable, GlassCapsuleDrawable.Host host,
                                       Canvas canvas, RectF capsule) {
        return draw(drawable, host, canvas, capsule, Kind.SNACKBAR);
    }

    /**
     * Draws the glass of the top bar, from the top of the screen to its bottom edge, where the feed is bent.
     *
     * @param view       The view the glass is drawn in, over its full width.
     * @param bottom     The bottom edge of the glass.
     * @param feedBounds The part of the view that the feed is drawn in, which goes on below the glass.
     * @return If the glass was drawn. If not, the glass is drawn as usual.
     */
    public static boolean drawTopBar(View view, Canvas canvas, int bottom, Rect feedBounds, Backdrop feed) {
        final float density = view.getResources().getDisplayMetrics().density;
        TOP_BAR_PARAMS.setLook(Style.BAR, bottom, density);
        TOP_BAR_PARAMS.setRadius(0);
        // The same clear glass as the navigation bar, without a blur of the feed.
        TOP_BAR_PARAMS.lensMode = true;
        TOP_BAR_PARAMS.vibrance = Math.min(TOP_BAR_PARAMS.vibrance, LiquidGlassCapsule.MAX_VIBRANCE);
        TOP_BAR_PARAMS.isDark = Utils.isDarkModeEnabled();
        TOP_BAR_PARAMS.tintColor = TOP_BAR_PARAMS.isDark ? LiquidGlassCapsule.TINT_DARK : LiquidGlassCapsule.TINT_LIGHT;
        final float readabilityTint = LiquidGlassSettings.getReadabilityTint();
        TOP_BAR_PARAMS.contrastTint = LiquidGlassCapsule.CONTRAST_TINT * readabilityTint;
        TOP_BAR_PARAMS.tintAlpha = LiquidGlassEngine.clamp(LiquidGlassSettings.getTint(),
                LiquidGlassCapsule.MIN_TINT_ALPHA * readabilityTint, LiquidGlassCapsule.MAX_TINT_ALPHA);

        // Only the bottom edge is bent and lit. The other edges and the highlight at the top are outside the screen.
        final float band = TOP_BAR_PARAMS.bandPx;
        TOP_BAR_SHAPE.set(feedBounds.left - band, -bottom, feedBounds.right + band, bottom);
        TOP_BAR_PARAMS.getArea(TOP_BAR_SHAPE, density, TOP_BAR_AREA);
        if (!TOP_BAR_AREA.intersect(feedBounds)) return false;

        return TOP_BARS.computeIfAbsent(view, key -> new Surface())
                .render(canvas, TOP_BAR_SHAPE, TOP_BAR_AREA, density, TOP_BAR_PARAMS, feed);
    }

    private static boolean draw(GlassCapsuleDrawable drawable, GlassCapsuleDrawable.Host host, Canvas canvas,
                                RectF capsule, Kind kind) {
        if (!kind.isActive()) return false;

        final int saveCount = canvas.save();
        try {
            View view = drawable.getView();
            LiquidGlassCapsule glass = CAPSULES.get(view);
            if (glass == null) {
                glass = new LiquidGlassCapsule(view, kind);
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
        for (View view : TOP_BARS.keySet()) {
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
