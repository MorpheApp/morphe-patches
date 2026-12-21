/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.shortsseekbar;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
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
        ShortsYPreviewView preview = new ShortsYPreviewView(activity, () -> {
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
     * Portrait Shorts mockup where the default YouTube seekbar can be freely dragged
     * anywhere along the Y-axis (0% bottom edge to 100% top edge).
     */
    private static final class ShortsYPreviewView extends View {
        private final Runnable onYChanged;
        private final DisplayMetrics dm;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint guide = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF pill = new RectF();
        private float fraction = 0.56f;
        private long lastMs = SystemClock.uptimeMillis();
        private boolean draggingY;

        ShortsYPreviewView(Context context, Runnable onYChanged) {
            super(context);
            this.onYChanged = onYChanged;
            this.dm = context.getResources().getDisplayMetrics();
            guide.setStyle(Paint.Style.STROKE);
            guide.setStrokeWidth(Dim.dp(1f));
            guide.setColor(0x66FFFFFF);
            guide.setPathEffect(new DashPathEffect(new float[]{Dim.dp(4), Dim.dp(4)}, 0f));
            text.setColor(0xFFFFFFFF);
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setTextSize(Dim.dp(11));
            text.setTextAlign(Paint.Align.CENTER);
        }

        private float topSafePx() {
            return Dim.dp(28);
        }

        private float bottomSafePx() {
            return Dim.dp(18);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float top = topSafePx();
            float bottom = getHeight() - bottomSafePx();
            float span = Math.max(1f, bottom - top);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    draggingY = true;
                    float y = Math.max(top, Math.min(bottom, event.getY()));
                    int pct = Math.round(((bottom - y) / span) * 100f);
                    ShortsSeekbarSettings.yOffsetPercent = Math.max(0, Math.min(100, pct));
                    getParent().requestDisallowInterceptTouchEvent(true);
                    onYChanged.run();
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    draggingY = false;
                    ShortsSeekbarSettings.saveAll();
                    getParent().requestDisallowInterceptTouchEvent(false);
                    invalidate();
                    return true;
                }
            }
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            long now = SystemClock.uptimeMillis();
            float dt = Math.min(0.05f, Math.max(0f, (now - lastMs) / 1000f));
            lastMs = now;
            if (!draggingY) {
                fraction += dt * 0.06f;
                if (fraction > 1f) fraction = 0.08f;
            }

            // Soft colorful Shorts background gradient with smooth radial bokeh (no hard circles).
            paint.setShader(new LinearGradient(
                    0, 0, w, h,
                    new int[]{0xFF1A2233, 0xFF3E1F2A, 0xFF141821},
                    new float[]{0f, 0.52f, 1f},
                    Shader.TileMode.CLAMP
            ));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(new RadialGradient(
                    w * 0.25f, h * 0.28f, w * 0.6f,
                    0x44FF7A59, 0x00FF7A59, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(new RadialGradient(
                    w * 0.78f, h * 0.62f, w * 0.55f,
                    0x385AA9FF, 0x005AA9FF, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);

            // Subtle Shorts action button silhouettes at the right side.
            float bx = w - Dim.dp(20);
            paint.setColor(0x38FFFFFF);
            for (int i = 0; i < 4; i++) {
                float by = h * (0.48f + i * 0.11f);
                canvas.drawCircle(bx, by, Dim.dp(8.5f), paint);
            }

            // Subtle bottom-left title placeholder bars.
            paint.setColor(0x35FFFFFF);
            canvas.drawRoundRect(Dim.dp(12), h - Dim.dp(52),
                    w * 0.55f, h - Dim.dp(44), Dim.dp(4), Dim.dp(4), paint);
            paint.setColor(0x25FFFFFF);
            canvas.drawRoundRect(Dim.dp(12), h - Dim.dp(38),
                    w * 0.40f, h - Dim.dp(32), Dim.dp(3), Dim.dp(3), paint);

            // Compute seekbar position on full vertical range (0% bottom to 100% top).
            float top = topSafePx();
            float bottom = h - bottomSafePx();
            float pct = ShortsSeekbarSettings.yOffsetPercent / 100f;
            float barY = bottom - (bottom - top) * pct;

            if (draggingY) {
                canvas.drawLine(0, barY, w, barY, guide);
            }

            // Default YouTube seekbar scaled to the phone preview width.
            float side = Math.max(Dim.dp(6), Dim.dp(ShortsSeekbarSettings.sideMarginDp * 0.45f));
            SeekbarRenderer.drawDefaultYouTube(canvas, dm, side, w - side, barY, fraction, draggingY);

            // Height readout pill at top of phone mockup.
            int approxDp = ShortsSeekbarSettings.currentOffsetDp(getContext());
            String label = str("morphe_shorts_seekbar_studio_preview_label",
                    ShortsSeekbarSettings.yOffsetPercent, approxDp);
            float pw = text.measureText(label) + Dim.dp(18);
            float ph = Dim.dp(20);
            pill.set((w - pw) * 0.5f, Dim.dp(8), (w + pw) * 0.5f, Dim.dp(8) + ph);
            paint.setColor(draggingY ? 0xCCFF0033 : 0x77000000);
            canvas.drawRoundRect(pill, ph * 0.5f, ph * 0.5f, paint);
            canvas.drawText(label, pill.centerX(), pill.centerY() + Dim.dp(4), text);

            postInvalidateOnAnimation();
        }
    }
}
