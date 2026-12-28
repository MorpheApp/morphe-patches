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
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardButtons;
import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardStyle;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.shared.Utils;

/**
 * Live preview of a single feed post card for the Post card style settings.
 * The style is drawn with the same code as in the feed.
 */
public final class PostCardStylePreview extends View {

    private static final float PREVIEW_HEIGHT_DP = 256f;
    private static final float CARD_CORNER_DP = 16f;
    private static final float HEADER_PAD_DP = 14f;
    private static final float AVATAR_RADIUS_DP = 12f;
    private static final float IMAGE_CORNER_DP = 12f;
    private static final float MEDIA_TOP_DP = 78f;
    private static final int PILL_COUNT = 4;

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

    private static final int[] SKY_COLORS = {SKY_TOP_COLOR, SKY_MID_COLOR, SKY_HORIZON_COLOR};
    private static final float[] SKY_POSITIONS = {0f, 0.58f, 1f};

    private final float density = ComposeUtils.getDensity();

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint skyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint waterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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

    private final PostCardStyleDraw.Pill[] pills = new PostCardStyleDraw.Pill[PILL_COUNT];
    private PostCardStyle style;
    private PostCardButtons buttons;
    private PostCardStyleDraw draw;
    private boolean darkMode;
    private float horizonY;
    private float sunX;
    private float sunY;
    private float sunRadius;
    private float sunHaloRadius;

    private float cachedW = -1f;
    private float cachedH = -1f;
    private PostCardStyle cachedStyle;

    public PostCardStylePreview(Context context) {
        super(context);
        fillPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(density);
        skyPaint.setStyle(Paint.Style.FILL);
        waterPaint.setStyle(Paint.Style.FILL);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
        iconPaint.setStrokeWidth(1.5f * density);
        refresh();
    }

    public void refresh() {
        PostCardStyle newStyle = Settings.POST_CARD_STYLE.get();
        PostCardButtons newButtons = Settings.POST_CARD_BUTTONS.get();
        if (style != newStyle || buttons != newButtons) {
            style = newStyle;
            buttons = newButtons;
            draw = new PostCardStyleDraw(style, buttons);
            for (int i = 0; i < PILL_COUNT; i++) {
                pills[i] = new PostCardStyleDraw.Pill();
            }
        }
        darkMode = Utils.isDarkModeEnabled();
        draw.setCardColor(darkMode ? CARD_DARK : CARD_LIGHT);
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
        final float mediaTop = MEDIA_TOP_DP * density;
        final float imageSide = styled ? 0f : pad;
        final float imageBottom = styled ? h : h - 46f * density;

        cardRect.set(0f, 0f, w, h);
        imageRect.set(imageSide, mediaTop, w - imageSide, imageBottom);

        if (cachedW != w || cachedH != h || cachedStyle != style) {
            cardClipPath.rewind();
            cardClipPath.addRoundRect(cardRect, cardCorner, cardCorner, Path.Direction.CW);
            updateSceneGeometry(imageRect, !styled);
            cachedW = w;
            cachedH = h;
            cachedStyle = style;
        }

        final int saveCount = canvas.save();
        canvas.clipPath(cardClipPath);

        fillPaint.setColor(background);
        canvas.drawRect(cardRect, fillPaint);

        if (styled) {
            drawStyledImage(canvas, w, mediaTop);
        } else {
            drawImage(canvas);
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
        drawActionPill(canvas, 0, styled);
        drawVoteContent(canvas, pillRect, contentColor);

        x += voteW + gap;
        pillRect.set(x, top, x + smallW, bottom);
        drawActionPill(canvas, 1, styled);
        drawCommentIcon(canvas, pillRect.centerX(), pillRect.centerY(), contentColor);

        x += smallW + gap;
        pillRect.set(x, top, x + smallW, bottom);
        drawActionPill(canvas, 2, styled);
        drawRepostIcon(canvas, pillRect.centerX(), pillRect.centerY(), contentColor);

        pillRect.set(w - pad - smallW, top, w - pad, bottom);
        drawActionPill(canvas, 3, styled);
        drawShareIcon(canvas, pillRect.centerX(), pillRect.centerY(), contentColor);
    }

    private void drawActionPill(Canvas canvas, int index, boolean styled) {
        if (styled) {
            final int saveCount = canvas.save();
            canvas.translate(pillRect.left, pillRect.top);
            draw.drawPill(canvas, pills[index], pillRect.width(), pillRect.height(),
                    false, true, pillRect.left, pillRect.top - imageRect.top);
            canvas.restoreToCount(saveCount);
            return;
        }
        final float radius = pillRect.height() / 2f;
        borderPaint.setColor(darkMode ? BORDER_DARK : BORDER_LIGHT);
        canvas.drawRoundRect(pillRect, radius, radius, borderPaint);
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

    /**
     * Draws the image, its blurred copy behind the title, and the transition between them.
     */
    private void drawStyledImage(Canvas canvas, float w, float mediaTop) {
        final float mediaH = imageRect.height();
        final boolean recorded = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && canvas.isHardwareAccelerated();
        if (recorded) {
            recordImage((int) Math.ceil(w), (int) Math.ceil(mediaH), mediaTop);
        }

        draw.drawTitleBackground(canvas, w, mediaTop, w, mediaH);
        if (!recorded) {
            drawImage(canvas);
        }

        final int saveCount = canvas.save();
        canvas.translate(0f, mediaTop);
        if (recorded) {
            canvas.drawRenderNode(draw.getMediaNode());
        }
        draw.drawMediaOverlay(canvas, w, mediaH, mediaTop, false, 0f, 0f);
        canvas.restoreToCount(saveCount);
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private void recordImage(int width, int height, float mediaTop) {
        RenderNode node = draw.getMediaNode();
        // The display list can be discarded while the view is not drawn.
        if (node.hasDisplayList() && node.getWidth() == width && node.getHeight() == height) {
            return;
        }

        node.setPosition(0, 0, width, height);
        RecordingCanvas recording = node.beginRecording(width, height);
        try {
            recording.translate(0f, -mediaTop);
            drawImage(recording);
        } finally {
            node.endRecording();
        }
        draw.onMediaChanged();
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
}
