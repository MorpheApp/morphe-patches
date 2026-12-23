/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;

import androidx.annotation.ChecksSdkIntAtLeast;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.nio.FloatBuffer;
import java.util.Arrays;

import app.morphe.extension.shared.Logger;

/**
 * Draws liquid glass: what is behind the glass, bent near its edges, with a rim and highlights. It is drawn by a
 * shader, which needs Android 13. Before that, only {@link #drawFinish} is drawn, over a blur or a tint.
 */
public final class LiquidGlassEngine {

    private static final String LIQUID_GLASS_AGSL = """
            uniform shader content;
            uniform float2 nodeSize;
            uniform float2 origin;
            uniform float2 size;
            uniform float2 topBotRadii;
            uniform float dockedBottom;
            uniform float shift;
            uniform float band;
            uniform float disp;
            uniform float gloss;
            uniform float isDark;
            uniform float tintAlpha;
            uniform float3 tintColor;
            uniform float rimScale;
            uniform float saturation;
            uniform float4 indRect;
            uniform float indRadius;
            uniform float indAlpha;
            uniform float indZoom;
            uniform float shadowAlpha;
            uniform float shadowBlur;
            uniform float shadowOffsetY;
            uniform float density;
            uniform float hasBackdrop;
            uniform float stretchHint;
            uniform float dimAmount;
            uniform float alphaMul;
            uniform float badgeMode;
            uniform float3 touchData;

            float sdRoundedBox(float2 p, float2 halfSize, float2 tb, float dockBot) {
                float r = (p.y < 0.0) ? tb.x : tb.y;
                float2 q = abs(p) - halfSize + float2(r);
                float d = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
                if (dockBot > 0.5 && p.y > 0.0) {
                    float dSides = abs(p.x) - halfSize.x;
                    d = max(dSides, -1000.0);
                    float cornerZone = halfSize.y - tb.y;
                    if (p.y <= cornerZone) {
                        d = dSides;
                    }
                }
                return d;
            }

            float2 boxNormal(float2 p, float2 halfSize, float2 tb, float dockBot) {
                float eps = 1.0;
                float dx = sdRoundedBox(p + float2(eps, 0.0), halfSize, tb, dockBot)
                         - sdRoundedBox(p - float2(eps, 0.0), halfSize, tb, dockBot);
                float dy = sdRoundedBox(p + float2(0.0, eps), halfSize, tb, dockBot)
                         - sdRoundedBox(p - float2(0.0, eps), halfSize, tb, dockBot);
                float2 g = float2(dx, dy);
                float len = length(g);
                return len > 1e-4 ? g / len : float2(0.0, -1.0);
            }

            float sdPill(float2 p, float2 halfSize, float r) {
                float2 q = abs(p) - halfSize + float2(r);
                return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
            }

            float2 pillNormal(float2 p, float2 halfSize, float r) {
                float eps = 1.0;
                float dx = sdPill(p + float2(eps, 0.0), halfSize, r)
                         - sdPill(p - float2(eps, 0.0), halfSize, r);
                float dy = sdPill(p + float2(0.0, eps), halfSize, r)
                         - sdPill(p - float2(0.0, eps), halfSize, r);
                float2 g = float2(dx, dy);
                float len = length(g);
                return len > 1e-4 ? g / len : float2(0.0, -1.0);
            }

            half3 boostSat(half3 c, float sat) {
                half luma = dot(c, half3(0.2126, 0.7152, 0.0722));
                return clamp(mix(half3(luma), c, half(sat)), half3(0.0), half3(1.0));
            }

            half3 sampleRgb(float2 uv) {
                float2 c = clamp(uv, float2(0.5), nodeSize - float2(0.5));
                half4 s = content.eval(c);
                return s.a > 0.001 ? clamp(s.rgb / s.a, half3(0.0), half3(1.0)) : half3(0.0);
            }

            half4 main(float2 coord) {
                float2 halfSize = size * 0.5;
                float2 center = origin + halfSize;
                float2 p = coord - center;
                float d = sdRoundedBox(p, halfSize, topBotRadii, dockedBottom);

                // Smooth outer drop shadow (disabled for menus & badges where shadowAlpha == 0).
                if (d > 0.5) {
                    if (shadowAlpha <= 0.001) {
                        return half4(0.0);
                    }
                    float maxR = max(topBotRadii.x, topBotRadii.y);
                    float sd = sdRoundedBox(
                            p - float2(0.0, shadowOffsetY),
                            halfSize + float2(0.5 * density),
                            topBotRadii + float2(0.5 * density),
                            dockedBottom
                    );
                    float sf = 1.0 - smoothstep(-1.0, shadowBlur, sd);
                    float sa = sf * sf * shadowAlpha * alphaMul;
                    return half4(half3(0.0), half(sa));
                }

                float cov = clamp(0.5 - d, 0.0, 1.0);
                float2 n = boxNormal(p, halfSize, topBotRadii, dockedBottom);

                float safeBand = max(band, 1.0);
                float u = clamp(-d / safeBand, 0.0, 1.0);
                float edgeFactor = 1.0 - u;
                // Smooth convex meniscus slope tapering seamlessly from rim into optical plateau.
                float meniscus = edgeFactor * edgeFactor * (0.42 + 0.58 * (1.0 - 0.55 * edgeFactor));

                // Subtle overall convex lift on compact pills/capsules (zero warp on tall sheets).
                float centerPull = mix(0.015, 0.003, step(140.0 * density, size.y));
                float2 baseUv = coord - p * centerPull;

                float edgeRefract = shift * meniscus;
                float dispAmt = disp * edgeFactor * edgeFactor;

                half3 glassRgb;
                half localLuma = half(0.0);
                if (hasBackdrop > 0.5) {
                    float2 uvR = baseUv - n * (edgeRefract + dispAmt);
                    float2 uvG = baseUv - n * edgeRefract;
                    float2 uvB = baseUv - n * max(0.0, edgeRefract - dispAmt);

                    half r = sampleRgb(uvR).r;
                    half g = sampleRgb(uvG).g;
                    half b = sampleRgb(uvB).b;
                    half3 centerRgb = sampleRgb(baseUv);
                    localLuma = dot(centerRgb, half3(0.2126, 0.7152, 0.0722));
                    glassRgb = boostSat(half3(r, g, b), saturation);
                    if (dimAmount > 0.001) {
                        glassRgb *= half(1.0 - clamp(dimAmount, 0.0, 0.85));
                    }
                } else {
                    glassRgb = half3(tintColor);
                }

                // Dynamic local adaptivity: glass responds per-region to light vs dark content behind it.
                float localDark = mix(isDark, clamp(1.0 - float(localLuma) * 1.15, 0.0, 1.0), 0.45 * hasBackdrop);

                float adaptiveTint = tintAlpha;
                if (hasBackdrop < 0.5) {
                    // When paired over system blur (or fallback), keep tint clean instead of opaque mud.
                    adaptiveTint = clamp(tintAlpha, 0.16, 0.58);
                }
                glassRgb = mix(glassRgb, half3(tintColor), half(adaptiveTint));

                // Luminous airy clarity over bright regions; crisp contrast protection without flattening color.
                if (hasBackdrop > 0.5 && badgeMode < 0.5) {
                    float lightLift = (0.07 + 0.08 * edgeFactor) * (1.0 - localDark);
                    glassRgb = mix(glassRgb, half3(0.985, 0.992, 1.0), half(lightLift));
                }

                // Subtle inner meniscus wall depth just inside the curved perimeter.
                float rimWall = smoothstep(3.2 * density, 0.0, abs(d + 1.5 * density));
                float wallDark = mix(0.055, 0.18, localDark) * rimWall * rimScale;
                glassRgb = mix(glassRgb, half3(0.0), half(wallDark));

                // Optional nested magnifying Liquid Glass bubble (used by navbar active tab).
                if (indAlpha > 0.01) {
                    float2 indSize = indRect.zw - indRect.xy;
                    float2 indHalf = indSize * 0.5;
                    float2 indCenter = indRect.xy + indHalf;
                    float2 ip = coord - indCenter;
                    float id = sdPill(ip, indHalf, indRadius);

                    if (id > -1.0 && id < 9.5 * density) {
                        float idS = sdPill(ip - float2(0.0, 1.8 * density), indHalf, indRadius);
                        float bs = (1.0 - smoothstep(-1.0, 7.5 * density, idS)) * mix(0.08, 0.24, localDark) * indAlpha;
                        glassRgb = mix(glassRgb, half3(0.0), half(bs));
                    }

                    if (id <= 0.5) {
                        float icov = clamp(0.5 - id, 0.0, 1.0) * indAlpha;
                        float2 inorm = pillNormal(ip, indHalf, indRadius);
                        float indBand = max(min(indHalf.x, indHalf.y) * 0.75, 1.0);
                        float iu = clamp(-id / indBand, 0.0, 1.0);
                        float iEdge = 1.0 - iu;

                        half3 bubbleRgb = glassRgb;
                        if (hasBackdrop > 0.5 && indZoom > 0.5) {
                            float zoomFactor = 0.115 + 0.04 * stretchHint;
                            float2 magUv = indCenter + ip * (1.0 - zoomFactor) - inorm * (shift * 0.48 * iEdge * iEdge);
                            float iDisp = disp * 0.65 * iEdge;
                            half br = sampleRgb(magUv - inorm * iDisp).r;
                            half bg = sampleRgb(magUv).g;
                            half bb = sampleRgb(magUv + inorm * iDisp).b;
                            bubbleRgb = boostSat(half3(br, bg, bb), saturation * 1.08);
                            bubbleRgb = mix(bubbleRgb, half3(tintColor), half(adaptiveTint * 0.45));
                        }

                        float bFill = mix(0.36, 0.15, localDark);
                        half3 bTint = mix(half3(1.0), half3(0.94, 0.97, 1.0), half(localDark));
                        bubbleRgb = mix(bubbleRgb, bTint, half(bFill));

                        float indTopRel = (coord.y - indRect.y) / max(indSize.y, 1.0);
                        float bGlossBase = clamp(1.0 - indTopRel * 2.0, 0.0, 1.0);
                        float bGloss = pow(max(bGlossBase, 0.0001), 1.65) * step(0.001, bGlossBase)
                                * mix(0.46, 0.28, localDark) * gloss;
                        bubbleRgb += half3(bGloss);

                        float bRimMask = smoothstep(1.65 * density, 0.0, abs(id + 0.8 * density));
                        float bTopL = clamp(dot(inorm, float2(-0.42, -0.91)) * 0.5 + 0.5, 0.0, 1.0);
                        float bBotRBase = clamp(dot(inorm, float2(0.42, 0.91)), 0.0, 1.0);
                        float bBotR = pow(max(bBotRBase, 0.0001), 2.1) * step(0.001, bBotRBase);
                        float bRim = (0.18 + 0.64 * bTopL + 0.40 * bBotR) * mix(0.94, 0.78, localDark) * bRimMask * gloss;
                        bubbleRgb = mix(bubbleRgb, half3(1.0), half(clamp(bRim, 0.0, 1.0)));

                        glassRgb = mix(glassRgb, clamp(bubbleRgb, half3(0.0), half3(1.0)), half(icov));
                    }
                }

                // Interactive touch specular shimmer when pressed or dragged.
                float touchSpot = 0.0;
                if (touchData.z > 0.001) {
                    float tDist = length(coord - touchData.xy);
                    float tRad = max(28.0 * density, min(size.x, size.y) * 0.75);
                    touchSpot = (1.0 - smoothstep(0.0, tRad, tDist)) * touchData.z;
                    glassRgb = mix(glassRgb, half3(1.0), half(touchSpot * mix(0.24, 0.16, localDark)));
                }

                // Top specular caustic pill highlight (adapted cleanly for badges, bars, and tall menus).
                float hInsetX = min(topBotRadii.x * 0.46, size.x * 0.14);
                float hTopY = origin.y + mix(2.0, 1.1, badgeMode) * density;
                float hMaxH = mix(16.0 * density, 7.0 * density, badgeMode);
                float hHeight = min(size.y * mix(0.24, 0.34, badgeMode), hMaxH);
                float2 hHalf = float2(max(1.0, halfSize.x - hInsetX), max(1.0, hHeight * 0.5));
                float2 hCenter = float2(center.x, hTopY + hHalf.y);
                float hd = sdPill(coord - hCenter, hHalf, hHalf.y);
                float feather = mix(2.8, 1.4, badgeMode) * density;
                float hPill = 1.0 - smoothstep(-feather, feather * 0.85, hd);
                float hVertFade = clamp(1.0 - (coord.y - hTopY) / max(hHeight * 1.15, 1.0), 0.0, 1.0);
                float causticBase = mix(mix(0.60, 0.34, localDark), 0.22, badgeMode);
                float causticAlpha = hPill * (0.44 + 0.56 * hVertFade) * causticBase * gloss;
                glassRgb = mix(glassRgb, half3(1.0), half(clamp(causticAlpha, 0.0, 0.88)));

                // Soft internal bottom caustic bounce light.
                if (dockedBottom < 0.5) {
                    float relY = (coord.y - origin.y) / max(size.y, 1.0);
                    float botT = clamp((relY - 0.72) / 0.28, 0.0, 1.0);
                    float botBounce = botT * botT * edgeFactor * mix(mix(0.34, 0.20, localDark), 0.10, badgeMode) * gloss;
                    half3 bounceTint = mix(half3(1.0, 0.99, 0.97), half3(0.86, 0.93, 1.0), half(localDark));
                    glassRgb += bounceTint * half(botBounce);
                }

                // Multi-angle Schlick Fresnel rim with subtle chromatic shimmer + crisp contrast hairline.
                float rimGlowContrib = 0.0;
                if (rimScale > 0.01) {
                    float rimWidth = mix(1.95, 1.15, badgeMode) * density;
                    float rimMask = smoothstep(rimWidth, 0.0, abs(d + rimWidth * 0.45));
                    float topSpecBase = clamp(dot(n, float2(-0.44, -0.90)) * 0.5 + 0.5, 0.0, 1.0);
                    float topSpec = pow(max(topSpecBase, 0.0001), 1.35) * step(0.001, topSpecBase);
                    float oppSpecBase = clamp(dot(n, float2(0.42, 0.90)), 0.0, 1.0);
                    float oppSpec = pow(max(oppSpecBase, 0.0001), 2.15) * step(0.001, oppSpecBase);
                    float endX = abs(n.x);
                    float endSpec = pow(max(endX, 0.0001), 2.4) * step(0.001, endX) * 0.75;
                    float rimBase = mix(mix(1.0, 0.84, localDark), 0.64, badgeMode);
                    float rimInt = (0.18 + 0.78 * topSpec + 0.50 * oppSpec + endSpec + touchSpot * 0.35)
                            * rimBase * gloss * rimScale;

                    float iridT = clamp((n.x * 0.5 + 0.5) * 0.58 + (n.y * 0.5 + 0.5) * 0.42, 0.0, 1.0);
                    half3 iridColor = mix(half3(0.86, 0.96, 1.0), half3(1.0, 0.91, 0.87), half(iridT));
                    half3 rimColor = mix(half3(1.0), iridColor, half(0.34));
                    float rimBlend = clamp(rimMask * rimInt, 0.0, 1.0);
                    glassRgb = mix(glassRgb, rimColor, half(rimBlend));
                    rimGlowContrib = max(rimBlend, causticAlpha * 0.65);

                    float hairW = mix(0.95, 0.7, badgeMode) * density;
                    float hairMask = smoothstep(hairW, 0.0, abs(d + hairW * 0.35));
                    half3 hairColor = mix(half3(0.0), half3(1.0), half(localDark));
                    float hairAlpha = mix(0.075, 0.16, localDark) * hairMask * rimScale;
                    glassRgb = mix(glassRgb, hairColor, half(hairAlpha));
                }

                glassRgb = clamp(glassRgb, half3(0.0), half3(1.0));
                float outAlpha = hasBackdrop > 0.5
                        ? 1.0
                        : clamp(adaptiveTint + rimGlowContrib * 0.55 + touchSpot * 0.15, 0.0, 0.94);
                float finalA = cov * outAlpha * alphaMul;

                float bgShadowA = 0.0;
                if (shadowAlpha > 0.001) {
                    float sdEdge = sdRoundedBox(
                            p - float2(0.0, shadowOffsetY),
                            halfSize + float2(0.5 * density),
                            topBotRadii + float2(0.5 * density),
                            dockedBottom
                    );
                    float sfEdge = 1.0 - smoothstep(-1.0, shadowBlur, sdEdge);
                    bgShadowA = sfEdge * sfEdge * shadowAlpha * alphaMul * (1.0 - finalA);
                }

                float totalA = clamp(finalA + bgShadowA, 0.0, 1.0);
                return half4(glassRgb * half(finalA), half(totalA));
            }
            """;

