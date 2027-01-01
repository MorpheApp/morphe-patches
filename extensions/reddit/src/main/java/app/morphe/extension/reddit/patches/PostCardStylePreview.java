/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7245
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import app.morphe.extension.reddit.patches.PostButtonStylePatch.Position;
import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardButtons;
import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardStyle;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.ViewDirection;

/**
 * Live preview of a feed post card for the post cards settings.
 * The card style, colours and stack rules are shared with the feed patches.
 */
public final class PostCardStylePreview extends LivePreview {

    private static final float PREVIEW_HEIGHT_DP = 256f;
    private static final float SECOND_CARD_PEEK_DP = 44f;
    private static final float STACK_PEEK_DP = 26f;
    private static final float MAX_CONTENT_WIDTH_DP = 420f;
    private static final float VIEW_CORNER_DP = 16f;
    private static final float HEADER_PAD_DP = 14f;
    private static final float AVATAR_RADIUS_DP = 12f;
    private static final float IMAGE_CORNER_DP = 12f;
    private static final float MEDIA_TOP_DP = 78f;
    private static final float MEDIA_BOTTOM_MARGIN_DP = 46f;
    private static final float ACTIONS_BOTTOM_MARGIN_DP = 10f;
    private static final float ACTION_PILL_HEIGHT_DP = 30f;
    private static final float ACTION_PILL_GAP_DP = 8f;
    private static final float VOTE_PILL_WIDTH_DP = 76f;
    private static final float SMALL_PILL_WIDTH_DP = 48f;
    private static final float STRIP_EXTRA_HEIGHT_DP = 24f;
    private static final float STRIP_AVATAR_RADIUS_DP = 8f;
    private static final int PILL_COUNT = 4;

    private static final int BORDER_LIGHT = 0x1F000000;
    private static final int BORDER_DARK = 0x29FFFFFF;
    private static final int AVATAR_COLOR = 0xFFFF4500;
    private static final int SECOND_AVATAR_COLOR = 0xFF2563EB;

    private static final int[] STACK_AVATAR_COLORS = {
            0xFF2563EB,
            0xFF0D9488,
            0xFF7C3AED,
            0xFFD97706,
            0xFFE11D48
    };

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

