/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SettingsPreviewPreference;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Row with a Shorts player that shows where the seekbar is placed.
 */
@SuppressWarnings("unused")
public final class ShortsSeekbarPreviewPreference extends SettingsPreviewPreference {

    private static final int HEIGHT_DP = 260;
    private static final float PHONE_ASPECT_RATIO = 0.56f;
    private static final int PHONE_CORNER_RADIUS_DP = 24;
    private static final int PHONE_BACKGROUND_COLOR = 0xFF0E1117;

    @Nullable
    private ShortsPreview preview;

    public ShortsSeekbarPreviewPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected View createView(Context context) {
        preview = new ShortsPreview(context);
        preview.setBackground(CustomDialog.createRoundedBackground(PHONE_CORNER_RADIUS_DP, PHONE_BACKGROUND_COLOR));
        preview.setClipToOutline(true);
        final int height = Dim.dp(HEIGHT_DP);
        FrameLayout frame = new FrameLayout(context);
        frame.addView(preview, new FrameLayout.LayoutParams(Math.round(height * PHONE_ASPECT_RATIO),
                ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL));
        return createRow(frame, height);
    }

    @Override
    protected void refresh() {
        if (preview != null) {
            preview.invalidate();
        }
    }

    private static final class ShortsPreview extends View {
        private static final int TOP_ROOM = Dim.dp28;
        private static final int BOTTOM_ROOM = Dim.dp(18);
        private static final int SEEKBAR_COLOR = 0xFFFF0033;
        private static final int SEEKBAR_TRACK_COLOR = 0x55FFFFFF;
        private static final int LABEL_COLOR = 0x77000000;
        /**
         * About how much of the height of the screen the seekbar cannot be moved over.
         */
        private static final int FIXED_SPACE_DP = 96;
        private static final int MIN_LIFT_DP = 300;
        /**
         * The margins are smaller in the preview, as the screen is.
         */
        private static final float MARGIN_SCALE = 0.45f;
        private static final float PROGRESS = 0.56f;

        private final Paint[] backgrounds = {new Paint(), new Paint(), new Paint()};
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        ShortsPreview(Context context) {
            super(context);
            linePaint.setStrokeCap(Paint.Cap.ROUND);
            textPaint.setColor(Color.WHITE);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setTextSize(Dim.dp(11));
            textPaint.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            if (width <= 0 || height <= 0) return;
            backgrounds[0].setShader(new LinearGradient(0, 0, width, height,
                    new int[]{0xFF1A2233, 0xFF3E1F2A, 0xFF141821},
                    new float[]{0, 0.52f, 1}, Shader.TileMode.CLAMP));
            backgrounds[1].setShader(new RadialGradient(width * 0.25f, height * 0.28f, width * 0.6f,
                    0x44FF7A59, 0x00FF7A59, Shader.TileMode.CLAMP));
            backgrounds[2].setShader(new RadialGradient(width * 0.78f, height * 0.62f, width * 0.55f,
                    0x385AA9FF, 0x005AA9FF, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();

            for (Paint background : backgrounds) {
                canvas.drawRect(0, 0, width, height, background);
            }
            // The action buttons and the title.
            paint.setColor(0x38FFFFFF);
            for (int i = 0; i < 4; i++) {
                canvas.drawCircle(width - Dim.dp20, height * (0.48f + i * 0.11f), Dim.dp(8.5f), paint);
            }
            paint.setColor(0x35FFFFFF);
            canvas.drawRoundRect(Dim.dp12, height - Dim.dp(52), width * 0.55f, height - Dim.dp(44),
                    Dim.dp4, Dim.dp4, paint);
            paint.setColor(0x25FFFFFF);
            canvas.drawRoundRect(Dim.dp12, height - Dim.dp(38), width * 0.40f, height - Dim.dp32,
                    Dim.dp2, Dim.dp2, paint);

            drawSeekbar(canvas, width, height);
            drawLabel(canvas, width);
        }

        private void drawSeekbar(Canvas canvas, int width, int height) {
            final float bottom = height - BOTTOM_ROOM;
            final float y = bottom - (bottom - TOP_ROOM)
                    * SeekBarPreference.clampToRange(Settings.SHORTS_SEEKBAR_POSITION) / 100;
            final float margin = Math.max(Dim.dp6, Dim.dp(
                    SeekBarPreference.clampToRange(Settings.SHORTS_SEEKBAR_SIDE_MARGIN) * MARGIN_SCALE));
            final float playedX = margin + (width - 2 * margin) * PROGRESS;
            linePaint.setStrokeWidth(Dim.dp(2.8f));
            linePaint.setColor(SEEKBAR_TRACK_COLOR);
            canvas.drawLine(margin, y, width - margin, y, linePaint);
            linePaint.setColor(SEEKBAR_COLOR);
            canvas.drawLine(margin, y, playedX, y, linePaint);
            canvas.drawCircle(playedX, y, Dim.dp(4.6f), linePaint);
        }

        private void drawLabel(Canvas canvas, int width) {
            final int percent = SeekBarPreference.clampToRange(Settings.SHORTS_SEEKBAR_POSITION);
            String label = str("morphe_shorts_seekbar_studio_preview_label",
                    percent, estimateMaxLiftDp() * percent / 100);
            final float halfWidth = textPaint.measureText(label) / 2 + Dim.dp(9);
            final float center = width / 2f;
            paint.setColor(LABEL_COLOR);
            canvas.drawRoundRect(center - halfWidth, Dim.dp8, center + halfWidth, Dim.dp28, Dim.dp10, Dim.dp10, paint);
            canvas.drawText(label, center, Dim.dp(22), textPaint);
        }

        /**
         * @return About how far the seekbar can be moved up, in dp.
         */
        private int estimateMaxLiftDp() {
            DisplayMetrics metrics = getResources().getDisplayMetrics();
            return Math.max(MIN_LIFT_DP, Math.round(metrics.heightPixels / metrics.density) - FIXED_SPACE_DP);
        }
    }
}
