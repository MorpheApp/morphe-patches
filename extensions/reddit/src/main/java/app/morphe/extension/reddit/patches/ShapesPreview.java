/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.LoadingStylePatch.LoadingStyle;
import app.morphe.extension.reddit.patches.TitleStylePatch.TitleStyle;

/**
 * Live preview of corner style, avatar shape, title style and loading animation for the settings.
 * Reads the current saved settings so restart-only options show their result immediately.
 */
public final class ShapesPreview extends ScenePreview {

    private static final float TITLE_BASE_SP = 24f;
    private static final float TOP_PAD_DP = 14f;
    private static final float BOTTOM_PAD_DP = 14f;
    private static final float TITLE_GAP_DP = 10f;
    private static final float AVATAR_SIZE_DP = 40f;
    private static final float AVATAR_GAP_DP = 8f;
    private static final float AVATAR_ICON_INSET_DP = 10f;
    private static final float HEADER_TEXT_GAP_DP = 8f;
    private static final float ROW_GAP_DP = 10f;
    private static final float PICTURE_H_DP = 62f;
    private static final float PICTURE_CORNER_DP = 12f;
    private static final float COLUMN_GAP_DP = 12f;
    private static final float START_COLUMN_W_DP = 192f;
    private static final float MENU_CORNER_DP = 16f;
    private static final float MENU_PAD_DP = 12f;
    private static final float MENU_DOT_DP = 8f;
    private static final float MENU_DOT_GAP_DP = 8f;
    private static final float MENU_BAR_H_DP = 6f;
    private static final float MENU_ROW_STEP_DP = 19f;
    private static final float MENU_FIRST_ROW_DP = 17f;
    private static final float PILL_H_DP = 28f;
    private static final float PILL_BOTTOM_PAD_DP = 10f;
    private static final float PILL_TEXT_SP = 12f;
    private static final float LOADER_SIZE_DP = 36f;
    private static final float LOADER_GAP_DP = 12f;
    private static final float LOADER_RADIUS_RATIO = 0.44f;
    private static final float DEFAULT_RING_STROKE_DP = 3f;
    private static final float DEFAULT_RING_RADIUS_RATIO = 0.36f;
    private static final long EXPRESSIVE_DURATION_MS = 4550L;
    private static final float EXPRESSIVE_TOTAL_ROTATION = 720f;
    private static final float DEFAULT_RING_TURNS_PER_CYCLE = 4f;
    private static final float DEFAULT_RING_SWEEP = 270f;
    private static final float FULL_TURN_DEGREES = 360f;

    private static final PathInterpolator MORPH_EASE =
            new PathInterpolator(0.4f, 0f, 0.2f, 1f);
    private static final double[][] SHAPE_RADII = buildShapeRadii();
    private static final float[] SHAPE_COS = buildShapeTrig(true);
    private static final float[] SHAPE_SIN = buildShapeTrig(false);

    private static final int MENU_ROW_COUNT = 3;
    private static final float[] MENU_BAR_WIDTH_RATIOS = {1f, 0.72f, 0.86f};

    private static final int COMMUNITY_AVATAR_COLOR = 0xFF2563EB;
    private static final int PICTURE_TOP_COLOR = 0xFF3B82F6;
    private static final int PICTURE_MID_COLOR = 0xFF8B5CF6;
    private static final int PICTURE_BOTTOM_COLOR = 0xFFF59E0B;
    private static final int[] PICTURE_COLORS = {PICTURE_TOP_COLOR, PICTURE_MID_COLOR, PICTURE_BOTTOM_COLOR};
    private static final float[] PICTURE_POSITIONS = {0f, 0.58f, 1f};
    private static final int SUN_COLOR = 0x55FFF7ED;
    private static final int HILL_FAR_COLOR = 0x441E293B;
    private static final int HILL_NEAR_COLOR = 0x660F172A;

    private final TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics titleMetrics = new Paint.FontMetrics();
    private final Paint picturePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path pictureClipPath = new Path();
    private final Path farHillPath = new Path();
    private final Path nearHillPath = new Path();
    private final Path morphPath = new Path();

