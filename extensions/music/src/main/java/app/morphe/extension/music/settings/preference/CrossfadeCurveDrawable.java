/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;

import androidx.annotation.NonNull;

import app.morphe.extension.music.crossfade.plan.TransitionSettings;
import app.morphe.extension.music.patches.crossfade.Engine;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.TranslucentDrawable;

/**
 * Small graph of a fade curve, with the current song that fades out and the next song that fades in.
 */
final class CrossfadeCurveDrawable extends TranslucentDrawable {
    private static final int STEPS = 32;

    private final TransitionSettings.FadeCurve curve;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outPath = new Path();
    private final Path inPath = new Path();

    CrossfadeCurveDrawable(TransitionSettings.FadeCurve curve) {
        this.curve = curve;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Dim.dp2);
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    static void trace(TransitionSettings fade, int steps, Path outPath, Path inPath,
                      float left, float top, float width, float height) {
        outPath.reset();
        inPath.reset();
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            float x = left + (float) t * width;
            float outY = top + (1.0f - (float) fade.fadeOutLevel(t)) * height;
            float inY = top + (1.0f - (float) fade.fadeInLevel(t)) * height;
            if (i == 0) {
                outPath.moveTo(x, outY);
                inPath.moveTo(x, inY);
            } else {
                outPath.lineTo(x, outY);
                inPath.lineTo(x, inY);
            }
        }
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        TransitionSettings fade = Engine.plainFade();
        fade.curve = curve;
        Rect bounds = getBounds();
        float inset = paint.getStrokeWidth();
        trace(fade, STEPS, outPath, inPath, bounds.left + inset, bounds.top + inset,
                bounds.width() - 2 * inset, bounds.height() - 2 * inset);
        paint.setColor(CrossfadeCurveEditor.OUTGOING_COLOR);
        canvas.drawPath(outPath, paint);
        paint.setColor(CrossfadeCurveEditor.INCOMING_COLOR);
        canvas.drawPath(inPath, paint);
    }
}
