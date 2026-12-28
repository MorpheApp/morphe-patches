/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7245
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardButtons;
import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardStyle;
import app.morphe.extension.reddit.utils.ComposeUtils;

/**
 * Draws the blended title/footer continuations and floating glass button pills for a post card.
 */
final class PostCardStyleDraw {

    private static final float DENSITY = ComposeUtils.getDensity();
    private static final float OVERLAP_PX =
            (PostCardStylePatch.STYLE == PostCardStyle.MATCH ? 40f : 24f) * DENSITY;
    private static final float BOTTOM_SEAM_PX =
            (PostCardStylePatch.STYLE == PostCardStyle.MATCH ? 24f : 16f) * DENSITY;
    private static final float TEXT_RAMP_PX = 32f * DENSITY;
    private static final int FADE_TEXT_TOP_ALPHA = 0xCC;
    private static final float FADE_END_INSET_PX = 28f * DENSITY;
    private static final float FULL_MID_INSET_PX = 12f * DENSITY;
    private static final float FULL_OVERLAP_PX = 48f * DENSITY;
    private static final float LEGACY_OVERLAP_PX = 48f * DENSITY;
    private static final float BLUR_FADE_FULL_PX = 24f * DENSITY;
    private static final float BLUR_MATCH_PX = 72f * DENSITY;

    private static final float MATCH_TINT_LIGHT = 1.0f;
    private static final float MATCH_TINT_DARK = 0.7f;
    private static final float LUMA_R = 0.2126f;
    private static final float LUMA_G = 0.7152f;
    private static final float LUMA_B = 0.0722f;
    private static final int FULL_TOP_COLOR = 0xC7000000;
    private static final int FULL_MID_COLOR = 0xA8000000;
    private static final int FULL_LEGACY_COLOR = 0xFF14181E;

    private static final float PILL_BLUR_FROSTED_PX = 16f * DENSITY;
    private static final float PILL_BLUR_CLEAR_PX = 3f * DENSITY;
    private static final float PILL_BLUR_COLOR_PX = 40f * DENSITY;

    private static final int PILL_TINT_FROSTED_LIGHT = 0x8FFAFBFE;
    private static final int PILL_TINT_FROSTED_DARK = 0x8016191E;
    private static final int PILL_TINT_FROSTED_FALLBACK_LIGHT = 0xD0FAFBFE;
    private static final int PILL_TINT_FROSTED_FALLBACK_DARK = 0xD016191E;
    private static final int PILL_TINT_CLEAR = 0x420C1622;
    private static final int PILL_TINT_COLOR_FALLBACK = 0xB0222831;
    private static final int PILL_SHINE_PERCENT = 70;

    private static final float[] FULL_POSITIONS = new float[3];

    @Nullable
    private static RenderEffect sharedContinuationEffect;
    @Nullable
    private static RenderEffect sharedMatchEffect;
    private static int sharedMatchCardArgb;
    private static boolean sharedMatchCardDark;
    @Nullable
    private static RenderEffect sharedPillEffect;
    @Nullable
    private static Paint sharedSeamFadePaint;
    @Nullable
    private static Paint sharedBottomSeamFadePaint;

    @Nullable
    private RenderNode mediaNode;
    @Nullable
    private RenderNode topBlurNode;
    @Nullable
    private RenderNode bottomBlurNode;
    private boolean mediaValid;
    private int mediaW;
    private int mediaH;
    private boolean topDirty = true;
    private boolean bottomDirty = true;
    private int topBlurW;
    private int topBlurH;
    private float topBlurMediaTop;
    private int topBlurCardArgb;
    private boolean topBlurCardDark;
    private boolean topBlurEffectSet;
    private int bottomBlurW;
    private int bottomBlurH;
    private boolean bottomNodeValid;
    private int bottomBlurCardArgb;
    private boolean bottomBlurCardDark;
    private boolean bottomBlurEffectSet;

    private int cardArgb = Color.WHITE;
    private boolean cardDark;

    private final Paint solidPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fadeTopPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fullTopPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint legacyOverlayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bottomOverlayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textRampPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fadeTextStripPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    @Nullable
    private LinearGradient fadeTopShader;
    private float cachedFadeTopH = -1f;
    private int cachedFadeTopColor;

