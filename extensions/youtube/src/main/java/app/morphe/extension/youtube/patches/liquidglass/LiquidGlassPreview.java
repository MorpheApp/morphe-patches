/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Picture;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.Arrays;

import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;
import app.morphe.extension.youtube.patches.YouTubeGlassNavigationBar;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Params;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Style;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Surface;

/**
 * The preview of the liquid glass settings: a navigation bar and a thumbnail badge over a picture. The picture moves
 * by itself or is dragged, and the buttons of the bar can be used.
 */
@SuppressLint("ViewConstructor")
final class LiquidGlassPreview extends View {

    private static final int BUTTONS = 4;
    private static final String BADGE_TEXT = "12:34";

    private static final float MARGIN_DP = 14;
    private static final float BAR_HEIGHT_DP = 60;
    private static final float BAR_BOTTOM_DP = 20;
    private static final float SEARCH_GAP_DP = 8;
    private static final float BADGE_WIDTH_DP = 52;
    private static final float BADGE_HEIGHT_DP = 24;
    private static final float BADGE_CORNERS = 0.35f;
    private static final float LENS_WIDTH_DP = 86;

    private static final float MAX_PAN_X_DP = 90;
    private static final float MAX_PAN_Y_DP = 40;
    /**
     * How far and how fast the picture moves by itself.
     */
    private static final float MOVE_X_DP = 38;
    private static final float MOVE_Y_DP = 12;
    private static final float MOVE_SPEED = 0.72f;
    private static final float MOVE_Y_SPEED = 0.7f;
    private static final float LENS_SPEED = 7.5f;
    private static final float MAX_STEP_SECONDS = 0.05f;

    private static final int PLAIN_BADGE_COLOR = 0x99000000;
    private static final int PLAIN_BAR_COLOR_DARK = 0xCC181C24;
    private static final int PLAIN_BAR_COLOR_LIGHT = 0xDDF4F6FB;
    private static final int PLAIN_BUBBLE_COLOR_DARK = 0x33FFFFFF;
    private static final int PLAIN_BUBBLE_COLOR_LIGHT = 0x1F000000;
    private static final int TEXT_COLOR_DARK = Color.WHITE;
    private static final int TEXT_COLOR_LIGHT = 0xFF0F172A;
    private static final int DIMMED_TEXT_COLOR_DARK = 0xCCEEF2FF;
    private static final int DIMMED_TEXT_COLOR_LIGHT = 0xB81E293B;

    private final String[] labels = {
            str("morphe_liquid_glass_studio_preview_tab_home"),
            str("morphe_liquid_glass_studio_preview_tab_shorts"),
            str("morphe_liquid_glass_studio_preview_tab_subscriptions"),
            str("morphe_liquid_glass_studio_preview_tab_you")
    };

    private final float density = getResources().getDisplayMetrics().density;
    private final Surface barSurface = new Surface();
    private final Surface searchSurface = new Surface();
    private final Surface lensSurface = new Surface();
    private final Params params = new Params();
    private final LiquidGlassBubble bubble = new LiquidGlassBubble();

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path iconPath = new Path();
    private final Rect area = new Rect();
    private final Rect sceneBounds = new Rect();
    private final RectF bar = new RectF();
    private final RectF search = new RectF();
    private final RectF badge = new RectF();
    private final float[] badgeRadii = new float[8];
    private final RectF bubbleBounds = new RectF();
    private final RectF lens = new RectF();

    /**
     * The sky, and what moves in front of it.
     */
    private final Paint skyPaint = new Paint();
    private final Picture scene = new Picture();

    private boolean isDark;
    private boolean moving = true;
    private float moved;
    private long lastDraw;
    private float panX;
    private float panY;

    private int selected;
    private boolean touched;
    private boolean touchedBar;
    private boolean dragged;
    private float downX;
    private float downY;
    private float downPanX;
    private float downPanY;
    private float lensX;
    private float lensLift;