    /**
     * Blurred strip nodes for Android 12+. Kept in a separate class so Android 9 never loads them.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static final class StackBlurNodes {
        private RenderNode[] nodes = new RenderNode[0];
        private boolean[] dirty = new boolean[0];
        private float[] recordedBlurPx = new float[0];
        private int cachedWidth = -1;
        private int cachedHeight = -1;
        private float cachedCornerPx = -1f;
        private int cachedCardColor;
        private int cachedHeaderColor;
        private int cachedTitleColor;
        private boolean cachedRtl;

        void prepare(int count,
                     int width,
                     int height,
                     float cornerPx,
                     int cardColor,
                     int headerColor,
                     int titleColor,
                     boolean rtl) {
            if (nodes.length != count) {
                nodes = new RenderNode[count];
                dirty = new boolean[count];
                recordedBlurPx = new float[count];
                for (int i = 0; i < count; i++) {
                    nodes[i] = new RenderNode("morphe_stack_strip_" + i);
                    dirty[i] = true;
                    recordedBlurPx[i] = -1f;
                }
            }

            if (cachedWidth != width
                    || cachedHeight != height
                    || cachedCornerPx != cornerPx
                    || cachedCardColor != cardColor
                    || cachedHeaderColor != headerColor
                    || cachedTitleColor != titleColor
                    || cachedRtl != rtl) {
                cachedWidth = width;
                cachedHeight = height;
                cachedCornerPx = cornerPx;
                cachedCardColor = cardColor;
                cachedHeaderColor = headerColor;
                cachedTitleColor = titleColor;
                cachedRtl = rtl;
                for (int i = 0; i < dirty.length; i++) {
                    dirty[i] = true;
                }
            }
        }

        RenderNode getStripNode(PostCardStylePreview preview,
                                int index,
                                float blurPx,
                                int avatarColor) {
            RenderNode node = nodes[index];
            if (dirty[index] || !node.hasDisplayList()
                    || node.getWidth() != cachedWidth || node.getHeight() != cachedHeight) {
                dirty[index] = false;
                node.setPosition(0, 0, cachedWidth, cachedHeight);
                RecordingCanvas recording = node.beginRecording(cachedWidth, cachedHeight);
                try {
                    preview.drawStripCardBody(recording, cachedWidth, cachedHeight, cachedCornerPx,
                            cachedCardColor, cachedHeaderColor, cachedTitleColor, avatarColor, cachedRtl);
                } finally {
                    node.endRecording();
                }
            }

            if (recordedBlurPx[index] != blurPx) {
                recordedBlurPx[index] = blurPx;
                node.setRenderEffect(blurPx > 0f
                        ? RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                        : null);
            }
            return node;
        }
    }

    private final float density = ComposeUtils.getDensity();

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint skyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint waterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path viewClipPath = new Path();
    private final Path cardClipPath = new Path();
    private final Path stripClipPath = new Path();
    private final Path imageClipPath = new Path();
    private final Path farRidgePath = new Path();
    private final Path nearRidgePath = new Path();
    private final Path iconPath = new Path();
    private final RectF viewRect = new RectF();
    private final RectF cardRect = new RectF();
    private final RectF stripRect = new RectF();
    private final RectF shadowRect = new RectF();
    private final RectF imageRect = new RectF();
    private final RectF pillRect = new RectF();
    private final RectF rimRect = new RectF();
    private final Path pillShapePath = new Path();
    private final float[] pillCornerRadii = new float[8];
    private final RectF avatarRect = new RectF();

    private final PostCardStyleDraw.Pill[] pills = new PostCardStyleDraw.Pill[PILL_COUNT];

    private PostCardStyle style = PostCardStyle.REDDIT;
    private PostCardButtons buttons = PostCardButtons.FROSTED;
    private boolean buttonsJoined;
    private boolean buttonsTonal;
    @ColorInt
    private int tonalColor;
    private float innerCornerPx;
    @Nullable
    private PostCardStyleDraw draw;
    private boolean fullWidthMedia;
    private boolean cardsEnabled;
    private float cardCornerDp;
    private float imageCornerPx;
    private int cardSpacingDp;
    private boolean stacked;
    private int stackCount;
    private int stackDimPercent;
    private int stackBlurDp;

    @ColorInt
    private int cardColor;
    private boolean cardDark;

    @Nullable
    private StackBlurNodes stackBlurNodes;

    private float horizonY;
    private float sunX;
    private float sunY;
    private float sunRadius;
    private float sunHaloRadius;

    private float cachedCardW = -1f;
    private float cachedCardH = -1f;
    private float cachedCornerPx = -1f;
    private float cachedImageCornerPx = -1f;
    private boolean cachedRoundImage;
    private PostCardStyle cachedStyle;
    private float contentScale = 1f;
    private int lastMeasuredHeight = -1;

    public PostCardStylePreview(Context context) {
        super(context);
        fillPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(density);
        shadowPaint.setColor(Color.BLACK);
        shadowPaint.setMaskFilter(new BlurMaskFilter(
                RoundedPostCardsPatch.SHADOW_BLUR_DP * density, BlurMaskFilter.Blur.NORMAL));
        skyPaint.setStyle(Paint.Style.FILL);
        waterPaint.setStyle(Paint.Style.FILL);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
        iconPaint.setStrokeWidth(1.5f * density);
        refresh();
    }

    /**
     * @return If any patch shown by this preview is included.
     */
    public static boolean isSupported() {
        return PostCardStylePatch.isPatchIncluded()
                || PostButtonStylePatch.isPatchIncluded()
                || RoundedPostCardsPatch.isPatchIncluded()
                || FullWidthFeedMediaPatch.isPatchIncluded();
    }