    private final RectF titleRect = new RectF();
    private final RectF loaderRect = new RectF();
    private final RectF userAvatarRect = new RectF();
    private final RectF userIconRect = new RectF();
    private final RectF communityAvatarRect = new RectF();
    private final RectF communityIconRect = new RectF();
    private final RectF headerBar1Rect = new RectF();
    private final RectF headerBar2Rect = new RectF();
    private final RectF pictureRect = new RectF();
    private final RectF menuRect = new RectF();
    private final RectF[] menuDotRects = {new RectF(), new RectF(), new RectF()};
    private final RectF[] menuBarRects = {new RectF(), new RectF(), new RectF()};
    private final RectF pillRect = new RectF();

    private final String titleText;
    private final String joinLabel;
    @Nullable
    private final Drawable userIcon;
    @Nullable
    private final Drawable communityIcon;

    private CharSequence ellipsizedTitle;
    private float titleHeightDp;
    private float pictureCornerPx;
    private float menuCornerPx;
    private float sunCx;
    private float sunCy;
    private float sunRadius;
    private boolean expressiveLoader;
    private int loadingColor;
    @Nullable
    private ValueAnimator loaderAnimator;
    private float animFraction;

    public ShapesPreview(Context context) {
        super(context, "morphe_shapes_preview");
        titleText = ThemePreview.redditString("home_feed_label", "morphe_navigation_bar_tab_home");
        ellipsizedTitle = titleText;
        joinLabel = ThemePreview.redditString("action_join", "morphe_theme_preview_join");
        userIcon = ThemePreview.loadIcon(context, "icon_user");
        communityIcon = ThemePreview.loadIcon(context, "icon_communities");
        picturePaint.setStyle(Paint.Style.FILL);
        refresh();
    }

    private static double[][] buildShapeRadii() {
        double[][] table = new double[LoadingAnimations.PAGE_SHAPE_COUNT][];
        for (int i = 0; i < table.length; i++) {
            table[i] = LoadingAnimations.pageShapeRadii(i, 1.0);
        }
        return table;
    }

    private static float[] buildShapeTrig(boolean cos) {
        final int points = SHAPE_RADII[0].length;
        float[] values = new float[points];
        for (int i = 0; i < points; i++) {
            final double angle = 2.0 * Math.PI * i / points;
            values[i] = (float) (cos ? Math.cos(angle) : Math.sin(angle));
        }
        return values;
    }

    /**
     * @return If any patch shown by this preview is included.
     */
    public static boolean isSupported() {
        return CornerStylePatch.isPatchIncluded()
                || AvatarShapePatch.isPatchIncluded()
                || TitleStylePatch.isPatchIncluded()
                || LoadingStylePatch.isPatchIncluded();
    }

    @Override
    protected float getContentHeightDp() {
        final float bodyHeightDp = AVATAR_SIZE_DP + ROW_GAP_DP + PICTURE_H_DP;
        return TOP_PAD_DP + titleHeightDp + TITLE_GAP_DP + bodyHeightDp + BOTTOM_PAD_DP;
    }

    @Override
    protected void readSettings() {
        TitleStyle titleStyle = TitleStylePatch.getPreviewTitleStyle();
        titlePaint.setTextSize(TITLE_BASE_SP * titleStyle.factor * density);
        titlePaint.setTypeface(titleStyle == TitleStyle.REDDIT ? Typeface.DEFAULT : Typeface.DEFAULT_BOLD);
        titlePaint.getFontMetrics(titleMetrics);
        titleHeightDp = (float) Math.ceil((titleMetrics.descent - titleMetrics.ascent) / density);

        pictureCornerPx = CornerStylePatch.getPreviewCornerSize(PICTURE_CORNER_DP) * density;
        menuCornerPx = CornerStylePatch.getPreviewCornerSize(MENU_CORNER_DP) * density;

        if (LoadingStylePatch.isPatchIncluded()) {
            expressiveLoader = LoadingStylePatch.getPreviewLoadingStyle() == LoadingStyle.EXPRESSIVE;
            loadingColor = ThemePatch.getPreviewLoadingColor();
        }
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        if (isVisible && LoadingStylePatch.isPatchIncluded() && ValueAnimator.areAnimatorsEnabled()) {
            startLoaderAnimator();
        } else {
            stopLoaderAnimator();
            if (!ValueAnimator.areAnimatorsEnabled()) {
                animFraction = 0f;
            }
        }
    }

