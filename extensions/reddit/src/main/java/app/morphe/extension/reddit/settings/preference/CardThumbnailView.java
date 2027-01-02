/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7456
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

import androidx.annotation.NonNull;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewDirection;

/**
 * Small drawing of the app in a {@link CardRow}, with a thicker border while the card is selected.
 */
abstract class CardThumbnailView extends View {

    static final int LOGO_COLOR = 0xFFFF4500;
    static final float TOP_BAR_HEIGHT_DP = 26f;

    private static final float CORNER_DP = 14f;
    private static final float SELECTED_BORDER_DP = 3f;
    private static final float BORDER_DP = 1f;

    final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final float cornerRadius = Dim.dp(CORNER_DP);

    private final RectF viewRect = new RectF();
    private final Path roundedPath = new Path();
    private final float[] cornerRadii = new float[8];

    CardThumbnailView(Context context) {
        super(context);
        strokePaint.setStyle(Paint.Style.STROKE);
    }

    /**
     * Draws the app from left to right. The drawing is mirrored for right to left languages.
     */
    abstract void drawApp(Canvas canvas, float width, float height);

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final float width = getWidth();
        final float height = getHeight();

        final int saveCount = canvas.save();
        try {
            if (ViewDirection.isRightToLeft(this)) {
                canvas.scale(-1f, 1f, width / 2f, 0f);
            }
            viewRect.set(0, 0, width, height);
            canvas.clipPath(getRoundedPath(viewRect, cornerRadius, cornerRadius, cornerRadius, cornerRadius));
            drawApp(canvas, width, height);
        } catch (Exception ex) {
            Logger.printException(() -> "onDraw failure", ex);
        } finally {
            canvas.restoreToCount(saveCount);
        }

        final int textColor = RedditSettingsStyle.getSettingsTextColor();
        final float strokeWidth = Dim.dp(isSelected() ? SELECTED_BORDER_DP : BORDER_DP);
        final float inset = strokeWidth / 2f;
        strokePaint.setStrokeWidth(strokeWidth);
        strokePaint.setColor(isSelected() ? textColor : ThemePreviewPreference.getDividerColor(
                RedditSettingsStyle.getSettingsBackgroundColor(), textColor));
        canvas.drawRoundRect(inset, inset, width - inset, height - inset,
                cornerRadius - inset, cornerRadius - inset, strokePaint);
    }

    static void drawPill(Canvas canvas, RectF rect, Paint paint) {
        final float radius = rect.height() / 2f;
        canvas.drawRoundRect(rect, radius, radius, paint);
    }

    /**
     * @return A path that is only valid until the next call.
     */
    final Path getRoundedPath(RectF rect, float topLeft, float topRight, float bottomRight, float bottomLeft) {
        cornerRadii[0] = cornerRadii[1] = topLeft;
        cornerRadii[2] = cornerRadii[3] = topRight;
        cornerRadii[4] = cornerRadii[5] = bottomRight;
        cornerRadii[6] = cornerRadii[7] = bottomLeft;
        roundedPath.rewind();
        roundedPath.addRoundRect(rect, cornerRadii, Path.Direction.CW);
        return roundedPath;
    }
}