    @Nullable
    private LinearGradient fullTopShader;
    private float cachedFullTopH = -1f;

    @Nullable
    private LinearGradient legacyOverlayShader;
    private float cachedLegacyH = -1f;
    private int cachedLegacyColor;

    @Nullable
    private LinearGradient bottomOverlayShader;
    private float cachedBottomH = -1f;
    private int cachedBottomColor;

    @Nullable
    private LinearGradient textRampShader;
    private float cachedTextRampH = -1f;
    private int cachedTextRampColor;

    @Nullable
    private LinearGradient fadeTextStripShader;
    private float cachedFadeTextStripH = -1f;
    private float cachedFadeTextStripFadeEnd = -1f;
    private int cachedFadeTextStripColor;

    static final class PillDraw {
        @Nullable
        RenderNode blurNode;
        final Path clipPath = new Path();
        final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean effectApplied;
        float cachedW = -1f;
        float cachedH = -1f;
    }

    PostCardStyleDraw() {
        solidPaint.setStyle(Paint.Style.FILL);
        fadeTopPaint.setStyle(Paint.Style.FILL);
        fullTopPaint.setStyle(Paint.Style.FILL);
        legacyOverlayPaint.setStyle(Paint.Style.FILL);
        bottomOverlayPaint.setStyle(Paint.Style.FILL);
        textRampPaint.setStyle(Paint.Style.FILL);
        fadeTextStripPaint.setStyle(Paint.Style.FILL);
    }

    void setCardColor(int argb, boolean dark) {
        if (this.cardArgb != argb || this.cardDark != dark) {
            this.cardArgb = argb;
            this.cardDark = dark;
            this.topDirty = true;
            this.bottomDirty = true;
        }
    }

