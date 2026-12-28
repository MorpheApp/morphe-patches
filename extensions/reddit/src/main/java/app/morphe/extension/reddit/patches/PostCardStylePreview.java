/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7245
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

import androidx.annotation.NonNull;

import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardButtons;
import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardStyle;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.shared.Utils;

/**
 * Live preview of a single feed post card for the Post card style settings.
 */
public final class PostCardStylePreview extends View {

    private static final float PREVIEW_HEIGHT_DP = 256f;
    private static final float CARD_CORNER_DP = 16f;
    private static final float HEADER_PAD_DP = 14f;
    private static final float AVATAR_RADIUS_DP = 12f;
    private static final float IMAGE_CORNER_DP = 12f;
    private static final float OVERLAP_DP = 24f;
    private static final float MATCH_OVERLAP_DP = 40f;
    private static final float FADE_INSET_DP = 28f;
    private static final float FULL_MID_INSET_DP = 12f;
    private static final float FULL_OVERLAP_DP = 48f;

    private static final int CARD_LIGHT = Color.WHITE;
    private static final int CARD_DARK = 0xFF14181E;
    private static final int BORDER_LIGHT = 0x1F000000;
    private static final int BORDER_DARK = 0x29FFFFFF;
    private static final int FG_LIGHT = 0xFF181C1F;
    private static final int FG_DARK = 0xFFEEF1F3;
    private static final int MUTED_LIGHT = 0xFF5C6C74;
    private static final int MUTED_DARK = 0xFF8BA2AD;
    private static final int AVATAR_COLOR = 0xFFFF4500;

    private static final int SKY_TOP_COLOR = 0xFF8FB2D6;
    private static final int SKY_MID_COLOR = 0xFFE9C9B4;
    private static final int SKY_HORIZON_COLOR = 0xFFF7D9AE;
    private static final int SUN_HALO_COLOR = 0x44FFF6DF;
    private static final int SUN_CORE_COLOR = 0xF2FFF7E0;
    private static final int RIDGE_FAR_COLOR = 0xFF8C9DBB;
    private static final int RIDGE_NEAR_COLOR = 0xFF56708F;
    private static final int WATER_TOP_COLOR = 0xFFE3B99B;
    private static final int WATER_BOTTOM_COLOR = 0xFF23405A;
    private static final int WATER_GLINT_COLOR = 0x44FFF0D4;

    private static final int FULL_TOP_COLOR = 0xC7000000;
    private static final int FULL_MID_COLOR = 0xA8000000;

    private static final int PILL_FROSTED_LIGHT = 0x8FFAFBFE;
    private static final int PILL_FROSTED_DARK = 0x8016191E;
    private static final int PILL_CLEAR = 0x420C1622;
    private static final int PILL_COLOR = 0xB0234A70;

    private static final int[] SKY_COLORS = {SKY_TOP_COLOR, SKY_MID_COLOR, SKY_HORIZON_COLOR};
    private static final float[] SKY_POSITIONS = {0f, 0.58f, 1f};
    private static final int[] FULL_COLORS = {FULL_TOP_COLOR, FULL_MID_COLOR, 0x00000000};

    private final float density = ComposeUtils.getDensity();
    private final float[] fullPositions = new float[3];

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint skyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint waterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint overlayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillTopLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path cardClipPath = new Path();
    private final Path imageClipPath = new Path();
    private final Path farRidgePath = new Path();
    private final Path nearRidgePath = new Path();
    private final Path iconPath = new Path();
    private final RectF cardRect = new RectF();
    private final RectF imageRect = new RectF();
    private final RectF pillRect = new RectF();
    private final RectF rimRect = new RectF();

    private PostCardStyle style = PostCardStyle.REDDIT;
    private PostCardButtons buttons = PostCardButtons.FROSTED;
    private boolean darkMode;
    private float horizonY;
    private float sunX;
    private float sunY;
    private float sunRadius;
    private float sunHaloRadius;
    private float overlayEndY;

    private float cachedW = -1f;
    private float cachedH = -1f;
    private PostCardStyle cachedStyle;
    private int cachedBackground;

    public PostCardStylePreview(Context context) {
        super(context);
        fillPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(density);
        skyPaint.setStyle(Paint.Style.FILL);
        waterPaint.setStyle(Paint.Style.FILL);
        overlayPaint.setStyle(Paint.Style.FILL);
        pillFillPaint.setStyle(Paint.Style.FILL);
        pillRimPaint.setStyle(Paint.Style.STROKE);
        pillTopLinePaint.setStyle(Paint.Style.STROKE);
        pillTopLinePaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
        iconPaint.setStrokeWidth(1.5f * density);
        refresh();
    }

