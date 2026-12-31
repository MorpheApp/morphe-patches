/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7378
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import java.util.HashMap;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.Setting;

/**
 * Snapshot of the setting values when the settings screen was opened,
 * used to discard changes without restarting the app.
 */
final class SettingsSnapshot {
    private final Map<Setting<?>, Object> values = new HashMap<>();

    SettingsSnapshot() {
        for (Setting<?> setting : Setting.allLoadedSettings()) {
            // Excluded settings that do not require a restart hold app-managed state
            // (sign-ins, caches, dialogs already shown) and must not be rolled back.
            if (setting.importExport == Setting.ImportExport.EXCLUDE && !setting.rebootApp) {
                continue;
            }
            values.put(setting, setting.get());
        }
    }

    /**
     * Restores every snapshotted setting to its recorded value.
     */
    void restore() {
        for (Map.Entry<Setting<?>, Object> entry : values.entrySet()) {
            Setting<?> setting = entry.getKey();
            try {
                saveValue(setting, entry.getValue());
            } catch (Exception ex) {
                Logger.printException(() -> "Failed to restore setting: " + setting.key, ex);
            }
        }
    }

    /**
     * Removes a setting from this snapshot so {@link #restore()} keeps its current value.
     */
    void forget(Setting<?> setting) {
        values.remove(setting);
    }

    @SuppressWarnings("unchecked")
    private static <T> void saveValue(Setting<T> setting, Object value) {
        setting.save((T) value);
    }
}