    private void startLoaderAnimator() {
        if (loaderAnimator == null) {
            loaderAnimator = ValueAnimator.ofFloat(0f, 1f);
            loaderAnimator.setDuration(EXPRESSIVE_DURATION_MS);
            loaderAnimator.setRepeatCount(ValueAnimator.INFINITE);
            loaderAnimator.setRepeatMode(ValueAnimator.RESTART);
            loaderAnimator.setInterpolator(new LinearInterpolator());
            loaderAnimator.addUpdateListener(animator -> {
                animFraction = animator.getAnimatedFraction();
                invalidate();
            });
        }
        if (!loaderAnimator.isStarted()) {
            loaderAnimator.start();
        }
    }

    private void stopLoaderAnimator() {
        if (loaderAnimator != null) {
            loaderAnimator.cancel();
        }
    }

    @Override
    protected void updateContentLayout() {
        final float pad = PADDING_DP * density;
        final float topPad = TOP_PAD_DP * density;
        final float titleHeight = titleHeightDp * density;

        final float titleRight;
        if (LoadingStylePatch.isPatchIncluded()) {
            final float loaderSize = LOADER_SIZE_DP * density;
            final float loaderRight = virtualWidth - pad;
            final float loaderCy = topPad + titleHeight / 2f;
            loaderRect.set(loaderRight - loaderSize, loaderCy - loaderSize / 2f,
                    loaderRight, loaderCy + loaderSize / 2f);
            titleRight = loaderRect.left - LOADER_GAP_DP * density;
        } else {
            loaderRect.setEmpty();
            titleRight = virtualWidth - pad;
        }

        titleRect.set(pad, topPad, titleRight, topPad + titleHeight);
        ellipsizedTitle = TextUtils.ellipsize(
                titleText, titlePaint, Math.max(0f, titleRect.width()), TextUtils.TruncateAt.END);

        final float bodyTop = titleRect.bottom + TITLE_GAP_DP * density;
        final float avatarSize = AVATAR_SIZE_DP * density;
        final float avatarInset = AVATAR_ICON_INSET_DP * density;
        final float startColW = START_COLUMN_W_DP * density;

        userAvatarRect.set(pad, bodyTop, pad + avatarSize, bodyTop + avatarSize);
        userIconRect.set(userAvatarRect);
        userIconRect.inset(avatarInset, avatarInset);

        final float communityLeft = userAvatarRect.right + AVATAR_GAP_DP * density;
        communityAvatarRect.set(communityLeft, bodyTop, communityLeft + avatarSize, bodyTop + avatarSize);
        communityIconRect.set(communityAvatarRect);
        communityIconRect.inset(avatarInset, avatarInset);

        final float barsLeft = communityAvatarRect.right + HEADER_TEXT_GAP_DP * density;
        final float barsMaxRight = pad + startColW;
        final float barsW = Math.max(0f, barsMaxRight - barsLeft);
        final float rowCy = bodyTop + avatarSize / 2f;
        headerBar1Rect.set(barsLeft, rowCy - 10f * density, barsLeft + barsW * 0.92f, rowCy - 2f * density);
        headerBar2Rect.set(barsLeft, rowCy + 3f * density, barsLeft + barsW * 0.65f, rowCy + 9f * density);

        final float pictureTop = userAvatarRect.bottom + ROW_GAP_DP * density;
        final float pictureBottom = pictureTop + PICTURE_H_DP * density;
        pictureRect.set(pad, pictureTop, pad + startColW, pictureBottom);

        final float menuLeft = pictureRect.right + COLUMN_GAP_DP * density;
        final float menuRight = virtualWidth - pad;
        menuRect.set(menuLeft, bodyTop, menuRight, pictureBottom);

        final float menuPad = MENU_PAD_DP * density;
        final float dotSize = MENU_DOT_DP * density;
        final float barH = MENU_BAR_H_DP * density;
        final float rowStart = bodyTop + MENU_FIRST_ROW_DP * density;
        final float rowStep = MENU_ROW_STEP_DP * density;
        final float rowBarLeft = menuLeft + menuPad + dotSize + MENU_DOT_GAP_DP * density;
        final float rowBarMaxW = Math.max(0f, menuRight - menuPad - rowBarLeft);

        for (int i = 0; i < MENU_ROW_COUNT; i++) {
            final float cy = rowStart + i * rowStep;
            menuDotRects[i].set(menuLeft + menuPad, cy - dotSize / 2f,
                    menuLeft + menuPad + dotSize, cy + dotSize / 2f);
            menuBarRects[i].set(rowBarLeft, cy - barH / 2f,
                    rowBarLeft + rowBarMaxW * MENU_BAR_WIDTH_RATIOS[i], cy + barH / 2f);
        }

        final float pillBottom = pictureBottom - PILL_BOTTOM_PAD_DP * density;
        final float pillTop = pillBottom - PILL_H_DP * density;
        pillRect.set(menuLeft + menuPad, pillTop, menuRight - menuPad, pillBottom);

        if (layoutRtl) {
            mirror(titleRect);
            mirror(loaderRect);
            mirror(userAvatarRect);
            mirror(userIconRect);
            mirror(communityAvatarRect);
            mirror(communityIconRect);
            mirror(headerBar1Rect);
            mirror(headerBar2Rect);
            mirror(pictureRect);
            mirror(menuRect);
            for (int i = 0; i < MENU_ROW_COUNT; i++) {
                mirror(menuDotRects[i]);
                mirror(menuBarRects[i]);
            }
            mirror(pillRect);
        }

        updatePictureGeometry();
    }

