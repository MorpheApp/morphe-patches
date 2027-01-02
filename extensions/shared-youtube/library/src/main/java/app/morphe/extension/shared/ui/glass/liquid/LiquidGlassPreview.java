/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass.liquid;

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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;
import app.morphe.extension.shared.ui.glass.GlassStyle;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine.Params;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine.Surface;

/**
 * The preview of the liquid glass settings: a navigation bar, and what the app adds to it, over a picture that moves.
 * The buttons of the bar can be used.
 */
@SuppressLint("ViewConstructor")
public abstract class LiquidGlassPreview extends View {

    protected static final float MARGIN_DP = 14;
    private static final float BAR_HEIGHT_DP = 60;
    private static final float BAR_BOTTOM_DP = 20;
    private static final float SEARCH_GAP_DP = 8;

    /**
     * How far and how fast the picture moves.
     */
    private static final float MOVE_X_DP = 38;
    private static final float MOVE_Y_DP = 12;
    private static final float MOVE_SPEED = 0.72f;
    private static final float MOVE_Y_SPEED = 0.7f;
    private static final float LENS_SPEED = 7.5f;
    private static final float MAX_STEP_SECONDS = 0.05f;

    private static final int PLAIN_BAR_COLOR_DARK = 0xCC181C24;
    private static final int PLAIN_BAR_COLOR_LIGHT = 0xDDF4F6FB;
    private static final int PLAIN_BUBBLE_COLOR_DARK = 0x33FFFFFF;
    private static final int PLAIN_BUBBLE_COLOR_LIGHT = 0x1F000000;
    private static final int TEXT_COLOR_DARK = Color.WHITE;
    private static final int TEXT_COLOR_LIGHT = 0xFF0F172A;
    private static final int DIMMED_TEXT_COLOR_DARK = 0xCCEEF2FF;
    private static final int DIMMED_TEXT_COLOR_LIGHT = 0xB81E293B;

    private final LiquidGlassPlace navigationBar;
    private final String[] labels;

    protected final float density = getResources().getDisplayMetrics().density;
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
    protected final RectF bar = new RectF();
    private final RectF search = new RectF();
    private final RectF bubbleBounds = new RectF();
    private final RectF lens = new RectF();

    /**
     * The sky and what moves in front of it.
     */
    private final Paint skyPaint = new Paint();
    private final Picture scene = new Picture();

    private final boolean isDark = Utils.isDarkModeEnabled();
    private float moved;
    private long lastDraw;
    private float panX;
    private float panY;

    private int selected;
    private boolean touched;
    private boolean dragged;
    private float downX;
    private float downY;
    private float lensX;
    private float lensLift;