    @Override
    public void refresh() {
        try {
            PostCardStyle newStyle = PostCardStylePatch.isPatchIncluded()
                    ? Settings.POST_CARD_STYLE.get()
                    : PostCardStyle.REDDIT;
            PostCardButtons newButtons = PostCardStylePatch.isPatchIncluded()
                    ? Settings.POST_CARD_BUTTONS.get()
                    : PostCardButtons.FROSTED;
            if (draw == null || style != newStyle || buttons != newButtons) {
                style = newStyle;
                buttons = newButtons;
                draw = new PostCardStyleDraw(style, buttons);
                for (int i = 0; i < PILL_COUNT; i++) {
                    pills[i] = new PostCardStyleDraw.Pill();
                }
            }

            readThemeColors();

            buttonsJoined = PostButtonStylePatch.isPreviewJoined();
            buttonsTonal = PostButtonStylePatch.isPreviewTonal();
            innerCornerPx = CornerStylePatch.getPreviewCornerSize(PostButtonStylePatch.INNER_DP) * density;
            tonalColor = !buttonsTonal ? Color.TRANSPARENT
                    : ThemePatch.isPatchIncluded()
                    ? ThemePatch.getTonalPreviewColor(ThemePatch.getPreviewColors(darkMode, false), false, darkMode)
                    : toArgb(ThemePatch.getTonalColor(darkMode));

            fullWidthMedia = FullWidthFeedMediaPatch.isPatchIncluded()
                    && Settings.FULL_WIDTH_FEED_MEDIA.get();

            imageCornerPx = CornerStylePatch.getPreviewCornerSize(IMAGE_CORNER_DP) * density;
            cardsEnabled = RoundedPostCardsPatch.isPatchIncluded() && Settings.FEED_CARDS.get();
            if (cardsEnabled) {
                cardCornerDp = CornerStylePatch.getPreviewCornerSize(getValue(Settings.FEED_CARDS_CORNER));
                cardSpacingDp = getValue(Settings.FEED_CARDS_SPACING);
                cardColor = RoundedPostCardsPatch.getCardColor(backgroundColor);
                cardDark = RoundedPostCardsPatch.isDarkCardColor(backgroundColor);
                stacked = Settings.FEED_CARDS_STACKED.get();
                stackCount = stacked ? getValue(Settings.FEED_CARDS_STACK_COUNT) : 0;
                stackDimPercent = stacked ? getValue(Settings.FEED_CARDS_STACK_DIM_AMOUNT) : 0;
                stackBlurDp = stacked && RoundedPostCardsPatch.isStackBlurSupported()
                        ? getValue(Settings.FEED_CARDS_STACK_BLUR_AMOUNT)
                        : 0;
            } else {
                cardCornerDp = 0;
                cardSpacingDp = 0;
                cardColor = backgroundColor;
                cardDark = darkMode;
                stacked = false;
                stackCount = 0;
                stackDimPercent = 0;
                stackBlurDp = 0;
            }

            draw.setCardColor(cardColor);

            final int desiredHeight = getPreviewHeight();
            if (lastMeasuredHeight != desiredHeight) {
                lastMeasuredHeight = desiredHeight;
                requestLayout();
            }
            invalidate();
        } catch (Exception ex) {
            Logger.printException(() -> "refresh failure", ex);
        }
    }

