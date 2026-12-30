package app.morphe.extension.youtube.patches;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import app.morphe.extension.shared.patches.ButtonsOrder;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FeedFlyoutOrderTest {
    @Test public void mixedActionsCanInterleave() {
        var items = new ArrayList<>(List.of("Open channel", "Share", "Save"));
        var ids = new String[]{"morphe:open_channel", "native:SHARE", "native:SAVE"};
        assertEquals(List.of("native:SHARE", "morphe:open_channel", "native:SAVE"),
                ButtonsOrder.sort(items, ids, List.of(ids[1], ids[0], ids[2])));
        assertEquals(List.of("Share", "Open channel", "Save"), items);
    }
    @Test public void absentAndNewActionsDoNotCorruptOrder() {
        var items = new ArrayList<>(List.of("Share", "New", "Save"));
        var ids = new String[]{"native:SHARE", "native:NEW", "native:SAVE"};
        ButtonsOrder.sort(items, ids, List.of(ids[2], "morphe:open_channel", ids[0]));
        assertEquals(List.of("Save", "New", "Share"), items);
    }
    @Test public void hiddenNativeAndInjectedActionsKeepTheirSavedPositions() {
        var order = List.of("native:SAVE", "morphe:open_channel", "native:SHARE", "native:REPORT");
        var filtered = new ArrayList<>(List.of("Share", "Save"));
        assertEquals(List.of("native:SAVE", "native:SHARE"),
                ButtonsOrder.sort(filtered, new String[]{"native:SHARE", "native:SAVE"}, order));
        assertEquals(List.of("Save", "Share"), filtered);

        var restored = new ArrayList<>(List.of("Open channel", "Share", "Report", "Save"));
        assertEquals(order, ButtonsOrder.sort(restored,
                new String[]{"morphe:open_channel", "native:SHARE", "native:REPORT", "native:SAVE"}, order));
        assertEquals(List.of("Save", "Open channel", "Share", "Report"), restored);
    }

    @Test public void allButOneHiddenDoesNotChangeSavedOrder() {
        var order = List.of("native:REPORT", "native:SHARE");
        var visible = new ArrayList<>(List.of("Share"));
        assertEquals(List.of("native:SHARE"),
                ButtonsOrder.sort(visible, new String[]{"native:SHARE"}, order));
        assertEquals(List.of("native:REPORT", "native:SHARE"), order);
    }

    @Test public void resetPreservesDefault() {
        var items = new ArrayList<>(List.of("Open channel", "Share"));
        var ids = new String[]{"morphe:open_channel", "native:SHARE"};
        ButtonsOrder.sort(items, ids, List.of());
        assertEquals(List.of("Open channel", "Share"), items);
    }

    @Test public void temporaryDownloadTextNeverBecomesAnAction() {
        for (String text : List.of("Loading downloads state…", "Loading downloads state...")) {
            assertTrue(FeedMenuStatus.isLoading("native:text:old", text, ""));
            assertFalse(FeedMenuStatus.isLoading("morphe:custom", text, ""));
        }
        assertTrue(FeedMenuStatus.isLoading("native:text:fr", "Chargement…", "Chargement…"));
        assertTrue(FeedMenuStatus.isLoading("native:OFFLINE_PLACEHOLDER", "Cargando…", ""));
        assertTrue(FeedMenuStatus.isLoading("native:OFFLINE_LOADING", "Chargement", ""));
        assertFalse(FeedMenuStatus.isLoading("native:OFFLINE", "Download", ""));
        assertFalse(FeedMenuStatus.isLoading("native:OFFLINE", "Remove download", ""));
    }

    @Test public void optionalActionsAndDownloadRebindingKeepShareFirst() {
        var optional = List.of("Open channel", "Ghost play", "Mark as watched", "Add to queue");
        var order = new ArrayList<>(List.of("Share"));
        order.addAll(optional);
        order.addAll(List.of("Save", "Download"));
        for (int mask = 0; mask < 16; mask++) {
            var actions = new ArrayList<String>();
            for (int i = 0; i < optional.size(); i++) {
                if ((mask & (1 << i)) != 0) actions.add(optional.get(i));
            }
            for (boolean loading : List.of(true, false)) {
                var rows = new ArrayList<>(actions);
                rows.addAll(List.of("Save", loading ? "Loading downloads state…" : "Download", "Share"));
                var ids = rows.toArray(new String[0]);
                if (loading) ids[ids.length - 2] = null;
                var shown = ButtonsOrder.sort(rows, ids, order);
                assertEquals("Share", rows.get(0));
                assertEquals(!loading, shown.contains("Download"));
                assertFalse(shown.contains("Loading downloads state…"));
                assertEquals(actions.size() + 3, rows.size());
            }
        }
    }
}