    /**
     * If the glass shows what is behind it, bent at its edges.
     */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
    public static final boolean SUPPORTED = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;

    /**
     * How strong the glass of a kind of view is. The distances are in dp.
     *
     * @param minShift      How far the edges bend what is behind them with the least refraction.
     * @param shiftRange    How much further with the full refraction.
     * @param minBand       How wide the bent edges are with the least refraction.
     * @param bandRange     How much wider with the full refraction.
     * @param maxBand       The most width of the bent edges, in parts of the height of the glass.
     * @param dispersion    How far the colors are split at the edges with the full dispersion.
     * @param gloss         How bright the highlights are, in parts of the setting.
     */
    public record Style(float minShift, float shiftRange, float minBand, float bandRange, float maxBand,
                        float dispersion, float gloss) {
        static final Style BAR = new Style(4, 16, 16, 10, 0.48f, 3.4f, 1);
        static final Style MENU = new Style(3, 12, 18, 10, 0.30f, 2.6f, 0.90f);
        static final Style BADGE = new Style(1.5f, 5.5f, 6, 4, 0.45f, 1.5f, 0.85f);
    }

    /**
     * How a glass is drawn. Reused for each drawing.
     */
    public static final class Params {
        private static final float MARGIN_DP = 4;

        public float topRadius;
        public float bottomRadius;
        /**
         * If the glass goes on below its bottom edge, so that edge is not lit.
         */
        public boolean dockedBottom;
        public boolean isDark;
        public boolean badgeMode;
        public int tintColor;
        public float tintAlpha;
        /**
         * The radius of the blur, in pixels, or 0 if what is behind the glass is drawn blurred already.
         */
        public float frostPx;
        public float glossScale;
        public float rimScale;
        public float vibrance;
        public float shiftPx;
        public float bandPx;
        public float dispPx;
        public float shadowAlpha;
        public float shadowBlurPx;
        public float shadowOffsetY;
        public float dimAmount;
        public float alphaMul;
        /**
         * The bubble of the selected button, or null.
         */
        @Nullable
        public RectF indicator;
        public float indRadius;
        public boolean indZoom;
        /**
         * How much the bubble is stretched while it moves, from 0 to 1.
         */
        public float stretchHint;
        public float touchX;
        public float touchY;
        /**
         * How bright the glass is where it is touched, or 0.
         */
        public float touchGlow;