    private int getPreviewHeight() {
        float heightDp = PREVIEW_HEIGHT_DP;
        if (cardsEnabled) {
            heightDp += cardSpacingDp * 1.5f;
            heightDp += stacked ? stackCount * STACK_PEEK_DP : SECOND_CARD_PEEK_DP;
        }
        final float fullHeight = heightDp * density;
        final float maxHeight = getResources().getDisplayMetrics().heightPixels / 2f;
        contentScale = maxHeight > 0f && fullHeight > 0f
                ? Math.min(1f, maxHeight / fullHeight)
                : 1f;
        return Math.round(fullHeight * contentScale);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final int height = getPreviewHeight();
        lastMeasuredHeight = height;
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final float viewW = getWidth() / contentScale;
        final float viewH = getHeight() / contentScale;
        if (viewW <= 0f || viewH <= 0f || draw == null) {
            return;
        }

        final int outerSave = canvas.save();
        try {
            if (contentScale != 1f) {
                canvas.scale(contentScale, contentScale);
            }
            final float drawW = Math.min(viewW, MAX_CONTENT_WIDTH_DP * density);
            final float offsetX = (viewW - drawW) / 2f;
            canvas.translate(offsetX, 0f);

            final float viewCorner = VIEW_CORNER_DP * density;
            viewRect.set(0f, 0f, drawW, viewH);
            viewClipPath.rewind();
            viewClipPath.addRoundRect(viewRect, viewCorner, viewCorner, Path.Direction.CW);

            final boolean rtl = ViewDirection.isRightToLeft(this);
            final int clipSave = canvas.save();
            canvas.clipPath(viewClipPath);

            if (cardsEnabled) {
                drawCardsScene(canvas, drawW, viewH, rtl);
            } else {
                drawSingleCard(canvas, drawW, viewH, viewCorner, rtl);
            }

            canvas.restoreToCount(clipSave);

            final float halfStroke = 0.5f * density;
            rimRect.set(viewRect);
            rimRect.inset(halfStroke, halfStroke);
            borderPaint.setColor(darkMode ? BORDER_DARK : BORDER_LIGHT);
            canvas.drawRoundRect(rimRect, viewCorner - halfStroke, viewCorner - halfStroke, borderPaint);
        } catch (Exception ex) {
            Logger.printException(() -> "onDraw failure", ex);
        } finally {
            canvas.restoreToCount(outerSave);
        }
    }

    private void drawCardsScene(Canvas canvas, float drawW, float viewH, boolean rtl) {
        fillPaint.setColor(canvasColor);
        canvas.drawRect(0f, 0f, drawW, viewH, fillPaint);

        final float spacing = cardSpacingDp * density;
        final float halfSpacing = spacing / 2f;
        final float cardW = Math.max(0f, drawW - 2f * spacing);
        final float mainCardH = PREVIEW_HEIGHT_DP * density;
        final float cornerPx = Math.min(cardCornerDp * density, Math.min(cardW, mainCardH) / 2f);
        if (cardW <= 0f) {
            return;
        }

        // Main card.
        final int mainSave = canvas.save();
        canvas.translate(spacing, halfSpacing);
        if (spacing > 0f) {
            drawCardShadow(canvas, cardW, mainCardH, cornerPx);
        }
        drawSingleCard(canvas, cardW, mainCardH, cornerPx, rtl);
        canvas.restoreToCount(mainSave);

        final float nextTop = halfSpacing + mainCardH + spacing;
        if (stacked) {
            drawStack(canvas, spacing, nextTop, cardW, viewH, cornerPx, rtl);
        } else {
            drawSecondCard(canvas, spacing, nextTop, cardW, viewH, cornerPx, rtl);
        }
    }

    private void drawSecondCard(Canvas canvas, float left, float top, float cardW, float viewH,
                                float cornerPx, boolean rtl) {
        final float height = Math.max(0f, viewH - top) + cornerPx;
        final int saveCount = canvas.save();
        canvas.translate(left, top);
        if (cardSpacingDp > 0) {
            drawCardShadow(canvas, cardW, height, cornerPx);
        }
        drawStripCardBody(canvas, cardW, height, cornerPx, cardColor, mutedColor,
                foregroundColor, SECOND_AVATAR_COLOR, rtl);
        canvas.restoreToCount(saveCount);
    }

