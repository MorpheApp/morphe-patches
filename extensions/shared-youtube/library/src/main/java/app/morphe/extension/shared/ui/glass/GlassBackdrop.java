/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4621
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass;

import android.annotation.SuppressLint;
import android.content.Context;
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

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.ViewParents;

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

    private static boolean isSurfaceDrawn(View surfaceView, @Nullable SurfaceDrawer surfaces) {
        return surfaces != null && surfaceView.getVisibility() == View.VISIBLE && surfaceView.getAlpha() > 0;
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
        recordingDepth++;
        try {
            drawCopied(canvas, view, null);
        } finally {
            recordingDepth--;
        }
    }

    /**
     * @param surfaces Draws in place of the surface views, or null.
     */
    private static void drawCopied(Canvas canvas, View view, @Nullable SurfaceDrawer surfaces) {
        if (!(view instanceof ViewGroup group) || !holdsSurfaceView(group)) {
            view.draw(canvas);
            return;
        }

        final int groupSaveCount = canvas.save();
        drawBackgroundAndClip(canvas, group);
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            final boolean surface = isSurfaceView(child);
            if (surface ? !isSurfaceDrawn(child, surfaces) : !isDrawn(child)) continue;

            final int saveCount = canvas.save();
            moveToChild(canvas, child, group.getClipChildren());
            if (surface) {
                surfaces.drawSurface(canvas, child);
            } else {
                canvas.translate(-child.getScrollX(), -child.getScrollY());
                drawCopied(canvas, child, surfaces);
            }
            canvas.restoreToCount(saveCount);
        }
        canvas.restoreToCount(groupSaveCount);
    }

    /**
     * Draws the background of a group on a canvas that is already moved by the scroll of the group, as in
     * View#updateDisplayListIfDirty, and clips the canvas for the children of the group.
     */
    private static void drawBackgroundAndClip(Canvas canvas, ViewGroup group) {
        final int scrollX = group.getScrollX();
        final int scrollY = group.getScrollY();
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
    }

    /**
     * Moves the canvas from the parent of a view to the view, with its transformation, clip and alpha.
     *
     * @param clip If the parent clips its children.
     */
    private static void moveToChild(Canvas canvas, View child, boolean clip) {
        final int width = child.getWidth();
        final int height = child.getHeight();
        canvas.translate(child.getLeft(), child.getTop());
        canvas.concat(child.getMatrix());
        if (clip) canvas.clipRect(0, 0, width, height);
        if (child.getClipBounds(CLIP_BOUNDS)) canvas.clipRect(CLIP_BOUNDS);
        final float alpha = child.getAlpha();
        if (alpha < 1) canvas.saveLayerAlpha(0, 0, width, height, Math.round(255 * alpha));
    }

    /**
     * Draws something where a surface view is.
     */
    public interface SurfaceDrawer {
        /**
         * @param canvas A canvas that starts where the surface view starts.
         */
        void drawSurface(Canvas canvas, View surfaceView);

        /**
         * @return A hash that changes when something else is drawn, or in another place.
         */
        default int stateHash() {
            return 0;
        }
    }

    /**
     * Draws a view as {@link #drawWithoutSurfaceViews(Canvas, View)} does, with as little copied as possible. A view
     * that holds no surface view is drawn from its own render node, so also its place, its size, its alpha and its
     * own drawing stay up to date by themselves. Only the groups that hold a surface view are copied, see
     * {@link #liveStateHash(View)}.
     *
     * @param canvas   A canvas that starts where the parent of the view starts, moved by the scroll of the parent.
     * @param surfaces Draws in place of the surface views, or null.
     */
    public static void drawLive(Canvas canvas, View view, @Nullable SurfaceDrawer surfaces) {
        recordingDepth++;
        try {
            drawLiveChild(canvas, view, !(view.getParent() instanceof ViewGroup parent) || parent.getClipChildren(),
                    surfaces);
        } finally {
            recordingDepth--;
        }
    }

    private static void drawLiveChild(Canvas canvas, View view, boolean clip, @Nullable SurfaceDrawer surfaces) {
        final boolean surface = isSurfaceView(view);
        if (surface ? !isSurfaceDrawn(view, surfaces) : !isDrawn(view)) {
            return;
        }
        if (!surface && !(view instanceof ViewGroup viewGroup && holdsSurfaceView(viewGroup))) {
            RenderNodeDrawer.draw(canvas, view);
            return;
        }

        final int saveCount = canvas.save();
        moveToChild(canvas, view, clip);
        if (surface) {
            surfaces.drawSurface(canvas, view);
        } else {
            canvas.translate(-view.getScrollX(), -view.getScrollY());
            ViewGroup group = (ViewGroup) view;
            drawBackgroundAndClip(canvas, group);
            final boolean clipChildren = group.getClipChildren();
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                drawLiveChild(canvas, group.getChildAt(i), clipChildren, surfaces);
            }
        }
        canvas.restoreToCount(saveCount);
    }

    /**
     * Draws any view from its render node, as its parent does.
     */
    @SuppressLint("ViewConstructor")
    private static final class RenderNodeDrawer extends ViewGroup {
        @SuppressLint("StaticFieldLeak") // Holds the context of the app.
        private static final RenderNodeDrawer INSTANCE = new RenderNodeDrawer(Utils.getContext().getApplicationContext());

        private RenderNodeDrawer(Context context) {
            super(context);
            // A view outside the canvas is drawn too, as it can move without being drawn again.
            setClipChildren(false);
        }

        static void draw(Canvas canvas, View view) {
            INSTANCE.drawChild(canvas, view, view.getDrawingTime());
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            // Has no children.
        }
    }

    /**
     * A hash of what {@link #drawLive(Canvas, View, SurfaceDrawer)} copies of a view: the groups that hold a surface
     * view, with their place, transformation, alpha, background, scroll and clip, and which children they draw.
     *
     * @return The hash, or 0 if nothing is copied.
     */
    public static int liveStateHash(View view) {
        if (!(view instanceof ViewGroup group)) return 0;

        boolean holdsSurfaceView = false;
        int hash = 1;
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            final boolean surface = isSurfaceView(child);
            final int childHash = surface ? 0 : liveStateHash(child);
            holdsSurfaceView |= surface || childHash != 0;
            if (isDrawn(child)) {
                hash = 31 * hash + System.identityHashCode(child);
                hash = 31 * hash + childHash;
            }
        }
        if (!holdsSurfaceView) return 0;

        group.getMatrix().getValues(MATRIX_VALUES);
        hash = 31 * hash + System.identityHashCode(group.getBackground());
        hash = 31 * hash + group.getScrollX();
        hash = 31 * hash + group.getScrollY();
        hash = 31 * hash + group.getLeft();
        hash = 31 * hash + group.getTop();
        hash = 31 * hash + group.getWidth();
        hash = 31 * hash + group.getHeight();
        hash = 31 * hash + Arrays.hashCode(MATRIX_VALUES);
        hash = 31 * hash + Float.floatToIntBits(group.getAlpha());
        hash = 31 * hash + clipBoundsHash(group);
        hash = 31 * hash + childrenClipHash(group);
        return hash == 0 ? 1 : hash;
    }

    private static int clipBoundsHash(View view) {
        return view.getClipBounds(CLIP_BOUNDS) ? CLIP_BOUNDS.hashCode() : 0;
    }

    /**
     * A hash of how a group clips its children. The padding can change without moving the group, such as the room
     * for the navigation bar, which the app adds to the pages only while the Shorts player is open.
     */
    private static int childrenClipHash(ViewGroup group) {
        int hash = Boolean.hashCode(group.getClipChildren());
        if (group.getClipToPadding()) {
            hash = 31 * hash + group.getPaddingLeft();
            hash = 31 * hash + group.getPaddingTop();
            hash = 31 * hash + group.getPaddingRight();
            hash = 31 * hash + group.getPaddingBottom();
        }
        return hash;
    }

    /**
     * Finds the views drawn before the target, which are behind it, in the order they are drawn.
     *
     * @param excluded A view that is left out, or null. Of a view that holds it, only what is drawn before it is added.
     */
    public static void collectViewsBehind(View target, @Nullable View excluded, List<View> out) {
        collectViewsBehind(target, excluded, false, out);
    }

    /**
     * @param withHolders If the views that hold the target are added too, each before the views in it. Only their
     *                    backgrounds are behind the target, see {@link #drawBackgroundIfHolder(Canvas, View, View)}.
     */
    public static void collectViewsBehind(View target, @Nullable View excluded, boolean withHolders, List<View> out) {
        View child = target;
        for (ViewParent parent = target.getParent(); parent instanceof ViewGroup group; parent = group.getParent()) {
            final int end = group.indexOfChild(child);
            // The views before this group are drawn before the views already found.
            // A layout can draw the target in another order, such as the circle of a SwipeRefreshLayout,
            // which is its first child and is drawn last.
            if (child == target && group.getChildDrawingOrder(end) != end) {
                int index = 0;
                for (int position = 0, count = group.getChildCount(); position < count; position++) {
                    final int drawn = group.getChildDrawingOrder(position);
                    if (drawn == end) break;
                    index = addShownChildren(group, drawn, drawn + 1, excluded, out, index);
                }
            } else {
                addShownChildren(group, 0, end, excluded, out, 0);
            }
            if (withHolders && group.getBackground() != null) out.add(0, group);
            child = group;
        }
    }

    /**
     * Draws the background of a view found by {@link #collectViewsBehind(View, View, boolean, List)}, if it is a view
     * that holds the target, such as the light of the ambient mode behind a page.
     *
     * @param canvas A canvas that starts where the source starts.
     * @return If the source holds the target, so nothing else of it is drawn.
     */
    public static boolean drawBackgroundIfHolder(Canvas canvas, View target, View source) {
        if (!ViewParents.isInside(target, source)) return false;
        Drawable background = source.getBackground();
        if (background != null) background.draw(canvas);
        return true;
    }

    /**
     * @param start The index of the first child that is added.
     * @param end   The index of the first child after it that is not added.
     * @param index Where the children are added.
     * @return The index after the added children.
     */
    private static int addShownChildren(ViewGroup group, int start, int end, @Nullable View excluded,
                                        List<View> out, int index) {
        for (int i = start; i < end; i++) {
            View view = group.getChildAt(i);
            if (view.getVisibility() != View.VISIBLE || view.getWidth() <= 0 || view.getHeight() <= 0
                    || view.getAlpha() <= 0) {
                continue;
            }
            if (!ViewParents.isInside(excluded, view)) {
                out.add(index++, view);
            } else if (view != excluded && view instanceof ViewGroup holder) {
                index = addShownChildren(holder, 0, indexOfBranch(holder, excluded), excluded, out, index);
            }
        }
        return index;
    }

    /**
     * @return The index of the child that is or holds the view.
     */
    private static int indexOfBranch(ViewGroup group, View view) {
        View branch = view;
        while (branch.getParent() != group) {
            branch = (View) branch.getParent();
        }
        return group.indexOfChild(branch);
    }

    /**
     * A hash of what {@link #drawWithoutSurfaceViews(Canvas, View)} copies of a view: the backgrounds, scroll and
     * clip of the groups that hold a surface view, and which children they draw, with their place, size, clip,
     * transformation and alpha. A blurred copy is drawn again when the hash changes.
     */
    public static int copiedStateHash(View view) {
        if (!(view instanceof ViewGroup group) || !holdsSurfaceView(group)) return 0;

        int hash = System.identityHashCode(group.getBackground());
        hash = 31 * hash + group.getScrollX();
        hash = 31 * hash + group.getScrollY();
        hash = 31 * hash + childrenClipHash(group);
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
            hash = 31 * hash + clipBoundsHash(child);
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
            drawSource(recording, target, source, null);
        } finally {
            endRecording();
        }
        canvas.drawRenderNode(node);
    }

    /**
     * Draws the sources blurred, over a background color, where they are behind the target.
     *
     * @param sources  The views behind the target, in the order they are drawn. Of a view that holds the target,
     *                 only the background is drawn.
     * @param surfaces Draws in place of the surface views, or null.
     */
    public void draw(Canvas canvas, View target, List<View> sources, @ColorInt int background,
                     @Nullable SurfaceDrawer surfaces) {
        RecordingCanvas recording = beginRecording(canvas, target, background);
        if (recording == null) return;
        try {
            for (View source : sources) {
                drawSource(recording, target, source, surfaces);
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

    private void drawSource(RecordingCanvas recording, View target, View source, @Nullable SurfaceDrawer surfaces) {
        source.getLocationInWindow(sourceLocation);
        final int saveCount = recording.save();
        recording.translate(sourceLocation[0] - targetLocation[0], sourceLocation[1] - targetLocation[1]);
        if (!drawBackgroundIfHolder(recording, target, source)) {
            drawCopied(recording, source, surfaces);
        }
        recording.restoreToCount(saveCount);
    }
}
