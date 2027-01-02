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

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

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
        REDDIT(false, false),
        FILLED(true, false),
        GLASS(false, true),
        GLASS_FILLED(true, true);

        /**
         * If the selected tab is in a solid pill.
         */
        public final boolean filled;
        /**
         * If the Home tabs in the top bar are on a glass capsule.
         */
        public final boolean glass;

        TabStyle(boolean filled, boolean glass) {
            this.filled = filled;
            this.glass = glass;
        }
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

    private static final boolean FILLED =
            isPatchIncluded() && Settings.TAB_STYLE.get().filled;

    private static final Set<Object> GLASS_TABS =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<Object> TOP_BAR_TABS =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static long selectedColor;

    private static final Paint BOX_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path CLIP_PATH = new Path();
    private static final RectF CLIP_RECT = new RectF();
    private static final float[] SHAPE_BOUNDS = new float[4];

    private static final TabClipDraw SELECTED_CLIP = new TabClipDraw(false, false);
    private static final TabClipDraw UNSELECTED_BOX = new TabClipDraw(true, false);
    private static final TabClipDraw TOP_BAR_SELECTED_CLIP = new TabClipDraw(false, true);
    private static final TabClipDraw TOP_BAR_UNSELECTED_BOX = new TabClipDraw(true, true);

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
        private static final int NOT_SAVED = -1;

        private final boolean drawBox;
        private final boolean topBar;

        TabClipDraw(boolean drawBox, boolean topBar) {
            this.drawBox = drawBox;
            this.topBar = topBar;
        }

        @Override
        @Nullable
        public Object invoke(ContentDrawScope scope) {
            Canvas canvas = null;
            int saveCount = NOT_SAVED;
            try {
                final long size = scope.patch_getSize();
                final float w = unpackFirst(size);
                final float h = unpackSecond(size);
                final float density = ComposeUtils.getDensity();
                final float fontScale = Resources.getSystem().getConfiguration().fontScale;
                final boolean hasBounds = topBar
                        ? computeBounds(w, h, density, fontScale,
                                GlassNavigationBarTopTabs.getHeightPercent(),
                                GlassNavigationBarTopTabs.getButtonHeightPx(density),
                                SHAPE_BOUNDS)
                        : computeBounds(w, h, density, fontScale, SHAPE_BOUNDS);
                if (hasBounds) {
                    CLIP_RECT.set(SHAPE_BOUNDS[0], SHAPE_BOUNDS[1], SHAPE_BOUNDS[2], SHAPE_BOUNDS[3]);
                    final float radius = drawBox
                            ? BOX_CORNER_DP * density
                            : Math.min(CLIP_RECT.width(), CLIP_RECT.height()) / 2f;
                    CLIP_PATH.rewind();
                    CLIP_PATH.addRoundRect(CLIP_RECT, radius, radius, Path.Direction.CW);
                    canvas = scope.patch_getCanvas().patch_getNativeCanvas();
                    saveCount = canvas.save();
                    canvas.clipPath(CLIP_PATH);
                    if (drawBox) {
                        BOX_PAINT.setColor(getBoxColor(Utils.isDarkModeEnabled()));
                        canvas.drawRoundRect(CLIP_RECT, radius, radius, BOX_PAINT);
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "TabClipDraw failure", ex);
            }

            try {
                scope.patch_drawContent();
            } finally {
                if (saveCount != NOT_SAVED) {
                    canvas.restoreToCount(saveCount);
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

    /**
     * @return The style without the parts that the included patches or this app version do not support.
     */
    public static TabStyle getSupportedStyle(TabStyle style) {
        final boolean filled = style.filled && isPatchIncluded();
        final boolean glass = style.glass && GlassNavigationBarPatch.isPatchIncluded()
                && GlassNavigationBarPatch.isSearchButtonSupported();
        if (filled) {
            return glass ? TabStyle.GLASS_FILLED : TabStyle.FILLED;
        }
        return glass ? TabStyle.GLASS : TabStyle.REDDIT;
    }

    static boolean isFilled() {
        return FILLED;
    }

    static boolean isPreviewFilled() {
        return isPatchIncluded() && Settings.TAB_STYLE.get().filled;
    }

    static long getSelectedColor() {
        return selectedColor;
    }

    private static void markTab(Set<Object> set, @Nullable Object modifier) {
        if (modifier == null) {
            return;
        }
        // WeakHashMap keeps the old key instance on overwrite, so remove any equal entry first.
        set.remove(modifier);
        set.add(modifier);
    }

    static void markGlassTab(@Nullable Object modifier) {
        markTab(GLASS_TABS, modifier);
    }

    static void markTopBarTab(@Nullable Object modifier) {
        markTab(TOP_BAR_TABS, modifier);
    }

    static int getBoxColor(boolean darkMode) {
        return darkMode ? BOX_COLOR_DARK : BOX_COLOR_LIGHT;
    }

    /**
     * @return White if it is readable on the pill, otherwise whichever of white and black is easier to read.
     */
    @ColorInt
    static int getContrastingLabelColor(@ColorInt int pillColor) {
        final int pill = pillColor | 0xFF000000;
        final double whiteContrast = ColorUtils.calculateContrast(Color.WHITE, pill);
        return whiteContrast >= ThemePatch.MIN_TEXT_CONTRAST
                || whiteContrast >= ColorUtils.calculateContrast(Color.BLACK, pill)
                ? Color.WHITE
                : Color.BLACK;
    }

    /**
     * Writes left, top, right and bottom of the pill, box and clip in pixels into {@code out}.
     *
     * @return False if the tab is too small for the insets.
     */
    static boolean computeBounds(float widthPx, float heightPx, float density, float fontScale, float[] out) {
        return computeBounds(widthPx, heightPx, density, fontScale, 100, 0f, out);
    }

    static boolean computeBounds(float widthPx, float heightPx, float density, float fontScale,
                                 int topTabsHeightPercent, float buttonHeightPx, float[] out) {
        final float insetX = BOX_INSET_X_DP * density;
        final float targetPx = Math.max(
                heightPx * SHAPE_HEIGHT_FRACTION,
                (TEXT_HEIGHT_DP * fontScale + TEXT_PAD_DP) * density);
        final float baseInsetY = Math.max(MIN_INSET_Y_DP * density, (heightPx - targetPx) / 2f);
        if (widthPx <= insetX * 2f || heightPx <= baseInsetY * 2f) {
            return false;
        }
        final float insetY;
        if (topTabsHeightPercent > 100) {
            final float filledHeightPx = GlassNavigationBarTopTabs.getFilledTabHeight(
                    heightPx, heightPx - baseInsetY * 2f, topTabsHeightPercent, buttonHeightPx);
            insetY = (heightPx - filledHeightPx) / 2f;
        } else {
            insetY = baseInsetY;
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
            if (TOP_BAR_TABS.contains(modifier)) {
                return modifier.patch_drawWithContent(selected ? TOP_BAR_SELECTED_CLIP : TOP_BAR_UNSELECTED_BOX);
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