        /**
         * Sets the look from the settings, without a shadow, a bubble or a touch.
         *
         * @param height The height of the glass.
         */
        public void setLook(Style style, float height, float density) {
            final float refraction = LiquidGlassSettings.refractionPercent / 100f;
            shiftPx = refraction <= 0 ? 0 : (style.minShift + style.shiftRange * refraction) * density;
            bandPx = Math.min(height * style.maxBand, (style.minBand + style.bandRange * refraction) * density);
            dispPx = style.dispersion * LiquidGlassSettings.dispersionPercent / 100f * density;
            frostPx = LiquidGlassSettings.blurDp * density;
            glossScale = LiquidGlassSettings.glossPercent / 100f * style.gloss;
            vibrance = LiquidGlassSettings.vibrancePercent / 100f;
            rimScale = 1;
            dockedBottom = false;
            badgeMode = false;
            shadowAlpha = 0;
            shadowBlurPx = 0;
            shadowOffsetY = 0;
            dimAmount = 0;
            alphaMul = 1;
            indicator = null;
            stretchHint = 0;
            touchGlow = 0;
        }

        public void setRadius(float radius) {
            topRadius = radius;
            bottomRadius = radius;
        }

        /**
         * @param out Set to the glass with the room around it that its shadow covers and its edges show.
         */
        public void getArea(RectF shape, float density, Rect out) {
            final int margin = (int) Math.ceil(MARGIN_DP * density
                    + Math.max(shiftPx + dispPx + frostPx, shadowBlurPx + shadowOffsetY));
            shape.roundOut(out);
            out.inset(-margin, -margin);
        }
    }

