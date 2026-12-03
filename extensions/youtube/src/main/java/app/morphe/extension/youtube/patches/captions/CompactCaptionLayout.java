/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.view.View;
import android.view.ViewGroup;

import java.util.WeakHashMap;

import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.CompactFit;

/** Fits the existing caption windows after the native renderer has measured and positioned them. */
final class CompactCaptionLayout {
    private static final WeakHashMap<View, Adjustment> adjustments = new WeakHashMap<>();

    private record Transform(float scaleX, float scaleY, float x, float y) {
        static Transform read(View view) {
            return new Transform(view.getScaleX(), view.getScaleY(),
                    view.getTranslationX(), view.getTranslationY());
        }

        void apply(View view) {
            view.setScaleX(scaleX);
            view.setScaleY(scaleY);
            view.setTranslationX(x);
            view.setTranslationY(y);
        }
    }

    private record Adjustment(Transform original, Transform applied) {}

    private CompactCaptionLayout() {}

    static void restore(ViewGroup parent) {
        if (adjustments.isEmpty()) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            Adjustment previous = adjustments.remove(child);
            if (previous == null) continue;
            // Keep any property YouTube changed since the previous layout.
            Transform original = previous.original;
            Transform applied = previous.applied;
            if (child.getScaleX() == applied.scaleX) child.setScaleX(original.scaleX);
            if (child.getScaleY() == applied.scaleY) child.setScaleY(original.scaleY);
            if (child.getTranslationX() == applied.x) child.setTranslationX(original.x);
            if (child.getTranslationY() == applied.y) child.setTranslationY(original.y);
        }
    }

    static void fit(ViewGroup parent) {
        var vertical = CaptionPosition.safeVerticalBounds(parent, parent.getHeight());
        Bounds area = new Bounds(parent.getPaddingLeft(), vertical.top(),
                parent.getWidth() - parent.getPaddingRight(), vertical.bottom());
        Bounds group = null;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (!isCaptionWindow(child)) continue;
            float x = child.getX() + child.getPivotX() * (1 - child.getScaleX());
            float y = child.getY() + child.getPivotY() * (1 - child.getScaleY());
            float right = x + child.getWidth() * child.getScaleX();
            float bottom = y + child.getHeight() * child.getScaleY();
            group = group == null ? new Bounds(x, y, right, bottom)
                    : new Bounds(Math.min(group.left(), x), Math.min(group.top(), y),
                            Math.max(group.right(), right), Math.max(group.bottom(), bottom));
        }
        if (group == null) return;
        CompactFit fit = CaptionViewportPolicy.compactFit(group, area);
        if (CaptionPlaybackTrace.enabled()) CaptionPlaybackTrace.compactFit(parent, group, area, fit);
        if (fit.scale() == 1 && fit.shiftX() == 0 && fit.shiftY() == 0) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (!isCaptionWindow(child)) continue;
            Transform original = Transform.read(child);
            float pivotX = child.getLeft() + child.getPivotX();
            float pivotY = child.getTop() + child.getPivotY();
            Transform applied = new Transform(original.scaleX * fit.scale(), original.scaleY * fit.scale(),
                    fit.x(pivotX + original.x) - pivotX,
                    fit.y(pivotY + original.y) - pivotY);
            adjustments.put(child, new Adjustment(original, applied));
            applied.apply(child);
        }
    }

    private static boolean isCaptionWindow(View view) {
        return view instanceof StableCaptionBlocks.Window && view.getVisibility() == View.VISIBLE
                && view.getWidth() > 0 && view.getHeight() > 0;
    }
}
