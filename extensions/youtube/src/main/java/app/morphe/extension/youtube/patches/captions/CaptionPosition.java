/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5734
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.text.Spanned;
import android.text.style.CharacterStyle;
import android.text.style.ParagraphStyle;
import android.view.View;
import android.view.ViewGroup;

import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.VerticalBounds;

/** Placement of the caption windows inside the native subtitle viewport. */
public final class CaptionPosition {
    public interface Viewport {
        int patch_getCaptionSafeInset(int dimension);

        int patch_getCaptionSafeSize(int dimension);
    }

    private CaptionPosition() {}

    static boolean hasDefaultPlacement(View view) {
        return view instanceof StableCaptionBlocks.Window window
                && window.patch_getCaptionCue() instanceof StableCaptionBlocks.Cue cue
                && cue.patch_hasDefaultCaptionPlacement() && !hasPublisherFormatting(cue);
    }

    static boolean hasDefaultHorizontalPlacement(View view) {
        return view instanceof StableCaptionBlocks.Window window
                && window.patch_getCaptionCue() instanceof StableCaptionBlocks.Cue cue
                && cue.patch_hasDefaultCaptionHorizontalPlacement() && !hasPublisherFormatting(cue);
    }

    private static boolean hasPublisherFormatting(StableCaptionBlocks.Cue cue) {
        CharSequence text = cue.patch_getOriginalCaptionFull();
        return text instanceof Spanned spans && (spans.getSpans(0, text.length(), CharacterStyle.class).length != 0
                || spans.getSpans(0, text.length(), ParagraphStyle.class).length != 0);
    }

    static VerticalBounds safeVerticalBounds(ViewGroup parent, int height) {
        int inset = 0, safeHeight = height;
        if (parent instanceof Viewport viewport) {
            inset = viewport.patch_getCaptionSafeInset(height);
            safeHeight = viewport.patch_getCaptionSafeSize(height);
        }
        Bounds clip = CaptionViewportPatch.positionClip(parent);
        if (clip == null) return new VerticalBounds(0, 0);
        return CaptionViewportPolicy.verticalBounds(height, parent.getPaddingTop(), parent.getPaddingBottom(),
                inset, safeHeight).intersect(clip);
    }

    static void alignHorizontally(ViewGroup parent) {
        Bounds content = CaptionViewportPatch.contentBounds(parent);
        if (content == null) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (!isVisibleCaptionWindow(child) || !hasDefaultHorizontalPlacement(child)) continue;
            int currentLeft = child.getLeft();
            int left = CaptionViewportPolicy.centeredWindowLeft(content, currentLeft, child.getWidth());
            if (left != currentLeft) child.offsetLeftAndRight(left - currentLeft);
        }
    }

    private static boolean isVisibleCaptionWindow(View view) {
        return view instanceof StableCaptionBlocks.Window && view.getVisibility() == View.VISIBLE
                && view.getHeight() > 0;
    }
}
