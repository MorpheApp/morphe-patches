/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.lock;

import static app.morphe.extension.shared.StringRef.str;

import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.lock.SettingsLockMode.LockScope;
import app.morphe.extension.shared.settings.lock.SettingsLockMode.UnlockMethod;
import app.morphe.extension.shared.settings.preference.ImportExportPreference;

/**
 * Central state, persistence, and session-unlock manager for Settings Lock / Parental Control.
 * <p>
 * All session unlock flags live strictly in memory and are cleared when the settings UI is destroyed
 * or when the user manually triggers "Lock now".
 */
@SuppressWarnings({"unused", "deprecation"})
public final class SettingsLockManager {

    public static final String LOCK_SCREEN_KEY = "morphe_settings_lock_screen";
    public static final String LOCK_KEY_PREFIX = "morphe_settings_lock_";
    public static final String PREF_KEY_SET_PIN = "morphe_settings_lock_set_pin";
    public static final String PREF_KEY_MANAGE_KEYS = "morphe_settings_lock_manage_keys";
    public static final String PREF_KEY_LOCK_NOW = "morphe_settings_lock_now";
    public static final String IMPORT_EXPORT_KEY = "morphe_pref_import_export";

    public static final int MIN_DELAY_SECONDS = 5;
    public static final int MAX_DELAY_SECONDS = 7 * 24 * 60 * 60;
    public static final int PERSISTENT_DELAY_THRESHOLD_SECONDS = 120;
    public static final long SECONDS_PER_MINUTE = 60L;
    public static final long SECONDS_PER_HOUR = 3600L;
    public static final long SECONDS_PER_DAY = 86400L;
    private static final long MILLIS_PER_SECOND = 1000L;
    private static final String[] SORT_SUFFIXES = {
            "_sort_by_title",
            "_sort_by_key",
            "_sort_by_unsorted"
    };

    private static final Set<String> LOCKED_KEYS_PROTECTED = Set.of(
            LOCK_SCREEN_KEY,
            IMPORT_EXPORT_KEY,
            SharedSettings.SETTINGS_LOCK_SCOPE.key,
            SharedSettings.SETTINGS_LOCK_METHOD.key,
            SharedSettings.SETTINGS_LOCK_PIN_HASH.key,
            SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.key,
            SharedSettings.SETTINGS_LOCK_KEYS.key,
            SharedSettings.SETTINGS_LOCK_PENDING_UNLOCKS.key,
            PREF_KEY_SET_PIN,
            PREF_KEY_MANAGE_KEYS,
            PREF_KEY_LOCK_NOW
    );

    /**
     * Status of a persistent pending unlock timer for a locked target key.
     */
    public enum PendingUnlockStatus {
        NONE,
        PENDING,
        ELAPSED
    }

    /**
     * Localized format strings used by {@link #formatDuration(long, DurationLabels)}.
     */
    public record DurationLabels(
            String secondSingular,
            String secondsPlural,
            String minuteSingular,
            String minutesPlural,
            String hourSingular,
            String hoursPlural,
            String daySingular,
            String daysPlural,
            String shortDay,
            String shortHour,
            String shortMinute,
            String shortSecond
    ) {
    }

    private static volatile boolean fullSettingsUnlocked;
    private static final Set<String> unlockedPreferenceKeys = Collections.synchronizedSet(new HashSet<>());

    @Nullable
    private static String cachedRawLockedKeys;
    private static Set<String> cachedLockedKeys = Collections.emptySet();

    private SettingsLockManager() {
    }

    /**
     * Fast check used at hook entry points. Returns false immediately when lock scope is OFF.
     */
    public static boolean isLockActive() {
        return getLockScope() != LockScope.OFF;
    }

    public static LockScope getLockScope() {
        return SharedSettings.SETTINGS_LOCK_SCOPE.get();
    }

    public static UnlockMethod getUnlockMethod() {
        return SharedSettings.SETTINGS_LOCK_METHOD.get();
    }

    public static int getDelaySeconds() {
        return clampDelaySeconds(SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.get());
    }

