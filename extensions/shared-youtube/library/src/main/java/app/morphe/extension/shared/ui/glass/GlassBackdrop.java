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
import android.view.ViewParent;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.Arrays;
import java.util.List;

/**
 * The content behind a glass capsule, recorded again for each frame into a blurred render node.
 * The node only refers to the drawings of the views, so it is fast. Drawn by
 * {@link GlassCapsuleDrawable.Host#drawBackdrop(Canvas)} on a hardware accelerated canvas.
 * Videos are left out, see {@link #drawWithoutSurfaceViews(Canvas, View)}.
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

    /**
     * Android 12.0 can keep showing the old blurred content after a node is recorded again,
     * until the node is given a new render effect.
     */
    public static final boolean RENEW_BLUR_AFTER_RECORDING = Build.VERSION.SDK_INT == Build.VERSION_CODES.S;

    private static final Rect CLIP_BOUNDS = new Rect();
    private static final float[] MATRIX_VALUES = new float[9];

    /**
     * How many views are being drawn into a blurred backdrop. A backdrop drawn inside another one is
     * not recorded again, as the views behind a glass view can hold another glass view.
     */
    private static int recordingDepth;

    private final RenderNode node;
    private final int[] targetLocation = new int[2];
    private final int[] sourceLocation = new int[2];
    private float blurRadius;
    private boolean recording;

    public GlassBackdrop(String name, float blurRadius) {
        node = new RenderNode(name);
        setBlurRadius(blurRadius);
    }

    /**
     * @param blurRadius More than 0.
     */
    public void setBlurRadius(float blurRadius) {
        if (blurRadius == this.blurRadius) return;
        this.blurRadius = blurRadius;
        setRenderEffect();
    }

    private void setRenderEffect() {
        node.setRenderEffect(RenderEffect.createChainEffect(
                RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(FROSTED_GLASS_COLORS)),
                RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP)));
    }

    /**
     * @return If views are being drawn into a blurred backdrop.
     */
    public static boolean isRecording() {
        return recordingDepth > 0;
    }

    private static boolean isSurfaceView(View view) {
        return view instanceof SurfaceView || view instanceof TextureView;
    }

    private static boolean holdsSurfaceView(ViewGroup group) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (isSurfaceView(child) || (child instanceof ViewGroup childGroup && holdsSurfaceView(childGroup))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDrawn(View child) {
        return !isSurfaceView(child) && child.getVisibility() == View.VISIBLE && child.getAlpha() > 0;
    }

    /**
     * Draws a view like {@link View#draw(Canvas)}, without the {@link SurfaceView}s and {@link TextureView}s in it.
     * A surface view moves its surface to where it is drawn, so a video drawn here too would be moved, and
     * Android 12 and 13 crash when the surface is moved from two places at once. Texture views share their
     * layer with every place they are drawn in.
     * <p>
     * Only the groups that hold such a view are drawn here view by view, so their own drawing and the positions of
     * their children are copied. The other views are drawn from their render nodes and stay up to date by
     * themselves. {@link #copiedStateHash(View)} changes when the copied part changes.
     */
    public static void drawWithoutSurfaceViews(Canvas canvas, View view) {
        drawWithoutSurfaceViews(canvas, view, null);
    }

    /**
     * Same as {@link #drawWithoutSurfaceViews(Canvas, View)}, and also leaves out a view inside it,
     * such as the glass view itself.
     *
     * @param excluded A view inside the view that is not drawn, or null.
     */
    public static void drawWithoutSurfaceViews(Canvas canvas, View view, @Nullable View excluded) {
        drawWithoutSurfaceViews(canvas, view, excluded, null);
    }

    /**
     * Same as {@link #drawWithoutSurfaceViews(Canvas, View, View)}, leaving out up to two branches
     * inside {@code view} (e.g. the host glass bar and an overlapping watch transition scrim).
     */
    public static void drawWithoutSurfaceViews(Canvas canvas, View view,
                                               @Nullable View excluded, @Nullable View excludedExtra) {
        recordingDepth++;
        try {
            drawSkippingSurfaceViews(canvas, view, excluded, excludedExtra);
        } finally {
            recordingDepth--;
        }
    }

    private static void drawSkippingSurfaceViews(Canvas canvas, View view,
                                                 @Nullable View excluded, @Nullable View excludedExtra) {
        if (!(view instanceof ViewGroup group) || !(holdsSurfaceView(group)
                || isAncestorOf(group, excluded) || isAncestorOf(group, excludedExtra))) {
            view.draw(canvas);
            return;
        }

        // The canvas is already moved by the scroll of the group, as in View#updateDisplayListIfDirty.
        final int scrollX = group.getScrollX();
        final int scrollY = group.getScrollY();
        final int groupSaveCount = canvas.save();
        Drawable background = group.getBackground();
        if (background != null) {
            // The background does not scroll, as in View#drawBackground.
            canvas.translate(scrollX, scrollY);
            background.draw(canvas);
            canvas.translate(-scrollX, -scrollY);
        }
        if (group.getClipToPadding()) {
            canvas.clipRect(scrollX + group.getPaddingLeft(), scrollY + group.getPaddingTop(),
                    scrollX + group.getWidth() - group.getPaddingRight(),
                    scrollY + group.getHeight() - group.getPaddingBottom());
        }

        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child == excluded || child == excludedExtra || !isDrawn(child)) continue;

            final int width = child.getWidth();
            final int height = child.getHeight();
            final int saveCount = canvas.save();
            canvas.translate(child.getLeft(), child.getTop());
            canvas.concat(child.getMatrix());
            if (group.getClipChildren()) canvas.clipRect(0, 0, width, height);
            if (child.getClipBounds(CLIP_BOUNDS)) canvas.clipRect(CLIP_BOUNDS);
            final float alpha = child.getAlpha();
            if (alpha < 1) canvas.saveLayerAlpha(0, 0, width, height, Math.round(255 * alpha));
            canvas.translate(-child.getScrollX(), -child.getScrollY());
            drawSkippingSurfaceViews(canvas, child, excluded, excludedExtra);
            canvas.restoreToCount(saveCount);
        }
        canvas.restoreToCount(groupSaveCount);
    }

    private static boolean isAncestorOf(ViewGroup group, @Nullable View view) {
        if (view == null) return false;
        for (ViewParent parent = view.getParent(); parent instanceof View parentView; parent = parentView.getParent()) {
            if (parentView == group) return true;
        }
        return false;
    }

    /**
     * A hash of what {@link #drawWithoutSurfaceViews(Canvas, View)} copies of a view: the backgrounds and scroll of
     * the groups that hold a surface view, and which children they draw, with their place, size, transformation
     * and alpha. A blurred copy is drawn again when the hash changes.
     */
    public static int copiedStateHash(View view) {
        if (!(view instanceof ViewGroup group) || !holdsSurfaceView(group)) return 0;

        int hash = System.identityHashCode(group.getBackground());
        hash = 31 * hash + group.getScrollX();
        hash = 31 * hash + group.getScrollY();
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (!isDrawn(child)) continue;

            child.getMatrix().getValues(MATRIX_VALUES);
            hash = 31 * hash + System.identityHashCode(child);
            hash = 31 * hash + child.getLeft();
            hash = 31 * hash + child.getTop();
            hash = 31 * hash + child.getWidth();
            hash = 31 * hash + child.getHeight();
            hash = 31 * hash + Arrays.hashCode(MATRIX_VALUES);
            hash = 31 * hash + Float.floatToIntBits(child.getAlpha());
            hash = 31 * hash + copiedStateHash(child);
        }
        return hash;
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
        RecordingCanvas recording = beginRecording(canvas, target, background);
        if (recording == null) return;
        try {
            drawSource(recording, source);
        } finally {
            endRecording();
        }
        canvas.drawRenderNode(node);
    }

    /**
     * Draws the sources blurred, over a background color, where they are behind the target.
     *
     * @param sources The views behind the target, in the order they are drawn. None may hold the target.
     */
    public void draw(Canvas canvas, View target, List<View> sources, @ColorInt int background) {
        RecordingCanvas recording = beginRecording(canvas, target, background);
        if (recording == null) return;
        try {
            for (View source : sources) {
                drawSource(recording, source);
            }
        } finally {
            endRecording();
        }
        canvas.drawRenderNode(node);
    }

    /**
     * @return The canvas to draw the sources on, or null if nothing is recorded.
     */
    @Nullable
    private RecordingCanvas beginRecording(Canvas canvas, View target, @ColorInt int background) {
        final int width = target.getWidth();
        final int height = target.getHeight();
        if (width <= 0 || height <= 0) return null;
        if (isRecording()) {
            // Another backdrop is drawing this view (such as a glass menu blurring the activity).
            // Reuse the last recorded blur instead of drawing a solid fill, because drawing a dirty
            // view on a hardware canvas updates its live RenderNode and would make it flicker solid.
            if (!recording && node.hasDisplayList()
                    && node.getWidth() == width && node.getHeight() == height) {
                canvas.drawRenderNode(node);
            } else {
                canvas.drawColor(background);
                if (!recording) {
                    target.postInvalidateOnAnimation();
                }
            }
            return null;
        }

        target.getLocationInWindow(targetLocation);
        node.setPosition(0, 0, width, height);
        RecordingCanvas recordingCanvas = node.beginRecording(width, height);
        recordingCanvas.drawColor(background);
        recording = true;
        recordingDepth++;
        return recordingCanvas;
    }

    private void endRecording() {
        recording = false;
        recordingDepth--;
        node.endRecording();
        if (RENEW_BLUR_AFTER_RECORDING) setRenderEffect();
    }

    private void drawSource(RecordingCanvas recording, View source) {
        source.getLocationInWindow(sourceLocation);
        final int saveCount = recording.save();
        recording.translate(sourceLocation[0] - targetLocation[0], sourceLocation[1] - targetLocation[1]);
        drawSkippingSurfaceViews(recording, source, null, null);
        recording.restoreToCount(saveCount);
    }
}
