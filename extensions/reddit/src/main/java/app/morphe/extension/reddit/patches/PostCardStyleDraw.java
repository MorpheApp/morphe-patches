/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7245
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.Utils.withAlpha;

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

import androidx.annotation.ChecksSdkIntAtLeast;
import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.Arrays;

import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardButtons;
import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardStyle;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.RenderNodeUtils;

/**
 * Draws one post card: the blurred media behind the title and below the media, and the glass
 * buttons. Used by the feed and by the settings preview.
 */
final class PostCardStyleDraw {

    private static final float DENSITY = ComposeUtils.getDensity();

    private static final float FADE_END_INSET_PX = 28 * DENSITY;
    private static final float FULL_MID_INSET_PX = 12 * DENSITY;
    private static final float FULL_OVERLAP_PX = 48 * DENSITY;
    private static final float NO_BLUR_OVERLAP_PX = 48 * DENSITY;
    private static final float TEXT_RAMP_PX = 32 * DENSITY;

    private static final float BLUR_RADIUS_PX = 24 * DENSITY;
    private static final float MATCH_BLUR_RADIUS_PX = 72 * DENSITY;

    private static final int FADE_TEXT_TOP_ALPHA = 0xCC;
    private static final int FULL_TOP_COLOR = 0xC7000000;
    private static final int FULL_MID_COLOR = 0xA8000000;
    private static final int FULL_NO_BLUR_COLOR = 0xFF14181E;

    private static final double DARK_LUMINANCE = 127.5;
    private static final float LUMA_R = 0.2126f;
    private static final float LUMA_G = 0.7152f;
    private static final float LUMA_B = 0.0722f;
    /**
     * How much of the media colors is kept around the card color.
     */
    private static final float MATCH_TINT_LIGHT = 1;
    private static final float MATCH_TINT_DARK = 0.7f;

    private static final int PILL_TINT_FROSTED_LIGHT = 0x8FFAFBFE;
    private static final int PILL_TINT_FROSTED_DARK = 0x8016191E;
    private static final int PILL_TINT_FROSTED_NO_BLUR_LIGHT = 0xD0FAFBFE;
    private static final int PILL_TINT_FROSTED_NO_BLUR_DARK = 0xD016191E;
    private static final int PILL_TINT_CLEAR = 0x420C1622;
    private static final int PILL_TINT_COLOR_NO_BLUR = 0xB0222831;
    private static final int PILL_SHINE_PERCENT = 70;

    private static final Path PILL_PATH = new Path();

    /**
     * Effects are the same for all cards. Only used by the main thread.
     */
    @Nullable
    private static RenderEffect blurEffect;
    @Nullable
    private static RenderEffect matchEffect;
    @ColorInt
    private static int matchEffectColor;
    @Nullable
    private static RenderEffect pillEffect;
    @Nullable
    private static PostCardButtons pillEffectButtons;

    /**
     * Glass button with its own blurred copy of what is behind it. Always drawn with the same
     * {@link PostCardStyleDraw}, or one with the same settings.
     */
    static final class Pill {
        @Nullable
        private RenderNode blurNode;
        @Nullable
        private Path path;
        @Nullable
        private float[] radii;
        private float cachedWidth = -1f;
        private float cachedHeight = -1f;
    }

    /**
     * Paint with a vertical gradient. The shader is only created again if a value changes.
     */
    private static final class GradientPaint {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float startY = Float.NaN, middleY, endY;
        @ColorInt
        private int startColor, middleColor, endColor;

        Paint set(float startY, @ColorInt int startColor, float endY, @ColorInt int endColor) {
            return set(startY, startColor, startY, startColor, endY, endColor);
        }

