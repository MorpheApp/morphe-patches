/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6339
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Which player buttons are at the top and which at the bottom, both from left to right.
 * Has every button, also the ones that are turned off, so they keep their place.
 */
public final class PlayerButtonsLayout {

    /**
     * The bottom buttons of the old style are in the layout file of the app, and cannot be moved.
     */
    public static final class LayoutAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS;
        }
    }

    private static final String ROW_SEPARATOR = "|";
    private static final String BUTTON_SEPARATOR = ",";

    /**
     * Layout of the player. The buttons are placed when the player is created,
     * so a change only applies after a restart.
     */
    static final PlayerButtonsLayout CURRENT = load();

    private final List<PlayerButton> top = new ArrayList<>();
    private final List<PlayerButton> bottom = new ArrayList<>();

    private PlayerButtonsLayout() {
    }

    /**
     * @return The saved layout, or the fixed layout of the old style.
     */
    public static PlayerButtonsLayout load() {
        if (!LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS) {
            return parse(Settings.PLAYER_BUTTONS_LAYOUT.get());
        }

        PlayerButtonsLayout layout = parse("");
        // The layout file has the bottom buttons in the opposite order, but the two scale buttons are a pair.
        Collections.reverse(layout.bottom);
        layout.move(PlayerButton.FULLSCREEN_VIDEO_ALIGNMENT, false, PlayerButton.COPY_VIDEO_LINK);
        return layout;
    }

    /**
     * @param saved Value of {@link #serialize()}, or an empty string for the default layout.
     */
    public static PlayerButtonsLayout parse(String saved) {
        PlayerButtonsLayout layout = new PlayerButtonsLayout();

        final int separator = saved.indexOf(ROW_SEPARATOR);
        if (separator >= 0) {
            layout.parseRow(layout.top, saved.substring(0, separator));
            layout.parseRow(layout.bottom, saved.substring(separator + 1));
        }

        // Also the buttons that did not exist yet when the layout was saved.
        for (PlayerButton button : PlayerButton.values()) {
            if (layout.isMissing(button)) {
                layout.addToDefaultPlace(button);
            }
        }
        return layout;
    }

    private void parseRow(List<PlayerButton> row, String names) {
        for (String name : names.split(BUTTON_SEPARATOR)) {
            for (PlayerButton button : PlayerButton.values()) {
                if (button.name().equals(name) && isMissing(button)) {
                    row.add(button);
                }
            }
        }
    }

    private void addToDefaultPlace(PlayerButton button) {
        List<PlayerButton> row = getRow(button.topByDefault);
        int index = 0;
        for (int i = 0; i < row.size(); i++) {
            PlayerButton other = row.get(i);
            if (other.topByDefault == button.topByDefault && other.compareTo(button) < 0) {
                index = i + 1;
            }
        }
        row.add(index, button);
    }

    public String serialize() {
        return joinNames(top) + ROW_SEPARATOR + joinNames(bottom);
    }

    private static String joinNames(List<PlayerButton> row) {
        List<String> names = new ArrayList<>(row.size());
        for (PlayerButton button : row) {
            names.add(button.name());
        }
        return String.join(BUTTON_SEPARATOR, names);
    }

    private boolean isMissing(PlayerButton button) {
        return !top.contains(button) && !bottom.contains(button);
    }

    private List<PlayerButton> getRow(boolean isTop) {
        return isTop ? top : bottom;
    }

    public boolean isTop(PlayerButton button) {
        return top.contains(button);
    }

    /**
     * @return Position of the button in its row, counted from the left.
     */
    int indexOf(PlayerButton button) {
        return getRow(isTop(button)).indexOf(button);
    }

    /**
     * @return Buttons of the row that are turned on, from left to right.
     */
    public List<PlayerButton> getShownButtons(boolean isTop) {
        List<PlayerButton> shown = new ArrayList<>();
        for (PlayerButton button : getRow(isTop)) {
            if (button.setting.isAvailable() && button.setting.get()) {
                shown.add(button);
            }
        }
        return shown;
    }

    /**
     * @param before Button of the row to place the button before, or null for the end of the row.
     */
    public void move(PlayerButton button, boolean toTop, @Nullable PlayerButton before) {
        top.remove(button);
        bottom.remove(button);

        List<PlayerButton> row = getRow(toTop);
        final int index = before == null ? -1 : row.indexOf(before);
        row.add(index < 0 ? row.size() : index, button);
    }
}
