/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5324
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches.glassmenus;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.TranslucentDrawable;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;

/**
 * The window of the activity behind a menu, blurred by the menu itself, for while the system does not blur behind
 * the window of the menu, such as with the battery saver on. The views are recorded into a blurred render node each
 * time the menu or the activity is drawn. The node only refers to the drawings of the views, so it is fast.
 * Videos and other windows are not part of it.
 */
@RequiresApi(Build.VERSION_CODES.S)
final class AppBackdropDrawable extends TranslucentDrawable {

    /**
     * How long the window dimming takes to fade in.
     */
    private static final long DIM_FADE_MS = 200;

    private final View menu;
    private final float blurRadius;
    private final RenderNode node = new RenderNode("GlassMenuBackdrop");
    private final ViewTreeObserver.OnDrawListener appDrawListener;
    private final int[] location = new int[2];
    private final int[] drawnLocation = new int[2];
    private final int[] appLocation = new int[2];

    /**
     * The window of the activity while it is drawn, otherwise null.
     */
    @Nullable
    private View app;
    private long shownTime;
    private final GlassMenusPatch.GlassDrawable tint;

    AppBackdropDrawable(View menu, float blurRadius, GlassMenusPatch.GlassDrawable tint) {
        this.menu = menu;
        this.blurRadius = blurRadius;
        this.tint = tint;
        setRenderEffect();
        appDrawListener = () -> {
            GlassMenusPatch.BackdropRenderer renderer = GlassMenusPatch.backdropRenderer;
            if (renderer == null || !renderer.isActive() || renderer.onAppDraw(menu)) {
                menu.postInvalidateOnAnimation();
            }
        };
    }

    private void setRenderEffect() {
        if (blurRadius > 0) {
            node.setRenderEffect(RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP));
        }
    }

    /**
     * @return If the blurred app is drawn.
     */
    boolean isShown() {
        return app != null;
    }

    /**
     * Stays hidden if the menu has no window of an activity behind it.
     */
    void setShown(boolean shown) {
        if (shown == isShown()) return;

        if (app != null) {
            app.getViewTreeObserver().removeOnDrawListener(appDrawListener);
            app = null;
            setDrawnByRenderer(false);
            return;
        }

        app = windowBehind(menu);
        if (app != null) {
            app.getViewTreeObserver().addOnDrawListener(appDrawListener);
            shownTime = SystemClock.uptimeMillis();
        }
    }

    @Nullable
    private static View windowBehind(View menu) {
        Activity activity = Utils.findActivity(menu.getContext());
        if (activity == null) return null;

        View decor = activity.getWindow().peekDecorView();
        // A menu in the window of the activity would draw itself into its own background.
        return decor != menu.getRootView() ? decor : null;
    }

    /**
     * A view that only moves, such as a bottom sheet that slides in, is not drawn again, but what is behind it changes.
     */
    void invalidateIfMoved() {
        if (app == null) return;
        menu.getLocationOnScreen(location);
        if (location[0] != drawnLocation[0] || location[1] != drawnLocation[1]) {
            menu.invalidate();
        }
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        if (app == null || !app.isAttachedToWindow() || !canvas.isHardwareAccelerated()) return;

        Rect bounds = getBounds();
        menu.getLocationOnScreen(drawnLocation);
        app.getLocationOnScreen(appLocation);

        GlassMenusPatch.BackdropRenderer renderer = GlassMenusPatch.backdropRenderer;
        final boolean drawnByRenderer = renderer != null && renderer.isActive() && !GlassBackdrop.isRecording()
                && renderer.drawBackdrop(canvas, bounds, menu, app,
                appLocation[0] - drawnLocation[0], appLocation[1] - drawnLocation[1],
                windowDimAmount(), tint.radius, tint.roundTop, tint.roundBottom);
        setDrawnByRenderer(drawnByRenderer);
        if (drawnByRenderer) return;

        node.setPosition(bounds);
        RecordingCanvas recording = node.beginRecording();
        try {
            // Without a color below, blurred text would be mostly clear and the sharp text would show.
            recording.drawColor(ThemeUtils.getAppBackgroundColor());
            recording.translate(appLocation[0] - drawnLocation[0] - bounds.left,
                    appLocation[1] - drawnLocation[1] - bounds.top);
            GlassBackdrop.drawWithoutSurfaceViews(recording, app);
        } finally {
            node.endRecording();
        }
        if (GlassBackdrop.RENEW_BLUR_AFTER_RECORDING) setRenderEffect();

        final int saveCount = canvas.save();
        canvas.clipRect(bounds);
        canvas.drawRenderNode(node);
        // The system blur includes the dim behind the window.
        canvas.drawColor(Color.argb(windowDimAmount(), 0f, 0f, 0f));
        canvas.restoreToCount(saveCount);
    }

    /**
     * The tint of the menu is left out while the renderer draws the whole glass.
     */
    private void setDrawnByRenderer(boolean drawnByRenderer) {
        if (tint.drawnByRenderer != drawnByRenderer) {
            tint.drawnByRenderer = drawnByRenderer;
            tint.invalidateSelf();
        }
    }

    private float windowDimAmount() {
        if (!(menu.getRootView().getLayoutParams() instanceof WindowManager.LayoutParams params)
                || (params.flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND) == 0) {
            return 0;
        }
        final float fade = Math.min(1, (SystemClock.uptimeMillis() - shownTime) / (float) DIM_FADE_MS);
        if (fade < 1) menu.postInvalidateOnAnimation();
        return params.dimAmount * fade;
    }
}
