/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.reddit.utils.ComposeUtils.pack;
import static app.morphe.extension.reddit.utils.ComposeUtils.unpackFirst;
import static app.morphe.extension.reddit.utils.ComposeUtils.unpackSecond;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.ContentDrawScope;
import app.morphe.extension.reddit.utils.ComposeUtils.Modifier;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import kotlin.jvm.functions.Function1;

/**
 * Styles Compose design-system tab rows with a solid pill on the selected tab and soft boxes on the others.
 */
@SuppressWarnings("unused")
public final class TabStylePatch {

    public enum TabStyle {
        REDDIT,
        FILLED,
        GLASS,
        GLASS_FILLED
    }

    static final float BOX_INSET_X_DP = 3f;
    static final float BOX_CORNER_DP = 10f;
    static final float SHAPE_HEIGHT_FRACTION = 0.7f;
    static final int BOX_COLOR_DARK = 0x1FFFFFFF;
    static final int BOX_COLOR_LIGHT = 0x12000000;

    private static final float INDICATOR_HEIGHT_DP = 200f;
    private static final float TEXT_HEIGHT_DP = 20f;
    private static final float TEXT_PAD_DP = 4f;
    private static final float MIN_INSET_Y_DP = 2f;
    private static final float HOME_ROW_EXTRA_HEIGHT_DP = 10f;

    private static final long COLOR_WHITE = 0xFFFFFFFF00000000L;
    private static final long COLOR_BLACK = 0xFF00000000000000L;
    private static final double MIN_WHITE_CONTRAST = 4.5;

    private static final boolean FILLED =
            isPatchIncluded() && isFilledStyle(Settings.TAB_STYLE.get());

    private static final Set<Object> GLASS_TABS =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static volatile long selectedColor;

    private static final Paint BOX_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path CLIP_PATH = new Path();
    private static final RectF CLIP_RECT = new RectF();
    private static final float[] SHAPE_BOUNDS = new float[4];

    private static final TabClipDraw SELECTED_CLIP = new TabClipDraw(false);
    private static final TabClipDraw UNSELECTED_BOX = new TabClipDraw(true);

    private static final class IndicatorPillDraw implements Function1<ContentDrawScope, Object> {
        private final long color;

        IndicatorPillDraw(long color) {
            this.color = color;
        }

        @Override
        @Nullable
        public Object invoke(ContentDrawScope scope) {
            try {
                final long size = scope.patch_getSize();
                final float w = unpackFirst(size);
                final float h = unpackSecond(size);
                final float density = ComposeUtils.getDensity();
                final float fontScale = Resources.getSystem().getConfiguration().fontScale;
                if (computeBounds(w, h, density, fontScale, SHAPE_BOUNDS)) {
                    final float width = SHAPE_BOUNDS[2] - SHAPE_BOUNDS[0];
                    final float height = SHAPE_BOUNDS[3] - SHAPE_BOUNDS[1];
                    final float radius = Math.min(width, height) / 2f;
                    scope.patch_drawRoundRect(
                            color,
                            pack(SHAPE_BOUNDS[0], SHAPE_BOUNDS[1]),
                            pack(width, height),
                            pack(radius, radius)
                    );
                }
                return null;
            } catch (Exception ex) {
                Logger.printException(() -> "IndicatorPillDraw failure", ex);
            }

            scope.patch_drawContent();
            return null;
        }
    }

    private static final class TabClipDraw implements Function1<ContentDrawScope, Object> {
        private final boolean drawBox;

        TabClipDraw(boolean drawBox) {
            this.drawBox = drawBox;
        }

        @Override
        @Nullable
        public Object invoke(ContentDrawScope scope) {
            Canvas canvas = null;
            int save = -1;
            try {
                final long size = scope.patch_getSize();
                final float w = unpackFirst(size);
                final float h = unpackSecond(size);
                final float density = ComposeUtils.getDensity();
                final float fontScale = Resources.getSystem().getConfiguration().fontScale;
                if (computeBounds(w, h, density, fontScale, SHAPE_BOUNDS)) {
                    CLIP_RECT.set(SHAPE_BOUNDS[0], SHAPE_BOUNDS[1], SHAPE_BOUNDS[2], SHAPE_BOUNDS[3]);
                    final float radius = drawBox
                            ? BOX_CORNER_DP * density
                            : Math.min(CLIP_RECT.width(), CLIP_RECT.height()) / 2f;
                    canvas = scope.patch_getCanvas().patch_getNativeCanvas();
                    if (canvas != null) {
                        CLIP_PATH.reset();
                        CLIP_PATH.addRoundRect(CLIP_RECT, radius, radius, Path.Direction.CW);
                        save = canvas.save();
                        canvas.clipPath(CLIP_PATH);
                        if (drawBox) {
                            BOX_PAINT.setColor(getBoxColor(Utils.isDarkModeEnabled()));
                            canvas.drawRoundRect(CLIP_RECT, radius, radius, BOX_PAINT);
                        }
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "TabClipDraw failure", ex);
                if (canvas != null && save != -1) {
                    canvas.restoreToCount(save);
                    save = -1;
                }
            }

            try {
                scope.patch_drawContent();
            } finally {
                if (canvas != null && save != -1) {
                    canvas.restoreToCount(save);
                }
            }
            return null;
        }
    }

