/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import static org.junit.Assert.assertEquals;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.settings.StringSetting;

public class ButtonsOrderTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void orderedButtonsSwapPlacesAndOthersStay() {
        List<String> items = new ArrayList<>(List.of("Like", "Patch button", "Share", "Save"));
        List<String> ids = ButtonsOrder.sort(items, new String[]{"like", null, "share", "save"},
                List.of("save", "missing", "like"));
        assertEquals(List.of("Save", "Patch button", "Share", "Like"), items);
        assertEquals(List.of("save", "share", "like"), ids);
    }

    @Test
    public void orderOfTheSetting() {
        StringSetting order = new StringSetting("test_buttons_order", "");
        assertEquals(List.of(), ButtonsOrder.parseOrder(order));
        order.save("share,like");
        assertEquals(Arrays.asList("share", "like"), ButtonsOrder.parseOrder(order));
    }

    @Test
    public void seenButtonsAreSavedInOrder() {
        StringSetting seen = new StringSetting("test_buttons_seen", "");
        Map<String, String> buttons = ButtonsOrder.loadDiscovered(seen);
        ButtonsOrder.discover(seen, buttons, "share", "Share");
        ButtonsOrder.discover(seen, buttons, "like", null);
        ButtonsOrder.discover(seen, buttons, "share", "Teilen");

        Map<String, String> loaded = ButtonsOrder.loadDiscovered(seen);
        assertEquals(List.of("share", "like"), new ArrayList<>(loaded.keySet()));
        assertEquals(Map.of("share", "Teilen", "like", "like"), loaded);
    }

    @Test
    public void brokenSettingHasNoButtons() {
        StringSetting seen = new StringSetting("test_buttons_broken", "");
        seen.save("[{");
        assertEquals(Map.of(), ButtonsOrder.loadDiscovered(seen));
    }
}
