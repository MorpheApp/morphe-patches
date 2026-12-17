/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5907
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.animation.ValueAnimator;
import android.view.animation.PathInterpolator;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.BarLabel;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.ContentDrawScope;
import app.morphe.extension.reddit.utils.ComposeUtils.MutableState;
import app.morphe.extension.shared.Logger;
import kotlin.jvm.functions.Function1;

/**
 * One pill on the row of bottom bar buttons, which slides to the selected button.
 * The buttons themselves do not draw a pill while this one is drawn.
 */
final class GlassNavigationBarSlidingPill {

    /**
     * Draws the pill behind the buttons of the row.
     */
    static final class RowDraw implements Function1<ContentDrawScope, Object> {
        static final RowDraw INSTANCE = new RowDraw();

        private RowDraw() {
        }

        @Override
        public Object invoke(ContentDrawScope scope) {
            try {
                drawPill(scope);
            } catch (Exception ex) {
                Logger.printException(() -> "RowDraw failure", ex);
            }

            scope.patch_drawContent();
            return null;
        }
    }

    static final long ANIMATION_DURATION_MS = 320;
    static final PathInterpolator INTERPOLATOR = new PathInterpolator(0.2f, 0, 0, 1);

    /**
     * Width and position of each button in the row, filled by the row while it measures.
     */
    @Nullable
    private static int[] widths, positions;
    /**
     * Tab items of the row.
     */
    @Nullable
    private static List<?> items;
    @Nullable
    private static String selectedLabel;

    /**
     * Button bounds the pill slides from, and the bounds it was last drawn at.
     */
    private static float fromLeft, fromRight, drawnLeft, drawnRight;
    private static float fraction = 1;
    @Nullable
    private static ValueAnimator animator;

    /**
     * Read while drawing, so the row draws again when it changes.
     */
    @Nullable
    private static MutableState redrawState;
    private static int redrawCount;

    private GlassNavigationBarSlidingPill() {
    }

    /**
     * @return If the pill is drawn for the selected button.
     */
    static boolean isDrawn() {
        return GlassNavigationBarPatch.isBarPillActive() && getSelectedIndex() >= 0;
    }

    static void setRow(int[] itemWidths, int[] itemPositions, List<?> rowItems) {
        widths = itemWidths;
        positions = itemPositions;
        items = rowItems;
    }

    static void setSelected(String label) {
        if (label.equals(selectedLabel)) {
            return;
        }
        selectedLabel = label;

        if (GlassNavigationBarPatch.isBarPillActive() && drawnRight > drawnLeft
                && ValueAnimator.areAnimatorsEnabled()) {
            fromLeft = drawnLeft;
            fromRight = drawnRight;
            fraction = 0;
            getAnimator().start();
        } else {
            if (animator != null) {
                animator.cancel();
            }
            fraction = 1;
            redraw();
        }
    }

    private static ValueAnimator getAnimator() {
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0, 1);
            animator.setDuration(ANIMATION_DURATION_MS);
            animator.setInterpolator(INTERPOLATOR);
            animator.addUpdateListener(animation -> {
                fraction = animation.getAnimatedFraction();
                redraw();
            });
        }
        return animator;
    }

    private static MutableState getRedrawState() {
        if (redrawState == null) {
            redrawState = (MutableState) ComposeUtils.newMutableState(redrawCount);
        }
        return redrawState;
    }

    private static void redraw() {
        getRedrawState().patch_setValue(++redrawCount);
    }

    private static int getSelectedIndex() {
        final List<?> rowItems = items;
        final int[] rowPositions = positions;
        final String label = selectedLabel;
        if (rowItems == null || rowPositions == null || label == null) {
            return -1;
        }

        for (int i = 0, count = Math.min(rowItems.size(), rowPositions.length); i < count; i++) {
            if (rowItems.get(i) instanceof BarLabel barLabel && label.equals(barLabel.patch_getLabel())) {
                return i;
            }
        }
        return -1;
    }

    private static void drawPill(ContentDrawScope scope) {
        getRedrawState().patch_getValue();

        final int index = getSelectedIndex();
        if (index < 0 || !GlassNavigationBarPatch.isBarPillActive()) {
            drawnLeft = drawnRight = 0;
            return;
        }

        //noinspection DataFlowIssue
        float left = positions[index];
        //noinspection DataFlowIssue
        float right = left + widths[index];
        if (fraction < 1 && drawnRight > drawnLeft) {
            left = fromLeft + (left - fromLeft) * fraction;
            right = fromRight + (right - fromRight) * fraction;
        }
        drawnLeft = left;
        drawnRight = right;

        GlassNavigationBarPatch.drawBarPill(scope, left, right - left);
    }
}
