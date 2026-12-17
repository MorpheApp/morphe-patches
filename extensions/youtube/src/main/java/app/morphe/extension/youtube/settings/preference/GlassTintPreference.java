/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6539
 * https://github.com/MorpheApp/morphe-patches/pull/6551
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.settings.preference.ColorListPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.youtube.patches.GlassPlayerControlsPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Picks the tint of the glass of the player controls: a preset color, the custom color, or a drop for the colors
 * of the video.
 */
@SuppressWarnings("unused")
public class GlassTintPreference extends ColorListPreference {

    public GlassTintPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public GlassTintPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public GlassTintPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public GlassTintPreference(Context context) {
        super(context);
    }

    @Override
    protected int getEntryColor(String value) {
        if (GlassPlayerControlsPatch.TINT_CUSTOM.equals(value)) {
            return colorOf(Settings.GLASS_PLAYER_CONTROL_BUTTONS_TINT_CUSTOM_COLOR.get());
        }
        // No tint is the empty dot of a transparent color.
        return colorOf(value);
    }

    @Nullable
    @Override
    protected String getCustomColorKey(String value) {
        return GlassPlayerControlsPatch.TINT_CUSTOM.equals(value)
                ? Settings.GLASS_PLAYER_CONTROL_BUTTONS_TINT_CUSTOM_COLOR.key
                : null;
    }

    @Override
    protected Drawable createEntryDot(String value) {
        return GlassPlayerControlsPatch.TINT_AMBIENT.equals(value)
                ? new DropDrawable(ThemeUtils.getAppForegroundColor())
                : super.createEntryDot(value);
    }

    private static int colorOf(String value) {
        if (!value.startsWith("#")) {
            return Color.TRANSPARENT;
        }
        try {
            return Color.parseColor(value);
        } catch (IllegalArgumentException ex) {
            return Color.TRANSPARENT;
        }
    }

    /**
     * A drop, for the colors of the video.
     */
    private static final class DropDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF circle = new RectF();

        DropDrawable(int color) {
            paint.setColor(color);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            final float width = getBounds().width();
            final float height = getBounds().height();
            final float centerX = getBounds().left + width / 2;
            final float tip = getBounds().top + height * 0.04f;
            final float radius = width * 0.34f;
            final float centerY = getBounds().top + height * 0.96f - radius;
            // The sides of the drop are tangent to its round bottom.
            final double tangent = Math.acos(radius / (centerY - tip));
            final float degrees = (float) Math.toDegrees(tangent);
            circle.set(centerX - radius, centerY - radius, centerX + radius, centerY + radius);
            path.reset();
            path.moveTo(centerX, tip);
            path.lineTo(centerX + radius * (float) Math.sin(tangent), centerY - radius * (float) Math.cos(tangent));
            path.arcTo(circle, degrees - 90, 360 - 2 * degrees);
            path.close();
            canvas.drawPath(path, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
