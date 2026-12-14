/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.lock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Set;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.lock.SettingsLockMode.LockScope;
import app.morphe.extension.shared.settings.lock.SettingsLockMode.UnlockMethod;

/**
 * Unit tests for {@link SettingsLockManager} key normalization, protected-key checks,
 * session unlock state, scope activation, locked-key persistence, and challenge resolution.
 */
public class SettingsLockManagerTest {

    @BeforeClass
    public static void bootstrapSettings() {
        LyricsTestEnv.bootstrap();
    }

    @Before
    public void resetSettingsAndSession() {
        SettingsLockManager.lockSession();
        SharedSettings.SETTINGS_LOCK_SCOPE.save(LockScope.OFF);
        SharedSettings.SETTINGS_LOCK_METHOD.save(UnlockMethod.PIN);
        SharedSettings.SETTINGS_LOCK_PIN_HASH.save("");
        SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save(30);
        SharedSettings.SETTINGS_LOCK_KEYS.save("");
    }

    @Test
    public void normalizeKeyStripsSortSuffixesAndHandlesEmpty() {
        assertNull(SettingsLockManager.normalizeKey(null));
        assertNull(SettingsLockManager.normalizeKey(""));
        assertEquals("morphe_hide_shorts", SettingsLockManager.normalizeKey("morphe_hide_shorts"));
        assertEquals("morphe_shorts_screen",
                SettingsLockManager.normalizeKey("morphe_shorts_screen_sort_by_title"));
        assertEquals("morphe_shorts_screen",
                SettingsLockManager.normalizeKey("morphe_shorts_screen_sort_by_key"));
        assertEquals("morphe_shorts_screen",
                SettingsLockManager.normalizeKey("morphe_shorts_screen_sort_by_unsorted"));
    }

    @Test
    public void isProtectedKeyMatchesLockAndImportKeys() {
        assertFalse(SettingsLockManager.isProtectedKey(null));
        assertFalse(SettingsLockManager.isProtectedKey(""));
        assertFalse(SettingsLockManager.isProtectedKey("morphe_hide_shorts"));

        assertTrue(SettingsLockManager.isProtectedKey(SettingsLockManager.LOCK_SCREEN_KEY));
        assertTrue(SettingsLockManager.isProtectedKey(SettingsLockManager.LOCK_SCREEN_KEY + "_sort_by_title"));
        assertTrue(SettingsLockManager.isProtectedKey(SettingsLockManager.IMPORT_EXPORT_KEY));
        assertTrue(SettingsLockManager.isProtectedKey(SharedSettings.SETTINGS_LOCK_SCOPE.key));
        assertTrue(SettingsLockManager.isProtectedKey(SharedSettings.SETTINGS_LOCK_PIN_HASH.key));
        assertTrue(SettingsLockManager.isProtectedKey(SettingsLockManager.PREF_KEY_SET_PIN));
        assertTrue(SettingsLockManager.isProtectedKey(SettingsLockManager.PREF_KEY_MANAGE_KEYS));
        assertTrue(SettingsLockManager.isProtectedKey(SettingsLockManager.PREF_KEY_LOCK_NOW));
        assertTrue(SettingsLockManager.isProtectedKey("morphe_settings_lock_custom_key"));
    }

    @Test
    public void sessionUnlockAndLockSessionState() {
        assertFalse(SettingsLockManager.isFullSettingsUnlocked());
        assertFalse(SettingsLockManager.isKeyUnlocked("morphe_hide_shorts"));

        SettingsLockManager.markKeyUnlocked(null);
        SettingsLockManager.markKeyUnlocked("");
        assertFalse(SettingsLockManager.isFullSettingsUnlocked());

        SettingsLockManager.markKeyUnlocked("morphe_shorts_screen_sort_by_title");
        assertTrue(SettingsLockManager.isKeyUnlocked("morphe_shorts_screen"));
        assertTrue(SettingsLockManager.isKeyUnlocked("morphe_shorts_screen_sort_by_key"));
        assertFalse(SettingsLockManager.isKeyUnlocked("morphe_player_screen"));
        assertFalse(SettingsLockManager.isFullSettingsUnlocked());

        // Unlocking a protected key grants full-settings session unlock.
        SettingsLockManager.markKeyUnlocked(SettingsLockManager.LOCK_SCREEN_KEY);
        assertTrue(SettingsLockManager.isFullSettingsUnlocked());
        assertTrue(SettingsLockManager.isKeyUnlocked("any_other_key"));

        SettingsLockManager.lockSession();
        assertFalse(SettingsLockManager.isFullSettingsUnlocked());
        assertFalse(SettingsLockManager.isKeyUnlocked("morphe_shorts_screen"));
    }