    private TabStylePatch() {
    }

    /**
     * @return If this patch was applied during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static boolean isFilledStyle(TabStyle style) {
        return style == TabStyle.FILLED || style == TabStyle.GLASS_FILLED;
    }

    static boolean isFilled() {
        return FILLED;
    }

    static boolean isPreviewFilled() {
        return isPatchIncluded() && isFilledStyle(Settings.TAB_STYLE.get());
    }

    static long getSelectedColor() {
        return selectedColor;
    }

    static void markGlassTab(@Nullable Object modifier) {
        if (modifier == null) {
            return;
        }
        // WeakHashMap keeps the old key instance on overwrite, so remove any equal entry first.
        GLASS_TABS.remove(modifier);
        GLASS_TABS.add(modifier);
    }

    static int getBoxColor(boolean darkMode) {
        return darkMode ? BOX_COLOR_DARK : BOX_COLOR_LIGHT;
    }

    static int getContrastingLabelColor(int argb) {
        final int pill = argb | 0xFF000000;
        final double whiteContrast = calculateContrast(Color.WHITE, pill);
        if (whiteContrast >= MIN_WHITE_CONTRAST) {
            return Color.WHITE;
        }
        final double blackContrast = calculateContrast(Color.BLACK, pill);
        return whiteContrast >= blackContrast ? Color.WHITE : Color.BLACK;
    }

    private static double calculateContrast(int foreground, int background) {
        final double fgLum = relativeLuminance(foreground);
        final double bgLum = relativeLuminance(background);
        return (Math.max(fgLum, bgLum) + 0.05) / (Math.min(fgLum, bgLum) + 0.05);
    }

    private static double relativeLuminance(int argb) {
        return 0.2126 * linearize((argb >>> 16) & 0xFF)
                + 0.7152 * linearize((argb >>> 8) & 0xFF)
                + 0.0722 * linearize(argb & 0xFF);
    }

    private static double linearize(int channel) {
        final double value = channel / 255.0;
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }

    /**
     * Writes left, top, right and bottom of the pill, box and clip in pixels into {@code out}.
     *
     * @return False if the tab is too small for the insets.
     */
    static boolean computeBounds(float widthPx, float heightPx, float density, float fontScale, float[] out) {
        final float insetX = BOX_INSET_X_DP * density;
        final float targetPx = Math.max(
                heightPx * SHAPE_HEIGHT_FRACTION,
                (TEXT_HEIGHT_DP * fontScale + TEXT_PAD_DP) * density);
        final float insetY = Math.max(MIN_INSET_Y_DP * density, (heightPx - targetPx) / 2f);
        if (widthPx <= insetX * 2f || heightPx <= insetY * 2f) {
            return false;
        }
        out[0] = insetX;
        out[1] = insetY;
        out[2] = widthPx - insetX;
        out[3] = heightPx - insetY;
        return true;
    }

    /**
     * Injection point.
     */
    public static float getIndicatorHeight(float original) {
        // Compose clamps this to the row height.
        return FILLED ? INDICATOR_HEIGHT_DP : original;
    }

    /**
     * Injection point.
     */
    public static float getIndicatorEdge(float original, float full) {
        return FILLED ? full : original;
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Object getIndicatorModifier(@Nullable Modifier modifier, long color) {
        if (!FILLED || modifier == null) {
            return modifier;
        }
        try {
            return modifier.patch_drawWithContent(new IndicatorPillDraw(color));
        } catch (Exception ex) {
            Logger.printException(() -> "getIndicatorModifier failure", ex);
            return modifier;
        }
    }

    /**
     * Injection point.
     */
    public static long getLabelColor(long color, boolean selected) {
        if (!FILLED || !selected) {
            return color;
        }
        try {
            if (ThemePatch.isNotSrgb(color)) {
                return color;
            }
            selectedColor = color;
            return getContrastingLabelColor((int) (color >>> 32)) == Color.WHITE
                    ? COLOR_WHITE
                    : COLOR_BLACK;
        } catch (Exception ex) {
            Logger.printException(() -> "getLabelColor failure", ex);
            return color;
        }
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Object getTabModifier(@Nullable Modifier modifier, boolean selected) {
        if (!FILLED || modifier == null) {
            return modifier;
        }
        try {
            if (GLASS_TABS.contains(modifier)) {
                return modifier;
            }
            return modifier.patch_drawWithContent(selected ? SELECTED_CLIP : UNSELECTED_BOX);
        } catch (Exception ex) {
            Logger.printException(() -> "getTabModifier failure", ex);
            return modifier;
        }
    }

    /**
     * Injection point.
     */
    public static float getHomeRowHeight(float original) {
        if (!FILLED) {
            return original;
        }
        try {
            return GlassNavigationBarTopTabs.isEnabled()
                    ? original
                    : original + HOME_ROW_EXTRA_HEIGHT_DP;
        } catch (Exception ex) {
            Logger.printException(() -> "getHomeRowHeight failure", ex);
            return original;
        }
    }

    /**
     * Injection point.
     */
    public static float getHomeTabTopPadding(float original) {
        return FILLED ? 0f : original;
    }
}
