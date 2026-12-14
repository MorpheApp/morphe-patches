/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6085
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.morphe.extension.youtube.ambientlight.AmbientLightController.AmbientPlacement;

public class AmbientSettingsMigrationTest {

    private static final class FakeIntSetting implements AmbientSettingsMigration.IntSettingAccess {
        private boolean stored;
        private int value;
        private int saveCalls;

        FakeIntSetting(boolean stored, int initialValue) {
            this.stored = stored;
            this.value = initialValue;
        }

        @Override
        public boolean isStored() {
            return stored;
        }

        @Override
        public void save(int newValue) {
            this.value = newValue;
            this.stored = true;
            this.saveCalls++;
        }
    }

    private static final class FakePlacementSetting implements AmbientSettingsMigration.PlacementSettingAccess {
        private boolean stored;
        private AmbientPlacement value;
        private int saveCalls;

        FakePlacementSetting(boolean stored, AmbientPlacement initial) {
            this.stored = stored;
            this.value = initial;
        }

        @Override
        public boolean isStored() {
            return stored;
        }

        @Override
        public void save(AmbientPlacement newValue) {
            this.value = newValue;
            this.stored = true;
            this.saveCalls++;
        }
    }

    @Test
    public void newInstallLeavesCalmerNewDefaultsUntouched() {
        FakeIntSetting strength = new FakeIntSetting(false, 60);
        FakeIntSetting smoothing = new FakeIntSetting(false, 2);
        FakeIntSetting blur = new FakeIntSetting(false, 25);

        assertTrue(AmbientSettingsMigration.migrateDefaults(false, false, strength, smoothing, blur));
        assertFalse(strength.isStored());
        assertFalse(smoothing.isStored());
        assertFalse(blur.isStored());
        assertEquals(60, strength.value);
        assertEquals(2, smoothing.value);
        assertEquals(25, blur.value);
    }

    @Test
    public void existingEnabledUserWithUnstoredSettingsKeepsLegacyDefaults() {
        FakeIntSetting strength = new FakeIntSetting(false, 60);
        FakeIntSetting smoothing = new FakeIntSetting(false, 2);
        FakeIntSetting blur = new FakeIntSetting(false, 25);

        assertTrue(AmbientSettingsMigration.migrateDefaults(false, true, strength, smoothing, blur));
        assertTrue(strength.isStored());
        assertTrue(smoothing.isStored());
        assertTrue(blur.isStored());
        assertEquals(AmbientSettingsMigration.OLD_DEFAULT_STRENGTH, strength.value);
        assertEquals(AmbientSettingsMigration.OLD_DEFAULT_SMOOTHING, smoothing.value);
        assertEquals(AmbientSettingsMigration.OLD_DEFAULT_BLUR, blur.value);
    }

    @Test
    public void partialCustomUserEvenMatchingNewDefaultKeepsExplicitValues() {
        // User explicitly saved strength=60 and blur=25 earlier, while leaving smoothing at default (unstored).
        FakeIntSetting strength = new FakeIntSetting(true, 60);
        FakeIntSetting smoothing = new FakeIntSetting(false, 2);
        FakeIntSetting blur = new FakeIntSetting(true, 25);

        assertTrue(AmbientSettingsMigration.migrateDefaults(false, true, strength, smoothing, blur));
        assertEquals(0, strength.saveCalls);
        assertEquals(60, strength.value);
        assertEquals(0, blur.saveCalls);
        assertEquals(25, blur.value);
        assertEquals(1, smoothing.saveCalls);
        assertEquals(AmbientSettingsMigration.OLD_DEFAULT_SMOOTHING, smoothing.value);
    }

    @Test
    public void defaultsMigrationIsIdempotentOnceMarkedDone() {
        FakeIntSetting strength = new FakeIntSetting(false, 60);
        FakeIntSetting smoothing = new FakeIntSetting(false, 2);
        FakeIntSetting blur = new FakeIntSetting(false, 25);

        assertFalse(AmbientSettingsMigration.migrateDefaults(true, true, strength, smoothing, blur));
        assertEquals(0, strength.saveCalls);
        assertEquals(0, smoothing.saveCalls);
        assertEquals(0, blur.saveCalls);
    }

    @Test
    public void placementMigrationMapsEnhancedPlusDisableFullscreenToWatchPageOnly() {
        FakePlacementSetting placement = new FakePlacementSetting(false, null);
        assertTrue(AmbientSettingsMigration.migratePlacement(false, true, true, placement));
        assertTrue(placement.isStored());
        assertEquals(AmbientPlacement.WATCH_PAGE_ONLY, placement.value);
    }

    @Test
    public void placementMigrationRespectsExplicitPlacementAndDisabledStates() {
        // Explicit placement already chosen by user is never overwritten.
        FakePlacementSetting explicit = new FakePlacementSetting(true, AmbientPlacement.FULLSCREEN_ONLY);
        assertTrue(AmbientSettingsMigration.migratePlacement(false, true, true, explicit));
        assertEquals(0, explicit.saveCalls);
        assertEquals(AmbientPlacement.FULLSCREEN_ONLY, explicit.value);

        // Enhanced disabled or Disable-Fullscreen off leaves placement unstored (EVERYWHERE default).
        FakePlacementSetting enhancedOff = new FakePlacementSetting(false, null);
        assertTrue(AmbientSettingsMigration.migratePlacement(false, false, true, enhancedOff));
        assertNull(enhancedOff.value);

        FakePlacementSetting fullscreenAllowed = new FakePlacementSetting(false, null);
        assertTrue(AmbientSettingsMigration.migratePlacement(false, true, false, fullscreenAllowed));
        assertNull(fullscreenAllowed.value);

        // Already migrated is idempotent.
        FakePlacementSetting alreadyDone = new FakePlacementSetting(false, null);
        assertFalse(AmbientSettingsMigration.migratePlacement(true, true, true, alreadyDone));
        assertEquals(0, alreadyDone.saveCalls);
    }
}
