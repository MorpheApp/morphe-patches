/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5574
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import app.morphe.extension.reddit.patches.GlassNavigationBarPreset;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.SelfUpdatingPreference;

/**
 * Sets the glass navigation bar settings and {@link Settings#HIGH_CONTRAST_NAVIGATION_BUTTONS}
 * to a preset look.
 * <p>
 * Only My preset's values are stored. The summary shows the preset the settings match, or Custom
 * if they match none, so it stays correct however the settings change, such as by an import.
 */
@SuppressWarnings("deprecation")
public final class GlassNavigationBarPresetPreference extends SelfUpdatingPreference {

    private static final String KEY = "morphe_glass_navigation_bar_preset";
    private static final String MY_PRESET_VALUE = "MY";

    private final CharSequence[] entries = ResourceUtils.getStringArray(KEY + "_entries");
    private final CharSequence[] entryValues = ResourceUtils.getStringArray(KEY + "_entry_values");

    public GlassNavigationBarPresetPreference(Context context) {
        super(context);
        // Not a setting key, but the settings search needs one.
        setKey(KEY);
        setTitle(str(KEY + "_title"));
        setPersistent(false);
    }

    @Override
    protected void onClick() {
        JSONObject saved = savedPreset();
        boolean matchesMy = matchesSaved(saved);
        CharSequence[] dialogEntries;
        CharSequence[] dialogValues;
        if (saved != null) {
            int insertIndex = customInsertIndex();
            dialogEntries = insertAt(entries, insertIndex, str(KEY + "_entry_my_preset"));
            dialogValues = insertAt(entryValues, insertIndex, MY_PRESET_VALUE);
        } else {
            dialogEntries = entries;
            dialogValues = entryValues;
        }

        CustomDialogListPreference.createListDialog(
                getContext(),
                getTitle().toString(),
                dialogEntries,
                dialogValues,
                currentValue(saved),
                position -> {
                    try {
                        String value = dialogValues[position].toString();
                        if (MY_PRESET_VALUE.equals(value)) {
                            if (saved != null && !matchesMy) {
                                applySaved(saved);
                            }
                            return;
                        }
                        GlassNavigationBarPreset preset = GlassNavigationBarPreset.valueOf(value);
                        // Custom only shows that the settings match no preset.
                        if (preset != GlassNavigationBarPreset.CUSTOM && !preset.matches()) {
                            preset.apply();
                        }
                    } catch (Exception ex) {
                        Logger.printException(() -> "onClick failure", ex);
                    }
                },
                str(KEY + (matchesMy ? "_remove" : "_save")),
                () -> {
                    if (matchesMy) {
                        Settings.GLASS_NAVIGATION_BAR_MY_PRESET.resetToDefault();
                        Utils.showToastShort(str(KEY + "_removed"));
                    } else {
                        saveCurrentPreset();
                    }
                    updateUI();
                }
        ).show();
    }

    @Override
    protected void updateUI() {
        String current = currentValue(savedPreset());
        if (MY_PRESET_VALUE.equals(current)) {
            setSummary(str(KEY + "_entry_my_preset"));
            return;
        }
        for (int i = 0; i < entryValues.length; i++) {
            if (entryValues[i].toString().equals(current)) {
                setSummary(entries[i]);
                return;
            }
        }
    }

    private int customInsertIndex() {
        for (int i = 0; i < entryValues.length; i++) {
            if (GlassNavigationBarPreset.CUSTOM.name().equals(entryValues[i].toString())) {
                return i + 1;
            }
        }
        return entryValues.length;
    }

    private static CharSequence[] insertAt(CharSequence[] source, int index, CharSequence value) {
        CharSequence[] result = new CharSequence[source.length + 1];
        System.arraycopy(source, 0, result, 0, index);
        result[index] = value;
        System.arraycopy(source, index, result, index + 1, source.length - index);
        return result;
    }

    @Nullable
    private static JSONObject savedPreset() {
        String raw = Settings.GLASS_NAVIGATION_BAR_MY_PRESET.get();
        if (raw.isEmpty()) {
            return null;
        }
        try {
            return new JSONObject(raw);
        } catch (JSONException ex) {
            Logger.printException(() -> "Invalid saved preset", ex);
            return null;
        }
    }

    private static void saveCurrentPreset() {
        try {
            JSONObject json = new JSONObject();
            for (Setting<?> setting : GlassNavigationBarPreset.SETTINGS) {
                json.put(setting.key, String.valueOf(setting.get()));
            }
            Settings.GLASS_NAVIGATION_BAR_MY_PRESET.save(json.toString());
            Utils.showToastShort(str(KEY + "_saved"));
        } catch (JSONException ex) {
            Logger.printException(() -> "Failed to save preset", ex);
        }
    }

    private static void applySaved(JSONObject saved) {
        for (Setting<?> setting : GlassNavigationBarPreset.SETTINGS) {
            if (saved.has(setting.key)) {
                try {
                    setting.saveFromString(saved.getString(setting.key));
                } catch (JSONException | RuntimeException ex) {
                    Logger.printException(() -> "Invalid saved value for " + setting.key, ex);
                    saveDefault(setting);
                }
            } else {
                saveDefault(setting);
            }
        }
        AbstractPreferenceFragment.setRestartNeeded();
    }

    private static <T> void saveDefault(Setting<T> setting) {
        setting.save(setting.defaultValue);
    }

    private static boolean matchesSaved(@Nullable JSONObject saved) {
        if (saved == null) {
            return false;
        }
        try {
            for (Setting<?> setting : GlassNavigationBarPreset.SETTINGS) {
                String expected = saved.has(setting.key)
                        ? saved.getString(setting.key)
                        : String.valueOf(setting.defaultValue);
                if (!String.valueOf(setting.get()).equals(expected)) {
                    return false;
                }
            }
            return true;
        } catch (JSONException ex) {
            Logger.printException(() -> "Invalid saved preset", ex);
            return false;
        }
    }

    private static String currentValue(@Nullable JSONObject saved) {
        GlassNavigationBarPreset preset = GlassNavigationBarPreset.current();
        if (preset != GlassNavigationBarPreset.CUSTOM) {
            return preset.name();
        }
        return matchesSaved(saved) ? MY_PRESET_VALUE : GlassNavigationBarPreset.CUSTOM.name();
    }
}