    /**
     * @param navigationBar Where the app draws the glass of its navigation bar.
     * @param labels        The labels of up to four buttons, which show a house, a play arrow, a stack of boxes
     *                      and a person.
     */
    protected LiquidGlassPreview(Context context, LiquidGlassPlace navigationBar, String... labels) {
        super(context);
        this.navigationBar = navigationBar;
        this.labels = labels;
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    /**
     * Draws what the app shows as glass besides the navigation bar.
     */
    protected abstract void drawContent(Canvas canvas);

    protected abstract float getCornerRadiusFraction();

    /**
     * @return How opaque the glass of the navigation bar is, where 1 is the default of its frosted glass.
     */
    protected abstract float getOpacityScale();

    /**
     * @return How bright the edge of the navigation bar is, or 0 if it has none.
     */
    protected abstract float getRimScale();

    /**
     * @return The color of the navigation bar, or 0 for the color of the theme.
     */
    protected int getTintColor() {
        return 0;
    }

    /**
     * @return If the selected button has a bubble behind it.
     */
    protected boolean isBubbleShown() {
        return true;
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
        if (GlassStyle.isOff()) {
            // The bar of the app is as wide as the screen and has no room below it.
            bar.set(0, getHeight() - height, getWidth(), getHeight());
            return;
        }
        LiquidGlassPlace.TabActions tabActions = getTabActions();
        if (tabActions != null && tabActions.isSearchShown()) {
            search.set(bar.right - height, bar.top, bar.right, bar.bottom);
            bar.right = search.left - SEARCH_GAP_DP * density;
        }
    }

    private int buttonAt(float x) {
        final int index = (int) ((x - bar.left) / (bar.width() / labels.length));
        return Math.max(0, Math.min(labels.length - 1, index));
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        final float x = event.getX();
        final float y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                // A touch outside the bar scrolls the settings.
                if (!bar.contains(x, y)) return false;
                touched = true;
                dragged = false;
                downX = x;
                downY = y;
                lensX = x;
                getParent().requestDisallowInterceptTouchEvent(isLensLifted());
            }
            case MotionEvent.ACTION_MOVE -> {
                if (Math.hypot(x - downX, y - downY) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                    dragged = true;
                }
                if (isLensLifted()) {
                    lensX = x;
                    selected = buttonAt(x);
                }
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.getActionMasked() == MotionEvent.ACTION_UP && !dragged) selected = buttonAt(x);
                touched = false;
            }
        }
        invalidate();
        return true;
    }

    /**
     * @return What only the liquid glass adds to the navigation bar, or null if nothing.
     */
    @Nullable
    private LiquidGlassPlace.TabActions getTabActions() {
        return LiquidGlass.isActive() ? navigationBar.tabActions() : null;
    }

    private boolean isLensLifted() {
        LiquidGlassPlace.TabActions tabActions = getTabActions();
        return touched && tabActions != null && tabActions.isTabDragEnabled();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final long now = SystemClock.uptimeMillis();
        final float seconds = Math.min(MAX_STEP_SECONDS, (now - lastDraw) / 1000f);
        lastDraw = now;
        if (!touched) {
            moved += seconds * MOVE_SPEED;
            panX = (float) Math.sin(moved) * MOVE_X_DP * density;
            panY = (float) Math.cos(moved * MOVE_Y_SPEED) * MOVE_Y_DP * density;
        }

        layoutBar();
        drawScene(canvas);
        drawContent(canvas);

        final float radius = bar.height() * getCornerRadiusFraction();
        setLook(navigationBar, bar, getOpacityScale(), getRimScale(), getTintColor());
        // The lens takes the place of the bubble while it is lifted.
        final boolean lifted = isLensLifted();
        final boolean bubbleMoves = !lifted && isBubbleShown() && !GlassStyle.isOff()
                && placeBubble(radius);
        drawGlass(canvas, barSurface, bar, radius);
        drawButtons(canvas);

        if (!search.isEmpty()) {
            params.indicator = null;
            drawGlass(canvas, searchSurface, search, search.height() / 2);
            iconPaint.setStyle(Paint.Style.STROKE);
            LiquidGlassCapsule.drawSearchIcon(canvas, iconPaint, search.centerX(), search.centerY(), 7.5f * density,
                    2.1f * density, isDark);
        }

        lensLift = LiquidGlassEngine.clamp(lensLift + (lifted ? seconds : -seconds) * LENS_SPEED, 0, 1);
        if (lensLift > 0) drawLens(canvas);

        if (!touched || bubbleMoves || (lifted ? lensLift < 1 : lensLift > 0)) {
            postInvalidateOnAnimation();
        }
    }

    /**
     * Sets how the next glass looks.
     *
     * @param opacityScale See {@link #getOpacityScale()}.
     * @param rimScale     See {@link #getRimScale()}.
     * @param tintColor    See {@link #getTintColor()}.
     */
    protected final void setLook(LiquidGlassPlace place, RectF shape, float opacityScale, float rimScale,
                                 int tintColor) {
        LiquidGlassCapsule.setLook(params, place.kind(), shape.height(), tintColor, opacityScale, rimScale, isDark,
                density);
    }

    /**
     * Draws a glass with the set look, or a plain shape if the glass is not liquid.
     */
    protected final void drawGlass(Canvas canvas, Surface surface, RectF shape, float radius) {
        if (GlassStyle.isOff()) {
            paint.setColor(ThemeUtils.getAppBackgroundColor());
            canvas.drawRect(shape, paint);
            return;
        }
        params.setRadius(radius);
        params.getArea(shape, density, area);
        if (LiquidGlass.isActive() && surface.render(canvas, shape, area, density, params, this::drawScene)) {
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
        final float width = bar.width() / labels.length;
        GlassCapsuleDrawable.getIndicatorBounds(bar.left + selected * width, width, bar, bar.top, bubbleBounds);
        final boolean moves = bubble.move(bubbleBounds, bar.left, bar.right, density);
        params.indicator = bubbleBounds;
        params.indRadius = GlassCapsuleDrawable.getIndicatorRadius(barRadius, bubbleBounds.height());
        params.indZoom = true;
        params.stretchHint = bubble.getStretch();
        return moves;
    }

    private void drawLens(Canvas canvas) {
        final float width = LiquidGlassTabLens.getWidth(bar.width(), labels.length, density);
        final float height = LiquidGlassTabLens.getHeight(bar.height(), lensLift);
        final float left = LiquidGlassEngine.clamp(lensX - width / 2, bar.left, bar.right - width);
        final float top = bar.centerY() - height / 2;
        lens.set(left, top, left + width, top + height);

        LiquidGlassTabLens.setLook(params, height, isDark, getRimScale() > 0, density);
        params.setRadius(Math.min(width, height) / 2);
        params.alphaMul = lensLift;
        params.getArea(lens, density, area);
        lensSurface.render(canvas, lens, area, density, params, backdrop -> {
            drawScene(backdrop);
            LiquidGlassTabLens.drawBarTint(backdrop, isDark);
            drawButtons(backdrop);
        });
    }

    /**
     * Draws the picture that is behind the glass.
     */
    protected final void drawScene(Canvas canvas) {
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
        final float width = bar.width() / labels.length;
        for (int i = 0; i < labels.length; i++) {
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
