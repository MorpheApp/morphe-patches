/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7289
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Path;
import android.graphics.Picture;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewParents;

/** Clip only the painted pill. The native icon, click handler and accessible label stay intact. */
final class ActionButtonOutline extends ViewOutlineProvider implements View.OnAttachStateChangeListener {
    private static final Map<View, ActionButtonOutline> applied = new WeakHashMap<>();

    private static final int MAX_PILL_DEPTH = 4;

    private final ViewOutlineProvider previous;
    private final boolean clipped;
    private final int inset;
    private final float radius;
    private final ShapeDrawable corners;
    private final WeakReference<View> icon;
    private final float originalIconTranslation;
    private final float centeredIconTranslation;

    private ActionButtonOutline(View button, ButtonShape shape, boolean wide, boolean filled) {
        previous = button.getOutlineProvider();
        clipped = button.getClipToOutline();
        int w = button.getWidth();
        int h = button.getHeight();
        inset = wide ? 0 : shape.inset(w, h);
        radius = shape.radius(h);
        // Download can reserve asymmetric space for its removed text label.
        // Center the native icon in the new outline without replacing its drawable.
        View child = !wide && button instanceof ViewGroup group && group.getChildCount() == 1
                && group.getChildAt(0) instanceof ImageView ? group.getChildAt(0) : null;
        icon = new WeakReference<>(child);
        originalIconTranslation = child == null ? 0 : child.getTranslationX();
        centeredIconTranslation = child == null ? 0
                : ActionButtonGeometry.centerIcon(w, child.getLeft(), child.getWidth());
        if (child != null) {
            child.setTranslationX(centeredIconTranslation);
            child.addOnAttachStateChangeListener(this);
        }
        if (shape == ButtonShape.CIRCLE) {
            corners = null;
        } else {
            Pill nativePill = pillOf(button, filled);
            // Cover the seam of the native pill as well as the transparent corners.
            // One dp of overlap prevents the anti-aliased native arc from showing
            // through the new outline; the native icons and center divider stay intact.
            // A translucent pill has no visible seam, but the overlap would be visible.
            Path extra = new Path();
            extra.addRoundRect(inset, 0, w - inset, h, radius, radius, Path.Direction.CW);
            Path pill = new Path();
            final float overlap = Color.alpha(nativePill.color()) == 255 ? Math.min(Dim.dp(1), h / 8f) : 0;
            final float pillRadius = nativePill.radius() - overlap;
            pill.addRoundRect(overlap, overlap, w - overlap, h - overlap,
                    pillRadius, pillRadius, Path.Direction.CW);
            extra.op(pill, Path.Op.DIFFERENCE);
            corners = new ShapeDrawable(new PathShape(extra, w, h));
            corners.getPaint().setColor(nativePill.color());
            corners.setBounds(0, 0, w, h);
            button.getOverlay().add(corners);
        }
    }

    /**
     * The native pill of a button. Its color depends on the theme and is translucent over the ambient mode.
     */
    private record Pill(int color, float radius) {
    }

    /**
     * Reads the pill from a line above the icon and the text, from the left edge to the center,
     * of the button or of a parent of the same size that draws the pill.
     */
    private static Pill pillOf(View button, boolean filled) {
        final int width = button.getWidth();
        final int height = button.getHeight();
        try {
            final int y = height / 12;
            View view = button;
            for (int depth = 0; depth < MAX_PILL_DEPTH && view != null
                    && view.getWidth() == width && view.getHeight() == height; depth++) {
                View drawn = view;
                int[] pixels = pixelsOf(width / 2 + 1, 1, canvas -> {
                    canvas.translate(0, -y);
                    drawn.draw(canvas);
                });
                final int color = pixels[pixels.length - 1];
                final float alpha = Color.alpha(color);
                if (alpha != 0) {
                    float empty = 0;
                    for (int pixel : pixels) empty += 1 - Math.min(1, Color.alpha(pixel) / alpha);
                    return new Pill(color, Math.min(height / 2f, ActionButtonGeometry.cornerRadius(empty, y + 0.5f)));
                }
                view = ViewParents.parentOf(view);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "pillOf failure", ex);
        }
        final int color = Utils.isDarkModeEnabled()
                ? (filled ? 0xFFF1F1F1 : 0xFF272727)
                : (filled ? 0xFF0F0F0F : 0xFFF2F2F2);
        return new Pill(color, height / 2f);
    }