    private void drawStack(Canvas canvas, float left, float stackTop, float cardW, float viewH,
                           float cornerPx, boolean rtl) {
        final int count = stackCount;
        if (count <= 0) {
            return;
        }

        final float peekPx = STACK_PEEK_DP * density;
        final float stripH = Math.max(peekPx + STRIP_EXTRA_HEIGHT_DP * density,
                2f * cornerPx + density);
        final float dimFraction = stackDimPercent / 100f;
        final boolean useBlur = stackBlurDp > 0
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && canvas.isHardwareAccelerated();
        final int widthInt = (int) Math.ceil(cardW);
        final int heightInt = (int) Math.ceil(stripH);
        if (useBlur && stackBlurNodes == null) {
            stackBlurNodes = new StackBlurNodes();
        }
        if (useBlur) {
            stackBlurNodes.prepare(count, widthInt, heightInt, cornerPx,
                    cardColor, mutedColor, foregroundColor, rtl);
        }

        for (int i = 1; i <= count; i++) {
            final float top = stackTop + (i - 1) * peekPx;
            if (top >= viewH) {
                break;
            }
            final float depth = (float) i / count;
            final int avatarColor = STACK_AVATAR_COLORS[(i - 1) % STACK_AVATAR_COLORS.length];

            final int saveCount = canvas.save();
            canvas.translate(left, top);
            drawStripTopShadow(canvas, cardW, stripH, cornerPx);

            stripRect.set(0f, 0f, cardW, stripH);
            if (useBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                stripClipPath.rewind();
                stripClipPath.addRoundRect(stripRect, cornerPx, cornerPx, Path.Direction.CW);
                canvas.clipPath(stripClipPath);
                final float blurPx = stackBlurDp * density * depth;
                RenderNode node = stackBlurNodes.getStripNode(this, i - 1, blurPx, avatarColor);
                canvas.drawRenderNode(node);
            } else {
                drawStripCardBody(canvas, cardW, stripH, cornerPx, cardColor, mutedColor,
                        foregroundColor, avatarColor, rtl);
            }

            if (dimFraction > 0f) {
                fillPaint.setColor(RoundedPostCardsPatch.getStackDimColor(cardDark, dimFraction, depth));
                canvas.drawRoundRect(stripRect, cornerPx, cornerPx, fillPaint);
            }
            canvas.restoreToCount(saveCount);
        }
    }

    private void drawStripCardBody(Canvas canvas, float cardW, float cardH, float cornerPx,
                                   int fillColor, int headerColor, int titleColor,
                                   int avatarColor, boolean rtl) {
        stripRect.set(0f, 0f, cardW, cardH);
        fillPaint.setColor(fillColor);
        canvas.drawRoundRect(stripRect, cornerPx, cornerPx, fillPaint);

        final float pad = HEADER_PAD_DP * density;
        final float avatarR = STRIP_AVATAR_RADIUS_DP * density;
        final float avatarCy = 5f * density + avatarR;
        final float avatarCx = rtl ? cardW - pad - avatarR : pad + avatarR;
        fillPaint.setColor(avatarColor);
        avatarRect.set(avatarCx - avatarR, avatarCy - avatarR, avatarCx + avatarR, avatarCy + avatarR);
        AvatarShapePatch.drawPreviewAvatar(canvas, avatarRect, fillPaint);

        final float line1W = Math.min(82f * density, Math.max(0f, cardW - 2f * pad - 2f * avatarR - 12f * density));
        final float line1Left = rtl ? avatarCx - avatarR - 8f * density - line1W : avatarCx + avatarR + 8f * density;
        fillPaint.setColor(headerColor);
        canvas.drawRoundRect(line1Left, avatarCy - 3.5f * density,
                line1Left + line1W, avatarCy + 3.5f * density, 3.5f * density, 3.5f * density, fillPaint);

        final float titleTop = avatarCy + avatarR + 7f * density;
        final float titleW = Math.max(0f, (cardW - 2f * pad) * 0.72f);
        final float titleLeft = rtl ? cardW - pad - titleW : pad;
        fillPaint.setColor(titleColor);
        canvas.drawRoundRect(titleLeft, titleTop, titleLeft + titleW, titleTop + 8f * density,
                4f * density, 4f * density, fillPaint);
    }