    private void updatePictureGeometry() {
        final float l = pictureRect.left;
        final float t = pictureRect.top;
        final float r = pictureRect.right;
        final float b = pictureRect.bottom;
        final float w = pictureRect.width();
        final float h = pictureRect.height();
        final float radius = Math.min(pictureCornerPx, Math.min(w, h) / 2f);

        pictureClipPath.rewind();
        pictureClipPath.addRoundRect(pictureRect, radius, radius, Path.Direction.CW);

        picturePaint.setShader(new LinearGradient(
                l, t, r, b, PICTURE_COLORS, PICTURE_POSITIONS, Shader.TileMode.CLAMP));

        sunRadius = Math.min(w, h) * 0.2f;
        sunCx = layoutRtl ? l + w * 0.26f : l + w * 0.74f;
        sunCy = t + h * 0.34f;

        farHillPath.rewind();
        farHillPath.moveTo(l, b);
        farHillPath.lineTo(l, b - h * 0.38f);
        farHillPath.lineTo(l + w * 0.28f, b - h * 0.62f);
        farHillPath.lineTo(l + w * 0.56f, b - h * 0.32f);
        farHillPath.lineTo(l + w * 0.80f, b - h * 0.52f);
        farHillPath.lineTo(r, b - h * 0.34f);
        farHillPath.lineTo(r, b);
        farHillPath.close();

        nearHillPath.rewind();
        nearHillPath.moveTo(l, b);
        nearHillPath.lineTo(l, b - h * 0.22f);
        nearHillPath.lineTo(l + w * 0.22f, b - h * 0.42f);
        nearHillPath.lineTo(l + w * 0.48f, b - h * 0.18f);
        nearHillPath.lineTo(l + w * 0.74f, b - h * 0.36f);
        nearHillPath.lineTo(r, b - h * 0.24f);
        nearHillPath.lineTo(r, b);
        nearHillPath.close();
    }

    @Override
    protected void drawContent(Canvas canvas) {
        fillPaint.setColor(backgroundColor);
        canvas.drawRect(sceneRect, fillPaint);

        titlePaint.setColor(foregroundColor);
        titlePaint.setTextAlign(getStartAlign());
        final float titleX = layoutRtl ? titleRect.right : titleRect.left;
        final float titleBaseline = titleRect.centerY() - (titleMetrics.ascent + titleMetrics.descent) / 2f;
        canvas.drawText(ellipsizedTitle, 0, ellipsizedTitle.length(), titleX, titleBaseline, titlePaint);

        if (LoadingStylePatch.isPatchIncluded()) {
            drawLoader(canvas);
        }

        drawAvatar(canvas, userAvatarRect, userIconRect, userIcon, SNOO_COLOR);
        drawAvatar(canvas, communityAvatarRect, communityIconRect, communityIcon, COMMUNITY_AVATAR_COLOR);

        drawRoundedBar(canvas, headerBar1Rect, foregroundColor);
        drawRoundedBar(canvas, headerBar2Rect, mutedColor);

        drawPicture(canvas);
        drawMenuBox(canvas);
    }

