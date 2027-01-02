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
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SelfUpdatingPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Preview of the fade curve over the fade duration, with the current song that fades out
 * and the next song that fades in.
 */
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
        curveView.setContentDescription(str("morphe_music_crossfade_curve_title"));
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
            outPaint = CrossfadeCurveEditor.stroke(2.5f, CrossfadeCurveEditor.OUTGOING_COLOR, true);
            inPaint = CrossfadeCurveEditor.stroke(2.5f, CrossfadeCurveEditor.INCOMING_COLOR, true);
            final int foreground = ThemeUtils.getAppForegroundColor();
            gridPaint = CrossfadeCurveEditor.stroke(0.5f, Utils.withAlpha(foreground, 0x33), false);
            textPaint.setTextSize(Dim.dp10);
            textPaint.setColor(Utils.withAlpha(foreground, 0x99));
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            super.onDraw(canvas);

            float w = getWidth();
            float h = getHeight();
            float padL = Dim.dp36;
            float padR = Dim.dp12;
            float padT = Dim.dp24;
            float padB = Dim.dp24;
            float gW = w - padL - padR;
            float gH = h - padT - padB;

            textPaint.setTextAlign(Paint.Align.RIGHT);
            for (int i = 0; i <= GRID_LINES; i++) {
                float y = padT + (gH * i / GRID_LINES);
                canvas.drawLine(padL, y, w - padR, y, gridPaint);
                int percent = 100 - 100 * i / GRID_LINES;
                canvas.drawText(percent + "%", padL - Dim.dp4, y + Dim.dp(3f), textPaint);
            }

            final int durationMs = Settings.CROSSFADE_DURATION.get().milliseconds;
            textPaint.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i <= GRID_LINES; i++) {
                float x = padL + (gW * i / GRID_LINES);
                int ms = Math.round(durationMs * i / (float) GRID_LINES);
                String label = ms >= 1000 && ms % 1000 == 0 ? (ms / 1000) + "s" : ms + "ms";
                canvas.drawText(label, x, h - Dim.dp4, textPaint);
            }

            TransitionSettings fade = Engine.plainFade();
            CrossfadeCurveDrawable.trace(fade, STEPS, outPath, inPath, padL, padT, gW, gH);
            canvas.drawPath(outPath, outPaint);
            canvas.drawPath(inPath, inPaint);

            float legendY = Dim.dp12;
            float textY = legendY + Dim.dp(3.5f);
            float x = padL + Dim.dp4;
            textPaint.setTextAlign(Paint.Align.LEFT);
            x = drawLegend(canvas, outPaint, outgoingLabel, x, legendY, textY) + Dim.dp16;
            drawLegend(canvas, inPaint, incomingLabel, x, legendY, textY);

            String curveName = str("morphe_music_crossfade_curve_entry_"
                    + fade.curve.name().toLowerCase(Locale.ROOT));
            if (fade.curve == TransitionSettings.FadeCurve.CUSTOM) curveName += " • " + editHint;
            textPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(curveName, w - padR, textY, textPaint);
        }

        private float drawLegend(Canvas canvas, Paint line, String label, float x, float dotY, float textY) {
            line.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x, dotY, Dim.dp4, line);
            line.setStyle(Paint.Style.STROKE);
            float textX = x + Dim.dp8;
            canvas.drawText(label, textX, textY, textPaint);
            return textX + textPaint.measureText(label);
        }
    }
}
