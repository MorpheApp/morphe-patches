/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7136
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;

import androidx.annotation.ColorInt;
import androidx.annotation.RequiresApi;

import org.intellij.lang.annotations.Language;

import java.nio.ByteBuffer;
import java.util.Arrays;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine.Backdrop;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine.Params;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine.Style;

/**
 * Draws a shape of the heatmap of the player as liquid glass. The glass of {@link LiquidGlassEngine} is a rounded box,
 * and the heatmap is a curve, so the shader gets how far the curve is below the top of the shape at each point, and
 * bends the video along the curve.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
public final class LiquidGlassHeatmap {

    @Language("AGSL")
    private static final String HEATMAP_AGSL = """
            uniform shader content;
            uniform shader curve;
            uniform float curvePoints;
            uniform float2 nodeSize;
            uniform float2 origin;
            uniform float2 size;
            uniform float shift;
            uniform float band;
            uniform float disp;
            uniform float gloss;
            uniform float saturation;
            uniform float density;
            uniform float4 tint;

            float curveTop(float x) {
                float point = clamp(x / size.x, 0.0, 1.0) * (curvePoints - 1.0) + 0.5;
                return curve.eval(float2(point, 0.5)).a * size.y;
            }

            half3 sampleRgb(float2 uv) {
                half4 s = content.eval(clamp(uv, float2(0.5), nodeSize - float2(0.5)));
                return s.a > 0.001 ? clamp(s.rgb / s.a, half3(0.0), half3(1.0)) : half3(0.0);
            }

            // How far the light is bent by glass with the refractive index.
            float bend(float sinI, float cosI, float ior) {
                float sinT = sinI / ior;
                float cosT = sqrt(max(0.01, 1.0 - sinT * sinT));
                return (sinI * cosT - cosI * sinT) / max(cosI * cosT + sinI * sinT, 0.28);
            }

            half4 main(float2 coord) {
                float2 p = coord - origin;
                if (p.x < 0.0 || p.x > size.x || p.y > size.y) {
                    return half4(0.0);
                }

                // The distance to the curve, and the direction out of the glass.
                float room = 2.0 * density;
                float slope = (curveTop(p.x + room) - curveTop(p.x - room)) / (2.0 * room);
                float len = sqrt(1.0 + slope * slope);
                float d = (p.y - curveTop(p.x)) / len;
                float cov = smoothstep(-0.5 * density, 0.5 * density, d);
                if (cov <= 0.0) {
                    return half4(0.0);
                }
                float2 n = float2(slope, -1.0) / len;

                // The glass is flat inside, and gets steeper towards the curve.
                float edge = 1.0 - clamp(d / max(band, 1.0), 0.0, 1.0);
                float steep = edge / max(sqrt(max(0.0, 1.0 - edge * edge)), 0.24);
                float sinI = min(steep * inversesqrt(1.0 + steep * steep), 0.96);
                float cosI = sqrt(1.0 - sinI * sinI);
                float thick = shift * 1.48 * edge * edge * (0.35 + 0.65 * edge);
                float spread = clamp(disp / max(shift, 1.0) * 0.48, 0.0, 0.14);
                half3 rgb = half3(
                        sampleRgb(coord - n * thick * bend(sinI, cosI, 1.52 - spread)).r,
                        sampleRgb(coord - n * thick * bend(sinI, cosI, 1.52)).g,
                        sampleRgb(coord - n * thick * bend(sinI, cosI, 1.52 + spread)).b);

                half luma = dot(rgb, half3(0.2126, 0.7152, 0.0722));
                rgb = clamp(mix(half3(luma), rgb, half(saturation)), half3(0.0), half3(1.0));
                rgb = mix(rgb, half3(tint.rgb), half(tint.a));

                // The lit rim along the curve, and the light that gathers inside it.
                float rim = 1.0 - smoothstep(0.0, 1.3 * density, abs(d - 0.8 * density));
                float inner = 1.0 - smoothstep(0.0, 5.0 * density, d);
                float light = clamp((rim * (0.36 + 0.30 * abs(n.y)) + inner * 0.14) * gloss, 0.0, 0.78);
                rgb = mix(rgb, half3(1.0), half(light));

                return half4(rgb * half(cov), half(cov));
            }
            """;

    /**
     * How many points of the curve the shader gets. It connects them, and the curve of the app is smooth.
     */
    private static final int CURVE_POINTS = 256;
    /**
     * How far the lines the curve is read from can be from it, in pixels.
     */
    private static final float CURVE_ERROR = 0.5f;

    private static final Params PARAMS = new Params();
    private static final Rect AREA = new Rect();
    private static final float[] CURVE = new float[CURVE_POINTS];

    private static RuntimeShader shader;
    private static boolean shaderFailed;

    private final RenderNode glass = new RenderNode("LiquidGlassHeatmap");
    /**
     * Keeps the drawn glass, as for the other liquid glass.
     */
    private final RenderNode layer = new RenderNode("LiquidGlassHeatmapLayer");

    public LiquidGlassHeatmap() {
        layer.setUseCompositingLayer(true, null);
    }

    /**
     * @param path  A shape of the heatmap, with the curve at its top and a flat bottom.
     * @param shape The part of the shape that is shown, on the canvas.
     * @param tint  The color the glass is tinted with, or transparent.
     * @param video Draws the video on a canvas that starts where the canvas starts.
     * @return If the glass was drawn.
     */
    public boolean draw(Canvas canvas, Path path, RectF shape, @ColorInt int tint, float density, Backdrop video) {
        if (shaderFailed || !canvas.isHardwareAccelerated() || shape.isEmpty()) return false;

        try {
            PARAMS.setLook(Style.BUTTON, shape.height(), density);
            PARAMS.getArea(shape, density, AREA);
            glass.setRenderEffect(createEffect(path, shape, tint, density));
            glass.setPosition(0, 0, AREA.width(), AREA.height());
            RecordingCanvas recording = glass.beginRecording();
            try {
                recording.translate(-AREA.left, -AREA.top);
                video.draw(recording);
            } finally {
                glass.endRecording();
            }

            layer.setPosition(AREA);
            RecordingCanvas layerCanvas = layer.beginRecording();
            try {
                layerCanvas.drawRenderNode(glass);
            } finally {
                layer.endRecording();
            }
            canvas.drawRenderNode(layer);
            return true;
        } catch (Exception ex) {
            // Not tried again for each frame.
            shaderFailed = true;
            Logger.printException(() -> "Liquid glass heatmap failure", ex);
            return false;
        }
    }

    private static RenderEffect createEffect(Path path, RectF shape, @ColorInt int tint, float density) {
        if (shader == null) shader = new RuntimeShader(HEATMAP_AGSL);

        // The effect keeps the values and the curve the shader has now.
        shader.setInputShader("curve", createCurve(path, shape));
        shader.setFloatUniform("curvePoints", CURVE_POINTS);
        shader.setFloatUniform("nodeSize", AREA.width(), AREA.height());
        shader.setFloatUniform("origin", shape.left - AREA.left, shape.top - AREA.top);
        shader.setFloatUniform("size", shape.width(), shape.height());
        shader.setFloatUniform("shift", PARAMS.shiftPx);
        shader.setFloatUniform("band", PARAMS.bandPx);
        shader.setFloatUniform("disp", PARAMS.dispPx);
        shader.setFloatUniform("gloss", PARAMS.glossScale);
        shader.setFloatUniform("saturation", PARAMS.vibrance);
        shader.setFloatUniform("density", density);
        shader.setFloatUniform("tint", Color.red(tint) / 255f, Color.green(tint) / 255f, Color.blue(tint) / 255f,
                Color.alpha(tint) / 255f);
        return RenderEffect.createRuntimeShaderEffect(shader, "content");
    }

    /**
     * @return How far the curve is below the top of the shape at each point, in parts of the height of the shape.
     */
    private static Shader createCurve(Path path, RectF shape) {
        Arrays.fill(CURVE, shape.bottom);
        // For each point: how far it is along the path, x and y.
        final float[] points = path.approximate(CURVE_ERROR);
        final float pointsPerPixel = (CURVE_POINTS - 1) / shape.width();
        for (int i = 3; i < points.length; i += 3) {
            final boolean forward = points[i - 2] <= points[i + 1];
            final int start = forward ? i - 3 : i;
            final int end = forward ? i : i - 3;
            final float startX = (points[start + 1] - shape.left) * pointsPerPixel;
            final float endX = (points[end + 1] - shape.left) * pointsPerPixel;
            final float startY = points[start + 2];
            final float endY = points[end + 2];
            final int last = Math.min(CURVE_POINTS - 1, (int) Math.floor(endX));
            for (int x = Math.max(0, (int) Math.ceil(startX)); x <= last; x++) {
                final float y = endX > startX
                        ? startY + (endY - startY) * (x - startX) / (endX - startX)
                        : Math.min(startY, endY);
                CURVE[x] = Math.min(CURVE[x], y);
            }
        }

        ByteBuffer pixels = ByteBuffer.allocate(CURVE_POINTS);
        for (float y : CURVE) {
            pixels.put((byte) Math.round(LiquidGlassEngine.clamp((y - shape.top) / shape.height(), 0, 1) * 255));
        }
        pixels.rewind();
        // Only alpha, which is not changed by the colors of the display.
        Bitmap curve = Bitmap.createBitmap(CURVE_POINTS, 1, Bitmap.Config.ALPHA_8);
        curve.copyPixelsFromBuffer(pixels);
        BitmapShader curveShader = new BitmapShader(curve, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        // noinspection WrongConstant // Suppress bogus IDE warning.
        curveShader.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
        return curveShader;
    }
}
