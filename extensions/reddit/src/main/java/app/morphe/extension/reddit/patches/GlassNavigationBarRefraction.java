/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5907
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.reddit.utils.ComposeUtils.getDensity;

import android.graphics.Canvas;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.os.Build;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import org.intellij.lang.annotations.Language;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;

/**
 * Edge refraction shader for frosted glass shapes on Android 13+.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
final class GlassNavigationBarRefraction {

    private static final float MAX_SHIFT_DP = 12f;
    private static final float BAND_DP = 20f;

    @Language("AGSL")
    private static final String AGSL =
            """
                    uniform shader content;
                    uniform float2 origin;
                    uniform float2 size;
                    uniform float radius;
                    uniform float shift;
                    uniform float band;
                    float sdRoundRect(float2 p, float2 halfSize, float r) {
                        float2 q = abs(p) - halfSize + float2(r);
                        return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
                    }
                    half4 main(float2 coord) {
                        float2 halfSize = size * 0.5;
                        float2 p = coord - origin - halfSize;
                        float d = sdRoundRect(p, halfSize, radius);
                        if (d > 0.0 || d < -band) {
                            return content.eval(coord);
                        }
                        float dx = sdRoundRect(p + float2(1.0, 0.0), halfSize, radius)
                                 - sdRoundRect(p - float2(1.0, 0.0), halfSize, radius);
                        float dy = sdRoundRect(p + float2(0.0, 1.0), halfSize, radius)
                                 - sdRoundRect(p - float2(0.0, 1.0), halfSize, radius);
                        float2 grad = float2(dx, dy);
                        float len = length(grad);
                        float2 n = len > 1e-4 ? grad / len : float2(0.0);
                        float t = 1.0 + d / band;
                        float bump = sin(3.14159265 * t);
                        return content.eval(coord + n * (shift * bump));
                    }
                    """;

    private static final float SHIFT_PX;
    private static final int MARGIN_PX;
    private static final float BAND_PX;

    static final Layer BAR = new Layer("morphe_glass_bar_refraction");
    static final Layer BUTTON = new Layer("morphe_glass_button_refraction");

    private static final int TOP_BAR_POOL_SIZE = 4;
    private static final Layer[] TOP_BAR_POOL = new Layer[TOP_BAR_POOL_SIZE];
    private static long topBarUseCounter;

    private static boolean shaderFailed;

    static {
        final float density = getDensity();
        final int refraction = SeekBarPreference.clampToRange(Settings.GLASS_NAVIGATION_BAR_REFRACTION);
        SHIFT_PX = computeShiftPx(refraction);
        MARGIN_PX = computeMarginPx(SHIFT_PX);
        BAND_PX = BAND_DP * density;
    }

    static float computeShiftPx(int refractionPercent) {
        return refractionPercent / 100f * MAX_SHIFT_DP * getDensity();
    }

    static int computeMarginPx(float shiftPx) {
        return (int) Math.ceil(shiftPx);
    }

    /**
     * Per-shape render node that refracts a blurred source render node through the AGSL shader.
     */
    static final class Layer {
        private final RenderNode node;
        private float shiftPx;
        private int marginPx;
        @Nullable
        private RuntimeShader shader;
        private float sourceLeft;
        private float sourceTop;
        private float width;
        private float height;
        private float radius;
        private boolean recorded;
        private long lastUsed;

        private Layer(String name) {
            this(name, SHIFT_PX, MARGIN_PX);
        }

        private Layer(String name, float shiftPx, int marginPx) {
            this.node = new RenderNode(name);
            this.shiftPx = shiftPx;
            this.marginPx = marginPx;
        }

        static Layer create(String name, float shiftPx, int marginPx) {
            return new Layer(name, shiftPx, marginPx);
        }

        void setShift(float shiftPx, int marginPx) {
            if (this.shiftPx != shiftPx || this.marginPx != marginPx) {
                this.shiftPx = shiftPx;
                this.marginPx = marginPx;
                this.recorded = false;
            }
        }

        void draw(Canvas canvas, RenderNode source, float sourceLeft, float sourceTop,
                  float width, float height, float radius) {
            if (shaderFailed || width <= 0 || height <= 0) {
                canvas.drawRenderNode(source);
                return;
            }

            if (shader == null) {
                try {
                    shader = new RuntimeShader(AGSL);
                } catch (Exception ex) {
                    Logger.printException(() -> "RuntimeShader failure", ex);
                    shaderFailed = true;
                    canvas.drawRenderNode(source);
                    return;
                }
            }

            // The display list is discarded once nothing draws the node, such as while the bar
            // is hidden or the app is in the background.
            if (!recorded
                    || !node.hasDisplayList()
                    || this.sourceLeft != sourceLeft
                    || this.sourceTop != sourceTop
                    || this.width != width
                    || this.height != height
                    || this.radius != radius) {
                final int margin = this.marginPx;
                final int nodeWidth = (int) Math.ceil(width) + 2 * margin;
                final int nodeHeight = (int) Math.ceil(height) + 2 * margin;
                node.setPosition(0, 0, nodeWidth, nodeHeight);
                RecordingCanvas recording = node.beginRecording(nodeWidth, nodeHeight);
                try {
                    recording.translate(-(sourceLeft - margin), -(sourceTop - margin));
                    recording.drawRenderNode(source);
                } finally {
                    node.endRecording();
                }

                final float minHalf = Math.min(width, height) * 0.5f;
                final float clampedRadius = Math.min(radius, minHalf);
                final float band = Math.min(minHalf, BAND_PX);
                shader.setFloatUniform("origin", (float) margin, (float) margin);
                shader.setFloatUniform("size", width, height);
                shader.setFloatUniform("radius", clampedRadius);
                shader.setFloatUniform("shift", this.shiftPx);
                shader.setFloatUniform("band", band);
                node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"));

                this.sourceLeft = sourceLeft;
                this.sourceTop = sourceTop;
                this.width = width;
                this.height = height;
                this.radius = radius;
                this.recorded = true;
            }

            canvas.translate(sourceLeft - this.marginPx, sourceTop - this.marginPx);
            canvas.drawRenderNode(node);
        }

        private boolean matchesRounded(int keyLeft, int keyTop, int keyWidth, int keyHeight) {
            return recorded
                    && Math.round(sourceLeft) == keyLeft
                    && Math.round(sourceTop) == keyTop
                    && Math.round(width) == keyWidth
                    && Math.round(height) == keyHeight;
        }
    }

    private GlassNavigationBarRefraction() {
    }

    static int getMarginPx() {
        return MARGIN_PX;
    }

    static void drawTopBar(Canvas canvas, RenderNode source, float sourceLeft, float sourceTop,
                           float width, float height, float radius) {
        if (shaderFailed || width <= 0 || height <= 0) {
            canvas.drawRenderNode(source);
            return;
        }

        final int keyLeft = Math.round(sourceLeft);
        final int keyTop = Math.round(sourceTop);
        final int keyWidth = Math.round(width);
        final int keyHeight = Math.round(height);

        Layer chosen = null;
        Layer lru = null;
        int emptyIndex = -1;
        for (int i = 0; i < TOP_BAR_POOL_SIZE; i++) {
            Layer layer = TOP_BAR_POOL[i];
            if (layer == null) {
                if (emptyIndex < 0) {
                    emptyIndex = i;
                }
            } else if (layer.matchesRounded(keyLeft, keyTop, keyWidth, keyHeight)) {
                chosen = layer;
                break;
            } else if (lru == null || layer.lastUsed < lru.lastUsed) {
                lru = layer;
            }
        }

        if (chosen == null) {
            if (emptyIndex >= 0) {
                chosen = new Layer("morphe_glass_top_bar_refraction_" + emptyIndex);
                TOP_BAR_POOL[emptyIndex] = chosen;
            } else {
                chosen = lru;
            }
        }

        chosen.lastUsed = ++topBarUseCounter;
        chosen.draw(canvas, source, sourceLeft, sourceTop, width, height, radius);
    }
}