        Paint set(float startY, @ColorInt int startColor, float middleY, @ColorInt int middleColor,
                  float endY, @ColorInt int endColor) {
            if (this.startY != startY || this.middleY != middleY || this.endY != endY
                    || this.startColor != startColor || this.middleColor != middleColor
                    || this.endColor != endColor) {
                this.startY = startY;
                this.middleY = middleY;
                this.endY = endY;
                this.startColor = startColor;
                this.middleColor = middleColor;
                this.endColor = endColor;
                paint.setShader(middleY > startY
                        ? new LinearGradient(0, startY, 0, endY,
                                new int[]{startColor, middleColor, endColor},
                                new float[]{0, (middleY - startY) / (endY - startY), 1},
                                Shader.TileMode.CLAMP)
                        : new LinearGradient(0, startY, 0, endY,
                                middleColor, endColor, Shader.TileMode.CLAMP));
            }
            return paint;
        }
    }

    /**
     * Blurred copy of the media, which also fills the area above and below the media with
     * mirrored copies of it.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private final class MirroredMedia {
        private final RenderNode node;
        private float mediaTop;
        boolean outdated;
        @Nullable
        private RenderEffect effect;

        MirroredMedia(String name) {
            node = new RenderNode(name);
        }

        /**
         * @param mediaTop Position of the media in the area. Can be negative.
         */
        RenderNode record(RenderNode media, int width, int height, float mediaTop) {
            // The display list can be discarded while the card is not drawn.
            if (!outdated && this.mediaTop == mediaTop && node.hasDisplayList()
                    && node.getWidth() == width && node.getHeight() == height) {
                return node;
            }

            RenderEffect newEffect = getMirroredMediaEffect();
            if (effect != newEffect) {
                effect = newEffect;
                node.setRenderEffect(newEffect);
            }

            node.setPosition(0, 0, width, height);
            RecordingCanvas recording = node.beginRecording(width, height);
            try {
                recording.drawColor(cardColor);
                drawMedia(recording, media, mediaTop, false);

                final int mediaHeight = media.getHeight();
                boolean mirrored = true;
                for (float bottom = mediaTop; bottom > 0; bottom -= mediaHeight) {
                    drawMedia(recording, media, bottom - mediaHeight, mirrored);
                    mirrored = !mirrored;
                }
                mirrored = true;
                for (float top = mediaTop + mediaHeight; top < height; top += mediaHeight) {
                    drawMedia(recording, media, top, mirrored);
                    mirrored = !mirrored;
                }
            } finally {
                node.endRecording();
            }

            this.mediaTop = mediaTop;
            outdated = false;
            return node;
        }

