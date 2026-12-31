/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import app.morphe.extension.music.crossfade.plan.CubicBezier;
import app.morphe.extension.music.crossfade.plan.TransitionSettings;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Editor of the custom fade curve. Two handles that can be dragged bend the fade in of the next song,
 * and the fade out is drawn as its power complement.
 */
final class CrossfadeCurveEditor {

    static final int OUTGOING_COLOR = 0xFFFF6B6B;
    static final int INCOMING_COLOR = 0xFF4ECDC4;

    private CrossfadeCurveEditor() {
    }

    static Paint stroke(float widthDp, int color, boolean round) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Dim.dp(widthDp));
        paint.setColor(color);
        if (round) paint.setStrokeCap(Paint.Cap.ROUND);
        return paint;
    }

    static void show(Context context) {
        CubicBezier defaults = new TransitionSettings().customCurve();
        EditorView editor = new EditorView(context,
                CubicBezier.parse(Settings.CROSSFADE_CUSTOM_CURVE.get(), defaults));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp(260));
        params.setMargins(0, Dim.dp8, 0, Dim.dp8);
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_crossfade_curve_editor_title"))
                .setMessage(str("morphe_music_crossfade_curve_editor_message"))
                .addContent(editor, params)
                .setOkButton(() -> Settings.CROSSFADE_CUSTOM_CURVE.save(editor.curve.toString()))
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset"), () -> editor.setCurve(defaults))
                .keepOpenOnNeutralClick()
                .show();
    }

    @SuppressLint("ViewConstructor")
    private static final class EditorView extends View {

        private static final int STEPS = 96;
        private static final int GRID_LINES = 4;
        private static final int PADDING = Dim.dp16;
        private static final int HANDLE_RADIUS = Dim.dp(9);
        /** The handles are small, so a touch near one of them also drags it. */
        private static final int TOUCH_RADIUS = Dim.dp40;

        private final Paint outPaint, inPaint, gridPaint, armPaint;
        private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path outPath = new Path();
        private final Path inPath = new Path();

        CubicBezier curve;
        /** 1 or 2 for the handle that is dragged, or 0. */
        private int dragging;

        EditorView(Context context, CubicBezier curve) {
            super(context);
            this.curve = curve;
            final int foreground = ThemeUtils.getAppForegroundColor();

            outPaint = stroke(2f, OUTGOING_COLOR, true);
            inPaint = stroke(3f, INCOMING_COLOR, true);
            gridPaint = stroke(0.5f, Utils.withAlpha(foreground, 0x33), false);
            armPaint = stroke(1.5f, Utils.withAlpha(foreground, 0x88), false);
            handlePaint.setStyle(Paint.Style.FILL);
            handlePaint.setColor(INCOMING_COLOR);
        }

        void setCurve(CubicBezier curve) {
            this.curve = curve;
            invalidate();
        }

        private float graphWidth() {
            return getWidth() - 2 * PADDING;
        }

        private float graphHeight() {
            return getHeight() - 2 * PADDING;
        }

        private float x(double t) {
            return PADDING + (float) t * graphWidth();
        }

        private float y(double level) {
            return getHeight() - PADDING - (float) level * graphHeight();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            super.onDraw(canvas);
            for (int i = 0; i <= GRID_LINES; i++) {
                final double at = i / (double) GRID_LINES;
                canvas.drawLine(x(0), y(at), x(1), y(at), gridPaint);
                canvas.drawLine(x(at), y(0), x(at), y(1), gridPaint);
            }

            TransitionSettings fade = new TransitionSettings();
            fade.curve = TransitionSettings.FadeCurve.CUSTOM;
            fade.setCustomCurve(curve);
            CrossfadeCurveDrawable.trace(fade, STEPS, outPath, inPath,
                    PADDING, PADDING, graphWidth(), graphHeight());
            canvas.drawPath(outPath, outPaint);
            canvas.drawPath(inPath, inPaint);

            canvas.drawLine(x(0), y(0), x(curve.x1), y(curve.y1), armPaint);
            canvas.drawLine(x(1), y(1), x(curve.x2), y(curve.y2), armPaint);
            canvas.drawCircle(x(curve.x1), y(curve.y1), HANDLE_RADIUS, handlePaint);
            canvas.drawCircle(x(curve.x2), y(curve.y2), HANDLE_RADIUS, handlePaint);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float ex = event.getX(), ey = event.getY();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    double d1 = Math.hypot(ex - x(curve.x1), ey - y(curve.y1));
                    double d2 = Math.hypot(ex - x(curve.x2), ey - y(curve.y2));
                    if (Math.min(d1, d2) > TOUCH_RADIUS) return false;
                    dragging = d1 <= d2 ? 1 : 2;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (dragging == 0) return false;
                    double t = (ex - PADDING) / graphWidth();
                    double level = (getHeight() - PADDING - ey) / graphHeight();
                    curve = dragging == 1
                            ? new CubicBezier(t, level, curve.x2, curve.y2)
                            : new CubicBezier(curve.x1, curve.y1, t, level);
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = 0;
                    return true;
                }
            }
            return super.onTouchEvent(event);
        }
    }
}
