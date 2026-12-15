package app.morphe.extension.music.patches;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.widget.ImageButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;

@SuppressLint("AppCompatCustomView")
@SuppressWarnings("unused")
public final class SoundStudioPlayerButton extends ImageButton {

    public SoundStudioPlayerButton(Context context) {
        super(context);
        init(context);
    }

    public SoundStudioPlayerButton(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public SoundStudioPlayerButton(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        int pad = Math.round(10f * context.getResources().getDisplayMetrics().density);
        setPadding(pad, pad, pad, pad);
        setScaleType(ScaleType.FIT_CENTER);
        setImageDrawable(new AudioLinesDrawable(context));
        setContentDescription("Sound Studio");

        refreshVisibility();

        setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            SoundFxDialog.show(v.getContext());
        });

        setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            SoundFxEngine.Profile p = SoundFxEngine.getProfile();
            p.enabled = !p.enabled;
            SoundFxEngine.applyAndSave(p);
            return true;
        });
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        refreshVisibility();
    }

    public void refreshVisibility() {
        boolean show = Settings.SMART_LOUDNESS.get() && Settings.SHOW_SOUND_STUDIO_PLAYER_BUTTON.get();
        setVisibility(show ? VISIBLE : GONE);
    }

    /**
     * Vector drawable rendering the 5-bar "Audio Lines" waveform icon.
     */
    private static final class AudioLinesDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float strokeWidthPx;

        AudioLinesDrawable(Context context) {
            float density = context.getResources().getDisplayMetrics().density;
            this.strokeWidthPx = 2.4f * density;
            paint.setColor(Color.WHITE);
            paint.setStrokeWidth(strokeWidthPx);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;

            float cx = b.exactCenterX();
            float cy = b.exactCenterY();
            float maxHalfH = (b.height() * 0.36f);
            float barSpacing = strokeWidthPx * 2.1f;

            // 5 vertical audio lines: short, medium, tallest (center), medium, short
            float[] heightRatios = {0.35f, 0.68f, 1.0f, 0.68f, 0.35f};

            for (int i = 0; i < 5; i++) {
                float x = cx + (i - 2) * barSpacing;
                float halfH = Math.max(strokeWidthPx / 2f, maxHalfH * heightRatios[i]);
                canvas.drawLine(x, cy - halfH, x, cy + halfH, paint);
            }
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
