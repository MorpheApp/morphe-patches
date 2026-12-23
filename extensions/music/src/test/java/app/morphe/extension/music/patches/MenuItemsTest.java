/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.shared.innertube.Menu.MenuItem;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;

public class MenuItemsTest {

    @Test
    public void createdItemIsReadBack() throws Exception {
        byte[] bytes = MenuItems.toByteArray(MenuItems.create("Title", 147).setMorpheStartTime(true));

        MenuNavigationItemRenderer item = MenuItems.parse(MenuItem.parseFrom(bytes));

        assertEquals("Title", item.getText().getRuns(0).getText());
        assertEquals(147, item.getIcon().getIconType());
        assertTrue(item.getMorpheStartTime());
        assertFalse(item.getMorphePlaybackSpeed());
        assertFalse("A command would run when the item is clicked", item.hasNavigationEndpoint());
    }

    @Test
    public void appendKeepsOriginalList() {
        List<String> items = List.of("a", "b");

        assertEquals(List.of("a", "b", "c"), MenuItems.append(items, "c"));
        assertEquals(List.of("a", "b"), items);
    }
}