    @Test
    public void canActivateScopeEnforcesPinRequirement() {
        assertFalse(SettingsLockManager.canActivateScope(null));
        assertTrue(SettingsLockManager.canActivateScope(LockScope.OFF));

        SharedSettings.SETTINGS_LOCK_METHOD.save(UnlockMethod.PIN);
        assertFalse(SettingsLockManager.hasPin());
        assertFalse(SettingsLockManager.canActivateScope(LockScope.FULL_SETTINGS));
        assertFalse(SettingsLockManager.canActivateScope(LockScope.SELECTED_SETTINGS));

        SharedSettings.SETTINGS_LOCK_METHOD.save(UnlockMethod.PIN_AND_DELAY);
        assertFalse(SettingsLockManager.canActivateScope(LockScope.FULL_SETTINGS));

        SharedSettings.SETTINGS_LOCK_METHOD.save(UnlockMethod.DELAY);
        assertTrue(SettingsLockManager.canActivateScope(LockScope.FULL_SETTINGS));
        assertTrue(SettingsLockManager.canActivateScope(LockScope.SELECTED_SETTINGS));

        SettingsLockManager.savePin("2580");
        assertTrue(SettingsLockManager.hasPin());
        assertTrue(SettingsLockManager.verifyPin("2580"));
        assertFalse(SettingsLockManager.verifyPin("9999"));

        SharedSettings.SETTINGS_LOCK_METHOD.save(UnlockMethod.PIN);
        assertTrue(SettingsLockManager.canActivateScope(LockScope.FULL_SETTINGS));
        SharedSettings.SETTINGS_LOCK_METHOD.save(UnlockMethod.PIN_AND_DELAY);
        assertTrue(SettingsLockManager.canActivateScope(LockScope.SELECTED_SETTINGS));
    }

    @Test
    public void lockedKeysNormalizeAndFilterProtectedKeys() {
        SettingsLockManager.setLockedKeys(Arrays.asList(
                "morphe_hide_shorts",
                "morphe_player_screen_sort_by_title",
                SettingsLockManager.LOCK_SCREEN_KEY,
                SettingsLockManager.IMPORT_EXPORT_KEY,
                SharedSettings.SETTINGS_LOCK_PIN_HASH.key,
                "",
                null
        ));

        Set<String> locked = SettingsLockManager.getLockedKeys();
        assertEquals(Set.of("morphe_hide_shorts", "morphe_player_screen"), locked);
        assertTrue(SettingsLockManager.isKeyLocked("morphe_hide_shorts"));
        assertTrue(SettingsLockManager.isKeyLocked("morphe_player_screen_sort_by_key"));
        assertFalse(SettingsLockManager.isKeyLocked(SettingsLockManager.LOCK_SCREEN_KEY));

        SettingsLockManager.setKeyLocked("morphe_feed_screen_sort_by_unsorted", true);
        assertTrue(SettingsLockManager.isKeyLocked("morphe_feed_screen"));

        SettingsLockManager.setKeyLocked(SettingsLockManager.IMPORT_EXPORT_KEY, true);
        assertFalse(SettingsLockManager.isKeyLocked(SettingsLockManager.IMPORT_EXPORT_KEY));

        SettingsLockManager.setKeyLocked("morphe_hide_shorts", false);
        assertFalse(SettingsLockManager.isKeyLocked("morphe_hide_shorts"));

        SettingsLockManager.setLockedKeys(Collections.emptyList());
        assertTrue(SettingsLockManager.getLockedKeys().isEmpty());
    }

    @Test
    public void requiresChallengeForKeyRespectsScopeAndSession() {
        SettingsLockManager.setLockedKeys(Collections.singletonList("morphe_hide_shorts"));

        // OFF scope never challenges, even for locked or protected keys.
        assertFalse(SettingsLockManager.isLockActive());
        assertFalse(SettingsLockManager.requiresChallengeForKey("morphe_hide_shorts"));
        assertFalse(SettingsLockManager.requiresChallengeForKey(SettingsLockManager.LOCK_SCREEN_KEY));
        assertFalse(SettingsLockManager.requiresChallengeForKey(SettingsLockManager.IMPORT_EXPORT_KEY));

        // SELECTED_SETTINGS challenges locked and protected keys, not unrelated keys.
        SharedSettings.SETTINGS_LOCK_SCOPE.save(LockScope.SELECTED_SETTINGS);
        assertTrue(SettingsLockManager.isLockActive());
        assertTrue(SettingsLockManager.requiresChallengeForKey("morphe_hide_shorts"));
        assertTrue(SettingsLockManager.requiresChallengeForKey(SettingsLockManager.LOCK_SCREEN_KEY));
        assertTrue(SettingsLockManager.requiresChallengeForKey(SettingsLockManager.IMPORT_EXPORT_KEY));
        assertFalse(SettingsLockManager.requiresChallengeForKey("morphe_other_setting"));

        SettingsLockManager.markKeyUnlocked("morphe_hide_shorts");
        assertFalse(SettingsLockManager.requiresChallengeForKey("morphe_hide_shorts"));
        assertTrue(SettingsLockManager.requiresChallengeForKey(SettingsLockManager.LOCK_SCREEN_KEY));

        SettingsLockManager.lockSession();
        assertTrue(SettingsLockManager.requiresChallengeForKey("morphe_hide_shorts"));

        // FULL_SETTINGS challenges everything until full settings unlocked.
        SharedSettings.SETTINGS_LOCK_SCOPE.save(LockScope.FULL_SETTINGS);
        assertTrue(SettingsLockManager.requiresChallengeForKey("morphe_other_setting"));
        SettingsLockManager.markFullSettingsUnlocked();
        assertFalse(SettingsLockManager.requiresChallengeForKey("morphe_other_setting"));
        assertFalse(SettingsLockManager.requiresChallengeForKey(SettingsLockManager.LOCK_SCREEN_KEY));
    }

    @Test
    public void delaySecondsClampsMinimum() {
        SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save(0);
        assertEquals(1, SettingsLockManager.getDelaySeconds());

        SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save(60);
        assertEquals(60, SettingsLockManager.getDelaySeconds());
    }
}
