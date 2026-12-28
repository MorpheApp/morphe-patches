/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5272
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.utils;

import android.graphics.Canvas;

import androidx.annotation.Nullable;

import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import kotlin.jvm.functions.Function1;

/**
 * Access to obfuscated Compose classes of the app.
 * <p>
 * Implementations of Function1 must not be lambdas, because the extension shrinker removes the
 * invoke method of lambda classes as it is only called by app code. They also must not be
 * created by a class that the settings load, because Function1 is obfuscated in Reddit 2026.10.0.
 */
public final class ComposeUtils {

    /**
     * Compose Canvas.
     */
    public interface ComposeCanvas {
        // Methods are added during patching.
        Canvas patch_getNativeCanvas();

        void patch_setNativeCanvas(Canvas canvas);
    }

    /**
     * Compose ContentDrawScope. Sizes, offsets and corner radii are two packed floats.
     */
    public interface ContentDrawScope {
        // Methods are added during patching.
        ComposeCanvas patch_getCanvas();

        long patch_getSize();

        void patch_drawContent();

        void patch_drawRoundRect(long color, long topLeft, long size, long cornerRadius);
    }

    /**
     * Compose Modifier.
     */
    public interface Modifier {
        // Methods are added during patching.
        Object patch_drawWithContent(Function1<?, ?> draw);

        Object patch_offset(float x, float y);

        Object patch_padding(float start, float top, float end, float bottom);

        /**
         * @return This modifier followed by the other modifier.
         */
        Object patch_then(Object other);

        /**
         * Available only with 2026.43.0+
         */
        Object patch_windowInsetsPadding(WindowInsets insets);

        /**
         * graphicsLayer(block), where the block gets a GraphicsLayerScope. Available only with 2026.40.0+
         */
        Object patch_graphicsLayer(Function1<?, ?> block);

        /**
         * graphicsLayer(shape = shape, clip = true). Available only with 2026.45.0+
         */
        Object patch_clip(Object shape);

        /**
         * Available only with 2026.40.0+
         */
        Object patch_onGloballyPositioned(Function1<?, ?> callback);

        /**
         * wrapContentHeight(BiasAlignment.Vertical(alignmentBias), unbounded). Available only with 2026.40.0+
         */
        Object patch_wrapContentHeight(float alignmentBias, boolean unbounded);

        /**
         * Available only with 2026.40.0+
         */
        Object patch_requiredHeight(float heightDp);
    }

    /**
     * Compose LayoutCoordinates. Interface added during patching.
     * Offsets and sizes are two packed values. Available only with 2026.40.0+
     */
    public interface LayoutCoordinates {
        @Nullable
        LayoutCoordinates patch_getParent();

        long patch_localPositionOf(LayoutCoordinates child, long relativeToChild);

        long patch_positionInParent();

        boolean patch_isAttached();

        long patch_getSize();
    }

    /**
     * Compose WindowInsets.
     */
    public interface WindowInsets {
        // Methods are added during patching.

        /**
         * Available only with 2026.43.0+
         *
         * @return Top inset in pixels.
         */
        int patch_getTop();
    }

    /**
     * Compose MutableState.
     */
    public interface MutableState {
        // Methods are added during patching.
        Object patch_getValue();

        void patch_setValue(Object value);
    }

    /**
     * A callback for Compose that logs its errors.
     */
    public static final class Callback<T> implements Function1<T, Object> {
        private final String name;
        private final Consumer<T> action;

        /**
         * @param name Name of the callback in the log.
         */
        public Callback(String name, Consumer<T> action) {
            this.name = name;
            this.action = action;
        }

        @Override
        @Nullable
        public Object invoke(T value) {
            try {
                action.accept(value);
            } catch (Exception ex) {
                Logger.printException(() -> name + " failure", ex);
            }
            return null;
        }
    }

    /**
     * A callback for {@link Modifier#patch_drawWithContent} that draws behind the content.
     * The content is drawn even if this fails.
     */
    public static final class DrawBehind implements Function1<ContentDrawScope, Object> {
        private final Callback<ContentDrawScope> draw;

        /**
         * @param name Name of the callback in the log.
         */
        public DrawBehind(String name, Consumer<ContentDrawScope> draw) {
            this.draw = new Callback<>(name, draw);
        }

        @Override
        @Nullable
        public Object invoke(ContentDrawScope scope) {
            draw.invoke(scope);
            scope.patch_drawContent();
            return null;
        }
    }

    private ComposeUtils() {
    }

    public static float getDensity() {
        return Utils.getContext().getResources().getDisplayMetrics().density;
    }

    public static long pack(float first, float second) {
        return ((long) Float.floatToRawIntBits(first) << 32)
                | (Float.floatToRawIntBits(second) & 0xFFFFFFFFL);
    }

    public static float unpackFirst(long packed) {
        return Float.intBitsToFloat((int) (packed >>> 32));
    }

    public static float unpackSecond(long packed) {
        return Float.intBitsToFloat((int) packed);
    }

    /**
     * @return The empty Modifier (Modifier.Companion), as a {@link Modifier}.
     */
    @SuppressWarnings("SameReturnValue")
    @Nullable
    public static Object getEmptyModifier() {
        return null; // Modified during patching.
    }

    /**
     * Weight modifier of a row or column child. Available only with 2026.45.0+
     */
    @SuppressWarnings("SameReturnValue")
    @Nullable
    public static Object newWeightModifier(float weight, boolean fill) {
        return null; // Modified during patching.
    }

    /**
     * @return RoundedCornerShape(dp). Available only with 2026.45.0+
     */
    @SuppressWarnings("SameReturnValue")
    @Nullable
    public static Object newRoundedCornerShape(float dp) {
        return null; // Modified during patching.
    }

    /**
     * @return mutableStateOf(value), as a {@link MutableState}. Available only with 2026.40.0+
     */
    @SuppressWarnings("SameReturnValue")
    @Nullable
    public static Object newMutableState(@Nullable Object value) {
        return null; // Modified during patching.
    }
}
