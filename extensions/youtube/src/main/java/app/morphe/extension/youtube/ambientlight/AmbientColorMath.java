/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6108
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import androidx.annotation.Nullable;

import java.util.Arrays;

/**
 * Pure, zero-allocation color extraction, HSV scaling, black-bar detection, and layout
 * classification math for {@link ShortsAmbientColors} and {@link PageAmbientColors}, decoupled
 * from Android native/JNI graphics calls for maximum throughput and direct JVM unit testing.
 */
final class AmbientColorMath {
    static final int PAGE_NONE = 0;
    static final int PAGE_FEED = 1;
    static final int PAGE_CHANNEL = 2;

    static final int HUE_BINS = 24;
    static final int SCRATCH_FLOATS = HUE_BINS * 5;

    static final int SHORTS_MAX_BAR_CHANNEL = 18;
    static final float SHORTS_EDGE_FRACTION = 0.18f;
    static final int SHORTS_COLOR_DEADBAND = 3;

    static final int PAGE_GLOW_DISTANCE = 48;
    static final int PAGE_MIN_COLOR_CHANGE = 40;
    static final int PAGE_COLOR_DISTANCE = 12;

    static final int BLUR_NONE = 0;
    static final int BLUR_BELOW_THUMBNAIL = 1;
    static final int BLUR_BEHIND_METADATA = 2;
    static final float THUMBNAIL_WIDTH_FRACTION = 0.9f;
    static final float MIN_THUMBNAIL_HEIGHT_FRACTION = 0.4f;
    static final float MAX_BLUR_HEIGHT_FRACTION = 0.3f;
    static final int THUMBNAIL_BLUR_GAP = 2;

    private static final String[] FEED_BROWSE_IDS = {
            "FEwhat_to_watch", "FEsubscriptions", "FEtrending", "FEexplore"
    };
    private static final int CHANNEL_ID_LENGTH = 24;

    /** Precomputed 1 / (255 * max) so s^2 * v = chroma^2 * INV_255_MAX[max] needs zero float divisions. */
    private static final float[] INV_255_MAX = new float[256];
    /** Exact minimum integer chroma such that (chroma / (float) max) >= 0.18f. */
    private static final int[] MIN_VIVID_CHROMA = new int[256];
    /** Exact Barrett reciprocal ceil(2^21 / chroma) for division-free 24-bin hue computation on [0..6120]. */
    private static final long[] HUE_RECIP_21 = new long[256];

    static {
        for (int m = 1; m < 256; m++) {
            INV_255_MAX[m] = 1f / (255f * m);
            HUE_RECIP_21[m] = m == 1 ? (1L << 21) : ((1L << 21) / m + 1L);
            int minC = m + 1;
            for (int c = 0; c <= m; c++) {
                if (c / (float) m >= 0.18f) {
                    minC = c;
                    break;
                }
            }
            MIN_VIVID_CHROMA[m] = minC;
        }
    }

    private AmbientColorMath() {
    }

    static int rgbDistance(int first, int second) {
        return Math.abs(((first >>> 16) & 0xFF) - ((second >>> 16) & 0xFF))
                + Math.abs(((first >>> 8) & 0xFF) - ((second >>> 8) & 0xFF))
                + Math.abs((first & 0xFF) - (second & 0xFF));
    }

