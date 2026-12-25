/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import android.app.Activity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;

import java.util.function.Function;

import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;

/**
 * A button of the toolbar, shown by a hidden menu item that is added to the menu resource during patching.
 */
public final class ToolbarButton {

    /**
     * Order of the menu items of the toolbar, the same as the order of the buttons of the app.
     */
    private static final int TOOLBAR_MENU_ITEM_ORDER = 2;

    /**
     * Order of a menu item before the buttons of the app.
     */
    public static final int ORDER_FIRST = TOOLBAR_MENU_ITEM_ORDER - 1;

    private ToolbarButton() {
    }

    /**
     * Shows the menu item with a view of its own, as menu items have no long press.
     * Called after the menu of the toolbar is inflated, and after a page added its buttons from
     * the server, which can remove all the buttons of the menu first.
     *
     * @param createButton Creates the view of the button.
     */
    public static void show(Menu menu, int itemId, String label, Function<Activity, View> createButton) {
        show(menu, itemId, TOOLBAR_MENU_ITEM_ORDER, label, createButton);
    }

    /**
     * @param order The order the menu item was added with during patching, such as {@link #ORDER_FIRST}.
     */
    public static void show(Menu menu, int itemId, int order, String label, Function<Activity, View> createButton) {
        MenuItem item = menu.findItem(itemId);
        if (item == null) {
            item = menu.add(Menu.NONE, itemId, order, label);
        }
        // Always keep the action view in the toolbar instead of letting it fall into
        // the overflow menu on pages that clear and rebuild the menu from server buttons.
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);

        if (item.getActionView() == null) {
            Activity activity = Utils.getActivity();
            if (activity == null) return;
            item.setActionView(createButton.apply(activity));
        }
        item.setVisible(true);
    }

    /**
     * @return A button made from the layout of the search button, so it looks the same.
     */
    public static ImageView create(Activity activity, int itemId, String label) {
        ImageView button = (ImageView) LayoutInflater.from(activity)
                .inflate(ResourceUtils.getLayoutIdentifier("search_button"), null);
        button.setId(itemId);
        button.setContentDescription(label);
        return button;
    }
}
