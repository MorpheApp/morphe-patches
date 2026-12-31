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
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.ThemePatch.PreviewColors;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.ui.ViewDirection;

/**
 * Base class for live settings previews drawn at a 360 dp virtual width.
 * Reads the current saved settings so restart-only options show their result immediately.
 */
public abstract class LivePreview extends View {

    static final float VIRTUAL_WIDTH_DP = 360f;
    static final float MAX_DRAWN_WIDTH_DP = 420f;
    static final float VIEW_CORNER_DP = 16f;
    static final float PADDING_DP = 16f;
    static final int SNOO_COLOR = 0xFFFF4500;

    private static final float MUTED_BLEND = 0.38f;
    private static final float DIVIDER_BLEND = 0.12f;

    private static final int BG_LIGHT = Color.WHITE;
    private static final int BG_DARK = 0xFF14181E;
    private static final int CANVAS_LIGHT = 0xFFEEF1F3;
    private static final int CANVAS_DARK = 0xFF181C1F;
    private static final int BOXES_LIGHT = 0xFFE5EBEE;
    private static final int BOXES_DARK = 0xFF2A3236;
    private static final int FG_LIGHT = 0xFF181C1F;
    private static final int FG_DARK = 0xFFEEF1F3;
    private static final int MUTED_LIGHT = 0xFF5C6C74;
    private static final int MUTED_DARK = 0xFF8BA2AD;
    private static final int OUTLINE_LIGHT = 0x33000000;
    private static final int OUTLINE_DARK = 0x33FFFFFF;
    private static final int DIVIDER_LIGHT = 0x1F000000;
    private static final int DIVIDER_DARK = 0x1FFFFFFF;
    private static final int FALLBACK_ACCENT_BUTTON = 0xFF1870F4;
    private static final int BORDER_LIGHT = 0x1F000000;
    private static final int BORDER_DARK = 0x29FFFFFF;

    final float density = ComposeUtils.getDensity();
    final float virtualWidth = VIRTUAL_WIDTH_DP * density;
    float virtualHeight;

    final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    final Paint.FontMetrics fontMetrics = new Paint.FontMetrics();

    final Path iconPath = new Path();
    final RectF sceneRect = new RectF();
    final RectF workRect = new RectF();

    private final Path viewClipPath = new Path();
    private final RectF borderRect = new RectF();

    @Nullable
    IntegerSetting pendingSetting;
    int pendingValue;

    boolean darkMode;
    @ColorInt
    int backgroundColor = BG_LIGHT;
    @ColorInt
    int canvasColor = CANVAS_LIGHT;
    @ColorInt
    int boxesColor = BOXES_LIGHT;
    @ColorInt
    int foregroundColor = FG_LIGHT;
    @ColorInt
    int accentContentColor = FG_LIGHT;
    @ColorInt
    int accentButtonColor = FALLBACK_ACCENT_BUTTON;
    @ColorInt
    int mutedColor = MUTED_LIGHT;
    @ColorInt
    int outlineColor = OUTLINE_LIGHT;
    @ColorInt
    int dividerColor = DIVIDER_LIGHT;
    @ColorInt
    int accentButtonTextColor = Color.WHITE;

    private float scale = 1f;
    private float offsetX;
    boolean layoutRtl;