    /**
     * Draws what is behind a glass.
     */
    public interface Backdrop {
        /**
         * @param canvas A canvas that starts where the canvas of the glass starts.
         */
        void draw(Canvas canvas);
    }

    /**
     * The uniforms of the shader, and how many values each has, in the order {@link Surface#setValues} sets them.
     */
    private static final String[] UNIFORMS = {
            "nodeSize", "origin", "size", "topBotRadii", "dockedBottom", "shift", "band", "disp", "gloss", "isDark",
            "tintAlpha", "tintColor", "rimScale", "saturation", "indRect", "indRadius", "indAlpha", "indZoom",
            "shadowAlpha", "shadowBlur", "shadowOffsetY", "density", "hasBackdrop", "stretchHint", "dimAmount",
            "alphaMul", "badgeMode", "touchData"
    };
    private static final int[] UNIFORM_SIZES = {
            2, 2, 2, 2, 1, 1, 1, 1, 1, 1,
            1, 3, 1, 1, 4, 1, 1, 1,
            1, 1, 1, 1, 1, 1, 1,
            1, 1, 3
    };
    private static final int UNIFORM_VALUES = Arrays.stream(UNIFORM_SIZES).sum();

    /**
     * One glass on the screen, with the shader effect it was last drawn with. Main thread.
     */
    public static final class Surface {
        private static boolean shaderFailed;

