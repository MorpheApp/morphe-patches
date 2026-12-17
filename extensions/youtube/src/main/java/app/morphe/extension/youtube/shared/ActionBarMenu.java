/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import java.util.Objects;

import app.morphe.extension.shared.theme.ThemeUtils;

/**
 * Color of the icons of the action bar, which YouTube changes with the page behind the bar,
 * such as the light icons over the dark header of a playlist page.
 */
@SuppressWarnings("unused")
public final class ActionBarMenu {

    @Nullable
    private static Integer iconColor;

    private static final Event<Integer> onIconColorChange = new Event<>();

    /**
     * Injection point.
     * Called on the main thread before the menu of the action bar is created.
     *
     * @param tinter Null if YouTube leaves the icons in their own color.
     */
    public static void setIconColor(@Nullable Object tinter, int color) {
        Integer newColor = tinter == null ? null : color;
        if (Objects.equals(newColor, iconColor)) {
            return;
        }
        iconColor = newColor;
        onIconColorChange.invoke(getIconColor());
    }

    @ColorInt
    public static int getIconColor() {
        Integer color = iconColor;
        return color == null ? ThemeUtils.getAppForegroundColor() : color;
    }

    /**
     * Drops the color of the action bar of the page that was left, so the icons use the app foreground color
     * again if the toolbar of the new page keeps its menu.
     * <p>
     * Must be called from the main thread.
     */
    public static void resetIconColor() {
        if (iconColor == null) {
            return;
        }
        iconColor = null;
        onIconColorChange.invoke(getIconColor());
    }

    /**
     * Called on the main thread with the new color of the icons.
     */
    public static Event<Integer> getOnIconColorChange() {
        return onIconColorChange;
    }
}