    private void drawCardShadow(Canvas canvas, float cardW, float cardH, float radius) {
        final float inset = RoundedPostCardsPatch.SHADOW_SIDE_INSET_DP * density;
        if (cardW <= inset * 2f) {
            return;
        }
        final float offset = RoundedPostCardsPatch.SHADOW_OFFSET_DP * density;
        shadowPaint.setAlpha(cardDark
                ? RoundedPostCardsPatch.SHADOW_ALPHA_DARK
                : RoundedPostCardsPatch.SHADOW_ALPHA_LIGHT);

        final int saveCount = canvas.save();
        stripRect.set(0f, 0f, cardW, cardH);
        stripClipPath.rewind();
        stripClipPath.addRoundRect(stripRect, radius, radius, Path.Direction.CW);
        canvas.clipOutPath(stripClipPath);
        shadowRect.set(inset, offset, cardW - inset, cardH + offset);
        canvas.drawRoundRect(shadowRect, radius, radius, shadowPaint);
        canvas.restoreToCount(saveCount);
    }

    private void drawStripTopShadow(Canvas canvas, float cardW, float cardH, float radius) {
        final float inset = RoundedPostCardsPatch.SHADOW_SIDE_INSET_DP * density;
        if (cardW <= inset * 2f || cardH <= 0f) {
            return;
        }
        final float blur = RoundedPostCardsPatch.SHADOW_BLUR_DP * density;
        final float offset = RoundedPostCardsPatch.SHADOW_OFFSET_DP * density;
        shadowPaint.setAlpha(cardDark
                ? RoundedPostCardsPatch.SHADOW_ALPHA_DARK
                : RoundedPostCardsPatch.SHADOW_ALPHA_LIGHT);

        final int saveCount = canvas.save();
        canvas.clipRect(-2f * blur, -3f * blur, cardW + 2f * blur, radius + blur);
        stripRect.set(0f, 0f, cardW, cardH);
        stripClipPath.rewind();
        stripClipPath.addRoundRect(stripRect, radius, radius, Path.Direction.CW);
        canvas.clipOutPath(stripClipPath);
        shadowRect.set(inset, -offset, cardW - inset, 2f * radius + blur);
        canvas.drawRoundRect(shadowRect, radius, radius, shadowPaint);
        canvas.restoreToCount(saveCount);
    }

    private void drawSingleCard(Canvas canvas, float w, float h, float cardCorner, boolean rtl) {
        final boolean styled = style != PostCardStyle.REDDIT;
        final boolean roundImage = !styled && !fullWidthMedia;
        final int titleColor = style == PostCardStyle.FULL ? Color.WHITE : foregroundColor;
        final int headerColor = style == PostCardStyle.FULL ? 0xE6FFFFFF : mutedColor;

        final float pad = HEADER_PAD_DP * density;
        final float mediaTop = MEDIA_TOP_DP * density;
        final float imageSide = roundImage ? pad : 0f;
        final float imageBottom = styled ? h : h - MEDIA_BOTTOM_MARGIN_DP * density;

        cardRect.set(0f, 0f, w, h);
        imageRect.set(imageSide, mediaTop, w - imageSide, imageBottom);

        if (cachedCardW != w || cachedCardH != h || cachedCornerPx != cardCorner
                || cachedImageCornerPx != imageCornerPx
                || cachedStyle != style || cachedRoundImage != roundImage) {
            cardClipPath.rewind();
            cardClipPath.addRoundRect(cardRect, cardCorner, cardCorner, Path.Direction.CW);
            updateSceneGeometry(imageRect, roundImage);
            cachedCardW = w;
            cachedCardH = h;
            cachedCornerPx = cardCorner;
            cachedImageCornerPx = imageCornerPx;
            cachedStyle = style;
            cachedRoundImage = roundImage;
        }

        final int saveCount = canvas.save();
        canvas.clipPath(cardClipPath);

        fillPaint.setColor(cardColor);
        canvas.drawRect(cardRect, fillPaint);

        if (styled) {
            drawStyledImage(canvas, w, mediaTop);
        } else {
            drawImage(canvas);
        }

        drawHeaderAndTitle(canvas, w, pad, headerColor, titleColor, rtl);
        drawActionRow(canvas, w, h, pad, styled, foregroundColor, mutedColor, rtl);

        canvas.restoreToCount(saveCount);
    }