    static int mixArgb(int from, int to, float fraction) {
        if (fraction >= 1f) return to;
        if (fraction <= 0f) return from;
        final int fa = (from >>> 24) & 0xFF;
        final int fr = (from >>> 16) & 0xFF;
        final int fg = (from >>> 8) & 0xFF;
        final int fb = from & 0xFF;
        final int a = Math.round(fa + (((to >>> 24) & 0xFF) - fa) * fraction);
        final int r = Math.round(fr + (((to >>> 16) & 0xFF) - fr) * fraction);
        final int g = Math.round(fg + (((to >>> 8) & 0xFF) - fg) * fraction);
        final int b = Math.round(fb + ((to & 0xFF) - fb) * fraction);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    static int withScaledAlpha(int color, int alpha) {
        final int clamped = alpha < 0 ? 0 : (alpha > 255 ? 255 : alpha);
        final int scaled = clamped * (color >>> 24) / 255;
        return (color & 0x00FFFFFF) | (scaled << 24);
    }

    static boolean isDarkBackground(int color, int maxDarkChannel) {
        return (color >>> 24) == 255
                && ((color >>> 16) & 0xFF) <= maxDarkChannel
                && ((color >>> 8) & 0xFF) <= maxDarkChannel
                && (color & 0xFF) <= maxDarkChannel;
    }

    /**
     * Exact hue-preserving HSV saturation/value remap without trigonometric or sector branches.
     * In HSV, scaling {@code (S, V) -> (S', V')} at fixed hue {@code H} maps every RGB channel
     * linearly as {@code V'*(1 - S') + (V'*S' / chroma) * (c - min)}.
     */
    private static int remapSaturationValue(int alpha, int r, int g, int b, float sOut, float vOut) {
        final int max = Math.max(r, Math.max(g, b));
        final int min = Math.min(r, Math.min(g, b));
        final int chroma = max - min;
        if (chroma == 0 || sOut <= 0f) {
            final int gray = clampByte(Math.round(vOut * 255f));
            return (alpha << 24) | (gray << 16) | (gray << 8) | gray;
        }
        final float base = vOut * (1f - sOut) * 255f;
        final float scale = (vOut * sOut * 255f) / chroma;
        final int rOut = clampByte(Math.round(base + (r - min) * scale));
        final int gOut = clampByte(Math.round(base + (g - min) * scale));
        final int bOut = clampByte(Math.round(base + (b - min) * scale));
        return (alpha << 24) | (rOut << 16) | (gOut << 8) | bOut;
    }

    private static int clampByte(int value) {
        return value < 0 ? 0 : (value > 255 ? 255 : value);
    }

    /**
     * Shorts bar tint: {@code S' = min(0.85, S * 1.25)}, {@code V' = clamp(V * 0.75, 0.1, 0.5)}.
     * Leaves gray videos gray ({@code S = 0 -> S' = 0}).
     */
    static int shortsBarColor(int color) {
        final int r = (color >>> 16) & 0xFF;
        final int g = (color >>> 8) & 0xFF;
        final int b = color & 0xFF;
        final int max = Math.max(r, Math.max(g, b));
        final int min = Math.min(r, Math.min(g, b));
        final float s = max == 0 ? 0f : (max - min) / (float) max;
        final float v = max * (1f / 255f);
        final float sOut = Math.min(0.85f, s * 1.25f);
        final float vOut = Math.max(0.1f, Math.min(0.5f, v * 0.75f));
        return remapSaturationValue(0xFF, r, g, b, sOut, vOut);
    }

    /**
     * Shorts weighted edge average: original weight is {@code w = 0.15 + S * V}.
     * Since {@code S * V == (max - min) / 255} and {@code 0.15 * 255 == 38.25 == 153 / 4},
     * {@code 1020 * w == 153 + 4 * (max - min)} is an exact integer, eliminating every
     * per-pixel {@code Color.colorToHSV} JNI call with zero precision loss.
     */
    static int shortsEdgeColor(int[] pixels, int width, int fromRow, int toRow) {
        final int start = Math.max(0, fromRow) * width;
        final int end = Math.min(pixels.length, Math.max(fromRow, toRow) * width);
        if (start >= end) return 0xFF000000;

        // For <= 1,800,000 pixels, 32-bit int cannot overflow (max w=1173, 1173*255=299,115/px);
        // use 32-bit int fast path for standard Shorts 24x96 samples so SIMD vectorizes 2x wider.
        if (end - start <= 4096) {
            int weightSum = 0;
            int redSum = 0;
            int greenSum = 0;
            int blueSum = 0;
            for (int i = start; i < end; i++) {
                final int pixel = pixels[i];
                final int r = (pixel >>> 16) & 0xFF;
                final int g = (pixel >>> 8) & 0xFF;
                final int b = pixel & 0xFF;
                final int max = Math.max(r, Math.max(g, b));
                final int min = Math.min(r, Math.min(g, b));
                final int w = 153 + ((max - min) << 2);
                weightSum += w;
                redSum += r * w;
                greenSum += g * w;
                blueSum += b * w;
            }
            if (weightSum <= 0) return 0xFF000000;
            final int halfW = weightSum >>> 1;
            final int rAvg = clampByte((redSum + halfW) / weightSum);
            final int gAvg = clampByte((greenSum + halfW) / weightSum);
            final int bAvg = clampByte((blueSum + halfW) / weightSum);
            return 0xFF000000 | (rAvg << 16) | (gAvg << 8) | bAvg;
        }

        long weightSum = 0;
        long redSum = 0;
        long greenSum = 0;
        long blueSum = 0;
        for (int i = start; i < end; i++) {
            final int pixel = pixels[i];
            final int r = (pixel >>> 16) & 0xFF;
            final int g = (pixel >>> 8) & 0xFF;
            final int b = pixel & 0xFF;
            final int max = r > g ? (r > b ? r : b) : (g > b ? g : b);
            final int min = r < g ? (r < b ? r : b) : (g < b ? g : b);
            final long w = 153L + ((max - min) << 2);
            weightSum += w;
            redSum += r * w;
            greenSum += g * w;
            blueSum += b * w;
        }
        if (weightSum <= 0) return 0xFF000000;
        final int rAvg = clampByte((int) ((redSum * 2 + weightSum) / (weightSum * 2)));
        final int gAvg = clampByte((int) ((greenSum * 2 + weightSum) / (weightSum * 2)));
        final int bAvg = clampByte((int) ((blueSum * 2 + weightSum) / (weightSum * 2)));
        return 0xFF000000 | (rAvg << 16) | (gAvg << 8) | bAvg;
    }

    static boolean isShortsBarRow(int[] pixels, int width, int row) {
        final int base = row * width;
        for (int x = 0; x < width; x++) {
            final int pixel = pixels[base + x];
            // Single-mask fast reject: any channel >= 32 sets a bit in 0x00E0E0E0 (> 18 immediately).
            if ((pixel & 0x00E0E0E0) != 0
                    || ((pixel >>> 16) & 0xFF) > SHORTS_MAX_BAR_CHANNEL
                    || ((pixel >>> 8) & 0xFF) > SHORTS_MAX_BAR_CHANNEL
                    || (pixel & 0xFF) > SHORTS_MAX_BAR_CHANNEL) {
                return false;
            }
        }
        return true;
    }

    /**
     * Analyzes a {@code width x height} Shorts sample frame.
     *
     * @param barHistory {@code [0] = lastTopBars, [1] = lastBottomBars} (updated in-place when valid).
     * @param outResult  {@code [0] = topBarRows, [1] = bottomBarRows, [2] = topBarColor, [3] = bottomBarColor}.
     * @return {@code false} if the frame is all-black (e.g. still loading) and should be ignored.
     */
    static boolean analyzeShortsFrame(int[] pixels, int width, int height,
                                      int[] barHistory, int[] outResult) {
        int topBars = 0;
        while (topBars < height && isShortsBarRow(pixels, width, topBars)) topBars++;
        if (topBars >= height - 4) return false;

        int bottomBars = 0;
        while (bottomBars < height - topBars && isShortsBarRow(pixels, width, height - 1 - bottomBars)) {
            bottomBars++;
        }
        if (topBars < 2 || bottomBars < 2
                || Math.abs(topBars - bottomBars) > Math.max(2, Math.max(topBars, bottomBars) / 4)) {
            topBars = 0;
            bottomBars = 0;
        }
        final boolean steady = Math.abs(topBars - barHistory[0]) <= 1
                && Math.abs(bottomBars - barHistory[1]) <= 1;
        barHistory[0] = topBars;
        barHistory[1] = bottomBars;
        if (!steady) {
            topBars = 0;
            bottomBars = 0;
        }

        final int contentRows = height - topBars - bottomBars;
        final int rows = Math.max(2, Math.round(contentRows * SHORTS_EDGE_FRACTION));
        final int topEdge = shortsEdgeColor(pixels, width, topBars, topBars + rows);
        final int bottomEdge = shortsEdgeColor(pixels, width, height - bottomBars - rows, height - bottomBars);
        outResult[0] = topBars;
        outResult[1] = bottomBars;
        outResult[2] = shortsBarColor(topEdge);
        outResult[3] = shortsBarColor(bottomEdge);
        return true;
    }

    /**
     * Should Shorts restart a 400ms color fade? Skips redundant fades & continuous redraws when
     * colors are already within codec noise ({@link #SHORTS_COLOR_DEADBAND}).
     */
    static boolean shouldUpdateShortsColors(boolean hasColors, int currentToTop, int currentToBottom,
                                            int nextTop, int nextBottom) {
        if (!hasColors) return true;
        return rgbDistance(currentToTop, nextTop) > SHORTS_COLOR_DEADBAND
                || rgbDistance(currentToBottom, nextBottom) > SHORTS_COLOR_DEADBAND;
    }

    /**
     * Page glow color transform: deep and rich on a dark page, pale on a light page.
     */
    static int pageGlowColor(int color, boolean dark) {
        final int r = (color >>> 16) & 0xFF;
        final int g = (color >>> 8) & 0xFF;
        final int b = color & 0xFF;
        final int max = Math.max(r, Math.max(g, b));
        final int min = Math.min(r, Math.min(g, b));
        final float s = max == 0 ? 0f : (max - min) / (float) max;
        final float sOut;
        final float vOut;
        if (dark) {
            sOut = Math.max(0.5f, Math.min(0.88f, s * 1.35f));
            vOut = 0.52f;
        } else {
            sOut = Math.max(0.14f, Math.min(0.32f, s * 0.45f));
            vOut = 1f;
        }
        return remapSaturationValue(0xFF, r, g, b, sOut, vOut);
    }

    /**
     * Top-left corner highlight color transform for {@link PageAmbientColors}.
     */
    static int pageBrighter(int color, boolean dark) {
        final int a = (color >>> 24) & 0xFF;
        final int r = (color >>> 16) & 0xFF;
        final int g = (color >>> 8) & 0xFF;
        final int b = color & 0xFF;
        final int max = Math.max(r, Math.max(g, b));
        final int min = Math.min(r, Math.min(g, b));
        final float s = max == 0 ? 0f : (max - min) / (float) max;
        final float v = max * (1f / 255f);
        final float sOut = dark ? s : Math.min(1f, s * 1.3f);
        final float vOut = dark ? Math.min(1f, v * 1.4f) : v;
        return remapSaturationValue(a, r, g, b, sOut, vOut);
    }

    /**
     * Extracts primary and accent glow colors from a sampled page readback against {@code glowPixels}
     * using pure-Java integer max/chroma pre-filtering and direct 24-bin hue sector arithmetic
     * (zero allocations, zero JNI {@code Color.colorToHSV} calls).
     *
     * @param scratch120 Reusable float buffer of length at least {@link #SCRATCH_FLOATS} (120).
     * @param outColors  {@code [0] = primaryGlowColor, [1] = accentGlowColor}.
     * @return {@code true} if enough vivid non-glow pixels were found to produce page colors.
     */
    static boolean analyzePageColors(int[] pixels, int[] glowPixels, int width, int height,
                                     boolean isChannel, boolean darkPage,
                                     float[] scratch120, int[] outColors) {
        final int count = width * height;
        if (count <= 0) return false;
        Arrays.fill(scratch120, 0, SCRATCH_FLOATS, 0f);

        // Layout inside scratch120: [0..23]=weights, [24..47]=reds, [48..71]=greens, [72..95]=blues, [96..119]=scores
        final int rOff = HUE_BINS;
        final int gOff = HUE_BINS * 2;
        final int bOff = HUE_BINS * 3;
        final int sOff = HUE_BINS * 4;

        final float[] inv255Max = INV_255_MAX;
        final int[] minVividChroma = MIN_VIVID_CHROMA;
        final long[] hueRecip = HUE_RECIP_21;
        float total = 0f;
        final float invHeight = 1f / height;
        int idx = 0;
        for (int y = 0; y < height; y++) {
            final float rowWeight = 1.5f - y * invHeight;
            int runBin = -1;
            float runW = 0f;
            float runR = 0f;
            float runG = 0f;
            float runB = 0f;
            for (int x = 0; x < width; x++, idx++) {
                final int pixel = pixels[idx];
                final int glow = glowPixels[idx];
                if (pixel == glow) continue;
                final int r = (pixel >>> 16) & 0xFF;
                final int g = (pixel >>> 8) & 0xFF;
                final int b = pixel & 0xFF;
                // hsv[2] < 0.28f <=> max < 72; checking max/chroma first rejects dull/dark pixels in 4 ops
                final int max = Math.max(r, Math.max(g, b));
                if (max < 72) continue;
                final int min = Math.min(r, Math.min(g, b));
                final int chroma = max - min;
                if (chroma < minVividChroma[max]) continue;

                final int dist = Math.abs(r - ((glow >>> 16) & 0xFF))
                        + Math.abs(g - ((glow >>> 8) & 0xFF))
                        + Math.abs(b - (glow & 0xFF));
                if (dist < PAGE_GLOW_DISTANCE) continue;

                // s^2 * v * rowWeight == (chroma^2 / (255 * max)) * rowWeight (zero float divisions!)
                final float weight = (chroma * chroma) * inv255Max[max] * rowWeight;

                // Division-free exact 24-bin hue sector via Barrett reciprocal multiplication
                final int num;
                if (max == r) {
                    num = g >= b ? ((g - b) << 2) : (chroma * 24 - ((b - g) << 2));
                } else if (max == g) {
                    num = (chroma << 3) + ((b - r) << 2);
                } else {
                    num = (chroma << 4) + ((r - g) << 2);
                }
                int bin = (int) ((num * hueRecip[chroma]) >>> 21);
                if (bin >= HUE_BINS) bin = HUE_BINS - 1;

                if (bin == runBin) {
                    runW += weight;
                    runR += r * weight;
                    runG += g * weight;
                    runB += b * weight;
                } else {
                    if (runBin >= 0) {
                        scratch120[runBin] += runW;
                        scratch120[rOff + runBin] += runR;
                        scratch120[gOff + runBin] += runG;
                        scratch120[bOff + runBin] += runB;
                        total += runW;
                    }
                    runBin = bin;
                    runW = weight;
                    runR = r * weight;
                    runG = g * weight;
                    runB = b * weight;
                }
            }
            if (runBin >= 0) {
                scratch120[runBin] += runW;
                scratch120[rOff + runBin] += runR;
                scratch120[gOff + runBin] += runG;
                scratch120[bOff + runBin] += runB;
                total += runW;
            }
        }

        if (total < count * (isChannel ? 0.003f : 0.01f)) {
            return false;
        }

        int top = 0;
        for (int bin = 0; bin < HUE_BINS; bin++) {
            final int next = bin + 1 == HUE_BINS ? 0 : bin + 1;
            final int prev = bin == 0 ? HUE_BINS - 1 : bin - 1;
            final float score = scratch120[bin] + 0.6f * (scratch120[next] + scratch120[prev]);
            scratch120[sOff + bin] = score;
            if (score > scratch120[sOff + top]) top = bin;
        }

        final float topThreshold = scratch120[sOff + top] * 0.5f;
        int accent = -1;
        for (int bin = 0; bin < HUE_BINS; bin++) {
            int apart = Math.abs(bin - top);
            apart = Math.min(apart, HUE_BINS - apart);
            if (apart >= HUE_BINS / 6 && scratch120[sOff + bin] >= topThreshold
                    && (accent < 0 || scratch120[sOff + bin] > scratch120[sOff + accent])) {
                accent = bin;
            }
        }

        final int primaryAvg = averageHueBinColor(top, scratch120, rOff, gOff, bOff);
        final int primary = pageGlowColor(primaryAvg, darkPage);
        final int accentColor = accent >= 0
                ? pageGlowColor(averageHueBinColor(accent, scratch120, rOff, gOff, bOff), darkPage)
                : primary;
        outColors[0] = primary;
        outColors[1] = accentColor;
        return true;
    }

    private static int averageHueBinColor(int bin, float[] scratch120, int rOff, int gOff, int bOff) {
        float weight = 0f;
        float red = 0f;
        float green = 0f;
        float blue = 0f;
        for (int offset = -1; offset <= 1; offset++) {
            final int index = (bin + offset + HUE_BINS) % HUE_BINS;
            final float factor = offset == 0 ? 1f : 0.5f;
            weight += scratch120[index] * factor;
            red += scratch120[rOff + index] * factor;
            green += scratch120[gOff + index] * factor;
            blue += scratch120[bOff + index] * factor;
        }
        if (weight <= 0f) return 0xFF888888;
        return 0xFF000000
                | (clampByte(Math.round(red / weight)) << 16)
                | (clampByte(Math.round(green / weight)) << 8)
                | clampByte(Math.round(blue / weight));
    }

    static int classifyBrowseId(@Nullable String browseId) {
        if (browseId == null) return PAGE_NONE;
        for (String id : FEED_BROWSE_IDS) {
            if (id.equals(browseId)) return PAGE_FEED;
        }
        if (browseId.length() == CHANNEL_ID_LENGTH && browseId.startsWith("UC")) {
            return PAGE_CHANNEL;
        }
        return PAGE_NONE;
    }

    /**
     * Classifies an ImageView inside a feed card for blurred-thumbnail band handling (#6076).
     */
    static int classifyThumbnailBlurKind(int viewWidth, int viewHeight, int pageWidth,
                                         boolean insideRecyclerViewRow, boolean hasThumbnailAbove,
                                         int viewTop, int thumbnailBottom) {
        if (viewWidth < pageWidth * THUMBNAIL_WIDTH_FRACTION
                || viewHeight <= 0
                || viewHeight > viewWidth * MAX_BLUR_HEIGHT_FRACTION
                || !insideRecyclerViewRow
                || !hasThumbnailAbove) {
            return BLUR_NONE;
        }
        return viewTop - thumbnailBottom <= THUMBNAIL_BLUR_GAP
                ? BLUR_BELOW_THUMBNAIL
                : BLUR_BEHIND_METADATA;
    }

    /**
     * Resolves the transparent or translucent Litho fill color for a lit feed/channel page.
     * Preserves 1 LSB of RGB ({@code (color & 0x00FFFFFF) | 1}) when making a background
     * transparent so pure-black themes ({@code 0xFF000000}) never pass {@code 0} to Litho's
     * {@code ColorDrawable} (which ignores {@code 0} and leaves recycled drawables opaque).
     */
    static int transparentizePageLithoColor(int originalColor, int seeThroughReplacement) {
        return seeThroughReplacement == 0 ? (originalColor & 0x00FFFFFF) | 1 : seeThroughReplacement;
    }
}
