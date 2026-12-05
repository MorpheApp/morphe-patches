/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5907
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.reddit.utils.ComposeUtils.getDensity;

import android.animation.ValueAnimator;
import android.view.animation.PathInterpolator;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.BarLabel;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.ContentDrawScope;
import app.morphe.extension.reddit.utils.ComposeUtils.MutableState;
import app.morphe.extension.shared.Logger;
import kotlin.jvm.functions.Function1;

/**
 * Sliding selection pill for the phone bottom navigation bar on Reddit 2026.47.0+.
 */
final class GlassNavigationBarSlidingPill {

    /**
     * Draws the sliding pill behind the bottom bar buttons.
     */
    static final class RowDraw implements Function1<ContentDrawScope, Object> {
        static final RowDraw INSTANCE = new RowDraw();

        private RowDraw() {
        }

        @Override
        public Object invoke(ContentDrawScope scope) {
            try {
                readRedrawState();
                if (isReady()) {
                    drawSlidingPill(scope);
                } else if (!GlassNavigationBarPatch.isBarPillActive()) {
                    drawnLeft = 0;
                    drawnRight = 0;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "RowDraw failure", ex);
            } finally {
                scope.patch_drawContent();
            }
            return null;
        }
    }

    private static final long ANIM_DURATION_MS = 320L;

    @Nullable
    private static int[] widths;
    @Nullable
    private static int[] positions;
    @Nullable
    private static List<?> items;
    @Nullable
    private static String selectedLabel;
    private static int targetIndex = -1;

    private static float fraction = 1f;
    private static float fromLeft;
    private static float fromRight;
    private static float drawnLeft;
    private static float drawnRight;

    @Nullable
    private static MutableState redrawState;
    private static boolean redrawToggle;
    @Nullable
    private static ValueAnimator animator;

    private GlassNavigationBarSlidingPill() {
    }

    static boolean isReady() {
        return GlassNavigationBarPatch.isBarPillActive()
                && widths != null
                && positions != null
                && targetIndex >= 0
                && targetIndex < widths.length
                && targetIndex < positions.length;
    }

    static void setWidths(@Nullable int[] itemWidths) {
        widths = itemWidths;
    }

    static void onRowLayout(@Nullable int[] itemPositions, @Nullable List<?> rowItems) {
        positions = itemPositions;
        items = rowItems;
        targetIndex = selectedLabel != null ? findIndex(rowItems, selectedLabel) : -1;
    }

    static void onSelected(@Nullable String label) {
        if (label == null || label.equals(selectedLabel)) {
            return;
        }

        selectedLabel = label;
        targetIndex = findIndex(items, label);

        if (!GlassNavigationBarPatch.isBarPillActive()) {
            drawnLeft = 0;
            drawnRight = 0;
            return;
        }

        if (drawnRight > drawnLeft && ValueAnimator.areAnimatorsEnabled()) {
            fromLeft = drawnLeft;
            fromRight = drawnRight;
            ValueAnimator anim = ensureAnimator();
            anim.cancel();
            fraction = 0;
            anim.start();
        } else {
            if (animator != null) {
                animator.cancel();
            }
            fraction = 1f;
            triggerRedraw();
        }
    }

    private static ValueAnimator ensureAnimator() {
        if (animator != null) {
            return animator;
        }

        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(ANIM_DURATION_MS);
        anim.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        anim.addUpdateListener(animation -> {
            fraction = animation.getAnimatedFraction();
            triggerRedraw();
        });
        animator = anim;
        return anim;
    }

    private static int findIndex(@Nullable List<?> rowItems, @Nullable String label) {
        if (rowItems == null || label == null) {
            return -1;
        }

        for (int i = 0, size = rowItems.size(); i < size; i++) {
            Object item = rowItems.get(i);
            if (item instanceof BarLabel barLabel && label.equals(barLabel.patch_getLabel())) {
                return i;
            }
        }
        return -1;
    }

    private static void readRedrawState() {
        if (redrawState == null) {
            redrawState = (MutableState) ComposeUtils.newMutableState(Boolean.FALSE);
        }
        if (redrawState != null) {
            redrawState.patch_getValue();
        }
    }

    private static void triggerRedraw() {
        if (redrawState != null) {
            redrawToggle = !redrawToggle;
            redrawState.patch_setValue(redrawToggle ? Boolean.TRUE : Boolean.FALSE);
        }
    }

    private static void drawSlidingPill(ContentDrawScope scope) {
        int[] currentWidths = widths;
        int[] currentPositions = positions;
        final int index = targetIndex;
        if (currentWidths == null
                || currentPositions == null
                || index < 0
                || index >= currentWidths.length
                || index >= currentPositions.length) {
            return;
        }

        final float density = getDensity();
        final float inset = GlassNavigationBarPatch.BAR_PILL_INSET_DP * density;
        final float x = currentPositions[index];
        final float width = currentWidths[index];
        final float targetLeft = x + inset;
        final float targetRight = x + width - inset;
        final float pillHeight = GlassNavigationBarPatch.getBarCapsuleHeightPx(density) - 2 * inset;
        if (targetRight <= targetLeft || pillHeight <= 0) {
            return;
        }

        final float left;
        final float right;
        if (fraction >= 1f || drawnRight <= drawnLeft) {
            left = targetLeft;
            right = targetRight;
        } else {
            left = fromLeft + (targetLeft - fromLeft) * fraction;
            right = fromRight + (targetRight - fromRight) * fraction;
        }
        drawnLeft = left;
        drawnRight = right;

        final float top = (GlassNavigationBarPatch.getBarRowHeightPx(density) - pillHeight) / 2;
        final float radius = Settings.GLASS_NAVIGATION_BAR_ROUND_ENDS.get()
                ? pillHeight / 2
                : (GlassNavigationBarPatch.CORNER_RADIUS_DP - GlassNavigationBarPatch.BAR_PILL_INSET_DP) * density;

        GlassNavigationBarPatch.drawPill(scope, left, top, right - left, pillHeight, radius);
    }
}