    private void drawHeaderAndTitle(Canvas canvas, float w, float pad, int headerColor,
                                    int titleColor, boolean rtl) {
        final float avatarR = AVATAR_RADIUS_DP * density;
        final float avatarCx = rtl ? w - pad - avatarR : pad + avatarR;
        final float avatarCy = pad + avatarR;
        fillPaint.setColor(AVATAR_COLOR);
        avatarRect.set(avatarCx - avatarR, avatarCy - avatarR, avatarCx + avatarR, avatarCy + avatarR);
        AvatarShapePatch.drawPreviewAvatar(canvas, avatarRect, fillPaint);

        final float line1W = 86f * density;
        final float line2W = 52f * density;
        final float textX = rtl ? avatarCx - avatarR - 8f * density : avatarCx + avatarR + 8f * density;
        final float line1Left = rtl ? textX - line1W : textX;
        final float line2Left = rtl ? textX - line2W : textX;
        fillPaint.setColor(headerColor);
        canvas.drawRoundRect(line1Left, avatarCy - 8f * density, line1Left + line1W, avatarCy - 1f * density,
                3.5f * density, 3.5f * density, fillPaint);
        fillPaint.setColor(Utils.withAlpha(headerColor, 0x99));
        canvas.drawRoundRect(line2Left, avatarCy + 3f * density, line2Left + line2W, avatarCy + 8f * density,
                2.5f * density, 2.5f * density, fillPaint);

        final float dotCx = rtl ? pad + 4f * density : w - pad - 4f * density;
        final float dotR = 1.6f * density;
        final float dotStep = 5f * density;
        fillPaint.setColor(headerColor);
        canvas.drawCircle(dotCx, avatarCy - dotStep, dotR, fillPaint);
        canvas.drawCircle(dotCx, avatarCy, dotR, fillPaint);
        canvas.drawCircle(dotCx, avatarCy + dotStep, dotR, fillPaint);

        final float titleTop = avatarCy + avatarR + 10f * density;
        final float titleH = 10f * density;
        final float titleR = 5f * density;
        final float title1W = Math.max(0f, w - 2f * pad - 28f * density);
        final float title2W = Math.max(0f, (w - 2f * pad) * 0.62f);
        final float title1Left = rtl ? w - pad - title1W : pad;
        final float title2Left = rtl ? w - pad - title2W : pad;
        fillPaint.setColor(titleColor);
        canvas.drawRoundRect(title1Left, titleTop, title1Left + title1W, titleTop + titleH,
                titleR, titleR, fillPaint);
        final float line2Top = titleTop + titleH + 6f * density;
        canvas.drawRoundRect(title2Left, line2Top, title2Left + title2W, line2Top + titleH,
                titleR, titleR, fillPaint);
    }

