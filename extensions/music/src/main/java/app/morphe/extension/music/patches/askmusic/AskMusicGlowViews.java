/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.askmusic;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public final class AskMusicGlowViews {

    private AskMusicGlowViews() {}

    /**
     * Clean, bold single 4-point diamond sparkle icon for toolbar and cards.
     */
    public static final class SparkleDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        public SparkleDrawable() {
            this(Color.WHITE);
        }

        public SparkleDrawable(int color) {
            paint.setColor(color);
            paint.setStyle(Paint.Style.FILL);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w <= 0 || h <= 0) return;

            float cx = b.exactCenterX();
            float cy = b.exactCenterY();
            float r = Math.min(w, h) * 0.45f;
            float inner = r * 0.21f;

            path.reset();
            path.moveTo(cx, cy - r);
            path.quadTo(cx + inner, cy - inner, cx + r, cy);
            path.quadTo(cx + inner, cy + inner, cx, cy + r);
            path.quadTo(cx - inner, cy + inner, cx - r, cy);
            path.quadTo(cx - inner, cy - inner, cx, cy - r);
            path.close();
            canvas.drawPath(path, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public static final class HamburgerDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int sizePx;

        public HamburgerDrawable(Context context) {
            float density = context.getResources().getDisplayMetrics().density;
            this.sizePx = Math.round(22 * density);
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(2.1f * density);
        }

        @Override public int getIntrinsicWidth() { return sizePx; }
        @Override public int getIntrinsicHeight() { return sizePx; }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            float left = b.left + b.width() * 0.14f;
            float right = b.right - b.width() * 0.14f;
            float cy = b.exactCenterY();
            float gap = b.height() * 0.24f;
            canvas.drawLine(left, cy - gap, right, cy - gap, paint);
            canvas.drawLine(left, cy, right, cy, paint);
            canvas.drawLine(left, cy + gap, right, cy + gap, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public static final class GalleryIconDrawable extends Drawable {
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF frame = new RectF();
        private final Path mountain = new Path();
        private final int sizePx;
        private final float radiusPx;

        public GalleryIconDrawable(Context context) {
            float density = context.getResources().getDisplayMetrics().density;
            this.sizePx = Math.round(21 * density);
            this.radiusPx = 4f * density;
            int color = Color.parseColor("#E9D5FF");
            strokePaint.setColor(color);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(1.8f * density);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);

            fillPaint.setColor(color);
            fillPaint.setStyle(Paint.Style.FILL);
        }

        @Override public int getIntrinsicWidth() { return sizePx; }
        @Override public int getIntrinsicHeight() { return sizePx; }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            float pad = b.width() * 0.12f;
            frame.set(b.left + pad, b.top + pad, b.right - pad, b.bottom - pad);
            canvas.drawRoundRect(frame, radiusPx, radiusPx, strokePaint);

            canvas.drawCircle(
                    frame.left + frame.width() * 0.30f,
                    frame.top + frame.height() * 0.32f,
                    frame.width() * 0.09f,
                    fillPaint);

            mountain.reset();
            mountain.moveTo(frame.left + frame.width() * 0.14f, frame.bottom - frame.height() * 0.16f);
            mountain.lineTo(frame.left + frame.width() * 0.44f, frame.top + frame.height() * 0.54f);
            mountain.lineTo(frame.left + frame.width() * 0.62f, frame.top + frame.height() * 0.72f);
            mountain.lineTo(frame.left + frame.width() * 0.76f, frame.top + frame.height() * 0.48f);
            mountain.lineTo(frame.right - frame.width() * 0.12f, frame.bottom - frame.height() * 0.16f);
            mountain.close();
            canvas.drawPath(mountain, fillPaint);
        }

        @Override public void setAlpha(int alpha) {
            strokePaint.setAlpha(alpha);
            fillPaint.setAlpha(alpha);
        }

        @Override public void setColorFilter(@Nullable ColorFilter cf) {
            strokePaint.setColorFilter(cf);
            fillPaint.setColorFilter(cf);
        }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public static final class MicIconDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean active;
        private final int sizePx;

        public MicIconDrawable(Context context, boolean active) {
            this.active = active;
            float density = context.getResources().getDisplayMetrics().density;
            this.sizePx = Math.round(20 * density);
            paint.setColor(active ? Color.parseColor("#EC4899") : Color.parseColor("#C4B5FD"));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(1.8f * density);
        }

        @Override public int getIntrinsicWidth() { return sizePx; }
        @Override public int getIntrinsicHeight() { return sizePx; }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            float cx = b.exactCenterX();
            float cy = b.exactCenterY();
            float w = b.width();
            float h = b.height();

            // Mic capsule
            RectF capsule = new RectF(cx - w * 0.14f, cy - h * 0.35f, cx + w * 0.14f, cy + h * 0.12f);
            canvas.drawRoundRect(capsule, w * 0.14f, w * 0.14f, paint);

            // Cradle arc
            RectF arc = new RectF(cx - w * 0.28f, cy - h * 0.18f, cx + w * 0.28f, cy + h * 0.24f);
            canvas.drawArc(arc, 0, 180, false, paint);

            // Stem and base
            canvas.drawLine(cx, cy + h * 0.24f, cx, cy + h * 0.38f, paint);
            canvas.drawLine(cx - w * 0.18f, cy + h * 0.38f, cx + w * 0.18f, cy + h * 0.38f, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public static final class AuraGlowBackgroundDrawable extends Drawable {
        private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint purplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pinkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix matrix1 = new Matrix();
        private final Matrix matrix2 = new Matrix();
        private final RectF rectF = new RectF();
        private final float cornerRadiusPx;
        private final ValueAnimator animator;

        private RadialGradient purpleShader;
        private RadialGradient pinkShader;
        private int cachedW = -1;
        private int cachedH = -1;
        private float phase = 0f;

        public AuraGlowBackgroundDrawable(Context context, int cornerRadiusDp) {
            float density = context.getResources().getDisplayMetrics().density;
            this.cornerRadiusPx = cornerRadiusDp * density;

            basePaint.setColor(Color.parseColor("#0B0A10"));
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(1.2f * density);
            borderPaint.setColor(Color.parseColor("#44A855F7"));

            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(7000);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setRepeatMode(ValueAnimator.REVERSE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(a -> {
                phase = (float) a.getAnimatedValue();
                invalidateSelf();
            });
            animator.start();
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w <= 0 || h <= 0) return;

            if (w != cachedW || h != cachedH) {
                cachedW = w;
                cachedH = h;
                float r = Math.max(w, h) * 0.65f;
                purpleShader = new RadialGradient(
                        0f, 0f, r,
                        new int[]{Color.parseColor("#555B21B6"), Color.parseColor("#227C3AED"), Color.TRANSPARENT},
                        new float[]{0f, 0.48f, 1f},
                        Shader.TileMode.CLAMP);
                pinkShader = new RadialGradient(
                        0f, 0f, r * 0.9f,
                        new int[]{Color.parseColor("#4CDB2777"), Color.parseColor("#1EF472B6"), Color.TRANSPARENT},
                        new float[]{0f, 0.45f, 1f},
                        Shader.TileMode.CLAMP);
                purplePaint.setShader(purpleShader);
                pinkPaint.setShader(pinkShader);
            }

            rectF.set(b);
            int save = canvas.save();
            Path clip = new Path();
            clip.addRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW);
            canvas.clipPath(clip);

            canvas.drawRect(rectF, basePaint);

            double angle = phase * Math.PI * 2.0;
            float px = (float) (w * (0.28 + 0.30 * Math.sin(angle)));
            float py = (float) (h * (0.18 + 0.16 * Math.cos(angle)));
            matrix1.setTranslate(px, py);
            purpleShader.setLocalMatrix(matrix1);
            canvas.drawRect(rectF, purplePaint);

            float kx = (float) (w * (0.75 - 0.30 * Math.sin(angle)));
            float ky = (float) (h * (0.82 - 0.18 * Math.cos(angle)));
            matrix2.setTranslate(kx, ky);
            pinkShader.setLocalMatrix(matrix2);
            canvas.drawRect(rectF, pinkPaint);

            canvas.restoreToCount(save);
            canvas.drawRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, borderPaint);
        }

        public void stop() {
            animator.cancel();
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public static final class GlowingPillDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix matrix = new Matrix();
        private final RectF rectF = new RectF();
        private final float radiusPx;
        private final float strokePx;
        private final ValueAnimator animator;

        private SweepGradient sweepShader;
        private int cachedW = -1;
        private int cachedH = -1;
        private float angleDeg = 0f;

        public GlowingPillDrawable(Context context, int radiusDp) {
            float density = context.getResources().getDisplayMetrics().density;
            this.radiusPx = radiusDp * density;
            this.strokePx = 1.6f * density;

            fillPaint.setColor(Color.parseColor("#181622"));
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(strokePx);

            animator = ValueAnimator.ofFloat(0f, 360f);
            animator.setDuration(4200);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(a -> {
                angleDeg = (float) a.getAnimatedValue();
                invalidateSelf();
            });
            animator.start();
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w <= 0 || h <= 0) return;

            float cx = w / 2f;
            float cy = h / 2f;
            if (w != cachedW || h != cachedH) {
                cachedW = w;
                cachedH = h;
                sweepShader = new SweepGradient(
                        cx, cy,
                        new int[]{
                                Color.parseColor("#9333EA"),
                                Color.parseColor("#EC4899"),
                                Color.parseColor("#C084FC"),
                                Color.parseColor("#DB2777"),
                                Color.parseColor("#9333EA")
                        },
                        null);
                borderPaint.setShader(sweepShader);
            }

            matrix.setRotate(angleDeg, cx, cy);
            sweepShader.setLocalMatrix(matrix);

            float inset = strokePx / 2f;
            rectF.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            canvas.drawRoundRect(rectF, radiusPx, radiusPx, fillPaint);
            canvas.drawRoundRect(rectF, radiusPx, radiusPx, borderPaint);
        }

        public void stop() {
            animator.cancel();
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * ThinkingView alias used by the dialog for the spinning animated star.
     */
    public static final class ThinkingView extends View {
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mainStarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path starPath = new Path();
        private ValueAnimator animator;
        private float progress = 0f;

        public ThinkingView(Context context) {
            super(context);
            mainStarPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (animator == null) {
                animator = ValueAnimator.ofFloat(0f, 1f);
                animator.setDuration(2400);
                animator.setRepeatCount(ValueAnimator.INFINITE);
                animator.setInterpolator(new LinearInterpolator());
                animator.addUpdateListener(a -> {
                    progress = (float) a.getAnimatedValue();
                    invalidate();
                });
                animator.start();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float cx = w / 2f;
            float cy = h / 2f;
            float baseR = Math.min(w, h) * 0.45f;
            double rad = progress * Math.PI * 2.0;

            float glowRadius = baseR * (0.95f + 0.15f * (float) Math.sin(rad * 2.0));
            glowPaint.setShader(new RadialGradient(
                    cx, cy, glowRadius,
                    new int[]{Color.parseColor("#88EC4899"), Color.parseColor("#559333EA"), Color.TRANSPARENT},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, glowRadius, glowPaint);

            float mainR = baseR * (0.50f + 0.08f * (float) Math.sin(rad * 2.0));
            mainStarPaint.setShader(new LinearGradient(
                    cx - mainR, cy - mainR, cx + mainR, cy + mainR,
                    Color.parseColor("#C084FC"), Color.parseColor("#F472B6"),
                    Shader.TileMode.CLAMP));

            canvas.save();
            canvas.rotate(progress * 360f, cx, cy);
            float inner = mainR * 0.22f;
            starPath.reset();
            starPath.moveTo(cx, cy - mainR);
            starPath.quadTo(cx + inner, cy - inner, cx + mainR, cy);
            starPath.quadTo(cx + inner, cy + inner, cx, cy + mainR);
            starPath.quadTo(cx - inner, cy + inner, cx - mainR, cy);
            starPath.quadTo(cx - inner, cy - inner, cx, cy - mainR);
            starPath.close();
            canvas.drawPath(starPath, mainStarPaint);
            canvas.restore();
        }
    }

    public static final class MorphingGlowTitleView extends TextView {
        private final Matrix matrix = new Matrix();
        private LinearGradient shimmerShader;
        private ValueAnimator animator;
        private float shift = 0f;

        public MorphingGlowTitleView(Context context) {
            this(context, "It's Morphing Time!");
        }

        public MorphingGlowTitleView(Context context, String text) {
            super(context);
            setText(text);
            setTextSize(26);
            setTypeface(Typeface.SERIF, Typeface.BOLD);
            setGravity(Gravity.CENTER);
            setTextColor(Color.WHITE);
            float density = context.getResources().getDisplayMetrics().density;
            setShadowLayer(16f * density, 0f, 0f, Color.parseColor("#88EC4899"));
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0) {
                shimmerShader = new LinearGradient(
                        0f, 0f, w * 1.6f, 0f,
                        new int[]{
                                Color.parseColor("#F5D0FE"),
                                Color.parseColor("#C084FC"),
                                Color.parseColor("#F472B6"),
                                Color.parseColor("#FFFFFF"),
                                Color.parseColor("#C084FC")
                        },
                        null,
                        Shader.TileMode.MIRROR);
                getPaint().setShader(shimmerShader);
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (animator == null) {
                animator = ValueAnimator.ofFloat(0f, 1f);
                animator.setDuration(3600);
                animator.setRepeatCount(ValueAnimator.INFINITE);
                animator.setInterpolator(new LinearInterpolator());
                animator.addUpdateListener(a -> {
                    shift = (float) a.getAnimatedValue();
                    if (shimmerShader != null && getWidth() > 0) {
                        matrix.setTranslate(shift * getWidth() * 1.6f, 0f);
                        shimmerShader.setLocalMatrix(matrix);
                    }
                    invalidate();
                });
                animator.start();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }
    }
}
