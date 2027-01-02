/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass.liquid;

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

import org.intellij.lang.annotations.Language;

import java.nio.FloatBuffer;
import java.util.Arrays;

import app.morphe.extension.shared.Logger;

/**
 * Draws liquid glass: what is behind the glass, bent near its edges, with a rim and highlights. It is drawn by a
 * shader, which needs Android 13. Before that, only {@link #drawFinish} is drawn, over a blur or a tint.
 */
public final class LiquidGlassEngine {

    // Matches the sliding droplet across all surfaces.
    private static final int REFRACTION_PERCENT = 90;
    private static final int DISPERSION_PERCENT = 90;
    public static final int GLOSS_PERCENT = 92;
    private static final int VIBRANCE_PERCENT = 124;

    @Language("AGSL")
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
            uniform float contrastTint;
            uniform float3 touchData;
            uniform float lensMode;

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

            // Exact Snell's Law lateral deviation tan(theta_i - theta_t) for real thick glass (NaN-safe).
            float snellBend(float sinI, float cosI, float ior) {
                float sinT = sinI / max(ior, 1.01);
                float cosT = sqrt(max(0.01, 1.0 - sinT * sinT));
                return clamp((sinI * cosT - cosI * sinT) / max(cosI * cosT + sinI * sinT, 0.28), 0.0, 2.35);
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

                // Smooth outer ambient shadow for delicate floating depth.
                if (d > 0.85 * density) {
                    if (shadowAlpha <= 0.001) {
                        return half4(0.0);
                    }
                    float sd = sdRoundedBox(
                            p - float2(0.0, shadowOffsetY),
                            halfSize + float2(0.8 * density),
                            topBotRadii + float2(0.8 * density),
                            dockedBottom
                    );
                    float sf = 1.0 - smoothstep(-1.5 * density, max(shadowBlur, 1.0), sd);
                    float sa = sf * sf * sf * shadowAlpha * alphaMul;
                    return half4(half3(0.0), half(sa));
                }

                // Softly feathered continuous silhouette edge (organic, no harsh cutoff).
                float cov = 1.0 - smoothstep(-0.85 * density, 0.75 * density, d);
                float2 n = boxNormal(p, halfSize, topBotRadii, dockedBottom);

                float safeBand = max(band, 1.0);
                float u = clamp(-d / safeBand, 0.0, 1.0);
                float edgeFactor = 1.0 - u;

                // Touch-reactive meniscus glow/swell so pressing the navbar edge reacts like live liquid glass.
                float touchSpot = 0.0;
                if (touchData.z > 0.001) {
                    float tDist = length(coord - touchData.xy);
                    float tRad = max(32.0 * density, min(size.x, size.y) * 0.85);
                    touchSpot = (1.0 - smoothstep(0.0, tRad, tDist)) * touchData.z;
                }

                // Real thick-glass Snell's Law optics + Cauchy IOR dispersion + Schlick Fresnel (zero pow(0, y)).
                // Flat optical interior smoothly steepens along the curved meniscus bevel to bend and wrap edges.
                float domeZ = sqrt(max(0.0, 1.0 - edgeFactor * edgeFactor));
                float slope = edgeFactor / max(domeZ, 0.24);
                float sinI = clamp(slope * inversesqrt(1.0 + slope * slope), 0.0, 0.96);
                float cosI = sqrt(max(0.001, 1.0 - sinI * sinI));
                float omc = 1.0 - cosI;
                float omc2 = omc * omc;
                float fresnel = 0.04 + 0.96 * omc2 * omc2 * omc + touchSpot * 0.14;

                float bevelW = edgeFactor * edgeFactor * (0.35 + 0.65 * edgeFactor);
                float bodyPull = mix(0.022, 0.002, step(140.0 * density, size.y));
                float lensPull = mix(0.088, 0.056, clamp(stretchHint, 0.0, 1.0));
                float pullY = mix(bodyPull, lensPull, lensMode);
                // Keep wide capsules optically isotropic with circular/oval droplets (no horizontal over-stretch).
                float pullX = pullY * min(1.0, (halfSize.y * 1.45) / max(halfSize.x, 1.0));
                float2 baseUv = coord - p * float2(pullX, pullY);

                float opticalThick = shift * (1.48 + touchSpot * 0.22) * bevelW;
                // Natural crown-glass Cauchy IOR spread scaled by the user's Dispersion slider.
                float iorBase = 1.52;
                float iorSpread = clamp(disp / max(shift, 1.0) * 0.48, 0.0, 0.14);
                float edgeRefract = opticalThick * snellBend(sinI, cosI, iorBase);
                float edgeB = opticalThick * snellBend(sinI, cosI, iorBase + iorSpread);
                float edgeR = opticalThick * snellBend(sinI, cosI, max(1.04, iorBase - iorSpread));
                float spreadPx = (edgeB - edgeR) * 0.5;

                half3 glassRgb;
                half localLuma = half(0.0);
                if (hasBackdrop > 0.5) {
                    if (spreadPx > 0.04) {
                        // 5-tap Cauchy spectral dispersion driven by real Snell refraction angles:
                        // blue bends more than red; flat regions stay 100% colorless and crisp.
                        float edgeC = (edgeRefract + edgeB) * 0.5;
                        float edgeO = (edgeRefract + edgeR) * 0.5;
                        half3 cB = sampleRgb(baseUv - n * edgeB);
                        half3 cC = sampleRgb(baseUv - n * edgeC);
                        half3 cG = sampleRgb(baseUv - n * edgeRefract);
                        half3 cO = sampleRgb(baseUv - n * edgeO);
                        half3 cR = sampleRgb(baseUv - n * edgeR);
                        half r = cR.r * half(0.60) + cO.r * half(0.40);
                        half g = cG.g * half(0.56) + cO.g * half(0.22) + cC.g * half(0.22);
                        half b = cB.b * half(0.60) + cC.b * half(0.40);
                        glassRgb = boostSat(half3(r, g, b), min(saturation, 1.32));
                        localLuma = dot(cG, half3(0.2126, 0.7152, 0.0722));
                    } else {
                        half3 centerRgb = sampleRgb(baseUv - n * edgeRefract);
                        localLuma = dot(centerRgb, half3(0.2126, 0.7152, 0.0722));
                        glassRgb = boostSat(centerRgb, min(saturation, 1.32));
                    }
                    if (dimAmount > 0.001) {
                        glassRgb *= half(1.0 - clamp(dimAmount, 0.0, 0.85));
                    }
                } else {
                    glassRgb = half3(tintColor);
                }

                // Local luminance adaptivity: subtly adapt smoked/frosted balance per region.
                float localDark = mix(isDark, clamp(1.0 - float(localLuma) * 1.12, 0.0, 1.0), 0.38 * hasBackdrop);

                float adaptiveTint = tintAlpha;
                if (hasBackdrop < 0.5) {
                    adaptiveTint = clamp(tintAlpha, 0.18, 0.54);
                } else {
                    // The text stays easy to read over the parts that are as bright or as dark as the text.
                    float alike = mix(1.0 - float(localLuma), float(localLuma), isDark);
                    adaptiveTint = max(tintAlpha, mix(tintAlpha, contrastTint, smoothstep(0.35, 0.90, alike)));
                }
                glassRgb = mix(glassRgb, half3(tintColor), half(adaptiveTint));

                // Minimal optical clarity balance without milky haze.
                if (hasBackdrop > 0.5 && badgeMode < 0.5 && lensMode < 0.5) {
                    float lightLift = (0.02 + 0.03 * edgeFactor) * (1.0 - localDark);
                    glassRgb = mix(glassRgb, half3(0.98, 0.99, 1.0), half(lightLift));
                }

                // Very subtle inner thickness depth along curved glass edges (none on clear lens).
                float innerShade = (1.0 - smoothstep(0.0, 5.5 * density, -d)) * smoothstep(-0.5 * density, 1.5 * density, -d);
                float shadeAmt = mix(0.015, 0.045, localDark) * innerShade * (1.0 - 0.5 * badgeMode) * (1.0 - lensMode);
                glassRgb = mix(glassRgb, half3(0.0), half(shadeAmt));

                // Optional nested frosted glass pill bubble (used by navbar active tab).
                if (indAlpha > 0.01) {
                    float2 indSize = indRect.zw - indRect.xy;
                    float2 indHalf = indSize * 0.5;
                    float2 indCenter = indRect.xy + indHalf;
                    float2 ip = coord - indCenter;
                    float id = sdPill(ip, indHalf, indRadius);

                    // Soft diffused ambient shadow grounding the bubble inside the capsule.
                    if (id > -1.0 && id < 10.0 * density) {
                        float idS = sdPill(ip - float2(0.0, 1.8 * density), indHalf, indRadius);
                        float bs = (1.0 - smoothstep(-1.5 * density, 8.5 * density, idS))
                                * mix(0.08, 0.20, localDark) * indAlpha;
                        glassRgb = mix(glassRgb, half3(0.0), half(bs));
                    }

                    if (id <= 0.65 * density) {
                        float icov = (1.0 - smoothstep(-0.75 * density, 0.65 * density, id)) * indAlpha;
                        float2 inorm = pillNormal(ip, indHalf, indRadius);
                        float indBand = max(min(indHalf.x, indHalf.y) * 0.85, 1.0);
                        float iu = clamp(-id / indBand, 0.0, 1.0);
                        float iEdge = 1.0 - iu;

                        half3 bubbleRgb = glassRgb;
                        if (hasBackdrop > 0.5 && indZoom > 0.5) {
                            float iDomeZ = sqrt(max(0.0, 1.0 - iEdge * iEdge));
                            float iSlope = iEdge / max(iDomeZ, 0.24);
                            float iSinI = clamp(iSlope * inversesqrt(1.0 + iSlope * iSlope), 0.0, 0.96);
                            float iCosI = sqrt(max(0.001, 1.0 - iSinI * iSinI));
                            float iBevel = iEdge * iEdge * (0.35 + 0.65 * iEdge);
                            float zoomFactor = 0.072 + 0.025 * stretchHint;
                            float iThick = shift * 1.28 * iBevel;
                            float iRefract = iThick * snellBend(iSinI, iCosI, iorBase);
                            float iEdgeB = iThick * snellBend(iSinI, iCosI, iorBase + iorSpread * 0.95);
                            float iEdgeR = iThick * snellBend(iSinI, iCosI, max(1.04, iorBase - iorSpread * 0.95));
                            float2 magUv = indCenter + ip * (1.0 - zoomFactor);
                            if ((iEdgeB - iEdgeR) * 0.5 > 0.04) {
                                half3 bB = sampleRgb(magUv - inorm * iEdgeB);
                                half3 bC = sampleRgb(magUv - inorm * ((iRefract + iEdgeB) * 0.5));
                                half3 bG = sampleRgb(magUv - inorm * iRefract);
                                half3 bO = sampleRgb(magUv - inorm * ((iRefract + iEdgeR) * 0.5));
                                half3 bR = sampleRgb(magUv - inorm * iEdgeR);
                                half rr = bR.r * half(0.60) + bO.r * half(0.40);
                                half gg = bG.g * half(0.56) + bO.g * half(0.22) + bC.g * half(0.22);
                                half bb = bB.b * half(0.60) + bC.b * half(0.40);
                                bubbleRgb = boostSat(half3(rr, gg, bb), min(saturation, 1.28));
                            } else {
                                bubbleRgb = boostSat(sampleRgb(magUv - inorm * iRefract), min(saturation, 1.28));
                            }
                            bubbleRgb = mix(bubbleRgb, half3(tintColor), half(adaptiveTint * 0.35));
                        }

                        // Crystal-clear Apple translucent tint inside the active tab bubble matching the droplet.
                        float bFill = mix(0.08, 0.05, localDark);
                        half3 bTint = mix(half3(1.0), half3(0.96, 0.97, 0.99), half(localDark));
                        bubbleRgb = mix(bubbleRgb, bTint, half(bFill));

                        // Crisp diagonal Fresnel specular catchlights matching the lifted droplet lens.
                        float indTopRel = clamp((coord.y - indRect.y) / max(indSize.y, 1.0), 0.0, 1.0);
                        float bDome = 1.0 - smoothstep(0.0, 0.38, indTopRel);
                        bubbleRgb = mix(bubbleRgb, half3(1.0), half(bDome * bDome * mix(0.22, 0.14, localDark) * gloss));

                        float bContour = 1.0 - smoothstep(0.0, 0.90 * density, abs(id + 0.50 * density));
                        bubbleRgb = mix(bubbleRgb, half3(0.08, 0.10, 0.14), half(bContour * mix(0.09, 0.0, localDark) * rimScale));

                        float bSpecW = 1.25 * density;
                        float bSpecMask = 1.0 - smoothstep(0.0, bSpecW, abs(id + 0.85 * density));
                        float bTopArc = clamp(dot(inorm, float2(-0.34, -0.94)), 0.0, 1.0);
                        float bBotArc = clamp(dot(inorm, float2(0.32, 0.95)), 0.0, 1.0);
                        float bEnd = abs(inorm.x);
                        float bSpecInt = (0.14 + 0.62 * bTopArc * bTopArc + 0.44 * bBotArc * bBotArc + 0.18 * bEnd * bEnd)
                                * mix(0.76, 0.54, localDark) * gloss * rimScale;
                        bubbleRgb = mix(bubbleRgb, half3(1.0), half(clamp(bSpecMask * bSpecInt, 0.0, 0.72)));

                        float bInnerGlass = (1.0 - smoothstep(0.0, 3.6 * density, -id))
                                * (0.12 + 0.35 * clamp(dot(inorm, float2(-0.28, -0.96)) * 0.5 + 0.5, 0.0, 1.0)
                                        + 0.25 * clamp(dot(inorm, float2(0.28, 0.96)), 0.0, 1.0));
                        bubbleRgb = mix(bubbleRgb, half3(0.98, 0.99, 1.0),
                                half(clamp(bInnerGlass * mix(0.16, 0.11, localDark) * gloss * rimScale, 0.0, 0.22)));

                        glassRgb = mix(glassRgb, clamp(bubbleRgb, half3(0.0), half3(1.0)), half(icov));
                    }
                }

                // Apply interactive touch glow when pressed.
                if (touchSpot > 0.001) {
                    glassRgb = mix(glassRgb, half3(1.0), half(touchSpot * mix(0.16, 0.11, localDark)));
                }

                // Unified specular glass top reflection & soft bottom bounce across all surfaces.
                float relY = clamp((coord.y - origin.y) / max(size.y, 1.0), 0.0, 1.0);
                float softTopDome = 1.0 - smoothstep(0.0, mix(0.36, 0.44, badgeMode), relY);
                float topGlow = softTopDome * softTopDome
                        * mix(mix(0.22, 0.13, localDark), 0.11, badgeMode) * gloss;
                glassRgb = mix(glassRgb, half3(1.0), half(clamp(topGlow, 0.0, 0.30)));

                if (dockedBottom < 0.5) {
                    float botT = smoothstep(0.70, 1.0, relY);
                    float botBounce = botT * botT
                            * mix(mix(0.17, 0.095, localDark), 0.07, badgeMode) * gloss;
                    half3 bounceTint = mix(half3(1.0, 0.99, 0.98), half3(0.92, 0.94, 0.98), half(localDark));
                    glassRgb += bounceTint * half(botBounce);
                }

                // Unified Apple Liquid Glass Fresnel rim: faint light-mode contour, crisp diagonal specular arcs,
                // and delicate internal glass thickness sheen across navbar, menus, badges, and sliding lens.
                float rimGlowContrib = 0.0;
                if (rimScale > 0.01) {
                    float topDir = clamp(dot(n, float2(-0.28, -0.96)) * 0.5 + 0.5, 0.0, 1.0);
                    float botDir = clamp(dot(n, float2(0.28, 0.96)), 0.0, 1.0);
                    float endDir = abs(n.x);

                    // Subtle inner contour definition so clear glass reads cleanly on bright backgrounds.
                    float edgeLine = 1.0 - smoothstep(0.0, mix(0.95, 0.75, badgeMode) * density, abs(d + 0.55 * density));
                    float darkEdgeAlpha = mix(0.09, 0.0, localDark) * (1.0 - 0.35 * badgeMode) * rimScale;
                    glassRgb = mix(glassRgb, half3(0.08, 0.10, 0.14), half(edgeLine * darkEdgeAlpha));

                    // Crisp Fresnel-weighted diagonal specular catchlights + subtle grazing caustic boost.
                    float specW = mix(1.35, 0.95, badgeMode) * density;
                    float specMask = 1.0 - smoothstep(0.0, specW, abs(d + mix(0.95, 0.65, badgeMode) * density));
                    float topArc = clamp(dot(n, float2(-0.34, -0.94)), 0.0, 1.0);
                    float botArc = clamp(dot(n, float2(0.32, 0.95)), 0.0, 1.0);
                    float specInt = (0.12 + 0.64 * topArc * topArc + 0.44 * botArc * botArc + 0.16 * endDir * endDir
                            + fresnel * 0.55 + touchSpot * 0.20)
                            * mix(mix(0.80, 0.56, localDark), 0.44, badgeMode) * gloss * rimScale;
                    float rimBlend = clamp(specMask * specInt, 0.0, 0.78);
                    glassRgb = mix(glassRgb, half3(1.0), half(rimBlend));

                    // Grazing Fresnel internal reflection & delicate caustic glow gathering in the curved glass edge.
                    float caustic = botArc * botArc * fresnel * mix(0.28, 0.18, localDark) * gloss * rimScale;
                    float innerW = mix(4.2, 2.4, badgeMode) * density;
                    float innerGlass = (1.0 - smoothstep(0.0, innerW, -d)) * (0.10 + 0.34 * topDir + 0.24 * botDir + fresnel * 0.45);
                    glassRgb = mix(glassRgb, half3(0.98, 0.99, 1.0),
                            half(clamp(innerGlass * mix(mix(0.18, 0.12, localDark), 0.10, badgeMode) * gloss * rimScale + caustic, 0.0, 0.28)));
                    rimGlowContrib = max(rimBlend, topGlow * 0.45);
                }

                glassRgb = clamp(glassRgb, half3(0.0), half3(1.0));
                float outAlpha = hasBackdrop > 0.5
                        ? 1.0
                        : clamp(adaptiveTint + rimGlowContrib * 0.38 + touchSpot * 0.10, 0.0, 0.92);
                float finalA = cov * outAlpha * alphaMul;

                float bgShadowA = 0.0;
                if (shadowAlpha > 0.001) {
                    float sdEdge = sdRoundedBox(
                            p - float2(0.0, shadowOffsetY),
                            halfSize + float2(0.8 * density),
                            topBotRadii + float2(0.8 * density),
                            dockedBottom
                    );
                    float sfEdge = 1.0 - smoothstep(-1.5 * density, max(shadowBlur, 1.0), sdEdge);
                    bgShadowA = sfEdge * sfEdge * sfEdge * shadowAlpha * alphaMul * (1.0 - finalA);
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
        public static final Style BAR = new Style(5.5f, 15.0f, 20, 12, 0.44f, 3.55f, 0.95f);
        public static final Style MENU = new Style(4.5f, 12.0f, 20, 12, 0.30f, 2.8f, 0.88f);
        public static final Style BUTTON = new Style(4.0f, 9.0f, 12, 6, 0.44f, 2.6f, 0.90f);
        public static final Style BADGE = new Style(2.2f, 5.5f, 8, 4, 0.44f, 1.8f, 0.88f);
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
        /**
         * If the glass is drawn as a crystal-clear optical sliding lens with spherical rim inversion and dispersion.
         */
        public boolean lensMode;
        public int tintColor;
        public float tintAlpha;
        /**
         * The tint over what is as bright as the text on the glass, or 0 if the tint is the same everywhere.
         */
        public float contrastTint;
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
            final float refraction = REFRACTION_PERCENT / 100f;
            shiftPx = (style.minShift + style.shiftRange * refraction) * density;
            bandPx = Math.min(height * style.maxBand, (style.minBand + style.bandRange * refraction) * density);
            dispPx = style.dispersion * DISPERSION_PERCENT / 100f * density;
            frostPx = 0;
            glossScale = GLOSS_PERCENT / 100f * style.gloss;
            vibrance = VIBRANCE_PERCENT / 100f;
            rimScale = 1;
            dockedBottom = false;
            badgeMode = false;
            lensMode = false;
            contrastTint = 0;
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
         * @param out Set to the glass with the surrounding room that its shadow covers and its edges show.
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
            "alphaMul", "badgeMode", "contrastTint", "touchData", "lensMode"
    };
    private static final int[] UNIFORM_SIZES = {
            2, 2, 2, 2, 1, 1, 1, 1, 1, 1,
            1, 3, 1, 1, 4, 1, 1, 1,
            1, 1, 1, 1, 1, 1, 1,
            1, 1, 1, 3, 1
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
                    .put(toFloat(params.badgeMode))
                    .put(params.contrastTint);
            if (params.touchGlow > 0) {
                buffer.put(params.touchX - area.left).put(params.touchY - area.top).put(clamp(params.touchGlow, 0, 1));
            } else {
                buffer.put(0).put(0).put(0);
            }
            buffer.put(toFloat(params.lensMode));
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
    private static final Shader RIM_DARK = createRim(0.28f, 0.08f, 0.18f);
    private static final Shader RIM_LIGHT = createRim(0.46f, 0.16f, 0.34f);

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
        final float height = Math.min(shape.height() * (badgeMode ? 0.34f : 0.42f), (badgeMode ? 7 : 26) * density);
        FINISH_BOUNDS.set(shape.left + insetX, top, shape.right - insetX, top + height);
        FINISH_PAINT.setStyle(Paint.Style.FILL);
        setFadeDown(FINISH_BOUNDS.top, FINISH_BOUNDS.bottom,
                (badgeMode ? 0.14f : isDark ? 0.11f : 0.24f) * glossScale * alpha);
        canvas.drawRoundRect(FINISH_BOUNDS, height / 2, height / 2, FINISH_PAINT);

        if (rimScale > 0) {
            drawRim(canvas, shape, radius, isDark, (badgeMode ? 0.9f : 1.1f) * density, glossScale * rimScale * alpha);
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
     * Makes the paint draw white that fades out from the top to the bottom, or upwards if the top is below the bottom.
     */
    private static void setFadeDown(float top, float bottom, float alpha) {
        FINISH_MATRIX.setScale(1, bottom - top);
        FINISH_MATRIX.postTranslate(0, top);
        FADE_DOWN.setLocalMatrix(FINISH_MATRIX);
        FINISH_PAINT.setShader(FADE_DOWN);
        FINISH_PAINT.setAlpha(toAlpha(alpha));
    }

    private static int toAlpha(float alpha) {
        return Math.round(clamp(alpha, 0, 1) * 255);
    }

    public static int withAlpha(int color, float alpha) {
        return (color & 0x00FFFFFF) | (toAlpha(alpha) << 24);
    }

    public static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }

    private LiquidGlassEngine() {
    }
}
