/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6539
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
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.ColorPickerPreference;
import app.morphe.extension.shared.settings.preference.IconListPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ColorDot;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.GlassPlayerControlsPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Picks the tint of the glass of the player controls, with the dot of the color picker beside each choice:
 * the color of a preset, all hues for the custom color, and a drop for the colors of the video.
 */
@SuppressWarnings({"unused", "deprecation"})
public class GlassTintPreference extends IconListPreference {

    /** The size of the dot, as of the color picker. */
    private static final int DOT_SIZE = Dim.dp(20);
    /** The size of the icon of a choice in the list. */
    private static final int ICON_SIZE = Dim.dp48;
    private static final int[] HUES = {
            0xFFFF4E86, 0xFFFF8A00, 0xFFFFD54F, 0xFF2BA640, 0xFF00D4E6, 0xFF3EA6FF, 0xFFA970FF, 0xFFFF4E86};

    public GlassTintPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        initialize();
    }

    public GlassTintPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize();
    }

    public GlassTintPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    public GlassTintPreference(Context context) {
        super(context);
        initialize();
    }

    private void initialize() {
        // The chosen dot at the end of the row, as the color picker shows its color.
        setWidgetLayoutResource(ColorPickerPreference.LAYOUT_MORPHE_COLOR_DOT_WIDGET);
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        View dot = view.findViewById(ColorPickerPreference.ID_PREFERENCE_COLOR_DOT);
        if (dot == null) {
            return;
        }
        final String value = getValue();
        final boolean enabled = isEnabled();
        if (isColor(value)) {
            ColorDot.applyColorDot(dot, colorOf(value), enabled);
        } else {
            dot.setBackground(createDot(value));
            dot.setAlpha(enabled ? 1 : 0.5f);
            dot.setElevation(0);
        }
    }

    @Override
    protected Drawable[] resolveIconDrawables() {
        CharSequence[] values = getEntryValues();
        if (values == null) {
            return new Drawable[0];
        }
        Drawable[] icons = new Drawable[values.length];
        final int inset = (ICON_SIZE - DOT_SIZE) / 2;
        for (int i = 0; i < values.length; i++) {
            icons[i] = new InsetDrawable(createDot(values[i].toString()), inset);
        }
        return icons;
    }

    @Override
    protected boolean callChangeListener(Object newValue) {
        final boolean change = super.callChangeListener(newValue);
        if (change && GlassPlayerControlsPatch.TINT_CUSTOM.equals(newValue)) {
            // Once the settings screen enabled the custom color, which it does as the choice is saved.
            final String previous = getValue();
            Utils.runOnMainThreadDelayed(() -> openCustomColor(previous), 0);
        }
        return change;
    }

    /**
     * @param previous The tint chosen before, which a cancelled color picker gives back.
     */
    private void openCustomColor(@Nullable String previous) {
        try {
            AbstractPreferenceFragment fragment = AbstractPreferenceFragment.instance.get();
            Preference color = findPreferenceInHierarchy(Settings.GLASS_PLAYER_CONTROL_BUTTONS_TINT_CUSTOM_COLOR.key);
            if (fragment != null && color instanceof ColorPickerPreference picker) {
                if (previous != null) {
                    // The settings screen shows the setting saved again.
                    picker.setOnNextDialogCancelled(() -> Settings.GLASS_PLAYER_CONTROL_BUTTONS_TINT.save(previous));
                }
                AbstractPreferenceFragment.performClick(picker, fragment.getPreferenceScreen());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "openCustomColor failure", ex);
        }
    }

    private static boolean isColor(@Nullable String value) {
        return value != null && value.startsWith("#");
    }

    private static int colorOf(String value) {
        try {
            return Color.parseColor(value);
        } catch (IllegalArgumentException ex) {
            return Color.TRANSPARENT;
        }
    }

    /**
     * @return The dot of a choice, of the size of the dot of the color picker.
     */
    private static Drawable createDot(String value) {
        Drawable dot;
        if (GlassPlayerControlsPatch.TINT_AMBIENT.equals(value)) {
            dot = new DropDrawable(ThemeUtils.getAppForegroundColor());
        } else if (GlassPlayerControlsPatch.TINT_CUSTOM.equals(value)) {
            GradientDrawable hues = new GradientDrawable();
            hues.setShape(GradientDrawable.OVAL);
            hues.setGradientType(GradientDrawable.SWEEP_GRADIENT);
            hues.setColors(HUES);
            dot = hues;
        } else {
            // No tint is the empty dot of a transparent color.
            dot = ColorDot.createColorDotDrawable(isColor(value) ? colorOf(value) : Color.TRANSPARENT);
        }
        if (dot instanceof GradientDrawable gradient) {
            gradient.setSize(DOT_SIZE, DOT_SIZE);
        }
        return dot;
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
        public int getIntrinsicWidth() {
            return DOT_SIZE;
        }

        @Override
        public int getIntrinsicHeight() {
            return DOT_SIZE;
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
