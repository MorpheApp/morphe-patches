/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass;

import java.util.List;

import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;

/**
 * How the glass looks in every place that shows it.
 */
public enum GlassStyle {
    /**
     * No glass, every place keeps the look of the app.
     */
    OFF,
    FROSTED,
    LIQUID;

    /**
     * @return If the patch that adds the setting of the style is included.
     */
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    public static GlassStyle getCurrent() {
        // Without the patch the setting is not shown, so an imported style could not be changed back.
        return isPatchIncluded() ? SharedYouTubeSettings.GLASS_STYLE.get() : FROSTED;
    }

    public static boolean isOff() {
        return getCurrent() == OFF;
    }

    /**
     * @param place The setting that turns on the glass of a place.
     */
    public static boolean isShown(BooleanSetting place) {
        return !isOff() && place.get();
    }

    /**
     * Available if the glass of a place is shown.
     */
    public static Setting.Availability parentGlass(BooleanSetting place) {
        return new PlaceAvailability(place, true);
    }

    /**
     * Available if the glass of a place is not shown.
     */
    public static Setting.Availability parentGlassNot(BooleanSetting place) {
        return new PlaceAvailability(place, false);
    }

    private record PlaceAvailability(BooleanSetting place, boolean shown) implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return isShown(place) == shown;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(SharedYouTubeSettings.GLASS_STYLE, place);
        }
    }

    /**
     * Available unless the style turns off the glass everywhere.
     */
    public static final class GlassStyleAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !isOff();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(SharedYouTubeSettings.GLASS_STYLE);
        }
    }
}