    public void refresh() {
        style = Settings.POST_CARD_STYLE.get();
        buttons = Settings.POST_CARD_BUTTONS.get();
        darkMode = Utils.isDarkModeEnabled();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final int height = Math.round(PREVIEW_HEIGHT_DP * density);
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final float w = getWidth();
        final float h = getHeight();
        if (w <= 0f || h <= 0f) {
            return;
        }

        final int background = darkMode ? CARD_DARK : CARD_LIGHT;
        final int foreground = darkMode ? FG_DARK : FG_LIGHT;
        final int muted = darkMode ? MUTED_DARK : MUTED_LIGHT;
        final boolean styled = style != PostCardStyle.REDDIT;
        final int titleColor = style == PostCardStyle.FULL ? Color.WHITE : foreground;
        final int headerColor = style == PostCardStyle.FULL ? 0xE6FFFFFF : muted;

        final float pad = HEADER_PAD_DP * density;
        final float cardCorner = CARD_CORNER_DP * density;
        final float mediaTop = 78f * density;
        final float imageSide = styled ? 0f : pad;
        final float imageBottom = styled ? h : h - 46f * density;

        cardRect.set(0f, 0f, w, h);
        imageRect.set(imageSide, mediaTop, w - imageSide, imageBottom);

        if (cachedW != w || cachedH != h || cachedStyle != style || cachedBackground != background) {
            cardClipPath.rewind();
            cardClipPath.addRoundRect(cardRect, cardCorner, cardCorner, Path.Direction.CW);
            updateSceneGeometry(imageRect, !styled);
            updateOverlayShader(background, 0f, mediaTop);
            cachedW = w;
            cachedH = h;
            cachedStyle = style;
            cachedBackground = background;
        }

        final int saveCount = canvas.save();
        canvas.clipPath(cardClipPath);

        fillPaint.setColor(background);
        canvas.drawRect(cardRect, fillPaint);

        if (styled) {
            fillPaint.setColor(SKY_TOP_COLOR);
            canvas.drawRect(0f, 0f, w, mediaTop, fillPaint);
        }

        drawImage(canvas);

        if (styled) {
            if (style == PostCardStyle.MATCH) {
                fillPaint.setColor(PostCardStyleDraw.matchTint(
                        SKY_TOP_COLOR, background, PostCardStylePatch.isDarkColor(background)));
                canvas.drawRect(0f, 0f, w, mediaTop, fillPaint);
                canvas.drawRect(0f, mediaTop, w, Math.min(overlayEndY, imageRect.bottom), overlayPaint);
            } else {
                canvas.drawRect(0f, 0f, w, Math.min(overlayEndY, imageRect.bottom), overlayPaint);
            }
        }

        drawHeaderAndTitle(canvas, w, pad, headerColor, titleColor);
        drawActionRow(canvas, w, h, pad, styled, foreground, muted);

        canvas.restoreToCount(saveCount);

        final float halfStroke = 0.5f * density;
        rimRect.set(cardRect);
        rimRect.inset(halfStroke, halfStroke);
        borderPaint.setColor(darkMode ? BORDER_DARK : BORDER_LIGHT);
        canvas.drawRoundRect(rimRect, cardCorner - halfStroke, cardCorner - halfStroke, borderPaint);
    }

    private void drawHeaderAndTitle(Canvas canvas, float w, float pad, int headerColor, int titleColor) {
        final float avatarR = AVATAR_RADIUS_DP * density;
        final float avatarCx = pad + avatarR;
        final float avatarCy = pad + avatarR;
        fillPaint.setColor(AVATAR_COLOR);
        canvas.drawCircle(avatarCx, avatarCy, avatarR, fillPaint);

        final float textX = avatarCx + avatarR + 8f * density;
        fillPaint.setColor(headerColor);
        canvas.drawRoundRect(textX, avatarCy - 8f * density, textX + 86f * density, avatarCy - 1f * density,
                3.5f * density, 3.5f * density, fillPaint);
        fillPaint.setColor(Utils.withAlpha(headerColor, 0x99));
        canvas.drawRoundRect(textX, avatarCy + 3f * density, textX + 52f * density, avatarCy + 8f * density,
                2.5f * density, 2.5f * density, fillPaint);

        final float dotCx = w - pad - 4f * density;
        final float dotR = 1.6f * density;
        final float dotStep = 5f * density;
        fillPaint.setColor(headerColor);
        canvas.drawCircle(dotCx, avatarCy - dotStep, dotR, fillPaint);
        canvas.drawCircle(dotCx, avatarCy, dotR, fillPaint);
        canvas.drawCircle(dotCx, avatarCy + dotStep, dotR, fillPaint);

        final float titleTop = avatarCy + avatarR + 10f * density;
        final float titleH = 10f * density;
        final float titleR = 5f * density;
        fillPaint.setColor(titleColor);
        canvas.drawRoundRect(pad, titleTop, w - pad - 28f * density, titleTop + titleH, titleR, titleR, fillPaint);
        final float line2Top = titleTop + titleH + 6f * density;
        canvas.drawRoundRect(pad, line2Top, pad + (w - 2f * pad) * 0.62f, line2Top + titleH, titleR, titleR, fillPaint);
    }

