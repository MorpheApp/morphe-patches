/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7378
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static java.lang.Boolean.FALSE;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.Setting.ImportExport;
import app.morphe.extension.shared.settings.StringSetting;

public class SettingsSnapshotTest {
    private static BooleanSetting boolSetting;
    private static StringSetting stringSetting;
    private static StringSetting nonDefaultSetting;
    private static BooleanSetting excludedNoRebootSetting;
    private static BooleanSetting excludedWithRebootSetting;
    private static StringSetting forgottenSetting;

    @BeforeClass
    public static void setUpContext() {
        TestEnvironment.bootstrap();
        boolSetting = new BooleanSetting("morphe_test_snapshot_bool", FALSE);
        stringSetting = new StringSetting("morphe_test_snapshot_string", "initial");
        nonDefaultSetting = new StringSetting("morphe_test_snapshot_non_default", "default");
        excludedNoRebootSetting = new BooleanSetting(
                "morphe_test_snapshot_excluded_no_reboot", FALSE, false, ImportExport.EXCLUDE);
        excludedWithRebootSetting = new BooleanSetting(
                "morphe_test_snapshot_excluded_with_reboot", FALSE, true, ImportExport.EXCLUDE);
        forgottenSetting = new StringSetting("morphe_test_snapshot_forgotten", "default");
    }

    @Test
    public void restoresChangedBooleanAndString() {
        boolSetting.save(false);
        stringSetting.save("initial");
        SettingsSnapshot snapshot = new SettingsSnapshot();

        boolSetting.save(true);
        stringSetting.save("changed");
        snapshot.restore();

        assertFalse(boolSetting.get());
        assertEquals("initial", stringSetting.get());
    }

    @Test
    public void restoresNonDefaultValue() {
        nonDefaultSetting.save("before");
        SettingsSnapshot snapshot = new SettingsSnapshot();

        nonDefaultSetting.save("after");
        snapshot.restore();

        assertEquals("before", nonDefaultSetting.get());
    }

    @Test
    public void keepsExcludedSettingWithoutReboot() {
        excludedNoRebootSetting.save(false);
        SettingsSnapshot snapshot = new SettingsSnapshot();

        excludedNoRebootSetting.save(true);
        snapshot.restore();

        assertTrue(excludedNoRebootSetting.get());
    }

    @Test
    public void restoresExcludedSettingWithReboot() {
        excludedWithRebootSetting.save(false);
        SettingsSnapshot snapshot = new SettingsSnapshot();

        excludedWithRebootSetting.save(true);
        snapshot.restore();

        assertFalse(excludedWithRebootSetting.get());
    }

    @Test
    public void keepsForgottenSetting() {
        forgottenSetting.save("before");
        SettingsSnapshot snapshot = new SettingsSnapshot();

        forgottenSetting.save("after");
        snapshot.forget(forgottenSetting);
        snapshot.restore();

        assertEquals("after", forgottenSetting.get());
    }
}
