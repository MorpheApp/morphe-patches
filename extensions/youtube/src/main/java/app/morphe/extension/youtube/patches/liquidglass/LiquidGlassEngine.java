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

import androidx.annotation.RequiresApi;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.theme.ThemeUtils;

/**
 * Liquid glass renderer (Android 13+ AGSL RuntimeShader), used by:
 * - Bottom navigation bar (capsule + magnifying active tab bubble)
 * - Floating minimal miniplayer
 * - Glass menus, bottom sheets, popups & dialogs (supports separate top/bottom corner radii)
 * - Video thumbnail badges (duration, views, likes, Watch later)
 * - Interactive live preview studio in Settings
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
     * Reusable parameters describing one glass surface draw.
     */
    public static final class Params {
        public float topRadius;
        public float bottomRadius;
        public boolean dockedBottom;
        public boolean isDark;
        public boolean overDarkOverlay;
        public boolean hasBackdrop;
        public boolean badgeMode;
        public int tintColor;
        public float tintAlpha;
        public float refractionScale;
        public float dispersionScale;
        public float frostPx;
        public float glossScale;
        public float rimScale = 1f;
        public float vibrance = 1.35f;
        public float shiftPx;
        public float bandPx;
        public float dispPx;
        public float shadowAlpha;
        public float shadowBlurPx;
        public float shadowOffsetY;
        public float dimAmount;
        public float alphaMul = 1f;
        public RectF indicator;
        public float indRadius;
        public boolean indZoom;
        public float stretchHint;
        public float touchX;
        public float touchY;
        public float touchGlow;
    }

    /**
     * Per-surface GPU shader instance (RenderNodes + RuntimeShader) isolated for API 33+.
     */
    public static final class Surface {
        private final String name;
        private RenderNode rawNode;
        private RenderNode effectNode;
        private RuntimeShader shader;
        private RenderEffect cachedBlurEffect;
        private float cachedFrostPx = Float.NaN;
        private int lastParamsHash;
        private boolean hasValidOutput;
        private boolean failed;

        public Surface(String name) {
            this.name = name;
        }

        public boolean isFailed() {
            return failed;
        }

        /**
         * Renders the recorded backdrop node through the Liquid Glass shader onto target canvas.
         */
        public boolean render(
                Canvas canvas,
                RectF shape,
                int nodeLeft,
                int nodeTop,
                int nodeW,
                int nodeH,
                float density,
                Params p,
                BackdropRecorder recorder
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || failed || !canvas.isHardwareAccelerated()) {
                return false;
            }
            if (nodeW <= 0 || nodeH <= 0 || shape.width() <= 0f || shape.height() <= 0f) {
                return false;
            }
            return Api33.render(this, canvas, shape, nodeLeft, nodeTop, nodeW, nodeH, density, p, recorder);
        }

        /**
         * Renders a shared/pre-recorded {@link RenderNode} through the Liquid Glass shader,
         * reusing the cached GPU output node when neither the backdrop nor shader parameters changed.
         */
        public void invalidateOutput() {
            hasValidOutput = false;
            lastParamsHash = 0;
        }

        public boolean renderShared(
                Canvas canvas,
                RectF shape,
                int nodeLeft,
                int nodeTop,
                int nodeW,
                int nodeH,
                float density,
                Params p,
                Object sharedBackdropNode,
                float drawOffsetX,
                float drawOffsetY,
                float drawScaleX,
                float drawScaleY,
                boolean hasBackdrop,
                boolean backdropChanged
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || failed || !canvas.isHardwareAccelerated()) {
                return false;
            }
            if (nodeW <= 0 || nodeH <= 0 || shape.width() <= 0f || shape.height() <= 0f) {
                return false;
            }
            return Api33.renderShared(
                    this, canvas, shape, nodeLeft, nodeTop, nodeW, nodeH, density, p,
                    (RenderNode) sharedBackdropNode, drawOffsetX, drawOffsetY, drawScaleX, drawScaleY,
                    hasBackdrop, backdropChanged
            );
        }
    }

    public interface BackdropRecorder {
        /**
         * Draw the unblurred backdrop into {@code rec} (already translated if desired).
         * Return true if real backdrop pixels were drawn.
         */
        boolean record(Canvas rec);
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private static final class Api33 {
        private static boolean ensureInitialized(Surface s) {
            if (s.shader != null) {
                return true;
            }
            try {
                s.shader = new RuntimeShader(LIQUID_GLASS_AGSL);
                s.rawNode = new RenderNode(s.name + "_raw");
                s.rawNode.setClipToBounds(true);
                s.effectNode = new RenderNode(s.name + "_out");
                s.effectNode.setClipToBounds(false);
                return true;
            } catch (Exception ex) {
                s.failed = true;
                Logger.printException(() -> "Liquid glass init failed for " + s.name, ex);
                return false;
            }
        }

        private static int computeParamsHash(
                int nodeLeft, int nodeTop, int nodeW, int nodeH,
                RectF shape, float density, Params p, boolean hasBackdrop,
                float drawOffsetX, float drawOffsetY, float drawScaleX, float drawScaleY
        ) {
            int h = nodeW;
            h = 31 * h + nodeH;
            h = 31 * h + Float.floatToIntBits(shape.left - nodeLeft);
            h = 31 * h + Float.floatToIntBits(shape.top - nodeTop);
            h = 31 * h + Float.floatToIntBits(shape.width());
            h = 31 * h + Float.floatToIntBits(shape.height());
            h = 31 * h + Float.floatToIntBits(p.topRadius);
            h = 31 * h + Float.floatToIntBits(p.bottomRadius);
            h = 31 * h + (p.dockedBottom ? 1 : 0);
            h = 31 * h + (p.isDark ? 1 : 0);
            h = 31 * h + (p.badgeMode ? 1 : 0);
            h = 31 * h + (hasBackdrop ? 1 : 0);
            h = 31 * h + p.tintColor;
            h = 31 * h + Float.floatToIntBits(p.tintAlpha);
            h = 31 * h + Float.floatToIntBits(p.shiftPx);
            h = 31 * h + Float.floatToIntBits(p.bandPx);
            h = 31 * h + Float.floatToIntBits(p.dispPx);
            h = 31 * h + Float.floatToIntBits(p.frostPx);
            h = 31 * h + Float.floatToIntBits(p.glossScale);
            h = 31 * h + Float.floatToIntBits(p.rimScale);
            h = 31 * h + Float.floatToIntBits(p.vibrance);
            h = 31 * h + Float.floatToIntBits(p.shadowAlpha);
            h = 31 * h + Float.floatToIntBits(p.shadowBlurPx);
            h = 31 * h + Float.floatToIntBits(p.shadowOffsetY);
            h = 31 * h + Float.floatToIntBits(p.dimAmount);
            h = 31 * h + Float.floatToIntBits(p.alphaMul);
            h = 31 * h + Float.floatToIntBits(p.stretchHint);
            if (p.touchGlow > 0.001f) {
                h = 31 * h + Float.floatToIntBits(p.touchX - nodeLeft);
                h = 31 * h + Float.floatToIntBits(p.touchY - nodeTop);
                h = 31 * h + Float.floatToIntBits(p.touchGlow);
            }
            h = 31 * h + Float.floatToIntBits(density);
            h = 31 * h + Float.floatToIntBits(drawOffsetX);
            h = 31 * h + Float.floatToIntBits(drawOffsetY);
            h = 31 * h + Float.floatToIntBits(drawScaleX);
            h = 31 * h + Float.floatToIntBits(drawScaleY);
            if (p.indicator != null && p.indicator.width() > 0f && p.indicator.height() > 0f) {
                h = 31 * h + Float.floatToIntBits(p.indicator.left - nodeLeft);
                h = 31 * h + Float.floatToIntBits(p.indicator.top - nodeTop);
                h = 31 * h + Float.floatToIntBits(p.indicator.right - nodeLeft);
                h = 31 * h + Float.floatToIntBits(p.indicator.bottom - nodeTop);
                h = 31 * h + Float.floatToIntBits(p.indRadius);
                h = 31 * h + (p.indZoom ? 1 : 0);
            }
            return h;
        }

        private static void applyUniformsAndDraw(
                Surface s,
                Canvas canvas,
                RectF shape,
                int nodeLeft,
                int nodeTop,
                int nodeW,
                int nodeH,
                float density,
                Params p,
                boolean hasBackdrop
        ) {
            float maxHalf = Math.min(shape.width(), shape.height()) * 0.5f;
            float topR = clamp(p.topRadius, 0f, maxHalf);
            float botR = clamp(p.bottomRadius, 0f, maxHalf);

            RuntimeShader sh = s.shader;
            sh.setFloatUniform("nodeSize", (float) nodeW, (float) nodeH);
            sh.setFloatUniform("origin", shape.left - nodeLeft, shape.top - nodeTop);
            sh.setFloatUniform("size", shape.width(), shape.height());
            sh.setFloatUniform("topBotRadii", topR, botR);
            sh.setFloatUniform("dockedBottom", p.dockedBottom ? 1f : 0f);
            sh.setFloatUniform("shift", p.shiftPx);
            sh.setFloatUniform("band", p.bandPx);
            sh.setFloatUniform("disp", p.dispPx);
            sh.setFloatUniform("gloss", p.glossScale);
            sh.setFloatUniform("isDark", p.isDark ? 1f : 0f);

            sh.setFloatUniform("tintAlpha", p.tintAlpha);
            sh.setFloatUniform(
                    "tintColor",
                    Color.red(p.tintColor) / 255f,
                    Color.green(p.tintColor) / 255f,
                    Color.blue(p.tintColor) / 255f
            );
            sh.setFloatUniform("rimScale", p.rimScale);
            sh.setFloatUniform("saturation", p.vibrance);

            if (p.indicator != null && p.indicator.width() > 0f && p.indicator.height() > 0f) {
                sh.setFloatUniform(
                        "indRect",
                        p.indicator.left - nodeLeft,
                        p.indicator.top - nodeTop,
                        p.indicator.right - nodeLeft,
                        p.indicator.bottom - nodeTop
                );
                sh.setFloatUniform("indRadius", p.indRadius);
                sh.setFloatUniform("indAlpha", 1f);
                sh.setFloatUniform("indZoom", p.indZoom ? 1f : 0f);
            } else {
                sh.setFloatUniform("indRect", 0f, 0f, 0f, 0f);
                sh.setFloatUniform("indRadius", 0f);
                sh.setFloatUniform("indAlpha", 0f);
                sh.setFloatUniform("indZoom", 0f);
            }

            sh.setFloatUniform("shadowAlpha", p.shadowAlpha);
            sh.setFloatUniform("shadowBlur", p.shadowBlurPx);
            sh.setFloatUniform("shadowOffsetY", p.shadowOffsetY);
            sh.setFloatUniform("density", density);
            sh.setFloatUniform("hasBackdrop", hasBackdrop ? 1f : 0f);
            sh.setFloatUniform("stretchHint", p.stretchHint);
            sh.setFloatUniform("dimAmount", p.dimAmount);
            sh.setFloatUniform("alphaMul", clamp(p.alphaMul, 0f, 1f));
            sh.setFloatUniform("badgeMode", p.badgeMode ? 1f : 0f);
            if (p.touchGlow > 0.001f) {
                sh.setFloatUniform("touchData", p.touchX - nodeLeft, p.touchY - nodeTop, clamp(p.touchGlow, 0f, 1f));
            } else {
                sh.setFloatUniform("touchData", 0f, 0f, 0f);
            }

            RenderEffect liquid = RenderEffect.createRuntimeShaderEffect(sh, "content");
            RenderEffect finalEffect;
            if (p.frostPx > 0.35f && hasBackdrop) {
                if (s.cachedBlurEffect == null || Float.isNaN(s.cachedFrostPx)
                        || Math.abs(s.cachedFrostPx - p.frostPx) > 0.05f) {
                    s.cachedFrostPx = p.frostPx;
                    s.cachedBlurEffect = RenderEffect.createBlurEffect(
                            p.frostPx, p.frostPx, Shader.TileMode.CLAMP);
                }
                finalEffect = RenderEffect.createChainEffect(liquid, s.cachedBlurEffect);
            } else {
                finalEffect = liquid;
            }

            s.effectNode.setPosition(0, 0, nodeW, nodeH);
            RecordingCanvas out = s.effectNode.beginRecording(nodeW, nodeH);
            try {
                if (hasBackdrop) {
                    out.drawRenderNode(s.rawNode);
                } else {
                    out.drawColor(Color.argb(1, 0, 0, 0));
                }
            } finally {
                s.effectNode.endRecording();
            }
            s.effectNode.setRenderEffect(finalEffect);
            s.hasValidOutput = true;

            int save = canvas.save();
            canvas.translate(nodeLeft, nodeTop);
            canvas.drawRenderNode(s.effectNode);
            canvas.restoreToCount(save);
        }

        static boolean render(
                Surface s,
                Canvas canvas,
                RectF shape,
                int nodeLeft,
                int nodeTop,
                int nodeW,
                int nodeH,
                float density,
                Params p,
                BackdropRecorder recorder
        ) {
            if (!ensureInitialized(s)) {
                return false;
            }
            try {
                boolean hasBackdrop = false;
                if (recorder != null) {
                    s.rawNode.setPosition(0, 0, nodeW, nodeH);
                    RecordingCanvas rec = s.rawNode.beginRecording(nodeW, nodeH);
                    try {
                        hasBackdrop = recorder.record(rec);
                    } catch (Exception recEx) {
                        // Do not permanently disable the shader on a transient view-tree draw failure.
                        Logger.printException(() -> "Liquid glass backdrop record failed for " + s.name, recEx);
                        hasBackdrop = false;
                    } finally {
                        s.rawNode.endRecording();
                    }
                }
                s.lastParamsHash = 0;
                applyUniformsAndDraw(s, canvas, shape, nodeLeft, nodeTop, nodeW, nodeH, density, p, hasBackdrop);
                return true;
            } catch (Exception ex) {
                Logger.printException(() -> "Liquid glass render failed for " + s.name, ex);
                return false;
            }
        }

        static boolean renderShared(
                Surface s,
                Canvas canvas,
                RectF shape,
                int nodeLeft,
                int nodeTop,
                int nodeW,
                int nodeH,
                float density,
                Params p,
                RenderNode sharedBackdropNode,
                float drawOffsetX,
                float drawOffsetY,
                float drawScaleX,
                float drawScaleY,
                boolean hasBackdrop,
                boolean backdropChanged
        ) {
            if (!ensureInitialized(s)) {
                return false;
            }
            try {
                boolean useBackdrop = hasBackdrop && sharedBackdropNode != null && sharedBackdropNode.hasDisplayList();
                int hash = computeParamsHash(
                        nodeLeft, nodeTop, nodeW, nodeH, shape, density, p, useBackdrop,
                        drawOffsetX, drawOffsetY, drawScaleX, drawScaleY
                );
                if (!backdropChanged && s.hasValidOutput && s.lastParamsHash == hash
                        && s.effectNode.hasDisplayList()) {
                    int save = canvas.save();
                    canvas.translate(nodeLeft, nodeTop);
                    canvas.drawRenderNode(s.effectNode);
                    canvas.restoreToCount(save);
                    return true;
                }

                if (useBackdrop) {
                    s.rawNode.setPosition(0, 0, nodeW, nodeH);
                    RecordingCanvas rec = s.rawNode.beginRecording(nodeW, nodeH);
                    try {
                        rec.translate(drawOffsetX, drawOffsetY);
                        if (drawScaleX != 1f || drawScaleY != 1f) {
                            rec.scale(drawScaleX, drawScaleY);
                        }
                        rec.drawRenderNode(sharedBackdropNode);
                    } finally {
                        s.rawNode.endRecording();
                    }
                }
                s.lastParamsHash = hash;
                applyUniformsAndDraw(s, canvas, shape, nodeLeft, nodeTop, nodeW, nodeH, density, p, useBackdrop);
                return true;
            } catch (Exception ex) {
                Logger.printException(() -> "Liquid glass shared render failed for " + s.name, ex);
                return false;
            }
        }
    }

    /**
     * Draws a crisp glass sheen & Fresnel rim on top of an already-blurred/drawn shape
     * (used as a fallback or on inline-video badges blurred by SurfaceFlinger).
     */
    private static final Paint FALLBACK_GLOSS = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint FALLBACK_RIM = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint FALLBACK_HAIR = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF FALLBACK_RECT = new RectF();
    private static final Path FALLBACK_PATH = new Path();

    static {
        FALLBACK_GLOSS.setStyle(Paint.Style.FILL);
        FALLBACK_RIM.setStyle(Paint.Style.STROKE);
        FALLBACK_HAIR.setStyle(Paint.Style.STROKE);
    }

    public static void drawGlassOverlayFinish(
            Canvas canvas,
            RectF bounds,
            float topRadius,
            float bottomRadius,
            boolean isDark,
            boolean badgeMode,
            float glossScale,
            float rimScale,
            float alphaMul,
            float density
    ) {
        if (bounds.width() <= 0f || bounds.height() <= 0f) {
            return;
        }
        float[] radii = {
                topRadius, topRadius, topRadius, topRadius,
                bottomRadius, bottomRadius, bottomRadius, bottomRadius
        };
        FALLBACK_PATH.reset();
        FALLBACK_PATH.addRoundRect(bounds, radii, Path.Direction.CW);
        int save = canvas.save();
        canvas.clipPath(FALLBACK_PATH);

        if (glossScale > 0.01f) {
            float insetX = Math.min(topRadius * 0.45f, bounds.width() * 0.14f);
            float hTop = bounds.top + (badgeMode ? 1.2f : 2.2f) * density;
            float hH = Math.min(bounds.height() * (badgeMode ? 0.34f : 0.24f), (badgeMode ? 7f : 15f) * density);
            FALLBACK_RECT.set(bounds.left + insetX, hTop, bounds.right - insetX, hTop + hH);
            float baseA = badgeMode ? 0.22f : (isDark ? 0.24f : 0.56f);
            FALLBACK_GLOSS.setShader(new LinearGradient(
                    0f, FALLBACK_RECT.top, 0f, FALLBACK_RECT.bottom,
                    withAlpha(Color.WHITE, baseA * glossScale * alphaMul),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
            ));
            canvas.drawRoundRect(FALLBACK_RECT, hH * 0.5f, hH * 0.5f, FALLBACK_GLOSS);
        }

        if (rimScale > 0.01f) {
            float rimW = (badgeMode ? 1.0f : 1.4f) * density;
            FALLBACK_RIM.setStrokeWidth(rimW);
            FALLBACK_RIM.setShader(new LinearGradient(
                    bounds.left, bounds.top, bounds.right, bounds.bottom,
                    new int[]{
                            withAlpha(Color.WHITE, (isDark ? 0.62f : 0.94f) * glossScale * rimScale * alphaMul),
                            withAlpha(0xFFD8F0FF, (isDark ? 0.12f : 0.34f) * glossScale * rimScale * alphaMul),
                            withAlpha(0xFFFFF1E6, (isDark ? 0.42f : 0.80f) * glossScale * rimScale * alphaMul)
                    },
                    new float[]{0f, 0.48f, 1f},
                    Shader.TileMode.CLAMP
            ));
            FALLBACK_RECT.set(bounds);
            FALLBACK_RECT.inset(rimW * 0.5f, rimW * 0.5f);
            float tr = Math.max(0f, topRadius - rimW * 0.5f);
            float br = Math.max(0f, bottomRadius - rimW * 0.5f);
            float[] rRim = {tr, tr, tr, tr, br, br, br, br};
            FALLBACK_PATH.reset();
            FALLBACK_PATH.addRoundRect(FALLBACK_RECT, rRim, Path.Direction.CW);
            canvas.drawPath(FALLBACK_PATH, FALLBACK_RIM);
        }

        canvas.restoreToCount(save);
    }

    /**
     * @return The color below the content drawn into the glass, so it is never see-through.
     */
    public static int resolvePageBackground() {
        return ThemeUtils.getAppBackgroundColor();
    }

    public static int withAlpha(int color, float alpha) {
        return (color & 0x00FFFFFF) | (Math.round(clamp(alpha, 0f, 1f) * 255f) << 24);
    }

    public static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }

    private LiquidGlassEngine() {
    }
}