    private void drawActionRow(
            Canvas canvas, float w, float h, float pad, boolean styled, int foreground, int muted) {
        final float pillH = 30f * density;
        final float bottom = h - 10f * density;
        final float top = bottom - pillH;
        final float gap = 8f * density;
        final int contentColor = styled ? pillContentColor(foreground) : muted;

        final float voteW = 76f * density;
        final float smallW = 48f * density;

        float x = pad;
        pillRect.set(x, top, x + voteW, bottom);
        drawActionPill(canvas, pillRect, styled);
        drawVoteContent(canvas, pillRect, contentColor);

        x += voteW + gap;
        pillRect.set(x, top, x + smallW, bottom);
        drawActionPill(canvas, pillRect, styled);
        drawCommentIcon(canvas, pillRect.centerX(), pillRect.centerY(), contentColor);

        x += smallW + gap;
        pillRect.set(x, top, x + smallW, bottom);
        drawActionPill(canvas, pillRect, styled);
        drawRepostIcon(canvas, pillRect.centerX(), pillRect.centerY(), contentColor);

        pillRect.set(w - pad - smallW, top, w - pad, bottom);
        drawActionPill(canvas, pillRect, styled);
        drawShareIcon(canvas, pillRect.centerX(), pillRect.centerY(), contentColor);
    }

    private void drawActionPill(Canvas canvas, RectF rect, boolean styled) {
        if (styled) {
            drawGlassPill(canvas, rect);
            return;
        }
        final float radius = rect.height() / 2f;
        rimRect.set(rect);
        borderPaint.setColor(darkMode ? BORDER_DARK : BORDER_LIGHT);
        canvas.drawRoundRect(rimRect, radius, radius, borderPaint);
    }

    private void drawVoteContent(Canvas canvas, RectF rect, int color) {
        final float cy = rect.centerY();
        final float s = 4f * density;
        iconPaint.setColor(color);
        iconPath.rewind();
        final float upX = rect.left + 16f * density;
        iconPath.moveTo(upX - s, cy + s * 0.5f);
        iconPath.lineTo(upX, cy - s * 0.7f);
        iconPath.lineTo(upX + s, cy + s * 0.5f);
        canvas.drawPath(iconPath, iconPaint);

        fillPaint.setColor(color);
        canvas.drawRoundRect(rect.centerX() - 10f * density, cy - 3f * density,
                rect.centerX() + 10f * density, cy + 3f * density, 3f * density, 3f * density, fillPaint);

        iconPath.rewind();
        final float downX = rect.right - 16f * density;
        iconPath.moveTo(downX - s, cy - s * 0.5f);
        iconPath.lineTo(downX, cy + s * 0.7f);
        iconPath.lineTo(downX + s, cy - s * 0.5f);
        canvas.drawPath(iconPath, iconPaint);
    }

    private void drawCommentIcon(Canvas canvas, float cx, float cy, int color) {
        final float rw = 6f * density;
        final float rh = 4.5f * density;
        iconPaint.setColor(color);
        rimRect.set(cx - rw, cy - rh - density, cx + rw, cy + rh - density);
        canvas.drawRoundRect(rimRect, 2.5f * density, 2.5f * density, iconPaint);
    }

