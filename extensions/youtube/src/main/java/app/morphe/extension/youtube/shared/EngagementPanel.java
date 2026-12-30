package app.morphe.extension.youtube.shared;

import androidx.annotation.Nullable;

import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.Predicate;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class EngagementPanel {

    /**
     * A panel that was opened. Not a record, as each opening of a panel is a different panel,
     * such as the replies of another comment, which have the same id.
     */
    public static final class Panel {
        private final String id;
        /**
         * If the panel was opened in the Shorts player.
         */
        private final boolean inShorts;

        private Panel(String id, boolean inShorts) {
            this.id = id;
            this.inShorts = inShorts;
        }

        public String id() {
            return id;
        }

        private boolean inShorts() {
            return inShorts;
        }
    }

    private static final ConcurrentLinkedDeque<Panel> engagementPanels = new ConcurrentLinkedDeque<>();
    // The closing of certain panels (such as the one for reporting a comment) is not being
    // recorded. Therefore, a queue is needed to track the closed highest hierarchy
    // panels, in order to automatically close the panels lower in the hierarchy.
    private static final List<String> videoDescriptionPanelName = List.of("video-description-ep-identifier");

    /**
     * Panel of the player in the tabletop layout of foldable devices, with the video on the upper half
     * and the controls on the lower half.
     */
    private static final String TABLETOP_PANEL_ID = "tabletop-controls";

    /**
     * Called with true when the tabletop panel opens and false when it closes.
     */
    private static final Event<Boolean> onTabletopChange = new Event<>();

    public static Event<Boolean> getOnTabletopChange() {
        return onTabletopChange;
    }

    public static boolean isTabletopOpen() {
        return contains(TABLETOP_PANEL_ID);
    }

    /**
     * Injection point.
     */
    public static void close(@Nullable String panelId) {
        if (Utils.isNotEmpty(panelId)) {
            if (contains(panelId)) {
                boolean tabletopClosed = false;
                while (!engagementPanels.isEmpty()) {
                    Panel panelToRemove = engagementPanels.pollLast();

                    if (panelToRemove != null) {
                        Logger.printDebug(() -> "EngagementPanel closed: " + panelToRemove.id());
                        if (panelToRemove.id().equals(TABLETOP_PANEL_ID)) {
                            tabletopClosed = true;
                        }
                        if (panelToRemove.id().equals(panelId)) {
                            break;
                        }
                    }
                }
                if (tabletopClosed) {
                    onTabletopChange.invoke(false);
                }
            }
        }
    }

    /**
     * Injection point.
     */
    public static void open(@Nullable String panelId) {
        if (Utils.isNotEmpty(panelId)) {
            // A panel can be opened again while it is open, such as the live chat of a live stream,
            // and is then closed only once.
            remove(panelId);
            engagementPanels.addLast(new Panel(panelId, ShortsPlayerState.isOpen()));
            Logger.printDebug(() -> "EngagementPanel open: " + panelId);
            if (panelId.equals(TABLETOP_PANEL_ID)) {
                onTabletopChange.invoke(true);
            }
        }
    }

    private static boolean contains(String panelId) {
        for (Panel panel : engagementPanels) {
            if (panel.id().equals(panelId)) {
                return true;
            }
        }
        return false;
    }

    private static void remove(String panelId) {
        for (Iterator<Panel> iterator = engagementPanels.iterator(); iterator.hasNext(); ) {
            if (iterator.next().id().equals(panelId)) {
                iterator.remove();
            }
        }
    }

    public static boolean isDescription() {
        return checkIdsInQueue(videoDescriptionPanelName);
    }

    /**
     * @return The id of the panel opened last, or null if no panel is open.
     */
    @Nullable
    public static String getLastOpenedPanelId() {
        Panel panel = getLastOpenedPanel();
        return panel == null ? null : panel.id();
    }

    /**
     * @return The panel opened last, or null if no panel is open.
     */
    @Nullable
    public static Panel getLastOpenedPanel() {
        return engagementPanels.peekLast();
    }

    /**
     * @return The number of open panels that the test is true for.
     */
    public static int count(Predicate<Panel> test) {
        int count = 0;
        for (Panel panel : engagementPanels) {
            if (test.test(panel)) {
                count++;
            }
        }
        return count;
    }

    /**
     * The closing of a panel of the regular player is not always recorded, such as of the live chat
     * of a live stream that is minimized before the Shorts player opens, so the panels of the
     * regular player are not used for the Shorts player.
     *
     * @return The id of the panel opened last in the Shorts player, or null if no panel is open there.
     */
    @Nullable
    public static String getLastOpenedShortsPanelId() {
        for (Iterator<Panel> iterator = engagementPanels.descendingIterator(); iterator.hasNext(); ) {
            Panel panel = iterator.next();
            if (panel.inShorts()) {
                return panel.id();
            }
        }
        return null;
    }

    public static boolean checkIdsInQueue(List<String> ids) {
        if (ids == null) {
            return false;
        }
        for (String id : ids) {
            if (contains(id)) {
                return true;
            }
        }
        return false;
    }
}
