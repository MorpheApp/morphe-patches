/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.lock;

/**
 * Scope and unlock challenge modes for Settings Lock / Parental Control.
 */
public final class SettingsLockMode {

    private SettingsLockMode() {
    }

    /**
     * Defines which parts of Morphe settings are protected by the lock.
     */
    public enum LockScope {
        /**
         * Lock is disabled. Feature performs no checks or UI modifications.
         */
        OFF,

        /**
         * Entire Morphe settings screen is locked on entry.
         */
        FULL_SETTINGS,

        /**
         * Individual preferences or PreferenceScreen sub-menus selected by the user are locked.
         */
        SELECTED_SETTINGS
    }

    /**
     * Defines how the user unlocks protected settings.
     */
    public enum UnlockMethod {
        /**
         * Salted SHA-256 PIN verification.
         */
        PIN,

        /**
         * Self-control countdown timer dialog.
         */
        DELAY,

        /**
         * Countdown timer followed by PIN verification.
         */
        PIN_AND_DELAY;

        public boolean requiresPin() {
            return this == PIN || this == PIN_AND_DELAY;
        }

        public boolean requiresDelay() {
            return this == DELAY || this == PIN_AND_DELAY;
        }
    }
}