    protected LivePreview(Context context, String contentDescriptionKey) {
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

    /**
     * Shows the value of a slider that is not saved yet.
     */
    public final void setPendingValue(IntegerSetting setting, int value) {
        pendingSetting = setting;
        pendingValue = value;
        refresh();
    }

    final int getValue(IntegerSetting setting) {
        return SeekBarPreference.clampToRange(setting, setting == pendingSetting ? pendingValue : setting.get());
    }

    /**
     * Reads the current saved settings again.
     */
    public final void refresh() {
        try {
            darkMode = Utils.isDarkModeEnabled();
            if (ThemePatch.isPatchIncluded()) {
                PreviewColors colors = ThemePatch.getPreviewColors(darkMode, false);
                backgroundColor = colors.background();
                canvasColor = colors.canvas();
                boxesColor = colors.boxes();
                foregroundColor = colors.foreground();
                accentContentColor = colors.accentContent();
                accentButtonColor = colors.accentButton();
                outlineColor = colors.outline();
                mutedColor = ThemePatch.blendOpaque(foregroundColor, backgroundColor, MUTED_BLEND);
                dividerColor = ThemePatch.blendOpaque(backgroundColor, foregroundColor, DIVIDER_BLEND);
            } else {
                backgroundColor = darkMode ? BG_DARK : BG_LIGHT;
                canvasColor = darkMode ? CANVAS_DARK : CANVAS_LIGHT;
                boxesColor = darkMode ? BOXES_DARK : BOXES_LIGHT;
                foregroundColor = darkMode ? FG_DARK : FG_LIGHT;
                accentContentColor = foregroundColor;
                accentButtonColor = FALLBACK_ACCENT_BUTTON;
                outlineColor = darkMode ? OUTLINE_DARK : OUTLINE_LIGHT;
                mutedColor = darkMode ? MUTED_DARK : MUTED_LIGHT;
                dividerColor = darkMode ? DIVIDER_DARK : DIVIDER_LIGHT;
            }
            accentButtonTextColor = ThemePreview.getContentColor(accentButtonColor);

            readSettings();

            final float newHeight = getContentHeightDp() * density;
            if (Math.abs(newHeight - virtualHeight) > 0.5f) {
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
        final float heightDp = getContentHeightDp();
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final float maxW = Math.min(width, MAX_DRAWN_WIDTH_DP * density);
        final float fitScale = maxW > 0f ? maxW / virtualWidth : 1f;
        final int height = Math.round(heightDp * density * fitScale);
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

        virtualHeight = getContentHeightDp() * density;
        if (virtualHeight <= 0f) {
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

    final void drawAlignedText(Canvas canvas, String text, RectF rect) {
        textPaint.setTextAlign(layoutRtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
        textPaint.getFontMetrics(fontMetrics);
        final float x = layoutRtl ? rect.right : rect.left;
        final float y = rect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f;
        canvas.drawText(text, x, y, textPaint);
    }

    final void drawCenteredText(Canvas canvas, String text, RectF rect) {
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.getFontMetrics(fontMetrics);
        final float y = rect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f;
        canvas.drawText(text, rect.centerX(), y, textPaint);
    }

    final void drawMenuLines(Canvas canvas, float cx, float cy, @ColorInt int color) {
        fillPaint.setColor(color);
        final float halfW = 8.5f * density;
        final float halfH = density;
        final float step = 5.5f * density;
        canvas.drawRoundRect(cx - halfW, cy - step - halfH, cx + halfW, cy - step + halfH,
                halfH, halfH, fillPaint);
        canvas.drawRoundRect(cx - halfW, cy - halfH, cx + halfW, cy + halfH,
                halfH, halfH, fillPaint);
        canvas.drawRoundRect(cx - halfW, cy + step - halfH, cx + halfW, cy + step + halfH,
                halfH, halfH, fillPaint);
    }

    final boolean drawTintedIcon(Canvas canvas, @Nullable Drawable icon, RectF rect, @ColorInt int color) {
        if (icon == null) {
            return false;
        }
        icon.setBounds(Math.round(rect.left), Math.round(rect.top),
                Math.round(rect.right), Math.round(rect.bottom));
        icon.setTint(color);
        icon.draw(canvas);
        return true;
    }

    final boolean drawDirectionalIcon(Canvas canvas, @Nullable Drawable icon, RectF rect, @ColorInt int color) {
        if (icon == null) {
            return false;
        }
        if (!layoutRtl) {
            return drawTintedIcon(canvas, icon, rect, color);
        }
        final int saveCount = canvas.save();
        canvas.scale(-1f, 1f, rect.centerX(), rect.centerY());
        try {
            return drawTintedIcon(canvas, icon, rect, color);
        } finally {
            canvas.restoreToCount(saveCount);
        }
    }

    final void drawRoundedBar(Canvas canvas, float left, float top, float right, float bottom,
                              @ColorInt int color) {
        fillPaint.setColor(color);
        final float r = Math.min(right - left, bottom - top) / 2f;
        canvas.drawRoundRect(left, top, right, bottom, r, r, fillPaint);
    }

    @ColorInt
    static int toArgb(long composeColor) {
        return (int) (composeColor >>> 32);
    }
}
