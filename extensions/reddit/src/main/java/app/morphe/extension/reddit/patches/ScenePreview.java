/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ui.ViewDirection;

/**
 * Base class for live previews drawn at a 360 dp virtual width, which are scaled to the view.
 */
public abstract class ScenePreview extends LivePreview {

    private static final float VIRTUAL_WIDTH_DP = 360f;
    private static final float MAX_DRAWN_WIDTH_DP = 420f;
    static final float VIEW_CORNER_DP = 16f;
    static final float PADDING_DP = 16f;
    static final int SNOO_COLOR = 0xFFFF4500;

    private static final int BORDER_LIGHT = 0x1F000000;
    private static final int BORDER_DARK = 0x29FFFFFF;

    final float density = ComposeUtils.getDensity();
    final float virtualWidth = VIRTUAL_WIDTH_DP * density;
    /**
     * Set before the first layout, as the subclass constructors call {@link #refresh()}.
     */
    float virtualHeight;

    final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics fontMetrics = new Paint.FontMetrics();

    final RectF sceneRect = new RectF();
    final RectF workRect = new RectF();

    private final Path viewClipPath = new Path();
    private final RectF borderRect = new RectF();

    @ColorInt
    int accentButtonTextColor = Color.WHITE;

    private float scale = 1f;
    private float offsetX;
    boolean layoutRtl;

    protected ScenePreview(Context context, String contentDescriptionKey) {
        super(context);
        setContentDescription(str(contentDescriptionKey));
        setClickable(false);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
    }

    protected abstract float getContentHeightDp();

    protected abstract void readSettings();

    protected abstract void updateContentLayout();

    protected abstract void drawContent(Canvas canvas);

    @Override
    public final void refresh() {
        try {
            readThemeColors();
            accentButtonTextColor = ThemePreview.getContentColor(accentButtonColor);
            readSettings();

            final float newHeight = getContentHeightDp() * density;
            if (virtualHeight != newHeight) {
                virtualHeight = newHeight;
                requestLayout();
            }

            updateLayout();
            invalidate();
        } catch (Exception ex) {
            Logger.printException(() -> "refresh failure", ex);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final float maxW = Math.min(width, MAX_DRAWN_WIDTH_DP * density);
        final float fitScale = maxW > 0f ? maxW / virtualWidth : 1f;
        final int height = Math.round(virtualHeight * fitScale);
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateLayout();
    }

    private void updateLayout() {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        final float drawnW = Math.min(w, MAX_DRAWN_WIDTH_DP * density);
        scale = Math.min(drawnW / virtualWidth, h / virtualHeight);
        offsetX = (w - virtualWidth * scale) / 2f;

        sceneRect.set(0f, 0f, virtualWidth, virtualHeight);
        final float corner = VIEW_CORNER_DP * density;
        viewClipPath.rewind();
        viewClipPath.addRoundRect(sceneRect, corner, corner, Path.Direction.CW);
        final float halfStroke = 0.5f * density;
        borderRect.set(halfStroke, halfStroke, virtualWidth - halfStroke, virtualHeight - halfStroke);

        layoutRtl = ViewDirection.isRightToLeft(this);
        updateContentLayout();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        if (getWidth() <= 0 || getHeight() <= 0) {
            return;
        }

        final int saveCount = canvas.save();
        try {
            canvas.translate(offsetX, 0f);
            canvas.scale(scale, scale);
            canvas.clipPath(viewClipPath);

            drawContent(canvas);

            strokePaint.setStrokeWidth(density);
            strokePaint.setColor(darkMode ? BORDER_DARK : BORDER_LIGHT);
            final float corner = (VIEW_CORNER_DP - 0.5f) * density;
            canvas.drawRoundRect(borderRect, corner, corner, strokePaint);
        } catch (Exception ex) {
            Logger.printException(() -> "onDraw failure", ex);
        } finally {
            canvas.restoreToCount(saveCount);
        }
    }

    final void mirror(RectF rect) {
        if (!rect.isEmpty()) {
            rect.set(virtualWidth - rect.right, rect.top, virtualWidth - rect.left, rect.bottom);
        }
    }

    /**
     * @return Alignment of text that starts at the start edge of the layout direction.
     */
    final Paint.Align getStartAlign() {
        return layoutRtl ? Paint.Align.RIGHT : Paint.Align.LEFT;
    }

    final void setTextStyle(float sizeDp, Typeface typeface) {
        textPaint.setTextSize(sizeDp * density);
        textPaint.setTypeface(typeface);
    }

    /**
     * @return Baseline of text with the current text style that is vertically centered at {@code centerY}.
     */
    final float getTextBaseline(float centerY) {
        textPaint.getFontMetrics(fontMetrics);
        return centerY - (fontMetrics.ascent + fontMetrics.descent) / 2f;
    }

    final void drawCenteredText(Canvas canvas, String text, RectF rect) {
        textPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(text, rect.centerX(), getTextBaseline(rect.centerY()), textPaint);
    }

    final void drawTintedIcon(Canvas canvas, @Nullable Drawable icon, RectF rect, @ColorInt int color) {
        if (icon == null) {
            return;
        }
        icon.setBounds(Math.round(rect.left), Math.round(rect.top),
                Math.round(rect.right), Math.round(rect.bottom));
        icon.setTint(color);
        icon.draw(canvas);
    }

    /**
     * Draws an icon that points to a side, which is mirrored in right to left layouts.
     */
    final void drawDirectionalIcon(Canvas canvas, @Nullable Drawable icon, RectF rect, @ColorInt int color) {
        final int saveCount = canvas.save();
        if (layoutRtl) {
            canvas.scale(-1f, 1f, rect.centerX(), rect.centerY());
        }
        drawTintedIcon(canvas, icon, rect, color);
        canvas.restoreToCount(saveCount);
    }

    /**
     * Draws a bar or pill with round ends.
     */
    final void drawRoundedBar(Canvas canvas, RectF rect, @ColorInt int color) {
        drawRoundedBar(canvas, rect.left, rect.top, rect.right, rect.bottom, color);
    }

    final void drawRoundedBar(Canvas canvas, float left, float top, float right, float bottom,
                              @ColorInt int color) {
        fillPaint.setColor(color);
        final float r = Math.min(right - left, bottom - top) / 2f;
        canvas.drawRoundRect(left, top, right, bottom, r, r, fillPaint);
    }
}
