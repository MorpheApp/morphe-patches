/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6085
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

/**
 * One-time migrations for Enhanced Ambient mode settings so existing users keep their exact look
 * when defaults change, while new users start with calmer, more battery-friendly defaults.
 */
public final class AmbientSettingsMigration {
    public static final int OLD_DEFAULT_STRENGTH = 100;
    public static final int OLD_DEFAULT_SMOOTHING = 0;
    public static final int OLD_DEFAULT_BLUR = 0;

    private AmbientSettingsMigration() {
    }

    public interface IntSettingAccess {
        /** @return {@code true} if the setting key is explicitly stored in SharedPreferences. */
        boolean isStored();

        void save(int value);
    }

    /**
     * Preserves the original Enhanced Ambient mode defaults ({@code 100% / 0.0s / 0%}) for users
     * who already had Enhanced Ambient mode enabled before the calmer defaults were introduced.
     * <p>
     * Checking raw key presence ({@link IntSettingAccess#isStored()}) instead of equality with the
     * new default ensures that an existing user who had already lowered strength to {@code 60%},
     * blur to {@code 25%}, or smoothing to {@code 0.2s} keeps their explicit choice.
     *
     * @return {@code true} if the migration ran and the caller should mark it done.
     */
    public static boolean migrateDefaults(
            boolean alreadyMigrated,
            boolean enhancedEnabled,
            IntSettingAccess strength,
            IntSettingAccess smoothing,
            IntSettingAccess blur) {
        if (alreadyMigrated) {
            return false;
        }
        if (enhancedEnabled) {
            if (!strength.isStored()) {
                strength.save(OLD_DEFAULT_STRENGTH);
            }
            if (!smoothing.isStored()) {
                smoothing.save(OLD_DEFAULT_SMOOTHING);
            }
            if (!blur.isStored()) {
                blur.save(OLD_DEFAULT_BLUR);
            }
        }
        return true;
    }

    public interface PlacementSettingAccess {
        boolean isStored();

        void save(AmbientLightController.AmbientPlacement value);
    }

    /**
     * Migrates users who previously combined Enhanced Ambient mode with "Disable Ambient mode in
     * fullscreen" to {@link AmbientLightController.AmbientPlacement#WATCH_PAGE_ONLY}, without
     * altering their stock fullscreen setting if they later turn Enhanced Ambient mode off.
     *
     * @return {@code true} if the migration ran and the caller should mark it done.
     */
    public static boolean migratePlacement(
            boolean alreadyMigrated,
            boolean enhancedEnabled,
            boolean disableFullscreenAmbientMode,
            PlacementSettingAccess placement) {
        if (alreadyMigrated) {
            return false;
        }
        if (enhancedEnabled && disableFullscreenAmbientMode && !placement.isStored()) {
            placement.save(AmbientLightController.AmbientPlacement.WATCH_PAGE_ONLY);
        }
        return true;
    }
}