    boolean isCardDark() {
        return cardDark;
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    RecordingCanvas beginMediaRecording(int w, int h) {
        if (mediaNode == null) {
            mediaNode = new RenderNode("morphe_post_media");
        }
        mediaNode.setPosition(0, 0, w, h);
        mediaW = w;
        mediaH = h;
        mediaValid = true;
        topDirty = true;
        bottomDirty = true;
        return mediaNode.beginRecording(w, h);
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    void endMediaRecording() {
        if (mediaNode != null) {
            mediaNode.endRecording();
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    void drawMediaAndOverlay(
            Canvas real,
            float w,
            float h,
            float mediaTop,
            boolean stripBelow,
            boolean hasText,
            float stripW,
            float stripH) {
        if (mediaNode != null && mediaValid) {
            real.drawRenderNode(mediaNode);
        }
        drawMediaOverlay(real, w, h, mediaTop, stripBelow, hasText, stripW, stripH);
    }

    void drawTitleBackground(Canvas canvas, float cardW, float mediaTop, float nodeWFloat, float nodeHFloat) {
        if (cardW <= 0f || mediaTop <= 0f) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && canvas.isHardwareAccelerated()) {
            final int nodeW = (int) Math.ceil(nodeWFloat);
            final int nodeH = (int) Math.ceil(nodeHFloat);
            if (nodeW > 0 && nodeH > 0 && (mediaNode == null || !mediaValid || mediaW != nodeW || mediaH != nodeH)) {
                // Create and size the node before the media section records into it later this frame.
                if (mediaNode == null) {
                    mediaNode = new RenderNode("morphe_post_media");
                }
                mediaNode.setPosition(0, 0, nodeW, nodeH);
                mediaNode.beginRecording(nodeW, nodeH);
                mediaNode.endRecording();
                mediaW = nodeW;
                mediaH = nodeH;
                mediaValid = true;
                topDirty = true;
                bottomDirty = true;
            }
        }
        final boolean canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && canvas.isHardwareAccelerated()
                && mediaValid
                && mediaNode != null
                && mediaW > 0
                && mediaH > 0;
        if (!canBlur) {
            solidPaint.setColor(PostCardStylePatch.STYLE == PostCardStyle.FULL
                    ? FULL_LEGACY_COLOR
                    : cardArgb);
            canvas.drawRect(0f, 0f, cardW, mediaTop, solidPaint);
            return;
        }

        ensureTopBlur(mediaTop);
        if (topBlurNode != null) {
            final int sc = canvas.save();
            try {
                canvas.clipRect(0f, 0f, cardW, mediaTop);
                canvas.drawRenderNode(topBlurNode);
            } finally {
                canvas.restoreToCount(sc);
            }
        }

        if (PostCardStylePatch.STYLE == PostCardStyle.FADE) {
            ensureFadeTopShader(mediaTop);
            canvas.drawRect(0f, 0f, cardW, mediaTop, fadeTopPaint);
        } else if (PostCardStylePatch.STYLE == PostCardStyle.FULL) {
            ensureFullTopShader(mediaTop);
            canvas.drawRect(0f, 0f, cardW, mediaTop, fullTopPaint);
        }
    }

    void drawMediaOverlay(
            Canvas canvas,
            float w,
            float h,
            float mediaTop,
            boolean stripBelow,
            boolean hasText,
            float stripW,
            float stripH) {
        if (w <= 0f || h <= 0f) {
            return;
        }
        final boolean canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && canvas.isHardwareAccelerated()
                && mediaValid
                && mediaNode != null
                && mediaW > 0
                && mediaH > 0;
        if (!canBlur) {
            final float legH = Math.min(LEGACY_OVERLAP_PX, h);
            final int baseColor = PostCardStylePatch.STYLE == PostCardStyle.FULL
                    ? FULL_LEGACY_COLOR
                    : cardArgb;
            ensureLegacyShader(legH, baseColor);
            canvas.drawRect(0f, 0f, w, legH, legacyOverlayPaint);
            return;
        }
        if (mediaTop > 0f) {
            ensureTopBlur(mediaTop);
            final float overlap = Math.min(OVERLAP_PX, h);
            if (topBlurNode != null && overlap > 0f) {
                final int sc = canvas.saveLayer(0f, 0f, w, overlap, null);
                try {
                    canvas.save();
                    canvas.translate(0f, -mediaTop);
                    canvas.drawRenderNode(topBlurNode);
                    canvas.restore();
                    canvas.drawRect(0f, 0f, w, overlap, seamFadePaint());
                } finally {
                    canvas.restoreToCount(sc);
                }
            }

            // Reuse the title shaders translated by -mediaTop so the seam is exact.
            if (PostCardStylePatch.STYLE == PostCardStyle.FADE) {
                ensureFadeTopShader(mediaTop);
                final int sc = canvas.save();
                try {
                    canvas.translate(0f, -mediaTop);
                    canvas.drawRect(0f, mediaTop, w, mediaTop + overlap, fadeTopPaint);
                } finally {
                    canvas.restoreToCount(sc);
                }
            } else if (PostCardStylePatch.STYLE == PostCardStyle.FULL) {
                ensureFullTopShader(mediaTop);
                final float fullOv = Math.min(FULL_OVERLAP_PX, h);
                final int sc = canvas.save();
                try {
                    canvas.translate(0f, -mediaTop);
                    canvas.drawRect(0f, mediaTop, w, mediaTop + fullOv, fullTopPaint);
                } finally {
                    canvas.restoreToCount(sc);
                }
            }
        }

        drawBottomSeam(canvas, w, h, stripBelow, stripW, stripH);
        if (hasText) {
            drawTextMediaRamp(canvas, w, h);
        }
    }

    private void drawTextMediaRamp(Canvas canvas, float w, float h) {
        final float rampH = Math.min(TEXT_RAMP_PX, h);
        if (rampH <= 0f) {
            return;
        }
        final int endColor;
        if (PostCardStylePatch.STYLE == PostCardStyle.FULL) {
            endColor = FULL_MID_COLOR;
        } else if (PostCardStylePatch.STYLE == PostCardStyle.FADE) {
            endColor = (FADE_TEXT_TOP_ALPHA << 24) | (cardArgb & 0x00FFFFFF);
        } else {
            return;
        }
        final int startColor = endColor & 0x00FFFFFF;
        ensureTextRampShader(rampH, startColor, endColor);
        final int sc = canvas.save();
        try {
            canvas.translate(0f, h - rampH);
            canvas.drawRect(0f, 0f, w, rampH, textRampPaint);
        } finally {
            canvas.restoreToCount(sc);
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    private void drawBottomSeam(
            Canvas canvas, float w, float h, boolean stripBelow, float stripW, float stripH) {
        if (!stripBelow || stripW <= 0f || stripH <= 0f) {
            return;
        }
        final int overlap = Math.round(OVERLAP_PX);
        ensureBottomBlur((int) Math.ceil(stripW), (int) Math.ceil(stripH), overlap);
        if (bottomBlurNode == null || !bottomNodeValid) {
            return;
        }
        final float seam = Math.min(BOTTOM_SEAM_PX, Math.min(overlap, h));
        if (seam <= 0f) {
            return;
        }
        final float topY = h - seam;
        final int sc = canvas.saveLayer(0f, topY, w, h, null);
        try {
            canvas.save();
            canvas.translate(0f, h - overlap);
            canvas.drawRenderNode(bottomBlurNode);
            canvas.restore();
            canvas.save();
            canvas.translate(0f, h - BOTTOM_SEAM_PX);
            canvas.drawRect(0f, 0f, w, BOTTOM_SEAM_PX, bottomSeamFadePaint());
            canvas.restore();
        } finally {
            canvas.restoreToCount(sc);
        }
    }

    void drawBottomBackground(Canvas canvas, float w, float h, boolean hasText, float textH) {
        if (w <= 0f || h <= 0f) {
            return;
        }
        final boolean canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && canvas.isHardwareAccelerated()
                && mediaValid
                && mediaNode != null
                && mediaW > 0
                && mediaH > 0;
        if (!canBlur) {
            bottomNodeValid = false;
            return;
        }
        final int actionsW = (int) Math.ceil(w);
        final int actionsH = (int) Math.ceil(h);
        final int overlap = Math.round(OVERLAP_PX);
        ensureBottomBlur(actionsW, actionsH, overlap);
        if (bottomBlurNode != null && bottomNodeValid) {
            final int sc = canvas.save();
            try {
                canvas.clipRect(0f, 0f, w, h);
                canvas.translate(0f, -overlap);
                canvas.drawRenderNode(bottomBlurNode);
            } finally {
                canvas.restoreToCount(sc);
            }
        }

        if (hasText) {
            if (PostCardStylePatch.STYLE == PostCardStyle.FADE) {
                final int topColor = (FADE_TEXT_TOP_ALPHA << 24) | (cardArgb & 0x00FFFFFF);
                final float fadeEnd = textH > 0f ? textH : h;
                ensureFadeTextStripShader(h, fadeEnd, topColor, cardArgb);
                canvas.drawRect(0f, 0f, w, h, fadeTextStripPaint);
            } else if (PostCardStylePatch.STYLE == PostCardStyle.FULL) {
                solidPaint.setColor(FULL_MID_COLOR);
                canvas.drawRect(0f, 0f, w, h, solidPaint);
            }
        } else if (PostCardStylePatch.STYLE == PostCardStyle.FADE) {
            ensureBottomOverlayShader(h, cardArgb & 0x00FFFFFF, cardArgb);
            canvas.drawRect(0f, 0f, w, h, bottomOverlayPaint);
        } else if (PostCardStylePatch.STYLE == PostCardStyle.FULL) {
            ensureBottomOverlayShader(h, 0x00000000, FULL_MID_COLOR);
            canvas.drawRect(0f, 0f, w, h, bottomOverlayPaint);
        }
    }

    void drawPillGlass(
            Canvas canvas,
            PillDraw pill,
            float w,
            float h,
            boolean stripBelow,
            float textHeight,
            float srcX,
            float srcY,
            boolean hasSrc) {
        if (w <= 0f || h <= 0f) {
            return;
        }
        final float radius = h / 2f;
        if (pill.cachedW != w || pill.cachedH != h) {
            pill.clipPath.reset();
            pill.clipPath.addRoundRect(0f, 0f, w, h, radius, radius, Path.Direction.CW);
            pill.cachedW = w;
            pill.cachedH = h;
        }

        final boolean canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                && canvas.isHardwareAccelerated()
                && hasSrc
                && (stripBelow
                        ? (bottomNodeValid && bottomBlurNode != null)
                        : (mediaValid && mediaNode != null));

        final float sampleY = stripBelow ? srcY + textHeight + OVERLAP_PX : srcY;
        final boolean shineDark;
        final int tintColor;
        boolean drawBlur = false;
        int blurMargin = 0;

        switch (PostCardStylePatch.BUTTONS) {
            case CLEAR -> {
                drawBlur = canBlur;
                blurMargin = Math.round(PILL_BLUR_CLEAR_PX);
                tintColor = PILL_TINT_CLEAR;
                shineDark = true;
            }
            case COLOR -> {
                if (canBlur) {
                    drawBlur = true;
                    blurMargin = Math.round(PILL_BLUR_COLOR_PX);
                    tintColor = 0;
                } else {
                    tintColor = PILL_TINT_COLOR_FALLBACK;
                }
                shineDark = true;
            }
            default -> {
                if (canBlur) {
                    drawBlur = true;
                    blurMargin = Math.round(PILL_BLUR_FROSTED_PX);
                    tintColor = cardDark ? PILL_TINT_FROSTED_DARK : PILL_TINT_FROSTED_LIGHT;
                } else {
                    tintColor = cardDark ? PILL_TINT_FROSTED_FALLBACK_DARK : PILL_TINT_FROSTED_FALLBACK_LIGHT;
                }
                shineDark = cardDark;
            }
        }

        final int sc = canvas.save();
        try {
            canvas.clipPath(pill.clipPath);
            if (drawBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                RenderNode source = stripBelow ? bottomBlurNode : mediaNode;
                recordPillBlur(pill, source, w, h, blurMargin, srcX, sampleY);
                if (pill.blurNode != null) {
                    canvas.save();
                    canvas.translate(-blurMargin, -blurMargin);
                    canvas.drawRenderNode(pill.blurNode);
                    canvas.restore();
                }
            }
            if (tintColor != 0) {
                pill.tintPaint.setColor(tintColor);
                canvas.drawRect(0f, 0f, w, h, pill.tintPaint);
            }
        } finally {
            canvas.restoreToCount(sc);
        }

        GlassNavigationBarShine.drawSurface(canvas, 0f, 0f, w, h, radius, shineDark, PILL_SHINE_PERCENT, 0);
        GlassNavigationBarShine.drawRim(canvas, 0f, 0f, w, h, radius, shineDark, PILL_SHINE_PERCENT);
    }

    @RequiresApi(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private void recordPillBlur(
            PillDraw pill,
            RenderNode source,
            float w,
            float h,
            int margin,
            float srcX,
            float srcY) {
        final int nodeW = (int) Math.ceil(w) + 2 * margin;
        final int nodeH = (int) Math.ceil(h) + 2 * margin;
        if (nodeW <= 0 || nodeH <= 0) {
            return;
        }
        if (pill.blurNode == null) {
            pill.blurNode = new RenderNode("morphe_post_pill_blur");
            pill.effectApplied = false;
        }
        pill.blurNode.setPosition(0, 0, nodeW, nodeH);
        if (!pill.effectApplied) {
            pill.blurNode.setRenderEffect(pillEffect());
            pill.effectApplied = true;
        }
        RecordingCanvas rec = pill.blurNode.beginRecording(nodeW, nodeH);
        try {
            rec.drawColor(cardArgb);
            rec.translate(-(srcX - margin), -(srcY - margin));
            rec.drawRenderNode(source);
        } finally {
            pill.blurNode.endRecording();
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    private void ensureTopBlur(float mediaTop) {
        final int overlap = Math.round(OVERLAP_PX);
        final int targetW = mediaW;
        final int targetH = (int) Math.ceil(mediaTop) + overlap;
        if (targetW <= 0 || targetH <= 0) {
            return;
        }
        if (!topDirty && topBlurNode != null && topBlurW == targetW
                && topBlurH == targetH && topBlurMediaTop == mediaTop) {
            return;
        }
        if (topBlurNode == null) {
            topBlurNode = new RenderNode("morphe_post_top_blur");
            topBlurEffectSet = false;
        }
        if (!topBlurEffectSet
                || (PostCardStylePatch.STYLE == PostCardStyle.MATCH
                        && (topBlurCardArgb != cardArgb || topBlurCardDark != cardDark))) {
            topBlurNode.setRenderEffect(continuationEffect(cardArgb, cardDark));
            topBlurCardArgb = cardArgb;
            topBlurCardDark = cardDark;
            topBlurEffectSet = true;
        }
        topBlurNode.setPosition(0, 0, targetW, targetH);
        RecordingCanvas rec = topBlurNode.beginRecording(targetW, targetH);
        try {
            rec.drawColor(cardArgb);
            rec.save();
            rec.clipRect(0f, 0f, targetW, mediaTop);
            float edgeY = mediaTop;
            boolean flipped = true;
            while (edgeY > 0f) {
                rec.save();
                if (flipped) {
                    rec.translate(0f, edgeY);
                    rec.scale(1f, -1f);
                } else {
                    rec.translate(0f, edgeY - mediaH);
                }
                rec.drawRenderNode(mediaNode);
                rec.restore();
                edgeY -= mediaH;
                flipped = !flipped;
            }
            rec.restore();

            rec.save();
            rec.clipRect(0f, mediaTop, targetW, targetH);
            rec.translate(0f, mediaTop);
            rec.drawRenderNode(mediaNode);
            rec.restore();
        } finally {
            topBlurNode.endRecording();
        }
        topBlurW = targetW;
        topBlurH = targetH;
        topBlurMediaTop = mediaTop;
        topDirty = false;
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    private void ensureBottomBlur(int actionsW, int actionsH, int overlap) {
        final int targetW = Math.max(mediaW, actionsW);
        final int targetH = actionsH + overlap;
        if (targetW <= 0 || targetH <= 0) {
            return;
        }
        if (!bottomDirty && bottomBlurNode != null && bottomNodeValid
                && bottomBlurW == targetW && bottomBlurH == targetH) {
            return;
        }
        if (bottomBlurNode == null) {
            bottomBlurNode = new RenderNode("morphe_post_bottom_blur");
            bottomBlurEffectSet = false;
        }
        if (!bottomBlurEffectSet
                || (PostCardStylePatch.STYLE == PostCardStyle.MATCH
                        && (bottomBlurCardArgb != cardArgb || bottomBlurCardDark != cardDark))) {
            bottomBlurNode.setRenderEffect(continuationEffect(cardArgb, cardDark));
            bottomBlurCardArgb = cardArgb;
            bottomBlurCardDark = cardDark;
            bottomBlurEffectSet = true;
        }
        bottomBlurNode.setPosition(0, 0, targetW, targetH);
        RecordingCanvas rec = bottomBlurNode.beginRecording(targetW, targetH);
        try {
            rec.drawColor(cardArgb);
            rec.save();
            rec.clipRect(0f, 0f, targetW, overlap);
            rec.translate(0f, overlap - mediaH);
            rec.drawRenderNode(mediaNode);
            rec.restore();

            rec.save();
            rec.clipRect(0f, overlap, targetW, targetH);
            float edgeY = overlap;
            boolean flipped = true;
            while (edgeY < targetH) {
                rec.save();
                if (flipped) {
                    rec.translate(0f, edgeY + mediaH);
                    rec.scale(1f, -1f);
                } else {
                    rec.translate(0f, edgeY);
                }
                rec.drawRenderNode(mediaNode);
                rec.restore();
                edgeY += mediaH;
                flipped = !flipped;
            }
            rec.restore();
        } finally {
            bottomBlurNode.endRecording();
        }
        bottomBlurW = targetW;
        bottomBlurH = targetH;
        bottomNodeValid = true;
        bottomDirty = false;
    }

    private static ColorMatrix matchMatrix(int card, boolean dark) {
        final float k = dark ? MATCH_TINT_DARK : MATCH_TINT_LIGHT;
        final float cr = (card >>> 16) & 0xFF;
        final float cg = (card >>> 8) & 0xFF;
        final float cb = card & 0xFF;
        return new ColorMatrix(new float[]{
                k * (1f - LUMA_R), -k * LUMA_G, -k * LUMA_B, 0f, cr,
                -k * LUMA_R, k * (1f - LUMA_G), -k * LUMA_B, 0f, cg,
                -k * LUMA_R, -k * LUMA_G, k * (1f - LUMA_B), 0f, cb,
                0f, 0f, 0f, 1f, 0f
        });
    }

    static int matchTint(int argb, int card, boolean dark) {
        final float k = dark ? MATCH_TINT_DARK : MATCH_TINT_LIGHT;
        final int r = (argb >>> 16) & 0xFF;
        final int g = (argb >>> 8) & 0xFF;
        final int b = argb & 0xFF;
        final float luma = LUMA_R * r + LUMA_G * g + LUMA_B * b;
        final int outR = clampByte(Math.round(((card >>> 16) & 0xFF) + k * (r - luma)));
        final int outG = clampByte(Math.round(((card >>> 8) & 0xFF) + k * (g - luma)));
        final int outB = clampByte(Math.round((card & 0xFF) + k * (b - luma)));
        return 0xFF000000 | (outR << 16) | (outG << 8) | outB;
    }

    private static int clampByte(int value) {
        if (value < 0) {
            return 0;
        }
        return Math.min(value, 255);
    }

    private void ensureFadeTopShader(float mediaTop) {
        if (fadeTopShader == null || cachedFadeTopH != mediaTop || cachedFadeTopColor != cardArgb) {
            final float startY = Math.max(0f, mediaTop - FADE_END_INSET_PX);
            final float endY = mediaTop + OVERLAP_PX;
            fadeTopShader = new LinearGradient(
                    0f, startY, 0f, endY, cardArgb, cardArgb & 0x00FFFFFF, Shader.TileMode.CLAMP);
            fadeTopPaint.setShader(fadeTopShader);
            cachedFadeTopH = mediaTop;
            cachedFadeTopColor = cardArgb;
        }
    }

    private void ensureFullTopShader(float mediaTop) {
        if (fullTopShader == null || cachedFullTopH != mediaTop) {
            final float endY = mediaTop + FULL_OVERLAP_PX;
            final float midY = Math.max(0f, mediaTop - FULL_MID_INSET_PX);
            FULL_POSITIONS[0] = 0f;
            FULL_POSITIONS[1] = endY > 0f ? midY / endY : 0f;
            FULL_POSITIONS[2] = 1f;
            fullTopShader = new LinearGradient(
                    0f, 0f, 0f, endY,
                    new int[]{FULL_TOP_COLOR, FULL_MID_COLOR, 0x00000000},
                    FULL_POSITIONS,
                    Shader.TileMode.CLAMP);
            fullTopPaint.setShader(fullTopShader);
            cachedFullTopH = mediaTop;
        }
    }

    private void ensureLegacyShader(float h, int baseColor) {
        if (legacyOverlayShader == null || cachedLegacyH != h || cachedLegacyColor != baseColor) {
            legacyOverlayShader = new LinearGradient(
                    0f, 0f, 0f, h, baseColor, baseColor & 0x00FFFFFF, Shader.TileMode.CLAMP);
            legacyOverlayPaint.setShader(legacyOverlayShader);
            cachedLegacyH = h;
            cachedLegacyColor = baseColor;
        }
    }

    private void ensureBottomOverlayShader(float h, int topColor, int bottomColor) {
        final int key = topColor ^ (bottomColor * 31);
        if (bottomOverlayShader == null || cachedBottomH != h || cachedBottomColor != key) {
            bottomOverlayShader = new LinearGradient(
                    0f, 0f, 0f, h, topColor, bottomColor, Shader.TileMode.CLAMP);
            bottomOverlayPaint.setShader(bottomOverlayShader);
            cachedBottomH = h;
            cachedBottomColor = key;
        }
    }

    private void ensureTextRampShader(float h, int startColor, int endColor) {
        final int key = startColor ^ (endColor * 31);
        if (textRampShader == null || cachedTextRampH != h || cachedTextRampColor != key) {
            textRampShader = new LinearGradient(
                    0f, 0f, 0f, h, startColor, endColor, Shader.TileMode.CLAMP);
            textRampPaint.setShader(textRampShader);
            cachedTextRampH = h;
            cachedTextRampColor = key;
        }
    }

    private void ensureFadeTextStripShader(float h, float fadeEnd, int topColor, int bottomColor) {
        final int key = topColor ^ (bottomColor * 31);
        if (fadeTextStripShader == null || cachedFadeTextStripH != h
                || cachedFadeTextStripFadeEnd != fadeEnd || cachedFadeTextStripColor != key) {
            fadeTextStripShader = new LinearGradient(
                    0f, 0f, 0f, fadeEnd, topColor, bottomColor, Shader.TileMode.CLAMP);
            fadeTextStripPaint.setShader(fadeTextStripShader);
            cachedFadeTextStripH = h;
            cachedFadeTextStripFadeEnd = fadeEnd;
            cachedFadeTextStripColor = key;
        }
    }

    private static Paint seamFadePaint() {
        Paint paint = sharedSeamFadePaint;
        if (paint == null) {
            paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setShader(new LinearGradient(
                    0f, 0f, 0f, OVERLAP_PX, Color.BLACK, 0x00000000, Shader.TileMode.CLAMP));
            paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            sharedSeamFadePaint = paint;
        }
        return paint;
    }

    private static Paint bottomSeamFadePaint() {
        Paint paint = sharedBottomSeamFadePaint;
        if (paint == null) {
            paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setShader(new LinearGradient(
                    0f, 0f, 0f, BOTTOM_SEAM_PX, 0x00000000, Color.BLACK, Shader.TileMode.CLAMP));
            paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            sharedBottomSeamFadePaint = paint;
        }
        return paint;
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    private static RenderEffect continuationEffect(int cardArgb, boolean cardDark) {
        if (PostCardStylePatch.STYLE == PostCardStyle.MATCH) {
            if (sharedMatchEffect == null
                    || sharedMatchCardArgb != cardArgb
                    || sharedMatchCardDark != cardDark) {
                sharedMatchEffect = RenderEffect.createChainEffect(
                        RenderEffect.createBlurEffect(
                                BLUR_MATCH_PX, BLUR_MATCH_PX, Shader.TileMode.CLAMP),
                        RenderEffect.createColorFilterEffect(
                                new ColorMatrixColorFilter(matchMatrix(cardArgb, cardDark))));
                sharedMatchCardArgb = cardArgb;
                sharedMatchCardDark = cardDark;
            }
            return sharedMatchEffect;
        }
        RenderEffect effect = sharedContinuationEffect;
        if (effect == null) {
            effect = RenderEffect.createBlurEffect(
                    BLUR_FADE_FULL_PX, BLUR_FADE_FULL_PX, Shader.TileMode.CLAMP);
            sharedContinuationEffect = effect;
        }
        return effect;
    }

    @RequiresApi(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private static RenderEffect pillEffect() {
        RenderEffect effect = sharedPillEffect;
        if (effect != null) {
            return effect;
        }
        switch (PostCardStylePatch.BUTTONS) {
            case CLEAR -> effect = RenderEffect.createBlurEffect(
                    PILL_BLUR_CLEAR_PX, PILL_BLUR_CLEAR_PX, Shader.TileMode.CLAMP);
            case COLOR -> {
                ColorMatrix cm = new ColorMatrix();
                cm.setSaturation(1.8f);
                final float s = 0.55f;
                cm.postConcat(new ColorMatrix(new float[]{
                        s, 0f, 0f, 0f, 0f,
                        0f, s, 0f, 0f, 0f,
                        0f, 0f, s, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                }));
                effect = RenderEffect.createChainEffect(
                        RenderEffect.createBlurEffect(
                                PILL_BLUR_COLOR_PX, PILL_BLUR_COLOR_PX, Shader.TileMode.CLAMP),
                        RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(cm)));
            }
            default -> {
                ColorMatrix cm = new ColorMatrix();
                cm.setSaturation(1.4f);
                effect = RenderEffect.createChainEffect(
                        RenderEffect.createBlurEffect(
                                PILL_BLUR_FROSTED_PX, PILL_BLUR_FROSTED_PX, Shader.TileMode.CLAMP),
                        RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(cm)));
            }
        }
        sharedPillEffect = effect;
        return effect;
    }
}
