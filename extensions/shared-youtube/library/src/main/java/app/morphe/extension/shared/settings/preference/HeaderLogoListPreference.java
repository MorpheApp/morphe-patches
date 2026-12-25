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

    public HeaderLogoListPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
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

    @Nullable
    @Override
    protected Drawable resolveIconDrawable(String value) {
        Setting<?> setting = getSetting();
        if (setting == null || !(setting.get() instanceof Enum<?> current)) return null;
        Object[] constants = current.getDeclaringClass().getEnumConstants();
        if (constants == null) return null;

        for (Object constant : constants) {
            if (constant instanceof Logo logo && ((Enum<?>) constant).name().equals(value)) {
                return logo.getPreview();
            }
        }
        return null;
    }
}
