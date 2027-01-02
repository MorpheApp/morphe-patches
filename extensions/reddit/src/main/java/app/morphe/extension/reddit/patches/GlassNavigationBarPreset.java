/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5574
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStrength;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStyle;
import app.morphe.extension.reddit.patches.TabStylePatch.TabStyle;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;

/**
 * Each preset sets the listed values, and all other preset settings to their defaults.
 */
public enum GlassNavigationBarPreset {
    CUSTOM,
    REDDIT,
    IOS(
            value(Settings.GLASS_NAVIGATION_BAR, true),
            value(Settings.GLASS_NAVIGATION_BAR_STYLE, GlassStyle.FROSTED),
            value(Settings.GLASS_NAVIGATION_BAR_OPACITY, 60),
            value(Settings.GLASS_NAVIGATION_BAR_WIDTH, 90),
            value(Settings.GLASS_NAVIGATION_BAR_POSITION, 16),
            value(Settings.GLASS_NAVIGATION_BAR_SHINE, 70),
            value(Settings.GLASS_NAVIGATION_BAR_READABILITY, 40),
            value(Settings.GLASS_NAVIGATION_BAR_GRAIN, 10),
            value(Settings.GLASS_NAVIGATION_BAR_REFRACTION, 60),
            value(Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION, true)
    ),
    MATERIAL(
            value(Settings.GLASS_NAVIGATION_BAR, true),
            value(Settings.GLASS_NAVIGATION_BAR_OPACITY, 100),
            value(Settings.GLASS_NAVIGATION_BAR_STRENGTH, GlassStrength.SOLID),
            value(Settings.GLASS_NAVIGATION_BAR_HEIGHT, 115),
            value(Settings.GLASS_NAVIGATION_BAR_WIDTH, 90),
            value(Settings.GLASS_NAVIGATION_BAR_POSITION, 16),
            value(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON, true),
            value(Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS, true)
    ),
    ONE_UI(
            value(Settings.GLASS_NAVIGATION_BAR, true),
            value(Settings.GLASS_NAVIGATION_BAR_STYLE, GlassStyle.FROSTED),
            value(Settings.GLASS_NAVIGATION_BAR_OPACITY, 85),
            value(Settings.GLASS_NAVIGATION_BAR_STRENGTH, GlassStrength.BALANCED),
            value(Settings.GLASS_NAVIGATION_BAR_BLUR, 80),
            value(Settings.GLASS_NAVIGATION_BAR_WIDTH, 90),
            value(Settings.GLASS_NAVIGATION_BAR_POSITION, 12),
            value(Settings.GLASS_NAVIGATION_BAR_SHINE, 60),
            value(Settings.GLASS_NAVIGATION_BAR_READABILITY, 30),
            value(Settings.GLASS_NAVIGATION_BAR_REFRACTION, 10),
            value(Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION, true)
    ),
    COLOR_OS(
            value(Settings.GLASS_NAVIGATION_BAR, true),
            value(Settings.GLASS_NAVIGATION_BAR_STYLE, GlassStyle.FROSTED),
            value(Settings.GLASS_NAVIGATION_BAR_OPACITY, 75),
            value(Settings.GLASS_NAVIGATION_BAR_STRENGTH, GlassStrength.BALANCED),
            value(Settings.GLASS_NAVIGATION_BAR_BLUR, 70),
            value(Settings.GLASS_NAVIGATION_BAR_HEIGHT, 90),
            value(Settings.GLASS_NAVIGATION_BAR_WIDTH, 85),
            value(Settings.GLASS_NAVIGATION_BAR_POSITION, 12),
            value(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON, true),
            value(Settings.GLASS_NAVIGATION_BAR_SHINE, 40),
            value(Settings.GLASS_NAVIGATION_BAR_READABILITY, 30),
            value(Settings.GLASS_NAVIGATION_BAR_REFRACTION, 30),
            value(Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION, true)
    ),
    HARMONY_OS(
            value(Settings.GLASS_NAVIGATION_BAR, true),
            value(Settings.GLASS_NAVIGATION_BAR_STYLE, GlassStyle.FROSTED),
            value(Settings.GLASS_NAVIGATION_BAR_OPACITY, 40),
            value(Settings.GLASS_NAVIGATION_BAR_BLUR, 80),
            value(Settings.GLASS_NAVIGATION_BAR_WIDTH, 90),
            value(Settings.GLASS_NAVIGATION_BAR_POSITION, 16),
            value(Settings.GLASS_NAVIGATION_BAR_SHINE, 90),
            value(Settings.GLASS_NAVIGATION_BAR_READABILITY, 30),
            value(Settings.GLASS_NAVIGATION_BAR_REFRACTION, 80),
            value(Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION, true)
    );