    LiquidGlassPreview(Context context, boolean isDark) {
        super(context);
        this.isDark = isDark;
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    boolean isDark() {
        return isDark;
    }

    void setDark(boolean isDark) {
        this.isDark = isDark;
        createScene();
        invalidate();
    }

    boolean isMoving() {
        return moving;
    }

    void setMoving(boolean moving) {
        this.moving = moving;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        createScene();
    }

    private void layoutBar() {
        final float margin = MARGIN_DP * density;
        final float height = BAR_HEIGHT_DP * density;
        final float bottom = getHeight() - BAR_BOTTOM_DP * density;
        bar.set(margin, bottom - height, getWidth() - margin, bottom);
        search.setEmpty();
        if (LiquidGlassSettings.detachedSearch) {
            search.set(bar.right - height, bar.top, bar.right, bar.bottom);
            bar.right = search.left - SEARCH_GAP_DP * density;
        }
    }

    private int buttonAt(float x) {
        final int index = (int) ((x - bar.left) / (bar.width() / BUTTONS));
        return Math.max(0, Math.min(BUTTONS - 1, index));
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        final float x = event.getX();
        final float y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                touched = true;
                touchedBar = bar.contains(x, y);
                dragged = false;
                downX = x;
                downY = y;
                downPanX = panX;
                downPanY = panY;
                lensX = x;
                getParent().requestDisallowInterceptTouchEvent(true);
                invalidate();
            }
            case MotionEvent.ACTION_MOVE -> {
                if (Math.hypot(x - downX, y - downY) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                    dragged = true;
                }
                if (isLensLifted()) {
                    lensX = x;
                    selected = buttonAt(x);
                } else if (dragged && !touchedBar) {
                    moving = false;
                    final float maxX = MAX_PAN_X_DP * density;
                    final float maxY = MAX_PAN_Y_DP * density;
                    panX = LiquidGlassEngine.clamp(downPanX + x - downX, -maxX, maxX);
                    panY = LiquidGlassEngine.clamp(downPanY + y - downY, -maxY, maxY);
                }
                invalidate();
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (touchedBar && !dragged && bar.contains(x, y)) selected = buttonAt(x);
                touched = false;
                touchedBar = false;
                getParent().requestDisallowInterceptTouchEvent(false);
                invalidate();
            }
        }
        return true;
    }

    private boolean isLensLifted() {
        return touchedBar && LiquidGlassSettings.holdDragTabs;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final long now = SystemClock.uptimeMillis();
        final float seconds = Math.min(MAX_STEP_SECONDS, (now - lastDraw) / 1000f);
        lastDraw = now;
        final boolean moves = moving && !touched;
        if (moves) {
            moved += seconds * MOVE_SPEED;
            panX = (float) Math.sin(moved) * MOVE_X_DP * density;
            panY = (float) Math.cos(moved * MOVE_Y_SPEED) * MOVE_Y_DP * density;
        }

        layoutBar();
        drawScene(canvas);
        drawBadge(canvas);

        final float radius = bar.height() * YouTubeGlassNavigationBar.getCornerRadiusFraction();
        params.setLook(Style.BAR, bar.height(), density);
        params.lensMode = true;
        final float readabilityTint = LiquidGlassSettings.getReadabilityTint();
        params.contrastTint = LiquidGlassCapsule.CONTRAST_TINT * readabilityTint;
        params.vibrance = Math.min(params.vibrance, 1.24f);
        params.isDark = isDark;
        params.tintColor = isDark ? LiquidGlassCapsule.TINT_DARK : LiquidGlassCapsule.TINT_LIGHT;
        params.tintAlpha = LiquidGlassEngine.clamp(LiquidGlassSettings.tintOpacityPercent / 100f,
                LiquidGlassCapsule.MIN_TINT_ALPHA * readabilityTint, LiquidGlassCapsule.MAX_TINT_ALPHA);
        params.rimScale = YouTubeGlassNavigationBar.getRimScale();
        LiquidGlassCapsule.setNavigationBarShadow(params, density);
        final boolean bubbleMoves = LiquidGlassSettings.bubbleIndicator && placeBubble(radius);
        drawGlass(canvas, barSurface, bar, radius);
        drawButtons(canvas);

        if (!search.isEmpty()) {
            params.indicator = null;
            drawGlass(canvas, searchSurface, search, search.height() / 2);
            iconPaint.setStyle(Paint.Style.STROKE);
            LiquidGlassCapsule.drawSearchIcon(canvas, iconPaint, search.centerX(), search.centerY(), 7.5f * density,
                    2.1f * density, isDark);
        }

        final boolean lifted = isLensLifted();
        lensLift = LiquidGlassEngine.clamp(lensLift + (lifted ? seconds : -seconds) * LENS_SPEED, 0, 1);
        if (lensLift > 0) drawLens(canvas);

        if (moves || bubbleMoves || (lifted ? lensLift < 1 : lensLift > 0)) {
            postInvalidateOnAnimation();
        }
    }

    private void drawBadge(Canvas canvas) {
        final float margin = MARGIN_DP * density;
        badge.set(margin, margin, margin + BADGE_WIDTH_DP * density, margin + BADGE_HEIGHT_DP * density);
        final float radius = badge.height() * BADGE_CORNERS;
        Arrays.fill(badgeRadii, radius);
        sceneBounds.set(0, 0, getWidth(), getHeight());
        if (!LiquidGlassBadges.isActive(canvas) || !LiquidGlassBadges.drawBadge(this, canvas, badge, badgeRadii,
                badge, sceneBounds, 0, 0, 255, density, this::drawScene)) {
            paint.setColor(PLAIN_BADGE_COLOR);
            canvas.drawRoundRect(badge, radius, radius, paint);
        }
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(11 * density);
        canvas.drawText(BADGE_TEXT, badge.centerX(), badge.centerY() + 4 * density, textPaint);
    }

    /**
     * Draws a glass with the set params, or a plain shape if the liquid glass is not used for the navigation bar.
     */
    private void drawGlass(Canvas canvas, Surface surface, RectF shape, float radius) {
        params.setRadius(radius);
        params.getArea(shape, density, area);
        if (LiquidGlassSettings.isNavbarActive()
                && surface.render(canvas, shape, area, density, params, this::drawScene)) {
            return;
        }
        paint.setColor(isDark ? PLAIN_BAR_COLOR_DARK : PLAIN_BAR_COLOR_LIGHT);
        canvas.drawRoundRect(shape, radius, radius, paint);
        if (params.indicator != null) {
            paint.setColor(isDark ? PLAIN_BUBBLE_COLOR_DARK : PLAIN_BUBBLE_COLOR_LIGHT);
            canvas.drawRoundRect(params.indicator, params.indRadius, params.indRadius, paint);
        }
    }

    /**
     * @return If the bubble still moves.
     */
    private boolean placeBubble(float barRadius) {
        final float width = bar.width() / BUTTONS;
        GlassCapsuleDrawable.getIndicatorBounds(bar.left + selected * width, width, bar, bar.top, bubbleBounds);
        final boolean moves = bubble.move(bubbleBounds, bar.left, bar.right, density);
        params.indicator = bubbleBounds;
        params.indRadius = GlassCapsuleDrawable.getIndicatorRadius(barRadius, bubbleBounds.height());
        params.indZoom = LiquidGlassSettings.bubbleZoom;
        params.stretchHint = bubble.getStretch();
        return moves;
    }

    private void drawLens(Canvas canvas) {
        final float inset = 3.5f * density;
        final float maxH = Math.max(1f, bar.height() - inset * 2f);
        final float maxW = Math.max(1f, bar.width() - inset * 2f);
        final float width = Math.min(maxW, LENS_WIDTH_DP * density * (0.94f + 0.06f * lensLift));
        final float height = Math.min(maxH, maxH * (0.94f + 0.06f * lensLift));
        final float minCx = bar.left + inset + width / 2f;
        final float maxCx = bar.right - inset - width / 2f;
        final float centerX = minCx <= maxCx ? LiquidGlassEngine.clamp(lensX, minCx, maxCx) : bar.centerX();
        lens.set(centerX - width / 2, bar.centerY() - height / 2, centerX + width / 2, bar.centerY() + height / 2);

        LiquidGlassTabLens.setLook(params, height, isDark, YouTubeGlassNavigationBar.getRimScale() > 0, density);
        final float barR = bar.height() * YouTubeGlassNavigationBar.getCornerRadiusFraction();
        params.setRadius(Math.min(height / 2f, Math.max(0f, barR - inset)));
        params.alphaMul = lensLift;
        params.getArea(lens, density, area);
        if (!lensSurface.render(canvas, lens, area, density, params, backdrop -> {
            drawScene(backdrop);
            backdrop.drawColor(LiquidGlassEngine.withAlpha(
                    isDark ? LiquidGlassCapsule.TINT_DARK : LiquidGlassCapsule.TINT_LIGHT,
                    (isDark ? 0.48f : 0.68f) * LiquidGlassSettings.getReadabilityTint()));
            drawButtons(backdrop);
        })) return;
    }

    private void drawScene(Canvas canvas) {
        canvas.drawRect(0, 0, getWidth(), getHeight(), skyPaint);
        final int saveCount = canvas.save();
        canvas.translate(panX, panY);
        canvas.drawPicture(scene);
        canvas.restoreToCount(saveCount);
    }

    /**
     * Records a feed card in front of hills and trees, with lines behind the bar that show how the glass bends them.
     */
    private void createScene() {
        final int width = getWidth();
        final int height = getHeight();
        if (width <= 0 || height <= 0) return;

        skyPaint.setShader(new LinearGradient(0, 0, width, height, isDark
                ? new int[]{0xFF171E30, 0xFF2B2240, 0xFF182C34}
                : new int[]{0xFFFFE5D4, 0xFFFFF5E8, 0xFFD9EEFF},
                new float[]{0, 0.52f, 1}, Shader.TileMode.CLAMP));

        Canvas canvas = scene.beginRecording(width, height);
        // The sun and a soft light.
        drawCircle(canvas, width * 0.24f, height * 0.34f, 44, isDark ? 0x55FF8E53 : 0xCCFFE29F);
        drawCircle(canvas, width * 0.80f, height * 0.26f, 54, isDark ? 0x4466B3FF : 0xAA9ED8FF);
        // The card, its thumbnail and its title.
        drawBox(canvas, -20 * density, 62 * density, width * 0.48f, height * 0.88f, 16, isDark ? 0xFF22293B : Color.WHITE);
        drawBox(canvas, -12 * density, 70 * density, width * 0.44f, height * 0.72f, 12, isDark ? 0xFFFB7185 : 0xFFFF8E72);
        drawBox(canvas, 6 * density, height * 0.76f, width * 0.38f, height * 0.79f, 4, isDark ? 0xFFCBD5E1 : 0xFF1E293B);
        // The hills.
        drawCircle(canvas, width * 0.16f, height * 1.12f, 130, isDark ? 0xFF235D3A : 0xFF56B847);
        drawCircle(canvas, width * 0.56f, height * 1.24f, 145, isDark ? 0xFF2B7A4B : 0xFF7AD659);
        // The tree: its trunk, and its leaves as the left, the top and the radius of circles.
        drawBox(canvas, width * 0.72f, height * 0.44f, width * 0.76f, height * 0.98f, 6, isDark ? 0xFF4A2E1B : 0xFF5E3A22);
        final int[] leafColors = isDark
                ? new int[]{0xFFD96B27, 0xFFB8471E, 0xFFEA9C31, 0xFFE35D2E, 0xFFC76E1F}
                : new int[]{0xFFFF8C2B, 0xFFE85D1A, 0xFFFFB627, 0xFFFF6B35, 0xFFD97706};
        final float[][] leaves = {
                {0.66f, 0.56f, 38}, {0.78f, 0.46f, 44}, {0.88f, 0.60f, 36},
                {0.62f, 0.72f, 34}, {0.75f, 0.68f, 42}, {0.86f, 0.78f, 32},
                {0.54f, 0.64f, 24}, {0.94f, 0.70f, 28}, {0.70f, 0.80f, 30}
        };
        for (int i = 0; i < leaves.length; i++) {
            drawCircle(canvas, width * leaves[i][0], height * leaves[i][1], leaves[i][2],
                    leafColors[i % leafColors.length]);
        }
        // The lines.
        drawBox(canvas, width * 0.42f, height * 0.55f, width * 0.46f, height * 1.05f, 6, isDark ? 0xFF5CE1E6 : 0xFF0EA5E9);
        drawBox(canvas, width * 0.49f, height * 0.55f, width * 0.53f, height * 1.05f, 6, isDark ? 0xFFF472B6 : 0xFFEC4899);
        scene.endRecording();
    }

    private void drawCircle(Canvas canvas, float centerX, float centerY, float radiusDp, int color) {
        paint.setColor(color);
        canvas.drawCircle(centerX, centerY, radiusDp * density, paint);
    }

    private void drawBox(Canvas canvas, float left, float top, float right, float bottom, float radiusDp, int color) {
        paint.setColor(color);
        canvas.drawRoundRect(left, top, right, bottom, radiusDp * density, radiusDp * density, paint);
    }

    private void drawButtons(Canvas canvas) {
        final float width = bar.width() / BUTTONS;
        for (int i = 0; i < BUTTONS; i++) {
            final float centerX = bar.left + width * (i + 0.5f);
            final boolean isSelected = i == selected;
            final int color = isDark
                    ? (isSelected ? TEXT_COLOR_DARK : DIMMED_TEXT_COLOR_DARK)
                    : (isSelected ? TEXT_COLOR_LIGHT : DIMMED_TEXT_COLOR_LIGHT);
            drawIcon(canvas, i, centerX, bar.centerY() - 7 * density, 8.5f * density, color, isSelected);
            textPaint.setColor(color);
            textPaint.setTextSize(10.5f * density);
            canvas.drawText(labels[i], centerX, bar.bottom - 11 * density, textPaint);
        }
    }

    private void drawIcon(Canvas canvas, int button, float x, float y, float radius, int color, boolean filled) {
        iconPaint.setColor(color);
        iconPaint.setStrokeWidth(1.9f * density);
        iconPaint.setStyle(filled ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
        iconPath.rewind();
        switch (button) {
            case 0 -> {
                // A house.
                iconPath.moveTo(x, y - radius);
                iconPath.lineTo(x + radius, y - radius * 0.1f);
                iconPath.lineTo(x + radius * 0.72f, y - radius * 0.1f);
                iconPath.lineTo(x + radius * 0.72f, y + radius * 0.85f);
                iconPath.lineTo(x - radius * 0.72f, y + radius * 0.85f);
                iconPath.lineTo(x - radius * 0.72f, y - radius * 0.1f);
                iconPath.lineTo(x - radius, y - radius * 0.1f);
                iconPath.close();
            }
            case 1 -> {
                // A play arrow.
                iconPath.moveTo(x - radius * 0.35f, y - radius * 0.65f);
                iconPath.lineTo(x + radius * 0.62f, y);
                iconPath.lineTo(x - radius * 0.35f, y + radius * 0.65f);
                iconPath.close();
            }
            case 2 -> {
                // A box with another one behind it.
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPath.addRoundRect(x - radius * 0.85f, y - radius * 0.45f, x + radius * 0.85f, y + radius * 0.85f,
                        3 * density, 3 * density, Path.Direction.CW);
                iconPath.moveTo(x - radius * 0.55f, y - radius * 0.82f);
                iconPath.lineTo(x + radius * 0.55f, y - radius * 0.82f);
            }
            default -> {
                // A head and shoulders.
                canvas.drawCircle(x, y - radius * 0.25f, radius * 0.38f, iconPaint);
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPath.addArc(x - radius * 0.75f, y + radius * 0.22f, x + radius * 0.75f, y + radius * 1.35f, 200, 140);
            }
        }
        canvas.drawPath(iconPath, iconPaint);
    }
}
