/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.innertube.Menu.MenuIcon;
import app.morphe.extension.shared.innertube.Menu.MenuItem;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;

/**
 * Creates and reads the items that patches add to the native menus.
 *
 * <p>The items have no command, so the app only closes the menu when one is clicked.
 * Each patch sets its own field of the item, to know its item again.
 */
public final class MenuItems {

    private MenuItems() {
    }

    public static MenuNavigationItemRenderer.Builder create(String text) {
        return MenuNavigationItemRenderer.newBuilder()
                .setText(MenuText.newBuilder().addRuns(MenuTextRun.newBuilder().setText(text)));
    }

    public static MenuNavigationItemRenderer.Builder create(String text, int iconType) {
        return create(text).setIcon(MenuIcon.newBuilder().setIconType(iconType));
    }

    /**
     * @return The menu item renderer that the app parses.
     */
    public static byte[] toByteArray(MenuNavigationItemRenderer.Builder item) {
        return MenuItem.newBuilder()
                .setMenuNavigationItemRenderer(item)
                .build()
                .toByteArray();
    }

    /**
     * @param item Menu item renderer of the app.
     * @return The item, or an item without any fields if it is of another type.
     */
    public static MenuNavigationItemRenderer parse(@Nullable Object item) throws InvalidProtocolBufferException {
        return item instanceof MessageLite message
                ? MenuItem.parseFrom(message.toByteArray()).getMenuNavigationItemRenderer()
                : MenuNavigationItemRenderer.getDefaultInstance();
    }

    /**
     * Injection point.
     *
     * @return A copy of the items with the item at the end.
     */
    public static List<?> append(List<?> items, Object item) {
        List<Object> newItems = new ArrayList<>(items);
        newItems.add(item);
        return newItems;
    }
}