    private void drawAvatar(Canvas canvas, RectF bounds, RectF iconBounds,
                            @Nullable Drawable icon, @ColorInt int color) {
        fillPaint.setColor(color);
        AvatarShapePatch.drawPreviewAvatar(canvas, bounds, fillPaint);

        drawTintedIcon(canvas, icon, iconBounds, Color.WHITE);
    }

    private void drawPicture(Canvas canvas) {
        final int saveCount = canvas.save();
        try {
            canvas.clipPath(pictureClipPath);
            canvas.drawRect(pictureRect, picturePaint);
            fillPaint.setColor(SUN_COLOR);
            canvas.drawCircle(sunCx, sunCy, sunRadius, fillPaint);
            fillPaint.setColor(HILL_FAR_COLOR);
            canvas.drawPath(farHillPath, fillPaint);
            fillPaint.setColor(HILL_NEAR_COLOR);
            canvas.drawPath(nearHillPath, fillPaint);
        } finally {
            canvas.restoreToCount(saveCount);
        }
    }

    private void drawMenuBox(Canvas canvas) {
        final float menuRadius = Math.min(menuCornerPx, Math.min(menuRect.width(), menuRect.height()) / 2f);
        fillPaint.setColor(boxesColor);
        canvas.drawRoundRect(menuRect, menuRadius, menuRadius, fillPaint);

        for (int i = 0; i < MENU_ROW_COUNT; i++) {
            fillPaint.setColor(i == 0 ? accentContentColor : mutedColor);
            canvas.drawOval(menuDotRects[i], fillPaint);
            drawRoundedBar(canvas, menuBarRects[i], i == 0 ? foregroundColor : mutedColor);
        }

        // Pill buttons stay fully rounded regardless of corner style.
        drawRoundedBar(canvas, pillRect, accentButtonColor);

        setTextStyle(PILL_TEXT_SP, Typeface.DEFAULT_BOLD);
        textPaint.setColor(accentButtonTextColor);
        drawCenteredText(canvas, joinLabel, pillRect);
    }

    private void drawLoader(Canvas canvas) {
        final float cx = loaderRect.centerX();
        final float cy = loaderRect.centerY();
        if (expressiveLoader) {
            final int count = LoadingAnimations.PAGE_SHAPE_COUNT;
            final float pos = animFraction * count;
            final int idx = ((int) pos) % count;
            final int next = (idx + 1) % count;
            final float t = MORPH_EASE.getInterpolation(pos - (int) pos);
            final float rotation = (idx + t) * (EXPRESSIVE_TOTAL_ROTATION / count);
            final float radius = loaderRect.width() * LOADER_RADIUS_RATIO;

            double[] r0 = SHAPE_RADII[idx];
            double[] r1 = SHAPE_RADII[next];
            final int points = r0.length;
            morphPath.rewind();
            for (int i = 0; i < points; i++) {
                final float r = (float) ((r0[i] + (r1[i] - r0[i]) * t) * radius);
                final float x = r * SHAPE_COS[i];
                final float y = r * SHAPE_SIN[i];
                if (i == 0) {
                    morphPath.moveTo(x, y);
                } else {
                    morphPath.lineTo(x, y);
                }
            }
            morphPath.close();

            final int saveCount = canvas.save();
            try {
                canvas.translate(cx, cy);
                canvas.rotate(rotation);
                fillPaint.setColor(loadingColor);
                canvas.drawPath(morphPath, fillPaint);
            } finally {
                canvas.restoreToCount(saveCount);
            }
        } else {
            final float strokeW = DEFAULT_RING_STROKE_DP * density;
            final float half = loaderRect.width() * DEFAULT_RING_RADIUS_RATIO;
            strokePaint.setColor(mutedColor);
            strokePaint.setStrokeWidth(strokeW);
            final float startAngle = animFraction * FULL_TURN_DEGREES * DEFAULT_RING_TURNS_PER_CYCLE;
            canvas.drawArc(
                    cx - half,
                    cy - half,
                    cx + half,
                    cy + half,
                    startAngle,
                    DEFAULT_RING_SWEEP,
                    false,
                    strokePaint);
        }
    }
}
