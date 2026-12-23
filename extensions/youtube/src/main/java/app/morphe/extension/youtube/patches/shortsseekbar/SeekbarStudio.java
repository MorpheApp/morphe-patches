/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.shortsseekbar;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Switch;

import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.settings.preference.PreviewSettingsDialog;

/**
 * Dialog that places the seekbar of the Shorts player.
 * The seekbar in the preview can be dragged up and down, from the bottom (0%) to the top (100%).
 */
public final class SeekbarStudio {

    private static final int PREVIEW_MAX_HEIGHT_DP = 320;
    private static final float PREVIEW_MAX_SCREEN_FRACTION = 0.42f;
    private static final float PHONE_ASPECT_RATIO = 0.56f;
    private static final int PHONE_CORNER_RADIUS_DP = 24;
    private static final int PHONE_BACKGROUND_COLOR = 0xFF0E1117;

    private SeekbarStudio() {
    }

    public static void show(Activity activity, Runnable onDismissed) {
        DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        final int previewHeight = Math.round(Math.min(Dim.dp(PREVIEW_MAX_HEIGHT_DP),
                metrics.heightPixels * PREVIEW_MAX_SCREEN_FRACTION));

        PreviewSettingsDialog.Slider[] heightSlider = new PreviewSettingsDialog.Slider[1];
        ShortsPreview preview = new ShortsPreview(activity, () -> {
            heightSlider[0].setValue(ShortsSeekbarSettings.yOffsetPercent);
            ShortsSeekbarPositionPatch.refreshShortsSeekbar();
        });
        FrameLayout phone = new FrameLayout(activity);
        phone.setBackground(CustomDialog.createRoundedBackground(PHONE_CORNER_RADIUS_DP, PHONE_BACKGROUND_COLOR));
        phone.setClipToOutline(true);
        phone.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout previewFrame = new FrameLayout(activity);
        previewFrame.addView(phone, new FrameLayout.LayoutParams(
                Math.round(previewHeight * PHONE_ASPECT_RATIO), ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_HORIZONTAL));

        PreviewSettingsDialog dialog = new PreviewSettingsDialog(activity,
                str("morphe_shorts_seekbar_studio_title"), previewFrame, previewHeight);
        dialog.addSectionTitle(str("morphe_shorts_seekbar_studio_section_position"));
        heightSlider[0] = dialog.addSlider(
                str("morphe_shorts_seekbar_studio_height_title"),
                str("morphe_shorts_seekbar_studio_height_summary"),
                0, ShortsSeekbarSettings.POSITION_MAX, ShortsSeekbarSettings.yOffsetPercent, "%d%%",
                value -> {
                    ShortsSeekbarSettings.yOffsetPercent = value;
                    ShortsSeekbarPositionPatch.refreshShortsSeekbar();
                }, ShortsSeekbarSettings::saveAll);
        PreviewSettingsDialog.Slider marginSlider = dialog.addSlider(
                str("morphe_shorts_seekbar_studio_side_margin_title"),
                str("morphe_shorts_seekbar_studio_side_margin_summary"),
                0, ShortsSeekbarSettings.SIDE_MARGIN_MAX_DP, ShortsSeekbarSettings.sideMarginDp, "%d dp",
                value -> {
                    ShortsSeekbarSettings.sideMarginDp = value;
                    ShortsSeekbarPositionPatch.refreshShortsSeekbar();
                    preview.invalidate();
                }, ShortsSeekbarSettings::saveAll);
        Switch fullScreenSwitch = dialog.addSwitch(
                str("morphe_shorts_seekbar_studio_full_screen_title"),
                str("morphe_shorts_seekbar_studio_full_screen_summary"),
                ShortsSeekbarSettings.fullScreenShorts,
                checked -> {
                    ShortsSeekbarSettings.fullScreenShorts = checked;
                    ShortsSeekbarSettings.saveAll();
                    ShortsSeekbarPositionPatch.refreshShortsSeekbar();
                });
        dialog.addNote(str("morphe_shorts_seekbar_studio_note"));

        dialog.setResetButton(() -> {
            ShortsSeekbarSettings.resetDefaults();
            heightSlider[0].setValue(ShortsSeekbarSettings.yOffsetPercent);
            marginSlider.setValue(ShortsSeekbarSettings.sideMarginDp);
            fullScreenSwitch.setChecked(ShortsSeekbarSettings.fullScreenShorts);
            preview.invalidate();
        });
        dialog.show(() -> {
            ShortsSeekbarSettings.saveAll();
            ShortsSeekbarPositionPatch.refreshShortsSeekbar();
            onDismissed.run();
        });
    }

