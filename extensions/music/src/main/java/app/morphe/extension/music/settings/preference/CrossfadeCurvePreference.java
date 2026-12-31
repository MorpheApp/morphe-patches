/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1065
 * https://github.com/MorpheApp/morphe-patches/pull/3635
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
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import java.util.Locale;

import app.morphe.extension.music.crossfade.plan.TransitionSettings;
import app.morphe.extension.music.patches.crossfade.Engine;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.preference.SelfUpdatingPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/** fade curve over the fade duration, current song going out and next coming in */
@SuppressWarnings({"unused", "deprecation"})
public final class CrossfadeCurvePreference extends SelfUpdatingPreference {

    private CurveView curveView;

    public CrossfadeCurvePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
    }

    private static boolean isCustom() {
        return Settings.CROSSFADE_CURVE.get() == TransitionSettings.FadeCurve.CUSTOM;
    }

    @Override
    public boolean isSelectable() {
        return isCustom();
    }

    @Override
    protected void onClick() {
        if (isCustom()) CrossfadeCurveEditor.show(getContext());
    }

    @SuppressLint("MissingSuperCall")
    @Override
    protected View onCreateView(ViewGroup parent) {
        LinearLayout layout = new LinearLayout(getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp8);

        curveView = new CurveView(getContext());
        layout.addView(curveView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp(160)));
        return layout;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        if (curveView != null) curveView.invalidate();
    }

    @Override
    protected void updateUI() {
        notifyChanged();
    }

    @SuppressLint("ViewConstructor")
    private static final class CurveView extends View {

        private static final int STEPS = 100;
        private static final int GRID_LINES = 4;

        private final Paint outPaint, inPaint, gridPaint;
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path outPath = new Path();
        private final Path inPath = new Path();
        private final String outgoingLabel = str("morphe_music_crossfade_curve_preview_outgoing");
        private final String incomingLabel = str("morphe_music_crossfade_curve_preview_incoming");
        private final String editHint = str("morphe_music_crossfade_curve_preview_edit_hint");

        CurveView(Context context) {
            super(context);
            outPaint = CrossfadeCurveEditor.stroke(context, 2.5f, CrossfadeCurveEditor.OUTGOING_COLOR, true);
            inPaint = CrossfadeCurveEditor.stroke(context, 2.5f, CrossfadeCurveEditor.INCOMING_COLOR, true);
            // screen foreground so the graph reads in light and dark
            final int foreground = ThemeUtils.getAppForegroundColor();
            gridPaint = CrossfadeCurveEditor.stroke(context, 0.5f, CrossfadeCurveEditor.withAlpha(foreground, 0x33), false);
            textPaint.setTextSize(dp(10f));
            textPaint.setColor(CrossfadeCurveEditor.withAlpha(foreground, 0x99));
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            super.onDraw(canvas);

            float w = getWidth();
            float h = getHeight();
            float padL = dp(36);
            float padR = dp(12);
            float padT = dp(24);
            float padB = dp(24);
            float gW = w - padL - padR;
            float gH = h - padT - padB;

            textPaint.setTextAlign(Paint.Align.RIGHT);
            for (int i = 0; i <= GRID_LINES; i++) {
                float y = padT + (gH * i / GRID_LINES);
                canvas.drawLine(padL, y, w - padR, y, gridPaint);
                int percent = 100 - 100 * i / GRID_LINES;
                canvas.drawText(percent + "%", padL - dp(4), y + dp(3f), textPaint);
            }

            final int durationMs = Settings.CROSSFADE_DURATION.get().milliseconds;
            textPaint.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i <= GRID_LINES; i++) {
                float x = padL + (gW * i / GRID_LINES);
                int ms = Math.round(durationMs * i / (float) GRID_LINES);
                String label = ms >= 1000 && ms % 1000 == 0 ? (ms / 1000) + "s" : ms + "ms";
                canvas.drawText(label, x, h - dp(4), textPaint);
            }

            TransitionSettings fade = Engine.plainFade();
            CrossfadeCurveDrawable.trace(fade, STEPS, outPath, inPath, padL, padT, gW, gH);
            canvas.drawPath(outPath, outPaint);
            canvas.drawPath(inPath, inPaint);

            float legendY = dp(12);
            float textY = legendY + dp(3.5f);
            float x = padL + dp(4);
            textPaint.setTextAlign(Paint.Align.LEFT);
            x = drawLegend(canvas, outPaint, outgoingLabel, x, legendY, textY) + dp(16);
            drawLegend(canvas, inPaint, incomingLabel, x, legendY, textY);

            String curveName = str("morphe_music_crossfade_curve_entry_"
                    + fade.curve.name().toLowerCase(Locale.ROOT));
            if (fade.curve == TransitionSettings.FadeCurve.CUSTOM) curveName += " · " + editHint;
            textPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(curveName, w - padR, textY, textPaint);
        }

        private float drawLegend(Canvas canvas, Paint line, String label, float x, float dotY, float textY) {
            line.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x, dotY, dp(4), line);
            line.setStyle(Paint.Style.STROKE);
            float textX = x + dp(8);
            canvas.drawText(label, textX, textY, textPaint);
            return textX + textPaint.measureText(label);
        }

        private float dp(float dp) {
            return CrossfadeCurveEditor.dp(getContext(), dp);
        }
    }
}
