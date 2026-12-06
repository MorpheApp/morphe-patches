/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5574
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.Preference;
import android.preference.PreferenceManager;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.patches.GlassNavigationBarPatch;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStrength;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStyle;
import app.morphe.extension.reddit.patches.HighContrastNavigationButtonsPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

/**
 * Sets the glass navigation bar settings and {@link Settings#HIGH_CONTRAST_NAVIGATION_BUTTONS}
 * to a preset look.
 * <p>
 * The preset is not stored. The summary shows the preset the settings match, or Custom if they
 * match none, so it stays correct however the settings change, such as by an import.
 */
@SuppressWarnings("deprecation")
public final class GlassNavigationBarPresetPreference extends Preference {

    private record PresetValue<T>(Setting<T> setting, T value) {
    }

    private static <T> PresetValue<T> value(Setting<T> setting, T value) {
        return new PresetValue<>(setting, value);
    }

    /**
     * Each preset sets the listed values, and all other preset settings to their defaults.
     * Entry values of the preference are the names.
     */
    private enum Preset {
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

        private final PresetValue<?>[] values;

        Preset(PresetValue<?>... values) {
            this.values = values;
        }

        @SuppressWarnings("unchecked")
        <T> T valueFor(Setting<T> setting) {
            for (PresetValue<?> presetValue : values) {
                if (presetValue.setting == setting) {
                    return (T) presetValue.value;
                }
            }
            return setting.defaultValue;
        }

        void apply() {
            for (Setting<?> setting : PRESET_SETTINGS) {
                save(setting);
            }
            AbstractPreferenceFragment.setRestartNeeded();
        }

        private <T> void save(Setting<T> setting) {
            setting.save(valueFor(setting));
        }

        boolean matches() {
            for (Setting<?> setting : PRESET_SETTINGS) {
                if (!setting.get().equals(valueFor(setting))) {
                    return false;
                }
            }
            return true;
        }

        static Preset current() {
            for (Preset preset : values()) {
                if (preset != CUSTOM && preset.matches()) {
                    return preset;
                }
            }
            return CUSTOM;
        }
    }

    /**
     * The settings the presets set, leaving out those this app version or the included patches
     * have no preference for.
     */
    private static final List<Setting<?>> PRESET_SETTINGS = new ArrayList<>(List.of(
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

    static {
        if (GlassNavigationBarPatch.isLabelBesideIconSupported()) {
            PRESET_SETTINGS.add(Settings.GLASS_NAVIGATION_BAR_LABEL_BESIDE_ICON);
            PRESET_SETTINGS.add(Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION);
        }
        if (GlassNavigationBarPatch.isSearchButtonSupported()) {
            PRESET_SETTINGS.add(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON);
        }
        if (HighContrastNavigationButtonsPatch.isPatchIncluded()) {
            PRESET_SETTINGS.add(Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS);
        }
    }

    private static final String KEY = "morphe_glass_navigation_bar_preset";

    private final CharSequence[] entries = ResourceUtils.getStringArray(KEY + "_entries");
    private final CharSequence[] entryValues = ResourceUtils.getStringArray(KEY + "_entry_values");

    private final SharedPreferences.OnSharedPreferenceChangeListener listener =
            (sharedPreferences, key) -> updateSummary();

    public GlassNavigationBarPresetPreference(Context context) {
        super(context);
        // Not a setting key, but the settings search needs one.
        setKey(KEY);
        setTitle(str(KEY + "_title"));
        setPersistent(false);
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        updateSummary();
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(listener);
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(listener);
    }

    @Override
    protected void onClick() {
        CustomDialogListPreference.createListDialog(
                getContext(),
                getTitle().toString(),
                entries,
                entryValues,
                Preset.current().name(),
                position -> {
                    try {
                        Preset preset = Preset.valueOf(entryValues[position].toString());
                        // Custom only shows that the settings match no preset.
                        if (preset != Preset.CUSTOM && !preset.matches()) {
                            preset.apply();
                        }
                    } catch (Exception ex) {
                        Logger.printException(() -> "onClick failure", ex);
                    }
                }
        ).show();
    }

    private void updateSummary() {
        String current = Preset.current().name();
        for (int i = 0; i < entryValues.length; i++) {
            if (entryValues[i].toString().equals(current)) {
                setSummary(entries[i]);
                return;
            }
        }
    }
}