    private void drawRepostIcon(Canvas canvas, float cx, float cy, int color) {
        final float s = 4.5f * density;
        iconPaint.setColor(color);
        iconPath.rewind();
        iconPath.moveTo(cx - s, cy - s * 0.6f);
        iconPath.lineTo(cx + s, cy - s * 0.6f);
        iconPath.lineTo(cx + s * 0.4f, cy - s * 1.2f);
        iconPath.moveTo(cx + s, cy + s * 0.6f);
        iconPath.lineTo(cx - s, cy + s * 0.6f);
        iconPath.lineTo(cx - s * 0.4f, cy + s * 1.2f);
        canvas.drawPath(iconPath, iconPaint);
    }

    private void drawShareIcon(Canvas canvas, float cx, float cy, int color) {
        final float s = 4.5f * density;
        iconPaint.setColor(color);
        iconPath.rewind();
        iconPath.moveTo(cx - s, cy + s * 0.5f);
        iconPath.lineTo(cx + s, cy - s * 0.4f);
        iconPath.lineTo(cx + s * 0.2f, cy - s * 1.2f);
        canvas.drawPath(iconPath, iconPaint);
    }

    private int pillContentColor(int themeForeground) {
        if (buttons == PostCardButtons.CLEAR || buttons == PostCardButtons.COLOR) {
            return Color.WHITE;
        }
        return themeForeground;
    }

    private void updateSceneGeometry(RectF rect, boolean rounded) {
        final float l = rect.left;
        final float t = rect.top;
        final float r = rect.right;
        final float b = rect.bottom;
        final float w = rect.width();
        final float h = rect.height();

        imageClipPath.rewind();
        if (rounded) {
            final float corner = IMAGE_CORNER_DP * density;
            imageClipPath.addRoundRect(rect, corner, corner, Path.Direction.CW);
        } else {
            imageClipPath.addRect(rect, Path.Direction.CW);
        }

        horizonY = t + h * (2f / 3f);
        sunX = l + w * 0.68f;
        sunY = t + h * 0.42f;
        sunRadius = Math.min(w, h) * 0.085f;
        sunHaloRadius = sunRadius * 2.2f;

        skyPaint.setShader(new LinearGradient(
                0f, t, 0f, horizonY, SKY_COLORS, SKY_POSITIONS, Shader.TileMode.CLAMP));
        waterPaint.setShader(new LinearGradient(
                0f, horizonY, 0f, b, WATER_TOP_COLOR, WATER_BOTTOM_COLOR, Shader.TileMode.CLAMP));

        farRidgePath.rewind();
        farRidgePath.moveTo(l, horizonY + density);
        farRidgePath.lineTo(l, horizonY - h * 0.14f);
        farRidgePath.lineTo(l + w * 0.14f, horizonY - h * 0.25f);
        farRidgePath.lineTo(l + w * 0.28f, horizonY - h * 0.13f);
        farRidgePath.lineTo(l + w * 0.44f, horizonY - h * 0.29f);
        farRidgePath.lineTo(l + w * 0.60f, horizonY - h * 0.16f);
        farRidgePath.lineTo(l + w * 0.78f, horizonY - h * 0.22f);
        farRidgePath.lineTo(l + w * 0.91f, horizonY - h * 0.14f);
        farRidgePath.lineTo(r, horizonY - h * 0.18f);
        farRidgePath.lineTo(r, horizonY + density);
        farRidgePath.close();

        nearRidgePath.rewind();
        nearRidgePath.moveTo(l, horizonY + density);
        nearRidgePath.lineTo(l, horizonY - h * 0.08f);
        nearRidgePath.lineTo(l + w * 0.10f, horizonY - h * 0.16f);
        nearRidgePath.lineTo(l + w * 0.24f, horizonY - h * 0.07f);
        nearRidgePath.lineTo(l + w * 0.36f, horizonY - h * 0.15f);
        nearRidgePath.lineTo(l + w * 0.54f, horizonY - h * 0.06f);
        nearRidgePath.lineTo(l + w * 0.70f, horizonY - h * 0.14f);
        nearRidgePath.lineTo(l + w * 0.86f, horizonY - h * 0.08f);
        nearRidgePath.lineTo(r, horizonY - h * 0.12f);
        nearRidgePath.lineTo(r, horizonY + density);
        nearRidgePath.close();
    }