        @Nullable
        private Nodes nodes;
        private float[] shownValues = new float[UNIFORM_VALUES];
        private float[] values = new float[UNIFORM_VALUES];
        private float shownFrost = Float.NaN;

        /**
         * Draws the glass.
         *
         * @param shape    The glass, on the canvas.
         * @param area     The part of the canvas the glass covers or shows, see {@link Params#getArea}.
         * @param backdrop Draws what is behind the glass. If null, only the tint and the highlights are drawn, and
         *                 what is on the canvas shows through.
         * @return If the glass was drawn, which needs Android 13.
         */
        public boolean render(Canvas canvas, RectF shape, Rect area, float density, Params params,
                              @Nullable Backdrop backdrop) {
            if (!SUPPORTED || shaderFailed || !canvas.isHardwareAccelerated()
                    || shape.width() <= 0 || shape.height() <= 0 || area.isEmpty()) {
                return false;
            }
            try {
                draw(canvas, shape, area, density, params, backdrop);
                return true;
            } catch (Exception ex) {
                Logger.printException(() -> "Liquid glass failure", ex);
                return false;
            }
        }

        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        private void draw(Canvas canvas, RectF shape, Rect area, float density, Params params,
                          @Nullable Backdrop backdrop) {
            if (nodes == null) nodes = new Nodes();
            RenderNode renderNode = nodes.glass;

            setValues(shape, area, density, params, backdrop != null);
            // Without something behind the glass there is nothing to blur.
            final float frost = backdrop == null ? 0 : params.frostPx;
            if (frost != shownFrost || !Arrays.equals(values, shownValues)) {
                renderNode.setRenderEffect(Shaders.createEffect(values, frost));
                shownFrost = frost;
                float[] drawn = values;
                values = shownValues;
                shownValues = drawn;
            }

            renderNode.setPosition(0, 0, area.width(), area.height());
            RecordingCanvas recording = renderNode.beginRecording();
            try {
                if (backdrop == null) {
                    // An empty node would not be drawn at all.
                    recording.drawColor(EMPTY_BACKDROP_COLOR);
                } else {
                    recording.translate(-area.left, -area.top);
                    backdrop.draw(recording);
                }
            } finally {
                renderNode.endRecording();
            }

            RenderNode layer = nodes.layer;
            layer.setPosition(area);
            RecordingCanvas layerCanvas = layer.beginRecording();
            try {
                layerCanvas.drawRenderNode(renderNode);
            } finally {
                layer.endRecording();
            }
            canvas.drawRenderNode(layer);
        }

