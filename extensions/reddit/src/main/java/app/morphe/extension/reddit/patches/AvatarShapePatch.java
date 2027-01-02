/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Replaces circular Compose avatar outlines with percent-based rounded squares.
 */
@SuppressWarnings("unused")
public final class AvatarShapePatch {

    private static final int NO_OVERRIDE_PERCENT = -1;
    private static final int SOFT_SQUARE_PERCENT = 36;
    private static final int SQUARE_PERCENT = 22;
    private static final String CIRCLE_SHAPE_NAME = "Circle";
    // Square avatars must fit inside the round top-bar ring.
    private static final float RING_INSET_FRACTION = 0.135f;

    public enum AvatarShape {
        REDDIT(NO_OVERRIDE_PERCENT),
        SOFT_SQUARE(SOFT_SQUARE_PERCENT),
        SQUARE(SQUARE_PERCENT);

        public final int cornerPercent;

        AvatarShape(int cornerPercent) {
            this.cornerPercent = cornerPercent;
        }
    }

    private static final AvatarShape SHAPE = Settings.AVATAR_SHAPE.get();

    private AvatarShapePatch() {
    }

    /**
     * @return If this patch was applied during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static int getCornerPercent(@Nullable Enum<?> shape) {
        if (SHAPE == AvatarShape.REDDIT || shape == null) {
            return NO_OVERRIDE_PERCENT;
        }
        try {
            return CIRCLE_SHAPE_NAME.equals(shape.name()) ? SHAPE.cornerPercent : NO_OVERRIDE_PERCENT;
        } catch (Exception ex) {
            Logger.printException(() -> "getCornerPercent failure", ex);
            return NO_OVERRIDE_PERCENT;
        }
    }

    static int getPreviewCornerPercent() {
        return isPatchIncluded() ? Settings.AVATAR_SHAPE.get().cornerPercent : NO_OVERRIDE_PERCENT;
    }

    static float getPreviewRingInset(float ringSize, float roundInset) {
        return getPreviewCornerPercent() < 0 ? roundInset : ringSize * RING_INSET_FRACTION;
    }

    static void drawPreviewAvatar(Canvas canvas, RectF rect, Paint paint) {
        final int percent = getPreviewCornerPercent();
        if (percent < 0) {
            canvas.drawOval(rect, paint);
        } else {
            final float radius = rect.width() * percent / 100f;
            canvas.drawRoundRect(rect, radius, radius, paint);
        }
    }
}
