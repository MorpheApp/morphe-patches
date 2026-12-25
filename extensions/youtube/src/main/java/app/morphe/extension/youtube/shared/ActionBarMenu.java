/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.ImageView;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;

/**
 * Color of the icons of the action bar, which YouTube changes with the page behind the bar,
 * such as the light icons over the dark header of a playlist page.
 */
@SuppressWarnings("unused")
public final class ActionBarMenu {

    /**
     * Interface added to the action bar class during patching.
     */
    public interface ActionBarInterface {
        void patch_setIconColor(int color);
    }

    /** The icon color that each action bar set last. Main thread. */
    private static final Map<ActionBarInterface, Integer> actionBarIconColors = new WeakHashMap<>();

    /** The icon color that was set last by any action bar, which is the color of the icons of all of them. */
    private static int sharedIconColor;

    @Nullable
    private static Integer iconColor;

    /** Menus of the action bar, which YouTube may keep after leaving the page that colored them. */
    private static final Map<Menu, Boolean> menus = Collections.synchronizedMap(new WeakHashMap<>());

    /** Toolbar icons added by Morphe, which YouTube tints with its toolbar color but does not reset. */
    private static final Map<ImageView, Boolean> toolbarIcons = Collections.synchronizedMap(new WeakHashMap<>());

    private static final Event<Integer> onIconColorChange = new Event<>();

    static {
        try {
            // The Shorts player colors the action bar icons white. Leaving it can keep the menu
            // of the page that was shown before, so its color is not set again by YouTube.
            ShortsPlayerState.getOnChange().addObserver((Boolean open) -> {
                if (!open) {
                    Utils.runOnMainThread(ActionBarMenu::resetIconColor);
                }
            });
            NavigationBar.addOnNavigationButtonChangedListener(activeButton -> {
                if (activeButton != NavigationBar.NavigationButton.SHORTS) {
                    Utils.runOnMainThread(ActionBarMenu::resetIconColor);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "ActionBarMenu listener setup failure", ex);
        }
    }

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
        final int currentColor = getIconColor();
        if (newColor == null) {
            // YouTube may keep a menu it tinted for the page that was left.
            tintMenus(currentColor);
        }
        tintToolbarIcons(currentColor);
        onIconColorChange.invoke(currentColor);
    }

    /**
     * Injection point.
     * Called on the main thread when an action bar sets the color of its icons.
     */
    public static void onActionBarIconColor(ActionBarInterface actionBar, int color) {
        actionBarIconColors.put(actionBar, color);
        sharedIconColor = color;
    }

    /**
     * Injection point.
     * Called on the main thread before an action bar shows a page. Sets the color of the action bar again if another
     * action bar changed it, such as the one of the Shorts player.
     */
    public static void onActionBarShown(ActionBarInterface actionBar) {
        try {
            Integer color = actionBarIconColors.get(actionBar);
            if (color != null && color != sharedIconColor) {
                Logger.printDebug(() -> "Restoring the icon color of the action bar: " + Integer.toHexString(color));
                actionBar.patch_setIconColor(color);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onActionBarShown failure", ex);
        }
    }

    /**
     * Registers a toolbar icon added by Morphe, which YouTube tints with its toolbar color.
     * <p>
     * Must be called from the main thread.
     */
    public static void addToolbarIcon(@Nullable ImageView imageView) {
        if (imageView == null) {
            return;
        }
        toolbarIcons.put(imageView, Boolean.TRUE);
        tintToolbarIcons(getIconColor());
    }

    /**
     * Injection point.
     * Called on the main thread when the menu of the action bar of a page is created.
     */
    public static void setMenu(@Nullable Menu menu) {
        if (menu != null) {
            menus.put(menu, Boolean.TRUE);
        }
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
        final boolean changed = iconColor != null;
        iconColor = null;
        final int color = getIconColor();
        tintMenus(color);
        tintToolbarIcons(color);
        if (changed) {
            onIconColorChange.invoke(color);
        }
    }

    /**
     * Tints the icons of the menus YouTube created, which it does not recreate when the page changes.
     * Must be called from the main thread.
     */
    private static void tintMenus(@ColorInt int color) {
        try {
            for (Menu menu : menus.keySet()) {
                if (menu == null) {
                    continue;
                }
                for (int i = 0, count = menu.size(); i < count; i++) {
                    MenuItem item = menu.getItem(i);
                    Drawable icon = item.getIcon();
                    if (icon != null) {
                        icon.mutate().setTint(color);
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "tintMenus failure", ex);
        }
    }

    /**
     * Tints the toolbar icons added by Morphe, which YouTube does not tint again when the page changes.
     * Must be called from the main thread.
     */
    private static void tintToolbarIcons(@ColorInt int color) {
        try {
            ColorStateList tint = ColorStateList.valueOf(color);
            for (ImageView imageView : toolbarIcons.keySet()) {
                if (imageView != null) {
                    imageView.setImageTintList(tint);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "tintToolbarIcons failure", ex);
        }
    }

    /**
     * Called on the main thread with the new color of the icons.
     */
    public static Event<Integer> getOnIconColorChange() {
        return onIconColorChange;
    }
}
