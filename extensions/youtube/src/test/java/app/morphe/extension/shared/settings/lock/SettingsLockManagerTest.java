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

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;

import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.lock.SettingsLockManager.ClockProvider;
import app.morphe.extension.shared.settings.lock.SettingsLockManager.DurationLabels;
import app.morphe.extension.shared.settings.lock.SettingsLockManager.PendingUnlockStatus;
import app.morphe.extension.shared.settings.lock.SettingsLockMode.LockScope;
import app.morphe.extension.shared.settings.lock.SettingsLockMode.UnlockMethod;

/**
 * Unit tests for {@link SettingsLockManager} key normalization, protected-key checks,
 * session unlock state, scope activation, locked-key persistence, and challenge resolution.
 */
@SuppressWarnings({"deprecation", "unchecked"})
public class SettingsLockManagerTest {

    private static Context previousContext;
    private static boolean contextOverridden;

    @BeforeClass
    public static synchronized void bootstrapSettings() throws Exception {
        Field contextField = Utils.class.getDeclaredField("context");
        contextField.setAccessible(true);
        previousContext = (Context) contextField.get(null);
        if (previousContext == null) {
            File filesDir = Files.createTempDirectory("morphe-settings-lock-test").toFile();
            FakeContext fakeContext = new FakeContext(filesDir);
            // Pre-set Utils.context before Utils.setContext() so BaseSettings/Setting static init
            // has a live SharedPreferences context without NPE.
            contextField.set(null, fakeContext);
            Utils.setContext(fakeContext);
            Utils.setIsDarkModeEnabled(false);
            contextOverridden = true;
        }
        // Prevent Logger.printException in later tests in this JVM from attempting to show a Toast
        // (Looper.getMainLooper() is null in the mockable android.jar).
        BaseSettings.DEBUG_TOAST_ON_ERROR.save(false);
        SharedSettings.SETTINGS_LOCK_SCOPE.get();
    }

    @AfterClass
    public static synchronized void restoreContext() throws Exception {
        SettingsLockManager.setClockProvider(null);
        if (contextOverridden) {
            Field contextField = Utils.class.getDeclaredField("context");
            contextField.setAccessible(true);
            contextField.set(null, previousContext);
            contextOverridden = false;
        }
    }

