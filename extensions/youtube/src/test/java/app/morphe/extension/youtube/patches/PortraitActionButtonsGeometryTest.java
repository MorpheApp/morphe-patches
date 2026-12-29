/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7289
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PortraitActionButtonsGeometryTest {
    @Test
    public void allFourShapesWithBothSpacingSettings() {
        final int height = 44;
        final int width = 58;
        final int nativeGap = 11;
        final int compactGap = 3;
        for (ButtonShape shape : ButtonShape.values()) {
            final int inset = shape.inset(width, height);
            assertEquals(shape == ButtonShape.ORIGINAL ? width : height, width - 2 * inset);
            for (boolean compact : new boolean[]{false, true}) {
                final int expectedGap = compact ? compactGap : nativeGap;
                for (boolean rtl : new boolean[]{false, true}) {
                    final int direction = rtl ? -1 : 1;
                    int offset = compact ? ActionButtonGeometry.offset(0, 0, direction * nativeGap,
                            rtl, compactGap, 44) : 0;
                    offset = ActionButtonGeometry.shapeOffset(offset, 0, inset, rtl);
                    assertEquals(expectedGap, nativeGap + inset + direction * offset);

                    // The next two icons have equal shapes. Their visible gap should
                    // stay the same even as their translations accumulate.
                    final int previousOffset = offset;
                    if (compact) {
                        offset = ActionButtonGeometry.offset(offset, 0, direction * nativeGap,
                                rtl, compactGap, 44);
                    }
                    offset = ActionButtonGeometry.shapeOffset(offset, inset, inset, rtl);
                    assertEquals(expectedGap, nativeGap + 2 * inset + direction * (offset - previousOffset));
                }
            }
        }
    }

    @Test
    public void centersAsymmetricDownloadIcon() {
        assertEquals(11f, ActionButtonGeometry.centerIcon(106, 21, 42), 0f);
        assertEquals(0f, ActionButtonGeometry.centerIcon(84, 21, 42), 0f);
        assertEquals(-11f, ActionButtonGeometry.centerIcon(106, 43, 42), 0f);
    }

    @Test
    public void singleRowSubscriptionFitsAboveAvatarMidline() {
        assertEquals(0.625f, ActionButtonGeometry.singleRowScale(32, 22, 2), 0.001f);
        assertEquals(0.8f, ActionButtonGeometry.singleRowScale(24, 40, 2), 0.001f);
        assertEquals(1f, ActionButtonGeometry.singleRowScale(0, 22, 2), 0f);
    }

    @Test
    public void compactBellWidthDoesNotDependOnCountOrSpacing() {
        // Normal-height bell when neither the count nor spacing options are enabled.
        assertEquals(32f * 1.15f / 64f,
                ActionButtonGeometry.compactBellScaleX(64, 32, 1f, 1f), 0.001f);
        // The same switch also works with the raised, scaled single-row count.
        assertEquals(32f * 0.625f * 1.15f / 64f,
                ActionButtonGeometry.compactBellScaleX(64, 32, 0.86f, 0.625f), 0.001f);
        // A native bell that is already narrow must not be expanded.
        assertEquals(0.86f, ActionButtonGeometry.compactBellScaleX(24, 44, 0.86f, 1f), 0.001f);
        assertEquals(1f, ActionButtonGeometry.compactBellScaleX(0, 32, 1f, 1f), 0f);
    }

    @Test
    public void compactBellAndArrowFitInsideReducedControl() {
        for (float width : new float[]{20, 36, 56}) {
            for (float height : new float[]{22, 28, 32}) {
                float bell = ActionButtonGeometry.compactBellSize(width, height);
                float arrowWidth = ActionButtonGeometry.compactArrowWidth(width, height);
                float arrowHeight = ActionButtonGeometry.compactArrowHeight(width, height);
                org.junit.Assert.assertTrue(bell > Math.min(width * 0.8f, height * 0.68f));
                org.junit.Assert.assertTrue(arrowWidth > Math.min(width * 0.3f, height * 0.23f));
                org.junit.Assert.assertTrue(arrowHeight >= height * 0.18f || arrowHeight >= width * 0.23f);
                org.junit.Assert.assertTrue(arrowWidth >= arrowHeight * 2.5f);
                org.junit.Assert.assertTrue(bell + arrowHeight + ActionButtonGeometry.compactBellGap(height) < height);
                org.junit.Assert.assertTrue(bell < width && arrowWidth < width);
            }
        }
    }

    @Test
    public void wideControlsHaveIndependentCornerShapes() {
        assertEquals(ButtonShape.ORIGINAL, ControlShape.ORIGINAL.outlineShape());
        assertEquals(ButtonShape.ROUNDED_SQUARE, ControlShape.ROUNDED_RECTANGLE.outlineShape());
        assertEquals(ButtonShape.SQUARE, ControlShape.RECTANGLE.outlineShape());
        assertEquals(3, SubscriberCountPosition.values().length);
    }

    @Test
    public void eachShapeHasItsOwnCornerRadius() {
        assertEquals(22f, ButtonShape.ORIGINAL.radius(44), 0f);
        assertEquals(22f, ButtonShape.CIRCLE.radius(44), 0f);
        assertEquals(11f, ButtonShape.ROUNDED_SQUARE.radius(44), 0f);
        assertEquals(0f, ButtonShape.SQUARE.radius(44), 0f);
    }

    @Test
    public void countClearsBothNativeSubscriptionControls() {
        // 66 px channel row with a 44 px control and a 19 px count.
        assertEquals(12, ActionButtonGeometry.subscriptionControlLift(12, 56, 47, 3));
        // A narrower bell can have a smaller height than Subscribe.
        assertEquals(8, ActionButtonGeometry.subscriptionControlLift(16, 52, 47, 3));
        assertEquals(0, ActionButtonGeometry.subscriptionControlLift(10, 42, 47, 3));
        // Extremely short row: keep the top of the clickable control visible.
        assertEquals(4, ActionButtonGeometry.subscriptionControlLift(4, 48, 40, 3));
    }
    @Test
    public void singleRowCompactionPreservesMembershipButton() {
        // Avatar 0..84, Join 105..237, native bell 250..405.
        int start = ActionButtonGeometry.subscriptionBoundary(88, 250, 405, 105, 237, false, 4);
        assertEquals(241, start);
        assertEquals(301, ActionButtonGeometry.subscriptionCenter(327, 100, 120, start, 405, false));
        // A wide suffix and an already-narrow native button cannot overlap Join.
        assertEquals(323, ActionButtonGeometry.subscriptionCenter(327, 100, 164, start, 405, false));
        assertEquals(241, ActionButtonGeometry.subscriptionBoundary(start, 250, 405, 0, 405, false, 4));
        // Mirrored geometry must protect Join in RTL, too.
        int end = ActionButtonGeometry.subscriptionBoundary(317, 0, 155, 168, 300, true, 4);
        assertEquals(164, end);
        assertEquals(104, ActionButtonGeometry.subscriptionCenter(78, 100, 120, 0, end, true));
        assertEquals(82, ActionButtonGeometry.subscriptionCenter(78, 100, 164, 0, end, true));
    }
}