    private void updateOverlayShader(int bg, float sheetTop, float mediaTop) {
        if (style == PostCardStyle.FADE) {
            final float startY = Math.max(sheetTop, mediaTop - FADE_INSET_DP * density);
            overlayEndY = mediaTop + OVERLAP_DP * density;
            overlayPaint.setShader(new LinearGradient(
                    0f, startY, 0f, overlayEndY, bg, bg & 0x00FFFFFF, Shader.TileMode.CLAMP));
        } else if (style == PostCardStyle.MATCH) {
            overlayEndY = mediaTop + MATCH_OVERLAP_DP * density;
            final int tint = PostCardStyleDraw.matchTint(
                    SKY_TOP_COLOR, bg, PostCardStylePatch.isDarkColor(bg));
            overlayPaint.setShader(new LinearGradient(
                    0f, mediaTop, 0f, overlayEndY, tint, tint & 0x00FFFFFF, Shader.TileMode.CLAMP));
        } else if (style == PostCardStyle.FULL) {
            overlayEndY = mediaTop + FULL_OVERLAP_DP * density;
            final float span = overlayEndY - sheetTop;
            final float midY = Math.max(sheetTop, mediaTop - FULL_MID_INSET_DP * density);
            fullPositions[0] = 0f;
            fullPositions[1] = span > 0f ? (midY - sheetTop) / span : 0f;
            fullPositions[2] = 1f;
            overlayPaint.setShader(new LinearGradient(
                    0f, sheetTop, 0f, overlayEndY, FULL_COLORS, fullPositions, Shader.TileMode.CLAMP));
        } else {
            overlayEndY = sheetTop;
            overlayPaint.setShader(null);
        }
    }

    private void drawImage(Canvas canvas) {
        if (imageRect.width() <= 0f || imageRect.height() <= 0f) {
            return;
        }
        final int saveCount = canvas.save();
        canvas.clipPath(imageClipPath);

        canvas.drawRect(imageRect.left, imageRect.top, imageRect.right, horizonY, skyPaint);

        fillPaint.setColor(SUN_HALO_COLOR);
        canvas.drawCircle(sunX, sunY, sunHaloRadius, fillPaint);
        fillPaint.setColor(SUN_CORE_COLOR);
        canvas.drawCircle(sunX, sunY, sunRadius, fillPaint);

        fillPaint.setColor(RIDGE_FAR_COLOR);
        canvas.drawPath(farRidgePath, fillPaint);
        fillPaint.setColor(RIDGE_NEAR_COLOR);
        canvas.drawPath(nearRidgePath, fillPaint);

        canvas.drawRect(imageRect.left, horizonY, imageRect.right, imageRect.bottom, waterPaint);

        fillPaint.setColor(WATER_GLINT_COLOR);
        float glintY = horizonY + (imageRect.bottom - horizonY) * 0.16f;
        float glintW = sunRadius * 1.35f;
        canvas.drawRect(sunX - glintW, glintY, sunX + glintW, glintY + 2f * density, fillPaint);
        glintY += 6f * density;
        glintW *= 0.65f;
        canvas.drawRect(sunX - glintW, glintY, sunX + glintW, glintY + 1.5f * density, fillPaint);

        canvas.restoreToCount(saveCount);
    }

    private void drawGlassPill(Canvas canvas, RectF rect) {
        final float radius = rect.height() / 2f;
        final boolean lightFrosted = buttons == PostCardButtons.FROSTED && !darkMode;
        final int fillColor;
        if (buttons == PostCardButtons.CLEAR) {
            fillColor = PILL_CLEAR;
        } else if (buttons == PostCardButtons.COLOR) {
            fillColor = PILL_COLOR;
        } else {
            fillColor = darkMode ? PILL_FROSTED_DARK : PILL_FROSTED_LIGHT;
        }

        pillFillPaint.setColor(fillColor);
        canvas.drawRoundRect(rect, radius, radius, pillFillPaint);

        final float lineInset = radius * 0.6f;
        final float lineLeft = rect.left + lineInset;
        final float lineRight = rect.right - lineInset;
        if (lineRight > lineLeft) {
            final float lineY = rect.top + 1.5f * density;
            pillTopLinePaint.setStrokeWidth(density);
            pillTopLinePaint.setColor(lightFrosted ? 0xB3FFFFFF : 0x80FFFFFF);
            canvas.drawLine(lineLeft, lineY, lineRight, lineY, pillTopLinePaint);
        }

        final float halfStroke = 0.5f * density;
        rimRect.set(rect);
        rimRect.inset(halfStroke, halfStroke);
        final float rimRadius = Math.max(0f, radius - halfStroke);
        pillRimPaint.setStrokeWidth(density);
        pillRimPaint.setColor(lightFrosted ? 0xCCFFFFFF : 0x99FFFFFF);
        canvas.drawRoundRect(rimRect, rimRadius, rimRadius, pillRimPaint);
    }
}
