/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.ui.Dim;

/**
 * Lists the header logos as the logos themselves, as their names do not tell them apart.
 * A logo that follows the account, such as the default one, keeps its name.
 */
@SuppressWarnings({"unused", "deprecation"})
public class HeaderLogoListPreference extends IconListPreference {

    /**
     * A header logo setting value that can show its logo.
     */
    public interface Logo {
        /**
         * @return The logo for the current theme, or null if it depends on the account.
         */
        @Nullable
        Drawable getPreview();
    }

    public HeaderLogoListPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public HeaderLogoListPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public HeaderLogoListPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public HeaderLogoListPreference(Context context) {
        super(context);
    }

    @Override
    protected int getIconWidth() {
        return ViewGroup.LayoutParams.WRAP_CONTENT;
    }

    @Override
    protected int getIconHeight() {
        return Dim.dp28;
    }

    @Override
    protected boolean iconReplacesText() {
        return true;
    }

    @Override
    protected Drawable[] resolveIconDrawables() {
        CharSequence[] values = getEntryValues();
        if (values == null) return new Drawable[0];

        Drawable[] logos = new Drawable[values.length];
        Setting<?> setting = getSetting();
        if (setting == null || !(setting.get() instanceof Enum<?> current)) return logos;
        Object[] constants = current.getDeclaringClass().getEnumConstants();
        if (constants == null) return logos;

        for (int i = 0; i < values.length; i++) {
            for (Object constant : constants) {
                if (constant instanceof Logo logo && ((Enum<?>) constant).name().contentEquals(values[i])) {
                    logos[i] = logo.getPreview();
                    break;
                }
            }
        }
        return logos;
    }
}
