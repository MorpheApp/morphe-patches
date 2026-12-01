/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4621
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass;

import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Rect;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.ColorInt;
import androidx.annotation.RequiresApi;

import java.util.List;

/**
 * The content behind a glass capsule, recorded again for each frame into a blurred render node.
 * The node only refers to the drawings of the views, so it is fast. Drawn by
 * {@link GlassCapsuleDrawable.Host#drawBackdrop(Canvas)} on a hardware accelerated canvas.
 * <p>
 * Available on Android 12 and later. {@link SurfaceView}s are skipped when recording so their
 * surfaces are not moved and Android 12 and 13 do not crash on concurrent surface position updates.
 */
@RequiresApi(Build.VERSION_CODES.S)
@SuppressWarnings("unused")
public final class GlassBackdrop {

    /**
     * The colors of the blurred content are made more vivid and slightly brighter, which looks like frosted
     * glass. A blur alone makes the colors dull and gray.
     */
    private static final ColorMatrix FROSTED_GLASS_COLORS = createFrostedGlassColors();

    private static ColorMatrix createFrostedGlassColors() {
        ColorMatrix colors = new ColorMatrix();
        colors.setSaturation(1.5f);
        final float brightness = 15;
        colors.postConcat(new ColorMatrix(new float[]{
                1, 0, 0, 0, brightness,
                0, 1, 0, 0, brightness,
                0, 0, 1, 0, brightness,
                0, 0, 0, 1, 0
        }));
        return colors;
    }

    private final RenderNode node;
    private final int[] targetLocation = new int[2];
    private final int[] sourceLocation = new int[2];
    private float blurRadius;

    public GlassBackdrop(String name, float blurRadius) {
        node = new RenderNode(name);
        setBlurRadius(blurRadius);
    }