    public static int clampDelaySeconds(int seconds) {
        return Math.max(MIN_DELAY_SECONDS, Math.min(MAX_DELAY_SECONDS, seconds));
    }

    public static boolean isPersistentDelay() {
        return getDelaySeconds() > PERSISTENT_DELAY_THRESHOLD_SECONDS;
    }

    /**
     * Formats a duration in seconds using localized string resources.
     */
    public static String formatDuration(long totalSeconds) {
        DurationLabels labels = new DurationLabels(
                str("morphe_settings_lock_duration_second"),
                str("morphe_settings_lock_duration_seconds"),
                str("morphe_settings_lock_duration_minute"),
                str("morphe_settings_lock_duration_minutes"),
                str("morphe_settings_lock_duration_hour"),
                str("morphe_settings_lock_duration_hours"),
                str("morphe_settings_lock_duration_day"),
                str("morphe_settings_lock_duration_days"),
                str("morphe_settings_lock_unit_days_short"),
                str("morphe_settings_lock_unit_hours_short"),
                str("morphe_settings_lock_unit_minutes_short"),
                str("morphe_settings_lock_unit_seconds_short")
        );
        return formatDuration(totalSeconds, labels);
    }

    /**
     * Pure human-readable formatter: exact single-unit values use full labels (e.g., "30 seconds",
     * "5 minutes", "2 hours", "3 days"), and compound values use compact units (e.g., "1d 12h",
     * "2d 14h 30m 12s").
     */
    public static String formatDuration(long totalSeconds, DurationLabels labels) {
        final long clamped = Math.max(0L, totalSeconds);
        final long days = clamped / SECONDS_PER_DAY;
        final long hours = (clamped % SECONDS_PER_DAY) / SECONDS_PER_HOUR;
        final long minutes = (clamped % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE;
        final long seconds = clamped % SECONDS_PER_MINUTE;

        if (days > 0L && hours == 0L && minutes == 0L && seconds == 0L) {
            return days == 1L
                    ? labels.daySingular()
                    : String.format(labels.daysPlural(), days);
        }
        if (hours > 0L && days == 0L && minutes == 0L && seconds == 0L) {
            return hours == 1L
                    ? labels.hourSingular()
                    : String.format(labels.hoursPlural(), hours);
        }
        if (minutes > 0L && days == 0L && hours == 0L && seconds == 0L) {
            return minutes == 1L
                    ? labels.minuteSingular()
                    : String.format(labels.minutesPlural(), minutes);
        }
        if (days == 0L && hours == 0L && minutes == 0L) {
            return seconds == 1L
                    ? labels.secondSingular()
                    : String.format(labels.secondsPlural(), seconds);
        }

        List<String> parts = new ArrayList<>(4);
        if (days > 0L) {
            parts.add(String.format(labels.shortDay(), days));
        }
        if (hours > 0L) {
            parts.add(String.format(labels.shortHour(), hours));
        }
        if (minutes > 0L) {
            parts.add(String.format(labels.shortMinute(), minutes));
        }
        if (seconds > 0L) {
            parts.add(String.format(labels.shortSecond(), seconds));
        }
        return String.join(" ", parts);
    }

    public static synchronized PendingUnlockStatus getPendingUnlockStatus(@Nullable String targetKey, long nowMs) {
        final long remainingMs = getPendingUnlockRemainingMs(targetKey, nowMs);
        if (remainingMs < 0L) {
            return PendingUnlockStatus.NONE;
        }
        return remainingMs == 0L ? PendingUnlockStatus.ELAPSED : PendingUnlockStatus.PENDING;
    }

    /**
     * @return Remaining milliseconds until unlock, {@code 0} if elapsed, or {@code -1} if no timer
     *         has been started for {@code targetKey}. Clamps backward clock jumps so remaining time
     *         never exceeds the configured delay.
     */
    public static synchronized long getPendingUnlockRemainingMs(@Nullable String targetKey, long nowMs) {
        String key = resolvePendingKey(targetKey);
        Map<String, Long> pending = parsePendingUnlocks(SharedSettings.SETTINGS_LOCK_PENDING_UNLOCKS.get());
        Long unlockAtMs = pending.get(key);
        if (unlockAtMs == null) {
            return -1L;
        }
        if (nowMs >= unlockAtMs) {
            return 0L;
        }
        final long maxDelayMs = getDelaySeconds() * MILLIS_PER_SECOND;
        final long remainingMs = unlockAtMs - nowMs;
        if (remainingMs > maxDelayMs) {
            pending.put(key, nowMs + maxDelayMs);
            savePendingUnlocks(pending);
            return maxDelayMs;
        }
        return remainingMs;
    }

    public static synchronized void startPendingUnlock(@Nullable String targetKey, long nowMs) {
        String key = resolvePendingKey(targetKey);
        Map<String, Long> pending = parsePendingUnlocks(SharedSettings.SETTINGS_LOCK_PENDING_UNLOCKS.get());
        final long unlockAtMs = nowMs + getDelaySeconds() * MILLIS_PER_SECOND;
        pending.put(key, unlockAtMs);
        savePendingUnlocks(pending);
    }

    public static synchronized void clearPendingUnlock(@Nullable String targetKey) {
        String key = resolvePendingKey(targetKey);
        Map<String, Long> pending = parsePendingUnlocks(SharedSettings.SETTINGS_LOCK_PENDING_UNLOCKS.get());
        if (pending.remove(key) != null) {
            savePendingUnlocks(pending);
        }
    }

    public static synchronized void clearAllPendingUnlocks() {
        String current = SharedSettings.SETTINGS_LOCK_PENDING_UNLOCKS.get();
        if (current != null && !current.isEmpty()) {
            SharedSettings.SETTINGS_LOCK_PENDING_UNLOCKS.save("");
        }
    }

    public static boolean hasPin() {
        String hash = SharedSettings.SETTINGS_LOCK_PIN_HASH.get();
        return hash != null && !hash.isEmpty();
    }

    /**
     * Validates that the target lock scope can be enabled with the current unlock method and PIN state.
     */
    public static boolean canActivateScope(@Nullable LockScope scope) {
        if (scope == null) {
            return false;
        }
        if (scope == LockScope.OFF) {
            return true;
        }
        if (getUnlockMethod().requiresPin()) {
            return hasPin();
        }
        return true;
    }

    /**
     * Hashes and persists a new PIN.
     */
    public static void savePin(String pin) {
        String hash = SettingsLockCrypto.hashPin(pin);
        SharedSettings.SETTINGS_LOCK_PIN_HASH.save(hash);
    }

    /**
     * Verifies a plaintext PIN against the stored salted hash.
     */
    public static boolean verifyPin(@Nullable String inputPin) {
        return SettingsLockCrypto.verifyPin(inputPin, SharedSettings.SETTINGS_LOCK_PIN_HASH.get());
    }

    public static boolean isFullSettingsUnlocked() {
        return fullSettingsUnlocked;
    }

    public static boolean isKeyUnlocked(@Nullable String key) {
        if (fullSettingsUnlocked) {
            return true;
        }
        String normalized = normalizeKey(key);
        return normalized != null && unlockedPreferenceKeys.contains(normalized);
    }

    public static void markFullSettingsUnlocked() {
        fullSettingsUnlocked = true;
    }

    public static void markKeyUnlocked(@Nullable String key) {
        String normalized = normalizeKey(key);
        if (normalized == null) {
            return;
        }
        if (isProtectedKey(normalized)) {
            fullSettingsUnlocked = true;
        } else {
            unlockedPreferenceKeys.add(normalized);
        }
    }

    /**
     * Clears all in-memory session unlock state.
     */
    public static void lockSession() {
        fullSettingsUnlocked = false;
        unlockedPreferenceKeys.clear();
    }

    /**
     * @return Unmodifiable set of normalized locked preference/screen keys.
     */
    public static Set<String> getLockedKeys() {
        String raw = SharedSettings.SETTINGS_LOCK_KEYS.get();
        if (raw == null) {
            raw = "";
        }
        if (!raw.equals(cachedRawLockedKeys)) {
            cachedRawLockedKeys = raw;
            cachedLockedKeys = parseLockedKeys(raw);
        }
        return cachedLockedKeys;
    }

    public static boolean isKeyLocked(@Nullable String key) {
        String normalized = normalizeKey(key);
        return normalized != null && getLockedKeys().contains(normalized);
    }

    public static void setKeyLocked(@Nullable String key, boolean locked) {
        String normalized = normalizeKey(key);
        if (normalized == null || isProtectedKey(normalized)) {
            return;
        }

        Set<String> updated = new LinkedHashSet<>(getLockedKeys());
        if (locked) {
            updated.add(normalized);
        } else {
            updated.remove(normalized);
        }
        saveLockedKeys(updated);
    }

    public static void setLockedKeys(@Nullable Collection<String> keys) {
        if (keys == null) {
            return;
        }
        Set<String> updated = new LinkedHashSet<>();
        for (String key : keys) {
            String normalized = normalizeKey(key);
            if (normalized != null && !isProtectedKey(normalized)) {
                updated.add(normalized);
            }
        }
        saveLockedKeys(updated);
    }

    /**
     * Returns true if the given key requires passing the active unlock challenge before proceeding.
     */
    public static boolean requiresChallengeForKey(@Nullable String key) {
        if (!isLockActive()) {
            return false;
        }
        if (isFullSettingsUnlocked()) {
            return false;
        }
        if (isProtectedKey(key)) {
            return true;
        }
        if (getLockScope() == LockScope.FULL_SETTINGS) {
            return true;
        }
        return isKeyLocked(key) && !isKeyUnlocked(key);
    }

    /**
     * Returns true if the preference itself or any enclosing PreferenceScreen/PreferenceGroup
     * in {@code root} is configured as locked (ignoring current session unlock state).
     */
    public static boolean isKeyOrAncestorLocked(@Nullable Preference pref, @Nullable PreferenceScreen root) {
        if (!isLockActive() || pref == null) {
            return false;
        }
        if (isKeyLocked(pref.getKey())) {
            return true;
        }
        if (root == null) {
            return false;
        }

        List<String> ancestorKeys = new ArrayList<>();
        if (!collectAncestorKeys(root, pref, ancestorKeys)) {
            return false;
        }
        for (String ancestorKey : ancestorKeys) {
            if (isKeyLocked(ancestorKey)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the key that triggers an unlock challenge for {@code pref} (either the preference's own key,
     * a protected key, or a locked ancestor screen key), or {@code null} if no challenge is required.
     */
    @Nullable
    public static String findChallengeTargetKey(@Nullable Preference pref, @Nullable PreferenceScreen root) {
        return findChallengeTargetKey(pref, root, null);
    }

    /**
     * Returns the key that triggers an unlock challenge for {@code pref}, additionally checking any
     * pre-collected {@code navigationKeys} (such as from settings search), or {@code null} if unlocked.
     */
    @Nullable
    public static String findChallengeTargetKey(@Nullable Preference pref,
                                                @Nullable PreferenceScreen root,
                                                @Nullable List<String> navigationKeys) {
        if (!isLockActive() || pref == null) {
            return null;
        }
        if (isFullSettingsUnlocked()) {
            return null;
        }
        if (pref instanceof ImportExportPreference) {
            return IMPORT_EXPORT_KEY;
        }

        String key = pref.getKey();
        if (isProtectedKey(key)) {
            return normalizeKey(key);
        }
        if (getLockScope() == LockScope.FULL_SETTINGS) {
            String normalized = normalizeKey(key);
            return normalized != null ? normalized : LOCK_SCREEN_KEY;
        }
        if (isKeyLocked(key) && !isKeyUnlocked(key)) {
            return normalizeKey(key);
        }

        if (navigationKeys != null) {
            for (String navKey : navigationKeys) {
                String normalizedNavKey = normalizeKey(navKey);
                if (normalizedNavKey != null && requiresChallengeForKey(normalizedNavKey)) {
                    return normalizedNavKey;
                }
            }
        }

        if (root != null) {
            List<String> ancestorKeys = new ArrayList<>();
            if (collectAncestorKeys(root, pref, ancestorKeys)) {
                for (String ancestorKey : ancestorKeys) {
                    if (isProtectedKey(ancestorKey)) {
                        return normalizeKey(ancestorKey);
                    }
                    if (isKeyLocked(ancestorKey) && !isKeyUnlocked(ancestorKey)) {
                        return normalizeKey(ancestorKey);
                    }
                }
            }
        }

        return null;
    }

    /**
     * @return True if {@code key} belongs to lock management or import/export protection.
     */
    public static boolean isProtectedKey(@Nullable String key) {
        String normalized = normalizeKey(key);
        if (normalized == null) {
            return false;
        }
        return normalized.startsWith(LOCK_KEY_PREFIX) || LOCKED_KEYS_PROTECTED.contains(normalized);
    }

    /**
     * Strips runtime sorting suffixes added by {@code PreferenceScreenPreference.Sorting}.
     */
    @Nullable
    public static String normalizeKey(@Nullable String key) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        for (String suffix : SORT_SUFFIXES) {
            if (key.endsWith(suffix)) {
                return key.substring(0, key.length() - suffix.length());
            }
        }
        return key;
    }

    private static boolean collectAncestorKeys(PreferenceGroup group, Preference target, List<String> ancestorKeys) {
        for (int i = 0, count = group.getPreferenceCount(); i < count; i++) {
            Preference child = group.getPreference(i);
            if (child == null) {
                continue;
            }
            if (child == target) {
                return true;
            }
            if (child instanceof PreferenceGroup subGroup) {
                final int sizeBefore = ancestorKeys.size();
                String key = normalizeKey(subGroup.getKey());
                if (key != null) {
                    ancestorKeys.add(key);
                }
                if (collectAncestorKeys(subGroup, target, ancestorKeys)) {
                    return true;
                }
                while (ancestorKeys.size() > sizeBefore) {
                    ancestorKeys.remove(ancestorKeys.size() - 1);
                }
            }
        }
        return false;
    }

    private static Set<String> parseLockedKeys(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> keys = new LinkedHashSet<>();
        for (String line : raw.split("[\r\n,]+")) {
            String normalized = normalizeKey(line.trim());
            if (normalized != null && !isProtectedKey(normalized)) {
                keys.add(normalized);
            }
        }
        return Collections.unmodifiableSet(keys);
    }

    private static void saveLockedKeys(Set<String> keys) {
        String raw = String.join("\n", keys);
        cachedRawLockedKeys = raw;
        cachedLockedKeys = Collections.unmodifiableSet(new LinkedHashSet<>(keys));
        SharedSettings.SETTINGS_LOCK_KEYS.save(raw);
    }

    private static String resolvePendingKey(@Nullable String targetKey) {
        String normalized = normalizeKey(targetKey);
        return normalized != null ? normalized : LOCK_SCREEN_KEY;
    }

    private static Map<String, Long> parsePendingUnlocks(@Nullable String raw) {
        Map<String, Long> map = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) {
            return map;
        }
        for (String line : raw.split("[\r\n]+")) {
            final int separator = line.lastIndexOf('=');
            if (separator <= 0 || separator >= line.length() - 1) {
                continue;
            }
            String key = normalizeKey(line.substring(0, separator).trim());
            if (key == null) {
                continue;
            }
            String valueText = line.substring(separator + 1).trim();
            try {
                final long unlockAtMs = Long.parseLong(valueText);
                if (unlockAtMs > 0L) {
                    map.put(key, unlockAtMs);
                }
            } catch (NumberFormatException ex) {
                Logger.printException(() -> "Invalid pending unlock timestamp for key: " + key, ex);
            }
        }
        return map;
    }

    private static void savePendingUnlocks(Map<String, Long> pending) {
        if (pending.isEmpty()) {
            SharedSettings.SETTINGS_LOCK_PENDING_UNLOCKS.save("");
            return;
        }
        List<String> lines = new ArrayList<>(pending.size());
        for (Map.Entry<String, Long> entry : pending.entrySet()) {
            lines.add(entry.getKey() + "=" + entry.getValue());
        }
        SharedSettings.SETTINGS_LOCK_PENDING_UNLOCKS.save(String.join("\n", lines));
    }
}
