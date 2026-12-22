/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6551
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.ui.ColorDot;

/**
 * A list of colors with the dot of each color beside its name, and the dot of the chosen color at the end of
 * the row, as the color picker shows it. Choosing the custom color opens its color picker.
 */
@SuppressWarnings({"unused", "deprecation"})
public abstract class ColorListPreference extends IconListPreference {

    public ColorListPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        initialize();
    }

    public ColorListPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize();
    }

    public ColorListPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    public ColorListPreference(Context context) {
        super(context);
        initialize();
    }

    private void initialize() {
        setWidgetLayoutResource(ColorPickerPreference.LAYOUT_MORPHE_COLOR_DOT_WIDGET);
    }

    /**
     * The value of the entry for the custom color, by default.
     */
    public static final String CUSTOM_COLOR = "custom";

    /**
     * @return The setting of the custom color of the {@link #CUSTOM_COLOR} entry, if the list has one.
     */
    @Nullable
    protected StringSetting getCustomColorSetting() {
        return null;
    }

    /**
     * @return The color of the entry. The custom color is the color it is set to, and an entry
     *         that is not a hex color is transparent, an empty dot.
     */
    @ColorInt
    protected int getEntryColor(String value) {
        StringSetting customColor = getCustomColorSetting();
        return colorOf(customColor != null && CUSTOM_COLOR.equals(value) ? customColor.get() : value);
    }

    /**
     * @return The key of the setting of the custom color if the entry is the custom color, or null.
     */
    @Nullable
    protected String getCustomColorKey(String value) {
        StringSetting customColor = getCustomColorSetting();
        return customColor != null && CUSTOM_COLOR.equals(value) ? customColor.key : null;
    }

    /**
     * @return The color of a value that is a hex color, or transparent for any other value.
     */
    @ColorInt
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
     * @return The dot of the entry, which is drawn as large as the view it is in.
     */
    protected Drawable createEntryDot(String value) {
        return ColorDot.createColorDotDrawable(getEntryColor(value));
    }

    @Override
    protected Drawable[] resolveIconDrawables() {
        CharSequence[] values = getEntryValues();
        if (values == null) {
            return new Drawable[0];
        }
        Drawable[] dots = new Drawable[values.length];
        for (int i = 0; i < values.length; i++) {
            dots[i] = createEntryDot(values[i].toString());
        }
        return dots;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        View dot = view.findViewById(ColorPickerPreference.ID_PREFERENCE_COLOR_DOT);
        final String value = getValue();
        if (dot != null && value != null) {
            ColorDot.applyDot(dot, createEntryDot(value), isEnabled());
        }
    }

    @Override
    protected boolean callChangeListener(Object newValue) {
        final boolean change = super.callChangeListener(newValue);
        final String customColorKey = change ? getCustomColorKey(newValue.toString()) : null;
        if (customColorKey != null) {
            final String previous = getValue();
            // Once the list dialog is closed.
            Utils.runOnMainThreadDelayed(() -> openCustomColor(customColorKey, previous), 0);
        }
        return change;
    }

    /**
     * @param previous The entry chosen before, which a canceled color picker gives back.
     */
    private void openCustomColor(String customColorKey, @Nullable String previous) {
        try {
            if (!(Setting.getSettingFromPath(customColorKey) instanceof StringSetting colorSetting)) {
                return;
            }
            // The picker is not on the settings screen, so the dot of this row shows the color it saves.
            ColorPickerPreference picker = new ColorPickerPreference(getContext(), colorSetting) {
                @Override
                public void setText(String colorString) {
                    super.setText(colorString);
                    ColorListPreference.this.notifyChanged();
                }
            };
            picker.updateFromSetting();
            Setting<?> setting = Setting.getSettingFromPath(getKey());
            if (previous != null && setting != null) {
                // The settings screen shows the setting saved again.
                picker.setOnNextDialogCancelled(() -> setting.saveFromString(previous));
            }
            picker.showDialog(null);
        } catch (Exception ex) {
            Logger.printException(() -> "openCustomColor failure", ex);
        }
    }
}