    private static RenderEffect createRenderEffect(float blurRadius) {
        return RenderEffect.createChainEffect(
                RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(FROSTED_GLASS_COLORS)),
                RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP));
    }

    /**
     * @param blurRadius More than 0.
     */
    public void setBlurRadius(float blurRadius) {
        if (blurRadius == this.blurRadius) return;
        this.blurRadius = blurRadius;
        node.setRenderEffect(createRenderEffect(blurRadius));
    }

    /**
     * On API 31 (Android 12.0), HWUI can keep stale cached RenderEffect output when child render nodes
     * move without re-recording. Re-applying a fresh RenderEffect invalidates the cached layer.
     */
    private void refreshRenderEffectIfNeeded() {
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.S && blurRadius > 0) {
            node.setRenderEffect(createRenderEffect(blurRadius));
        }
    }

    private static int recordingDepth;

    public static boolean isRecording() {
        return recordingDepth > 0;
    }

    public static boolean isExternalSurfaceView(View view) {
        return view instanceof SurfaceView || view instanceof TextureView;
    }

    /**
     * Draws a view without {@link SurfaceView}s and {@link TextureView}s in it.
     * Drawing a surface or texture view into a second render node shares its native surface/layer
     * across both render nodes, which on Android 12 and 13 can crash HWUI during concurrent updates
     * or layer teardown.
     */
    public static void drawWithoutSurfaceViews(Canvas canvas, View view) {
        if (isExternalSurfaceView(view)) return;
        recordingDepth++;
        try {
            drawWithoutSurfaceViewsInternal(canvas, view);
        } finally {
            recordingDepth--;
        }
    }

    private static void drawWithoutSurfaceViewsInternal(Canvas canvas, View view) {
        if (isExternalSurfaceView(view)) return;
        if (!(view instanceof ViewGroup group) || !holdsSurfaceView(group)) {
            view.draw(canvas);
            return;
        }

        final int groupSaveCount = canvas.save();
        Rect clipBounds = group.getClipBounds();
        if (clipBounds != null) {
            canvas.clipRect(clipBounds);
        }
        Drawable background = group.getBackground();
        if (background != null) {
            background.draw(canvas);
        }
        if (group.getClipToPadding()) {
            canvas.clipRect(
                    group.getPaddingLeft(),
                    group.getPaddingTop(),
                    group.getWidth() - group.getPaddingRight(),
                    group.getHeight() - group.getPaddingBottom()
            );
        }
        canvas.translate(-group.getScrollX(), -group.getScrollY());
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            final float alpha = child.getAlpha();
            final int childWidth = child.getWidth();
            final int childHeight = child.getHeight();
            if (isExternalSurfaceView(child)
                    || child.getVisibility() != View.VISIBLE
                    || alpha == 0
                    || childWidth <= 0
                    || childHeight <= 0) {
                continue;
            }

            final int saveCount = canvas.save();
            canvas.translate(child.getLeft(), child.getTop());
            canvas.concat(child.getMatrix());
            if (group.getClipChildren()) {
                canvas.clipRect(0, 0, childWidth, childHeight);
            }
            Rect childClip = child.getClipBounds();
            if (childClip != null) {
                canvas.clipRect(childClip);
            }
            if (alpha < 1) {
                canvas.saveLayerAlpha(0, 0, childWidth, childHeight, Math.round(255 * alpha));
            }
            drawWithoutSurfaceViewsInternal(canvas, child);
            canvas.restoreToCount(saveCount);
        }
        canvas.restoreToCount(groupSaveCount);
    }

    public static boolean holdsSurfaceView(ViewGroup group) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (isExternalSurfaceView(child)
                    || (child instanceof ViewGroup childGroup && holdsSurfaceView(childGroup))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Draws the source blurred, over a background color, where it is behind the target.
     *
     * @param target     The view the glass is the background of.
     * @param source     The view behind the target, which must not hold the target.
     * @param background Drawn below the source, which may have no background of its own.
     *                   Without it, blurred text would be mostly clear and the sharp text would show.
     */
    public void draw(Canvas canvas, View target, View source, @ColorInt int background) {
        final int width = target.getWidth();
        final int height = target.getHeight();
        if (width <= 0 || height <= 0) return;

        if (recordingDepth > 0) {
            canvas.drawColor(background);
            return;
        }

        target.getLocationInWindow(targetLocation);
        source.getLocationInWindow(sourceLocation);
        node.setPosition(0, 0, width, height);
        recordingDepth++;
        try {
            RecordingCanvas recording = node.beginRecording(width, height);
            try {
                recording.drawColor(background);
                recording.translate(sourceLocation[0] - targetLocation[0], sourceLocation[1] - targetLocation[1]);
                drawWithoutSurfaceViewsInternal(recording, source);
            } finally {
                node.endRecording();
            }
        } finally {
            recordingDepth--;
        }
        refreshRenderEffectIfNeeded();
        canvas.drawRenderNode(node);
    }

    /**
     * Draws the sources blurred, over a background color, where they are behind the target.
     *
     * @param sources The views behind the target, in the order they are drawn. None may hold the target.
     */
    public void draw(Canvas canvas, View target, List<View> sources, @ColorInt int background) {
        final int width = target.getWidth();
        final int height = target.getHeight();
        if (width <= 0 || height <= 0) return;

        if (recordingDepth > 0) {
            canvas.drawColor(background);
            return;
        }

        target.getLocationInWindow(targetLocation);
        node.setPosition(0, 0, width, height);
        recordingDepth++;
        try {
            RecordingCanvas recording = node.beginRecording(width, height);
            try {
                recording.drawColor(background);
                for (View source : sources) {
                    source.getLocationInWindow(sourceLocation);
                    final int saveCount = recording.save();
                    recording.translate(sourceLocation[0] - targetLocation[0], sourceLocation[1] - targetLocation[1]);
                    drawWithoutSurfaceViewsInternal(recording, source);
                    recording.restoreToCount(saveCount);
                }
            } finally {
                node.endRecording();
            }
        } finally {
            recordingDepth--;
        }
        refreshRenderEffectIfNeeded();
        canvas.drawRenderNode(node);
    }
}
