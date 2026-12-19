/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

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

import static app.morphe.extension.shared.StringRef.str;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ui.Dim;

/**
 * Sound Studio button in the top bar of the player, inflated from the layout of the patch.
 * A long press turns the effects on or off.
 */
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
        setPadding(Dim.dp10, Dim.dp10, Dim.dp10, Dim.dp10);
        setScaleType(ScaleType.FIT_CENTER);
        setImageDrawable(new AudioLinesDrawable());
        setContentDescription(str("morphe_music_sound_studio_title"));
        setVisibility(isButtonEnabled() ? VISIBLE : GONE);

        setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            SoundFxDialog.show(v.getContext());
        });

        setOnLongClickListener(v -> {
            try {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                SoundFxProfile profile = SoundFxEngine.getProfile();
                profile.enabled = !profile.enabled;
                SoundFxEngine.applyAndSave(profile);
            } catch (Exception ex) {
                Logger.printException(() -> "onLongClick failure", ex);
            }
            return true;
        });
    }

    private static boolean isButtonEnabled() {
        return SoundFxEngine.isAvailable() && Settings.SHOW_SOUND_STUDIO_PLAYER_BUTTON.get();
    }

    /**
     * Icon of five vertical audio lines.
     */
    private static final class AudioLinesDrawable extends Drawable {
        /** Heights of the lines, relative to the tallest. */
        private static final float[] HEIGHT_RATIOS = {0.35f, 0.68f, 1.0f, 0.68f, 0.35f};

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float strokeWidthPx = Dim.dp1 * 2.4f;

        AudioLinesDrawable() {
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

            for (int i = 0; i < HEIGHT_RATIOS.length; i++) {
                float x = cx + (i - 2) * barSpacing;
                float halfH = Math.max(strokeWidthPx / 2f, maxHalfH * HEIGHT_RATIOS[i]);
                canvas.drawLine(x, cy - halfH, x, cy + halfH, paint);
            }
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