    @Before
    public void resetSettingsAndSession() {
        SettingsLockManager.setClockProvider(null);
        SettingsLockManager.lockSession();
        SharedSettings.SETTINGS_LOCK_SCOPE.save(LockScope.OFF);
        SharedSettings.SETTINGS_LOCK_METHOD.save(UnlockMethod.PIN);
        SharedSettings.SETTINGS_LOCK_PIN_HASH.save("");
        SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save(30);
        SharedSettings.SETTINGS_LOCK_KEYS.save("");
        SharedSettings.SETTINGS_LOCK_PENDING_UNLOCKS.save("");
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
    public void delaySecondsClampsBoundsAndDetectsPersistentThreshold() {
        SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save(0);
        assertEquals(SettingsLockManager.MIN_DELAY_SECONDS, SettingsLockManager.getDelaySeconds());
        assertFalse(SettingsLockManager.isPersistentDelay());

        SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save(120);
        assertEquals(120, SettingsLockManager.getDelaySeconds());
        assertFalse(SettingsLockManager.isPersistentDelay());

        SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save(121);
        assertEquals(121, SettingsLockManager.getDelaySeconds());
        assertTrue(SettingsLockManager.isPersistentDelay());

        SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save(SettingsLockManager.MAX_DELAY_SECONDS + 1000);
        assertEquals(SettingsLockManager.MAX_DELAY_SECONDS, SettingsLockManager.getDelaySeconds());
        assertTrue(SettingsLockManager.isPersistentDelay());
    }

    @Test
    public void formatDurationProducesHumanReadableLabels() {
        DurationLabels labels = new DurationLabels(
                "1 second", "%s seconds",
                "1 minute", "%s minutes",
                "1 hour", "%s hours",
                "1 day", "%s days",
                "%sd", "%sh", "%sm", "%ss"
        );

        assertEquals("1 second", SettingsLockManager.formatDuration(1, labels));
        assertEquals("30 seconds", SettingsLockManager.formatDuration(30, labels));
        assertEquals("1 minute", SettingsLockManager.formatDuration(60, labels));
        assertEquals("5 minutes", SettingsLockManager.formatDuration(300, labels));
        assertEquals("1 hour", SettingsLockManager.formatDuration(3600, labels));
        assertEquals("2 hours", SettingsLockManager.formatDuration(7200, labels));
        assertEquals("1 day", SettingsLockManager.formatDuration(86400, labels));
        assertEquals("3 days", SettingsLockManager.formatDuration(259200, labels));
        assertEquals("7 days", SettingsLockManager.formatDuration(604800, labels));
        assertEquals("1d 12h", SettingsLockManager.formatDuration(86400 + 12 * 3600, labels));
        assertEquals("2d 14h 30m 12s",
                SettingsLockManager.formatDuration(2 * 86400 + 14 * 3600 + 30 * 60 + 12, labels));
    }

    @Test
    public void networkTimeClockSurvivesRebootAndIgnoresManualClockChanges() {
        FakeClock clock = new FakeClock(1_700_000_000_000L, 10_000L, 1);
        SettingsLockManager.setClockProvider(clock);

        final int delaySec = 3600;
        final long delayMs = delaySec * 1000L;
        SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save(delaySec);

        // State A: Not started.
        assertEquals(PendingUnlockStatus.NONE,
                SettingsLockManager.getPendingUnlockStatus("morphe_shorts_screen"));
        assertEquals(-1L, SettingsLockManager.getPendingUnlockRemainingMs("morphe_shorts_screen"));

        // Start timer with normalized sort suffix.
        SettingsLockManager.startPendingUnlock("morphe_shorts_screen_sort_by_title");
        assertEquals(PendingUnlockStatus.PENDING,
                SettingsLockManager.getPendingUnlockStatus("morphe_shorts_screen"));
        assertEquals(delayMs, SettingsLockManager.getPendingUnlockRemainingMs("morphe_shorts_screen"));

        // Advance network clock by 10 minutes; even if device rebooted (bootCount 1 -> 2,
        // elapsed reset to 2_000L), network clock continues accurately.
        clock.networkMs += 600_000L;
        clock.bootCount = 2;
        clock.elapsedMs = 2_000L;
        assertEquals(delayMs - 600_000L,
                SettingsLockManager.getPendingUnlockRemainingMs("morphe_shorts_screen"));

        // Advance network clock past unlock time -> ELAPSED.
        clock.networkMs += 3_000_000L;
        assertEquals(PendingUnlockStatus.ELAPSED,
                SettingsLockManager.getPendingUnlockStatus("morphe_shorts_screen"));
        assertEquals(0L, SettingsLockManager.getPendingUnlockRemainingMs("morphe_shorts_screen"));
    }

    @Test
    public void offlineSameBootMonotonicProgressionWorksAndCheckpoints() {
        FakeClock clock = new FakeClock(-1L, 50_000L, 3);
        SettingsLockManager.setClockProvider(clock);

        final int delaySec = 600;
        final long delayMs = delaySec * 1000L;
        SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save(delaySec);

        SettingsLockManager.startPendingUnlock("morphe_player_screen");
        assertEquals(delayMs, SettingsLockManager.getPendingUnlockRemainingMs("morphe_player_screen"));

        // Advance monotonic elapsed time by 20 seconds on same boot.
        clock.elapsedMs += 20_000L;
        assertEquals(delayMs - 20_000L,
                SettingsLockManager.getPendingUnlockRemainingMs("morphe_player_screen"));

        // Advance past remaining 580 seconds -> ELAPSED.
        clock.elapsedMs += 580_000L;
        assertEquals(PendingUnlockStatus.ELAPSED,
                SettingsLockManager.getPendingUnlockStatus("morphe_player_screen"));
        assertEquals(0L, SettingsLockManager.getPendingUnlockRemainingMs("morphe_player_screen"));
    }

    @Test
    public void offlineRebootReanchorsWithoutFastForwarding() {
        FakeClock clock = new FakeClock(-1L, 100_000L, 4);
        SettingsLockManager.setClockProvider(clock);

        final int delaySec = 3600;
        final long delayMs = delaySec * 1000L;
        SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save(delaySec);

        SettingsLockManager.startPendingUnlock("morphe_feed_screen");
        // Advance 30s on boot 4 and checkpoint.
        clock.elapsedMs += 30_000L;
        assertEquals(delayMs - 30_000L,
                SettingsLockManager.getPendingUnlockRemainingMs("morphe_feed_screen"));

        // Simulate offline reboot (bootCount 4 -> 5, elapsed resets to 500ms).
        // Remaining time must pause at (delayMs - 30s), NOT fast-forward.
        clock.bootCount = 5;
        clock.elapsedMs = 500L;
        assertEquals(PendingUnlockStatus.PENDING,
                SettingsLockManager.getPendingUnlockStatus("morphe_feed_screen"));
        assertEquals(delayMs - 30_000L,
                SettingsLockManager.getPendingUnlockRemainingMs("morphe_feed_screen"));

        // Now monotonic progression continues from the re-anchored boot 5 time.
        clock.elapsedMs += 10_000L;
        assertEquals(delayMs - 40_000L,
                SettingsLockManager.getPendingUnlockRemainingMs("morphe_feed_screen"));
    }

    @Test
    public void legacyWallClockEntriesAreClearedAndCancelWorks() {
        FakeClock clock = new FakeClock(-1L, 10_000L, 1);
        SettingsLockManager.setClockProvider(clock);
        SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save(3600);

        // Legacy single-timestamp wall-clock entry must be gracefully cleared.
        SharedSettings.SETTINGS_LOCK_PENDING_UNLOCKS.save("morphe_shorts_screen=1700000000000");
        assertEquals(PendingUnlockStatus.NONE,
                SettingsLockManager.getPendingUnlockStatus("morphe_shorts_screen"));
        assertEquals("", SharedSettings.SETTINGS_LOCK_PENDING_UNLOCKS.get());

        // Cancel single & clear all.
        SettingsLockManager.startPendingUnlock("key_a");
        SettingsLockManager.startPendingUnlock("key_b");
        assertEquals(PendingUnlockStatus.PENDING, SettingsLockManager.getPendingUnlockStatus("key_a"));
        SettingsLockManager.clearPendingUnlock("key_a_sort_by_key");
        assertEquals(PendingUnlockStatus.NONE, SettingsLockManager.getPendingUnlockStatus("key_a"));
        assertEquals(PendingUnlockStatus.PENDING, SettingsLockManager.getPendingUnlockStatus("key_b"));

        SettingsLockManager.clearAllPendingUnlocks();
        assertEquals(PendingUnlockStatus.NONE, SettingsLockManager.getPendingUnlockStatus("key_b"));
    }

    private static final class FakeClock implements ClockProvider {
        long networkMs;
        long elapsedMs;
        int bootCount;

        FakeClock(long networkMs, long elapsedMs, int bootCount) {
            this.networkMs = networkMs;
            this.elapsedMs = elapsedMs;
            this.bootCount = bootCount;
        }

        @Override
        public long networkTimeMillis() {
            return networkMs;
        }

        @Override
        public long elapsedRealtimeMillis() {
            return elapsedMs;
        }

        @Override
        public int bootCount() {
            return bootCount;
        }
    }

    private static final class FakeContext extends ContextWrapper {
        private final File filesDir;
        private final Map<String, FakeSharedPreferences> prefs = new HashMap<>();

        FakeContext(File filesDir) {
            super(null);
            this.filesDir = filesDir;
        }

        @Override
        public SharedPreferences getSharedPreferences(String name, int mode) {
            return prefs.computeIfAbsent(name, key -> new FakeSharedPreferences());
        }

        @Override
        public File getFilesDir() {
            return filesDir;
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Override
        public Context createConfigurationContext(Configuration overrideConfig) {
            return this;
        }

        @Override
        public Resources getResources() {
            return new Resources(null, null, null);
        }
    }

    private static final class FakeSharedPreferences implements SharedPreferences {
        private final Map<String, Object> map = new HashMap<>();
        private final Set<OnSharedPreferenceChangeListener> listeners = new HashSet<>();

        @Override
        public String getString(String key, String defValue) {
            Object value = map.get(key);
            return value instanceof String s ? s : defValue;
        }

        @Override
        public Set<String> getStringSet(String key, Set<String> defValues) {
            Object value = map.get(key);
            return value instanceof Set ? (Set<String>) value : defValues;
        }

        @Override
        public int getInt(String key, int defValue) {
            Object value = map.get(key);
            return value instanceof Integer i ? i : defValue;
        }

        @Override
        public long getLong(String key, long defValue) {
            Object value = map.get(key);
            return value instanceof Long l ? l : defValue;
        }

        @Override
        public float getFloat(String key, float defValue) {
            Object value = map.get(key);
            return value instanceof Float f ? f : defValue;
        }

        @Override
        public boolean getBoolean(String key, boolean defValue) {
            Object value = map.get(key);
            return value instanceof Boolean b ? b : defValue;
        }

        @Override
        public Map<String, ?> getAll() {
            return new HashMap<>(map);
        }

        @Override
        public boolean contains(String key) {
            return map.containsKey(key);
        }

        @Override
        public Editor edit() {
            return new FakeEditor(this);
        }

        @Override
        public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
            listeners.add(listener);
        }

        @Override
        public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
            listeners.remove(listener);
        }

        void applyChanges(Map<String, Object> changes, Set<String> removals, boolean cleared) {
            if (cleared) {
                map.clear();
            }
            map.putAll(changes);
            removals.forEach(map::remove);
        }
    }