        private void setValues(RectF shape, Rect area, float density, Params params, boolean hasBackdrop) {
            final float maxRadius = Math.min(shape.width(), shape.height()) / 2;
            FloatBuffer buffer = FloatBuffer.wrap(values)
                    .put(area.width()).put(area.height())
                    .put(shape.left - area.left).put(shape.top - area.top)
                    .put(shape.width()).put(shape.height())
                    .put(clamp(params.topRadius, 0, maxRadius)).put(clamp(params.bottomRadius, 0, maxRadius))
                    .put(toFloat(params.dockedBottom))
                    .put(params.shiftPx)
                    .put(params.bandPx)
                    .put(params.dispPx)
                    .put(params.glossScale)
                    .put(toFloat(params.isDark))
                    .put(params.tintAlpha)
                    .put(Color.red(params.tintColor) / 255f)
                    .put(Color.green(params.tintColor) / 255f)
                    .put(Color.blue(params.tintColor) / 255f)
                    .put(params.rimScale)
                    .put(params.vibrance);
            RectF indicator = params.indicator;
            if (indicator != null && !indicator.isEmpty()) {
                buffer.put(indicator.left - area.left).put(indicator.top - area.top)
                        .put(indicator.right - area.left).put(indicator.bottom - area.top)
                        .put(params.indRadius)
                        .put(1)
                        .put(toFloat(params.indZoom));
            } else {
                buffer.put(0).put(0).put(0).put(0).put(0).put(0).put(0);
            }
            buffer.put(params.shadowAlpha)
                    .put(params.shadowBlurPx)
                    .put(params.shadowOffsetY)
                    .put(density)
                    .put(toFloat(hasBackdrop))
                    .put(params.stretchHint)
                    .put(params.dimAmount)
                    .put(clamp(params.alphaMul, 0, 1))
                    .put(toFloat(params.badgeMode));
            if (params.touchGlow > 0) {
                buffer.put(params.touchX - area.left).put(params.touchY - area.top).put(clamp(params.touchGlow, 0, 1));
            } else {
                buffer.put(0).put(0).put(0);
            }
        }

