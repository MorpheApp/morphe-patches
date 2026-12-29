/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7289
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Outline;
import android.graphics.Path;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.ui.Dim;

/** Clip only the painted pill. The native icon, click handler and accessible label stay intact. */
final class ActionButtonOutline extends ViewOutlineProvider {
    private static final Map<View, ActionButtonOutline> applied = new WeakHashMap<>();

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
        if (child != null) child.setTranslationX(centeredIconTranslation);
        if (shape == ButtonShape.CIRCLE) {
            corners = null;
        } else {
            // Cover the seam of the native pill as well as the transparent corners.
            // One dp of overlap prevents the anti-aliased native arc from showing
            // through the new outline; the native icons and center divider stay intact.
            Path extra = new Path();
            extra.addRoundRect(inset, 0, w - inset, h, radius, radius, Path.Direction.CW);
            Path pill = new Path();
            final float overlap = Math.min(Dim.dp(1), h / 8f);
            final float pillRadius = h / 2f - overlap;
            pill.addRoundRect(overlap, overlap, w - overlap, h - overlap,
                    pillRadius, pillRadius, Path.Direction.CW);
            extra.op(pill, Path.Op.DIFFERENCE);
            corners = new ShapeDrawable(new PathShape(extra, w, h));
            corners.getPaint().setColor(filled
                    ? (Utils.isDarkModeEnabled() ? 0xFFFFFFFF : 0xFF0F0F0F)
                    : (Utils.isDarkModeEnabled()
                            ? ResourceUtils.getColor("yt_ref_color_constants_baseline_opaque_black3_overlay10", 0xFF272727)
                            : 0xFFF2F2F2));
            corners.setBounds(0, 0, w, h);
            button.getOverlay().add(corners);
        }
    }

    @Override
    public void getOutline(View view, Outline outline) {
        outline.setRoundRect(inset, 0, view.getWidth() - inset, view.getHeight(), radius);
    }

    static void restore(View button) {
        ActionButtonOutline current = applied.remove(button);
        if (current == null) return;
        View icon = current.icon.get();
        if (icon != null && icon.getTranslationX() == current.centeredIconTranslation) {
            icon.setTranslationX(current.originalIconTranslation);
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
            if (button.isClickable() && height >= Dim.dp(24) && height <= Dim.dp(48)
                    && width >= height && width <= height * 3 / 2
                    && ElementHostsPatch.getTexts(button).stream().allMatch(text -> text == null || text.toString().isBlank())
                    && ((group.getChildCount() == 1 && group.getChildAt(0) instanceof ImageView)
                        || (group.getChildCount() == 0 && RenderNextElementsPatch.getDrawnImages(button).size() == 1))) {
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