    private static final class FakeEditor implements SharedPreferences.Editor {
        private final FakeSharedPreferences owner;
        private final Map<String, Object> changes = new HashMap<>();
        private final Set<String> removals = new HashSet<>();
        private boolean cleared;

        FakeEditor(FakeSharedPreferences owner) {
            this.owner = owner;
        }

        @Override
        public SharedPreferences.Editor putString(String key, String value) {
            changes.put(key, value);
            removals.remove(key);
            return this;
        }

        @Override
        public SharedPreferences.Editor putStringSet(String key, Set<String> values) {
            changes.put(key, values);
            removals.remove(key);
            return this;
        }

        @Override
        public SharedPreferences.Editor putInt(String key, int value) {
            changes.put(key, value);
            removals.remove(key);
            return this;
        }

        @Override
        public SharedPreferences.Editor putLong(String key, long value) {
            changes.put(key, value);
            removals.remove(key);
            return this;
        }

        @Override
        public SharedPreferences.Editor putFloat(String key, float value) {
            changes.put(key, value);
            removals.remove(key);
            return this;
        }

        @Override
        public SharedPreferences.Editor putBoolean(String key, boolean value) {
            changes.put(key, value);
            removals.remove(key);
            return this;
        }

        @Override
        public SharedPreferences.Editor remove(String key) {
            removals.add(key);
            changes.remove(key);
            return this;
        }

        @Override
        public SharedPreferences.Editor clear() {
            cleared = true;
            changes.clear();
            removals.clear();
            return this;
        }

        @Override
        public boolean commit() {
            owner.applyChanges(changes, removals, cleared);
            return true;
        }

        @Override
        public void apply() {
            commit();
        }
    }
}