        private static float toFloat(boolean value) {
            return value ? 1 : 0;
        }
    }

    /**
     * The node that is drawn with the shader, and the layer it is drawn in.
     * <p>
     * If only a part of the window is drawn again, the effect of a node is only given what is behind that part, and the
     * shader reads black where the glass bends in something from outside of it. The layer keeps the drawn glass, so a
     * change next to the glass or over it does not draw the glass again.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private static final class Nodes {
        final RenderNode glass = new RenderNode("LiquidGlass");
        final RenderNode layer = new RenderNode("LiquidGlassLayer");

        Nodes() {
            layer.setUseCompositingLayer(true, null);
        }
    }

    private static final int EMPTY_BACKDROP_COLOR = 0x01000000;

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private static final class Shaders {
        /**
         * Shared by every glass, as an effect keeps the values the shader had when the effect was created.
         */
        @Nullable
        private static RuntimeShader shader;

        static RenderEffect createEffect(float[] values, float blurRadius) {
            RuntimeShader liquid = shader;
            if (liquid == null) {
                try {
                    liquid = new RuntimeShader(LIQUID_GLASS_AGSL);
                } catch (IllegalArgumentException ex) {
                    // The shader is not tried again.
                    Surface.shaderFailed = true;
                    throw ex;
                }
                shader = liquid;
            }
            int offset = 0;
            for (int i = 0; i < UNIFORMS.length; i++) {
                final int end = offset + UNIFORM_SIZES[i];
                liquid.setFloatUniform(UNIFORMS[i], Arrays.copyOfRange(values, offset, end));
                offset = end;
            }
            RenderEffect effect = RenderEffect.createRuntimeShaderEffect(liquid, "content");
            return blurRadius <= 0 ? effect : RenderEffect.createChainEffect(effect,
                    RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP));
        }
    }

    private static final Paint FINISH_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF FINISH_BOUNDS = new RectF();
    private static final Path FINISH_PATH = new Path();
    private static final Matrix FINISH_MATRIX = new Matrix();
    /**
     * From the top to the bottom of a square of one pixel.
     */
    private static final Shader FADE_DOWN = new LinearGradient(0, 0, 0, 1,
            Color.WHITE, Color.TRANSPARENT, Shader.TileMode.CLAMP);
    /**
     * From the top left to the bottom right of a square of one pixel.
     */
    private static final Shader RIM_DARK = createRim(0.62f, 0.12f, 0.42f);
    private static final Shader RIM_LIGHT = createRim(0.94f, 0.34f, 0.80f);

    private static Shader createRim(float start, float middle, float end) {
        return new LinearGradient(0, 0, 1, 1,
                new int[]{withAlpha(Color.WHITE, start), withAlpha(0xFFD8F0FF, middle), withAlpha(0xFFFFF1E6, end)},
                new float[]{0, 0.48f, 1}, Shader.TileMode.CLAMP);
    }

    /**
     * Draws the highlight at the top and the lit rim over a shape whose background is already drawn, for glass that
     * the shader does not draw.
     */
    public static void drawFinish(Canvas canvas, RectF shape, float radius, boolean isDark, boolean badgeMode,
                                  float glossScale, float rimScale, float alpha, float density) {
        if (shape.isEmpty() || glossScale <= 0) return;

        final int saveCount = canvas.save();
        FINISH_PATH.rewind();
        FINISH_PATH.addRoundRect(shape, radius, radius, Path.Direction.CW);
        canvas.clipPath(FINISH_PATH);

        final float insetX = Math.min(radius * 0.45f, shape.width() * 0.14f);
        final float top = shape.top + (badgeMode ? 1.2f : 2.2f) * density;
        final float height = Math.min(shape.height() * (badgeMode ? 0.34f : 0.24f), (badgeMode ? 7 : 15) * density);
        FINISH_BOUNDS.set(shape.left + insetX, top, shape.right - insetX, top + height);
        FINISH_PAINT.setStyle(Paint.Style.FILL);
        setFadeDown(FINISH_PAINT, FINISH_BOUNDS.top, FINISH_BOUNDS.bottom,
                (badgeMode ? 0.22f : isDark ? 0.24f : 0.56f) * glossScale * alpha);
        canvas.drawRoundRect(FINISH_BOUNDS, height / 2, height / 2, FINISH_PAINT);

        if (rimScale > 0) {
            drawRim(canvas, shape, radius, isDark, (badgeMode ? 1 : 1.4f) * density, glossScale * rimScale * alpha);
        }
        canvas.restoreToCount(saveCount);
    }

    /**
     * Draws the lit rim of a shape, inside its edge.
     */
    static void drawRim(Canvas canvas, RectF shape, float radius, boolean isDark, float width, float alpha) {
        Shader rim = isDark ? RIM_DARK : RIM_LIGHT;
        FINISH_MATRIX.setScale(shape.width(), shape.height());
        FINISH_MATRIX.postTranslate(shape.left, shape.top);
        rim.setLocalMatrix(FINISH_MATRIX);
        FINISH_PAINT.setShader(rim);
        FINISH_PAINT.setAlpha(toAlpha(alpha));
        FINISH_PAINT.setStyle(Paint.Style.STROKE);
        FINISH_PAINT.setStrokeWidth(width);
        FINISH_BOUNDS.set(shape);
        FINISH_BOUNDS.inset(width / 2, width / 2);
        final float rimRadius = Math.max(0, radius - width / 2);
        canvas.drawRoundRect(FINISH_BOUNDS, rimRadius, rimRadius, FINISH_PAINT);
    }

    /**
     * Makes a paint draw white that fades out from the top to the bottom, or upwards if the top is below the bottom.
     */
    static void setFadeDown(Paint paint, float top, float bottom, float alpha) {
        FINISH_MATRIX.setScale(1, bottom - top);
        FINISH_MATRIX.postTranslate(0, top);
        FADE_DOWN.setLocalMatrix(FINISH_MATRIX);
        paint.setShader(FADE_DOWN);
        paint.setAlpha(toAlpha(alpha));
    }

    private static int toAlpha(float alpha) {
        return Math.round(clamp(alpha, 0, 1) * 255);
    }

    static int withAlpha(int color, float alpha) {
        return (color & 0x00FFFFFF) | (toAlpha(alpha) << 24);
    }

    static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }

    private LiquidGlassEngine() {
    }
}