    static int[] pixelsOf(int width, int height, Consumer<Canvas> drawing) {
        final Bitmap bitmap;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // A loaded icon can be a hardware bitmap, which only a picture can draw into another bitmap.
            Picture picture = new Picture();
            drawing.accept(picture.beginRecording(width, height));
            picture.endRecording();
            bitmap = Bitmap.createBitmap(picture, width, height, Bitmap.Config.ARGB_8888);
        } else {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            drawing.accept(new Canvas(bitmap));
        }
        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        bitmap.recycle();
        return pixels;
    }

    /** A button that is shown again, such as by scrolling back to it, is not always laid out again. */
    @Override public void onViewAttachedToWindow(View icon) {
        if (icon.getParent() instanceof View button && applied.get(button) == this) {
            icon.setTranslationX(centeredIconTranslation);
        } else {
            icon.removeOnAttachStateChangeListener(this);
        }
    }

    /** A button can replace its icon without a layout, such as the placeholder of Download. */
    @Override public void onViewDetachedFromWindow(View icon) {
        // The app can use the view for another image afterward, such as an avatar.
        restoreIcon(icon);
        if (!(icon.getParent() instanceof ViewGroup button)) return;
        Utils.runOnMainThread(() -> {
            if (button.isAttachedToWindow()) PortraitActionButtonsPatch.onLayout(button);
        });
    }

    @Override
    public void getOutline(View view, Outline outline) {
        outline.setRoundRect(inset, 0, view.getWidth() - inset, view.getHeight(), radius);
    }

    private void restoreIcon(View icon) {
        if (icon.getTranslationX() == centeredIconTranslation) icon.setTranslationX(originalIconTranslation);
    }

    static void restore(View button) {
        ActionButtonOutline current = applied.remove(button);
        if (current == null) return;
        View icon = current.icon.get();
        if (icon != null) {
            icon.removeOnAttachStateChangeListener(current);
            current.restoreIcon(icon);
        }
        if (current.corners != null) button.getOverlay().remove(current.corners);
        if (button.getOutlineProvider() == current) {
            button.setOutlineProvider(current.previous);
            button.setClipToOutline(current.clipped);
        }
    }

    /** Change corners without narrowing a segmented or text-bearing control. */
    static void applyWide(View button, ControlShape shape, boolean filled) {
        restore(button);
        if (shape == ControlShape.ORIGINAL || button.getWidth() <= 0 || button.getHeight() <= 0) return;
        var outline = new ActionButtonOutline(button, shape.outlineShape(), true, filled);
        applied.put(button, outline);
        button.setOutlineProvider(outline);
        button.setClipToOutline(true);
    }

    /** Follow a single chain of wrappers only. Never clip counters or segmented controls. */
    static int apply(View cell, ButtonShape shape) {
        if (shape == ButtonShape.ORIGINAL) return 0;
        View button = cell;
        for (int depth = 0; depth < 5 && button instanceof ViewGroup group; depth++) {
            restore(button);
            int width = button.getWidth();
            int height = button.getHeight();
            if (height >= Dim.dp(24) && height <= Dim.dp(48)
                    && width >= height && width <= height * 3 / 2
                    && ElementHostsPatch.getTexts(button).stream().allMatch(text -> text == null || text.toString().isBlank())
                    && ((group.getChildCount() == 1 && group.getChildAt(0) instanceof ImageView)
                        || (group.getChildCount() == 0 && button.isClickable()
                            && RenderNextElementsPatch.getDrawnImages(button).size() == 1))) {
                var outline = new ActionButtonOutline(button, shape, false, false);
                applied.put(button, outline);
                button.setOutlineProvider(outline);
                button.setClipToOutline(true);
                return outline.inset;
            }
            if (group.getChildCount() != 1) break;
            button = group.getChildAt(0);
        }
        return 0;
    }
}