    private record PresetValue<T>(Setting<T> setting, T value) {
    }

    /**
     * The settings the presets set, leaving out those this app version or the included patches
     * have no preference for.
     */
    public static final List<Setting<?>> SETTINGS;

    static {
        List<Setting<?>> settings = new ArrayList<>(List.of(
                Settings.GLASS_NAVIGATION_BAR,
                Settings.GLASS_NAVIGATION_BAR_COLOR,
                Settings.GLASS_NAVIGATION_BAR_STYLE,
                Settings.GLASS_NAVIGATION_BAR_OPACITY,
                Settings.GLASS_NAVIGATION_BAR_STRENGTH,
                Settings.GLASS_NAVIGATION_BAR_BLUR,
                Settings.GLASS_NAVIGATION_BAR_SHINE,
                Settings.GLASS_NAVIGATION_BAR_READABILITY,
                Settings.GLASS_NAVIGATION_BAR_GRAIN,
                Settings.GLASS_NAVIGATION_BAR_REFRACTION,
                Settings.GLASS_NAVIGATION_BAR_ROUND_ENDS,
                Settings.GLASS_NAVIGATION_BAR_HEIGHT,
                Settings.GLASS_NAVIGATION_BAR_WIDTH,
                Settings.GLASS_NAVIGATION_BAR_POSITION,
                Settings.GLASS_NAVIGATION_BAR_SHOW_LABELS,
                Settings.GLASS_NAVIGATION_BAR_LABELS_SELECTED_ONLY
        ));
        if (GlassNavigationBarPatch.isLabelBesideIconSupported()) {
            settings.add(Settings.GLASS_NAVIGATION_BAR_LABEL_BESIDE_ICON);
            settings.add(Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION);
        }
        if (GlassNavigationBarPatch.isSearchButtonSupported()) {
            settings.add(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON);
        }
        if (HighContrastNavigationButtonsPatch.isPatchIncluded()) {
            settings.add(Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS);
        }
        SETTINGS = Collections.unmodifiableList(settings);
    }

    private final PresetValue<?>[] values;

    GlassNavigationBarPreset(PresetValue<?>... values) {
        this.values = values;
    }

    private static <T> PresetValue<T> value(Setting<T> setting, T value) {
        return new PresetValue<>(setting, value);
    }

    @SuppressWarnings("unchecked")
    public <T> T valueFor(Setting<T> setting) {
        for (PresetValue<?> presetValue : values) {
            if (presetValue.setting == setting) {
                return (T) presetValue.value;
            }
        }
        return setting.defaultValue;
    }

    public void apply() {
        for (Setting<?> setting : SETTINGS) {
            save(setting);
        }
        if (GlassNavigationBarPatch.isSearchButtonSupported()
                && valueFor(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON)
                && Settings.TAB_STYLE.get() == TabStyle.REDDIT) {
            Settings.TAB_STYLE.save(TabStyle.GLASS);
        }
        AbstractPreferenceFragment.setRestartNeeded();
    }

    private <T> void save(Setting<T> setting) {
        setting.save(valueFor(setting));
    }

    public boolean matches() {
        for (Setting<?> setting : SETTINGS) {
            if (!setting.get().equals(valueFor(setting))) {
                return false;
            }
        }
        return true;
    }

    /**
     * @param values              Reads the current value of each setting.
     * @param compareSearchButton False to ignore {@link Settings#GLASS_NAVIGATION_BAR_SEARCH_BUTTON}.
     * @return The first preset matching {@code values}, or {@link #CUSTOM} if none matches.
     */
    public static GlassNavigationBarPreset find(Function<Setting<?>, Object> values,
                                                boolean compareSearchButton) {
        for (GlassNavigationBarPreset preset : values()) {
            if (preset == CUSTOM) {
                continue;
            }
            if (preset.matches(values, compareSearchButton)) {
                return preset;
            }
        }
        return CUSTOM;
    }

    private boolean matches(Function<Setting<?>, Object> values, boolean compareSearchButton) {
        for (Setting<?> setting : SETTINGS) {
            if (!compareSearchButton && setting == Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON) {
                continue;
            }
            if (!Objects.equals(values.apply(setting), valueFor(setting))) {
                return false;
            }
        }
        return true;
    }

    public static GlassNavigationBarPreset current() {
        return find(Setting::get, true);
    }
}