    /**
     * A Shorts player whose seekbar can be dragged up and down.
     */
    private static final class ShortsPreview extends View {
        private static final int TOP_ROOM = Dim.dp28;
        private static final int BOTTOM_ROOM = Dim.dp(18);
        private static final int SEEKBAR_COLOR = 0xFFFF0033;
        private static final int SEEKBAR_TRACK_COLOR = 0x55FFFFFF;
        private static final int LABEL_COLOR = 0x77000000;
        private static final int LABEL_DRAGGED_COLOR = 0xCCFF0033;
        /**
         * The margins are smaller in the preview, as the screen is.
         */
        private static final float MARGIN_SCALE = 0.45f;
        private static final float START_PROGRESS = 0.56f;
        private static final float PROGRESS_EACH_SECOND = 0.06f;
        private static final float MAX_STEP_SECONDS = 0.05f;

        private final Runnable onPositionChanged;
        private final Paint[] backgrounds = {new Paint(), new Paint(), new Paint()};
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float progress = START_PROGRESS;
        private long lastDraw;
        private boolean dragged;

        ShortsPreview(Context context, Runnable onPositionChanged) {
            super(context);
            this.onPositionChanged = onPositionChanged;
            linePaint.setStrokeCap(Paint.Cap.ROUND);
            guidePaint.setStyle(Paint.Style.STROKE);
            guidePaint.setStrokeWidth(Dim.dp1);
            guidePaint.setColor(0x66FFFFFF);
            guidePaint.setPathEffect(new DashPathEffect(new float[]{Dim.dp4, Dim.dp4}, 0));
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

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    dragged = true;
                    final float bottom = getHeight() - BOTTOM_ROOM;
                    final float position = (bottom - event.getY()) / Math.max(1, bottom - TOP_ROOM);
                    ShortsSeekbarSettings.yOffsetPercent = ShortsSeekbarSettings.clamp(
                            Math.round(position * ShortsSeekbarSettings.POSITION_MAX),
                            0, ShortsSeekbarSettings.POSITION_MAX);
                    getParent().requestDisallowInterceptTouchEvent(true);
                    onPositionChanged.run();
                    invalidate();
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragged = false;
                    ShortsSeekbarSettings.saveAll();
                    getParent().requestDisallowInterceptTouchEvent(false);
                    invalidate();
                }
            }
            return true;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            final long now = SystemClock.uptimeMillis();
            if (!dragged) {
                progress += Math.min(MAX_STEP_SECONDS, (now - lastDraw) / 1000f) * PROGRESS_EACH_SECOND;
                if (progress > 1) progress = 0;
            }
            lastDraw = now;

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

            // The video in the preview plays.
            postInvalidateOnAnimation();
        }

        private void drawSeekbar(Canvas canvas, int width, int height) {
            final float bottom = height - BOTTOM_ROOM;
            final float y = bottom - (bottom - TOP_ROOM)
                    * ShortsSeekbarSettings.yOffsetPercent / ShortsSeekbarSettings.POSITION_MAX;
            if (dragged) {
                canvas.drawLine(0, y, width, y, guidePaint);
            }
            final float margin = Math.max(Dim.dp6, Dim.dp(ShortsSeekbarSettings.sideMarginDp * MARGIN_SCALE));
            final float playedX = margin + (width - 2 * margin) * progress;
            linePaint.setStrokeWidth(Dim.dp(dragged ? 4.2f : 2.8f));
            linePaint.setColor(SEEKBAR_TRACK_COLOR);
            canvas.drawLine(margin, y, width - margin, y, linePaint);
            linePaint.setColor(SEEKBAR_COLOR);
            canvas.drawLine(margin, y, playedX, y, linePaint);
            canvas.drawCircle(playedX, y, Dim.dp(dragged ? 6.8f : 4.6f), linePaint);
        }

        private void drawLabel(Canvas canvas, int width) {
            String label = str("morphe_shorts_seekbar_studio_preview_label",
                    ShortsSeekbarSettings.yOffsetPercent, ShortsSeekbarSettings.currentOffsetDp(getContext()));
            final float halfWidth = textPaint.measureText(label) / 2 + Dim.dp(9);
            final float center = width / 2f;
            paint.setColor(dragged ? LABEL_DRAGGED_COLOR : LABEL_COLOR);
            canvas.drawRoundRect(center - halfWidth, Dim.dp8, center + halfWidth, Dim.dp28, Dim.dp10, Dim.dp10, paint);
            canvas.drawText(label, center, Dim.dp(22), textPaint);
        }
    }
}