    private void drawActionRow(Canvas canvas, float w, float h, float pad, boolean styled,
                               int foreground, int muted, boolean rtl) {
        final float pillH = ACTION_PILL_HEIGHT_DP * density;
        final float bottom = h - ACTIONS_BOTTOM_MARGIN_DP * density;
        final float top = bottom - pillH;
        final float innerGap = (buttonsJoined ? PostButtonStylePatch.GAP_DP : ACTION_PILL_GAP_DP) * density;
        final float groupGap = ACTION_PILL_GAP_DP * density;
        final int contentColor = buttonsTonal ? foreground : (styled ? pillContentColor(foreground) : muted);

        final float voteBaseW = VOTE_PILL_WIDTH_DP * density;
        final float smallBaseW = SMALL_PILL_WIDTH_DP * density;
        final float availableW = Math.max(0f, w - 2f * pad - 2f * innerGap - groupGap);
        final float pillScale = Math.min(1f, availableW / (voteBaseW + 3f * smallBaseW));
        final float voteW = voteBaseW * pillScale;
        final float smallW = smallBaseW * pillScale;

        final Position startPos = buttonsJoined ? Position.START : Position.FULL;
        final Position endPos = buttonsJoined ? Position.END : Position.FULL;

        float x = pad;
        setPillRect(x, top, voteW, bottom, w, rtl);
        drawActionPill(canvas, 0, styled, startPos, rtl);
        drawVoteContent(canvas, pillRect, contentColor);

        x += voteW + innerGap;
        setPillRect(x, top, smallW, bottom, w, rtl);
        drawActionPill(canvas, 1, styled, endPos, rtl);
        drawCommentIcon(canvas, pillRect.centerX(), pillRect.centerY(), contentColor);

        final float shareLeft = w - pad - smallW;
        final float repostLeft = buttonsJoined ? shareLeft - innerGap - smallW : x + smallW + groupGap;
        setPillRect(repostLeft, top, smallW, bottom, w, rtl);
        drawActionPill(canvas, 2, styled, startPos, rtl);
        drawRepostIcon(canvas, pillRect.centerX(), pillRect.centerY(), contentColor);

        setPillRect(shareLeft, top, smallW, bottom, w, rtl);
        drawActionPill(canvas, 3, styled, endPos, rtl);
        drawShareIcon(canvas, pillRect.centerX(), pillRect.centerY(), contentColor);
    }

    private void setPillRect(float left, float top, float width, float bottom, float containerW, boolean rtl) {
        if (rtl) {
            pillRect.set(containerW - left - width, top, containerW - left, bottom);
        } else {
            pillRect.set(left, top, left + width, bottom);
        }
    }

    private void drawActionPill(Canvas canvas, int index, boolean styled, Position position, boolean rtl) {
        if (buttonsTonal) {
            fillPaint.setColor(tonalColor);
            canvas.drawPath(PostButtonStylePatch.buildButtonPath(pillShapePath, pillCornerRadii,
                    pillRect.left, pillRect.top, pillRect.right, pillRect.bottom,
                    position, innerCornerPx, rtl), fillPaint);
            return;
        }
        if (styled) {
            final int saveCount = canvas.save();
            canvas.translate(pillRect.left, pillRect.top);
            if (position != Position.FULL) {
                final float outer = pillRect.height() / 2f;
                final float inner = Math.min(outer, innerCornerPx);
                PostButtonStylePatch.setCornerRadii(pillCornerRadii, position, outer, inner, rtl);
                draw.drawPill(canvas, pills[index], pillRect.width(), pillRect.height(),
                        false, true, pillRect.left, pillRect.top - imageRect.top, pillCornerRadii);
            } else {
                draw.drawPill(canvas, pills[index], pillRect.width(), pillRect.height(),
                        false, true, pillRect.left, pillRect.top - imageRect.top);
            }
            canvas.restoreToCount(saveCount);
            return;
        }
        borderPaint.setColor(darkMode ? BORDER_DARK : BORDER_LIGHT);
        if (position != Position.FULL) {
            canvas.drawPath(PostButtonStylePatch.buildButtonPath(pillShapePath, pillCornerRadii,
                    pillRect.left, pillRect.top, pillRect.right, pillRect.bottom,
                    position, innerCornerPx, rtl), borderPaint);
            return;
        }
        final float radius = pillRect.height() / 2f;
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
            imageClipPath.addRoundRect(rect, imageCornerPx, imageCornerPx, Path.Direction.CW);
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