        private void drawMedia(Canvas canvas, RenderNode media, float top, boolean mirrored) {
            final int saveCount = canvas.save();
            if (mirrored) {
                canvas.translate(0, top + media.getHeight());
                canvas.scale(1, -1);
            } else {
                canvas.translate(0, top);
            }
            canvas.drawRenderNode(media);
            canvas.restoreToCount(saveCount);
        }
    }

    private final PostCardStyle style;
    private final PostCardButtons buttons;
    /**
     * Size of the area where the blurred media fades into the media.
     */
    private final int overlap;
    private final float bottomSeam;

    @Nullable
    private RenderNode mediaNode;
    @Nullable
    private MirroredMedia topMedia;
    @Nullable
    private MirroredMedia bottomMedia;

    @ColorInt
    private int cardColor = Color.WHITE;
    private boolean cardDark;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final GradientPaint titleGradient = new GradientPaint();
    private final GradientPaint noBlurGradient = new GradientPaint();
    private final GradientPaint textRampGradient = new GradientPaint();
    private final GradientPaint bottomGradient = new GradientPaint();
    private final GradientPaint topSeamMask = new GradientPaint();
    private final GradientPaint bottomSeamMask = new GradientPaint();

    PostCardStyleDraw(PostCardStyle style, PostCardButtons buttons) {
        this.style = style;
        this.buttons = buttons;
        final boolean match = style == PostCardStyle.MATCH;
        overlap = Math.round((match ? 40 : 24) * DENSITY);
        bottomSeam = (match ? 24 : 16) * DENSITY;
        PorterDuffXfermode mask = new PorterDuffXfermode(PorterDuff.Mode.DST_IN);
        topSeamMask.paint.setXfermode(mask);
        bottomSeamMask.paint.setXfermode(mask);
    }

    void setCardColor(@ColorInt int color) {
        if (cardColor != color) {
            cardColor = color;
            cardDark = isDarkColor(color);
            onMediaChanged();
        }
    }

    boolean isCardDark() {
        return cardDark;
    }

    private static boolean isDarkColor(@ColorInt int color) {
        return LUMA_R * Color.red(color) + LUMA_G * Color.green(color)
                + LUMA_B * Color.blue(color) <= DARK_LUMINANCE;
    }

    // region Media.

    /**
     * @return Node the media must be recorded into. Call {@link #onMediaChanged()} after recording.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    RenderNode getMediaNode() {
        if (mediaNode == null) {
            mediaNode = new RenderNode("morphe_post_media");
        }
        return mediaNode;
    }

    void onMediaChanged() {
        if (topMedia != null) topMedia.outdated = true;
        if (bottomMedia != null) bottomMedia.outdated = true;
    }

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    private boolean canBlur(Canvas canvas) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && canvas.isHardwareAccelerated()
                && mediaNode != null && mediaNode.hasDisplayList();
    }

    /**
     * The title is drawn before the media, so the media node can be empty or have an old size.
     * This gives the node the new size, and the media is recorded into it later in the same frame.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private void prepareMediaNode(int width, int height) {
        if (width <= 0 || height <= 0) {
            return;
        }
        RenderNode node = getMediaNode();
        if (!node.hasDisplayList() || node.getWidth() != width || node.getHeight() != height) {
            node.setPosition(0, 0, width, height);
            node.beginRecording(width, height);
            node.endRecording();
            onMediaChanged();
        }
    }

    /**
     * @return Blurred media from the top of the card to a little below the top edge of the media.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private RenderNode getTopMedia(float mediaTop) {
        if (topMedia == null) {
            topMedia = new MirroredMedia("morphe_post_top_blur");
        }
        RenderNode media = getMediaNode();
        return topMedia.record(media, media.getWidth(), (int) Math.ceil(mediaTop) + overlap, mediaTop);
    }

    /**
     * @return Blurred media from a little above the bottom edge of the media to the end of the
     *         area below it.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private RenderNode getBottomMedia(float areaWidth, float areaHeight) {
        if (bottomMedia == null) {
            bottomMedia = new MirroredMedia("morphe_post_bottom_blur");
        }
        RenderNode media = getMediaNode();
        return bottomMedia.record(media, Math.max(media.getWidth(), (int) Math.ceil(areaWidth)),
                (int) Math.ceil(areaHeight) + overlap, overlap - media.getHeight());
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private RenderEffect getMirroredMediaEffect() {
        // Android 12.0 can keep showing the old blurred content until the node gets a new effect.
        final boolean alwaysNew = Build.VERSION.SDK_INT == Build.VERSION_CODES.S;

        if (style != PostCardStyle.MATCH) {
            if (blurEffect == null || alwaysNew) {
                blurEffect = RenderEffect.createBlurEffect(
                        BLUR_RADIUS_PX, BLUR_RADIUS_PX, Shader.TileMode.CLAMP);
            }
            return blurEffect;
        }

        if (matchEffect == null || matchEffectColor != cardColor || alwaysNew) {
            matchEffectColor = cardColor;
            matchEffect = RenderEffect.createChainEffect(
                    RenderEffect.createBlurEffect(
                            MATCH_BLUR_RADIUS_PX, MATCH_BLUR_RADIUS_PX, Shader.TileMode.CLAMP),
                    RenderEffect.createColorFilterEffect(
                            new ColorMatrixColorFilter(getMatchColors(cardColor, cardDark))));
        }
        return matchEffect;
    }

    /**
     * Replaces the brightness of the media with the card color, and keeps the difference of
     * the media colors to it.
     */
    private static ColorMatrix getMatchColors(@ColorInt int color, boolean dark) {
        final float tint = dark ? MATCH_TINT_DARK : MATCH_TINT_LIGHT;
        final float r = tint * LUMA_R;
        final float g = tint * LUMA_G;
        final float b = tint * LUMA_B;
        return new ColorMatrix(new float[]{
                tint - r, -g, -b, 0, Color.red(color),
                -r, tint - g, -b, 0, Color.green(color),
                -r, -g, tint - b, 0, Color.blue(color),
                0, 0, 0, 1, 0
        });
    }

    // endregion

    // region Card.

    /**
     * Draws behind everything that is above the media.
     *
     * @param mediaTop Height of the area above the media.
     */
    void drawTitleBackground(Canvas canvas, float width, float mediaTop, float mediaWidth, float mediaHeight) {
        if (width <= 0 || mediaTop <= 0) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && canvas.isHardwareAccelerated()) {
            prepareMediaNode((int) Math.ceil(mediaWidth), (int) Math.ceil(mediaHeight));
        }
        if (!canBlur(canvas)) {
            fillPaint.setColor(getNoBlurColor());
            canvas.drawRect(0, 0, width, mediaTop, fillPaint);
            return;
        }

        final int saveCount = canvas.save();
        canvas.clipRect(0, 0, width, mediaTop);
        canvas.drawRenderNode(getTopMedia(mediaTop));
        canvas.restoreToCount(saveCount);
        drawTitleGradient(canvas, width, mediaTop, 0, mediaTop);
    }

    /**
     * Draws a part of the gradient that starts behind the title and ends over the media.
     */
    private void drawTitleGradient(Canvas canvas, float width, float mediaTop, float top, float bottom) {
        final Paint paint;
        if (style == PostCardStyle.FADE) {
            paint = titleGradient.set(Math.max(0, mediaTop - FADE_END_INSET_PX), cardColor,
                    mediaTop + overlap, withAlpha(cardColor, 0));
        } else if (style == PostCardStyle.FULL) {
            paint = titleGradient.set(0, FULL_TOP_COLOR,
                    Math.max(0, mediaTop - FULL_MID_INSET_PX), FULL_MID_COLOR,
                    mediaTop + FULL_OVERLAP_PX, Color.TRANSPARENT);
        } else {
            return;
        }
        canvas.drawRect(0, top, width, bottom, paint);
    }

    /**
     * Draws over the edges of the media, to blend it into the areas above and below it.
     *
     * @param mediaTop     Height of the area above the media.
     * @param hasText      If text is between the media and the buttons.
     * @param bottomWidth  Width of the area below the media, or 0 if there is none.
     * @param bottomHeight Height of the area below the media, or 0 if there is none.
     */
    void drawMediaOverlay(Canvas canvas, float width, float height, float mediaTop,
                          boolean hasText, float bottomWidth, float bottomHeight) {
        if (width <= 0 || height <= 0) {
            return;
        }
        if (!canBlur(canvas)) {
            final int color = getNoBlurColor();
            final float fadeHeight = Math.min(NO_BLUR_OVERLAP_PX, height);
            canvas.drawRect(0, 0, width, fadeHeight,
                    noBlurGradient.set(0, color, fadeHeight, withAlpha(color, 0)));
            return;
        }

        if (mediaTop > 0) {
            final float seam = Math.min(overlap, height);
            final int layer = canvas.saveLayer(0, 0, width, seam, null);
            canvas.translate(0, -mediaTop);
            canvas.drawRenderNode(getTopMedia(mediaTop));
            canvas.translate(0, mediaTop);
            canvas.drawRect(0, 0, width, seam,
                    topSeamMask.set(0, Color.BLACK, overlap, Color.TRANSPARENT));
            canvas.restoreToCount(layer);

            final float gradientHeight = style == PostCardStyle.FULL ? FULL_OVERLAP_PX : overlap;
            final int saveCount = canvas.save();
            canvas.translate(0, -mediaTop);
            drawTitleGradient(canvas, width, mediaTop, mediaTop, mediaTop + Math.min(gradientHeight, height));
            canvas.restoreToCount(saveCount);
        }

        if (bottomWidth > 0 && bottomHeight > 0) {
            final float seamTop = height - Math.min(bottomSeam, height);
            final int layer = canvas.saveLayer(0, seamTop, width, height, null);
            canvas.translate(0, height - overlap);
            canvas.drawRenderNode(getBottomMedia(bottomWidth, bottomHeight));
            canvas.translate(0, overlap - height);
            canvas.drawRect(0, seamTop, width, height,
                    bottomSeamMask.set(height - bottomSeam, Color.TRANSPARENT, height, Color.BLACK));
            canvas.restoreToCount(layer);
        }

        if (hasText && style != PostCardStyle.MATCH) {
            final int color = style == PostCardStyle.FULL
                    ? FULL_MID_COLOR
                    : withAlpha(cardColor, FADE_TEXT_TOP_ALPHA);
            final float rampTop = height - Math.min(TEXT_RAMP_PX, height);
            canvas.drawRect(0, rampTop, width, height,
                    textRampGradient.set(rampTop, withAlpha(color, 0), height, color));
        }
    }

    /**
     * Draws behind everything that is below the media.
     *
     * @param textHeight Height of the text between the media and the buttons, or 0 if there is none.
     */
    void drawBottomBackground(Canvas canvas, float width, float height, boolean hasText, float textHeight) {
        if (width <= 0 || height <= 0 || !canBlur(canvas)) {
            return;
        }

        final int saveCount = canvas.save();
        canvas.clipRect(0, 0, width, height);
        canvas.translate(0, -overlap);
        canvas.drawRenderNode(getBottomMedia(width, height));
        canvas.restoreToCount(saveCount);

        final Paint paint;
        if (style == PostCardStyle.FADE) {
            paint = bottomGradient.set(0, withAlpha(cardColor, hasText ? FADE_TEXT_TOP_ALPHA : 0),
                    textHeight > 0 ? textHeight : height, cardColor);
        } else if (style == PostCardStyle.FULL) {
            paint = bottomGradient.set(0, hasText ? FULL_MID_COLOR : Color.TRANSPARENT,
                    height, FULL_MID_COLOR);
        } else {
            return;
        }
        canvas.drawRect(0, 0, width, height, paint);
    }

    @ColorInt
    private int getNoBlurColor() {
        return style == PostCardStyle.FULL ? FULL_NO_BLUR_COLOR : cardColor;
    }

    // endregion

    // region Buttons.

    /**
     * Draws the glass behind a button.
     *
     * @param belowMedia  If the button is in the area below the media, and not over the media.
     * @param hasPosition If the position is known. Without it the glass is not blurred.
     * @param x           Position of the button in the media, or in the area below the media.
     */
    void drawPill(Canvas canvas, Pill pill, float width, float height,
                  boolean belowMedia, boolean hasPosition, float x, float y) {
        if (width <= 0 || height <= 0) {
            return;
        }

        final float radius = height / 2;
        PILL_PATH.rewind();
        PILL_PATH.addRoundRect(0, 0, width, height, radius, radius, Path.Direction.CW);
        drawPillWithPath(canvas, pill, width, height, belowMedia, hasPosition, x, y, PILL_PATH, radius, null);
    }

    /**
     * Draws the glass behind a button with per-corner radii.
     */
    void drawPill(Canvas canvas, Pill pill, float width, float height,
                  boolean belowMedia, boolean hasPosition, float x, float y, float[] radii) {
        if (width <= 0 || height <= 0) {
            return;
        }

        if (pill.path == null || pill.radii == null) {
            pill.path = new Path();
            pill.radii = new float[8];
        }
        if (pill.cachedWidth != width || pill.cachedHeight != height
                || !Arrays.equals(pill.radii, radii)) {
            pill.cachedWidth = width;
            pill.cachedHeight = height;
            System.arraycopy(radii, 0, pill.radii, 0, 8);
            pill.path.rewind();
            pill.path.addRoundRect(0, 0, width, height, pill.radii, Path.Direction.CW);
        }
        drawPillWithPath(canvas, pill, width, height, belowMedia, hasPosition, x, y, pill.path, 0f, pill.radii);
    }

    private void drawPillWithPath(Canvas canvas, Pill pill, float width, float height,
                                  boolean belowMedia, boolean hasPosition, float x, float y,
                                  Path clipPath, float radius, @Nullable float[] radii) {
        RenderNode source = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && hasPosition && canBlur(canvas)) {
            if (!belowMedia) {
                source = mediaNode;
            } else if (bottomMedia != null && bottomMedia.node.hasDisplayList()) {
                source = bottomMedia.node;
                y += overlap;
            }
        }
        final boolean blur = source != null;
        final boolean dark = buttons != PostCardButtons.FROSTED || cardDark;
        final int tint = switch (buttons) {
            case CLEAR -> PILL_TINT_CLEAR;
            case COLOR -> blur ? Color.TRANSPARENT : PILL_TINT_COLOR_NO_BLUR;
            case FROSTED -> dark
                    ? (blur ? PILL_TINT_FROSTED_DARK : PILL_TINT_FROSTED_NO_BLUR_DARK)
                    : (blur ? PILL_TINT_FROSTED_LIGHT : PILL_TINT_FROSTED_NO_BLUR_LIGHT);
        };

        final int saveCount = canvas.save();
        canvas.clipPath(clipPath);
        if (blur) {
            drawPillBlur(canvas, pill, source, width, height, x, y);
        }
        if (tint != Color.TRANSPARENT) {
            fillPaint.setColor(tint);
            canvas.drawRect(0, 0, width, height, fillPaint);
        }
        canvas.restoreToCount(saveCount);

        if (radii != null) {
            GlassNavigationBarShine.drawSurface(canvas, 0, 0, width, height, radii, dark, PILL_SHINE_PERCENT, 0);
            GlassNavigationBarShine.drawRim(canvas, 0, 0, width, height, radii, dark, PILL_SHINE_PERCENT);
        } else {
            GlassNavigationBarShine.drawSurface(canvas, 0, 0, width, height, radius, dark, PILL_SHINE_PERCENT, 0);
            GlassNavigationBarShine.drawRim(canvas, 0, 0, width, height, radius, dark, PILL_SHINE_PERCENT);
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private void drawPillBlur(Canvas canvas, Pill pill, RenderNode source,
                              float width, float height, float x, float y) {
        if (pill.blurNode == null) {
            if (pillEffect == null || pillEffectButtons != buttons) {
                pillEffectButtons = buttons;
                pillEffect = createPillEffect(buttons);
            }
            pill.blurNode = new RenderNode("morphe_post_pill_blur");
            pill.blurNode.setRenderEffect(pillEffect);
        }

        final int margin = Math.round(getPillBlurRadius(buttons));
        RenderNodeUtils.recordArea(pill.blurNode, source, x - margin, y - margin,
                (int) Math.ceil(width) + 2 * margin, (int) Math.ceil(height) + 2 * margin, cardColor);
        canvas.translate(-margin, -margin);
        canvas.drawRenderNode(pill.blurNode);
        canvas.translate(margin, margin);
    }

    private static float getPillBlurRadius(PostCardButtons buttons) {
        return DENSITY * switch (buttons) {
            case FROSTED -> 16;
            case CLEAR -> 3;
            case COLOR -> 40;
        };
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static RenderEffect createPillEffect(PostCardButtons buttons) {
        final float blurRadius = getPillBlurRadius(buttons);
        RenderEffect blur = RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP);
        if (buttons == PostCardButtons.CLEAR) {
            return blur;
        }

        ColorMatrix colors = new ColorMatrix();
        if (buttons == PostCardButtons.COLOR) {
            colors.setSaturation(1.8f);
            ColorMatrix darker = new ColorMatrix();
            darker.setScale(0.55f, 0.55f, 0.55f, 1);
            colors.postConcat(darker);
        } else {
            colors.setSaturation(1.4f);
        }
        return RenderEffect.createChainEffect(blur,
                RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(colors)));
    }

    // endregion
}
