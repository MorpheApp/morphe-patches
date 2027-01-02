/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;

/**
 * An item that a patch adds to the end of the player menu while its setting is on.
 *
 * @param isEnabled If the setting of the item is on.
 * @param titleKey String resource name of the item title.
 * @param iconType Icon type of the app.
 * @param marker   Sets the field of the item that only this item has.
 * @param isMarked If the field that only this item has is set.
 * @param onClick  Called on the main thread after a click on the item closed the menu.
 */
record PlayerMenuItem(BooleanSupplier isEnabled, String titleKey, int iconType,
                      Consumer<MenuNavigationItemRenderer.Builder> marker,
                      Predicate<MenuNavigationItemRenderer> isMarked,
                      Runnable onClick) {

    /**
     * @return If the menu item renderer of the app is this item.
     */
    boolean isItem(@Nullable Object item) throws Exception {
        return isMarked.test(MenuItems.parse(item));
    }

    /**
     * @param items The items that the app adds to the end of the player menu.
     * @return The menu item renderer of this item, or null if the menu gets none.
     */
    @Nullable
    byte[] create(List<?> items) {
        try {
            if (!isEnabled.getAsBoolean()) return null;
            for (Object item : items) {
                if (isItem(item)) return null;
            }

            MenuNavigationItemRenderer.Builder item = MenuItems.create(str(titleKey), iconType);
            marker.accept(item);
            return MenuItems.toByteArray(item);
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to create the menu item: " + titleKey, ex);
            return null;
        }
    }

    /**
     * For an icon type that the app has no drawable for.
     *
     * @param item    The menu item renderer of the app, after the app set its icon.
     * @param setIcon Sets the icon. Only called for this item.
     */
    void setIcon(@Nullable Object item, Runnable setIcon) {
        try {
            if (isEnabled.getAsBoolean() && isItem(item)) setIcon.run();
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to set the icon of the menu item: " + titleKey, ex);
        }
    }

    /**
     * @param item The clicked menu item renderer of the app, before the app closes the menu.
     */
    void handleClick(@Nullable Object item) {
        try {
            if (isEnabled.getAsBoolean() && isItem(item)) {
                // After the menu is closed.
                Utils.runOnMainThread(onClick);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to handle the click of the menu item: " + titleKey, ex);
        }
    }
}
