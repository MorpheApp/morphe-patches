/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7091
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

/**
 * If a Settings button is shown, and what a tap on it opens. A long press opens the other settings.
 */
public enum SettingsButtonMode {
    OFF,
    MORPHE_SETTINGS,
    APP_SETTINGS
}
