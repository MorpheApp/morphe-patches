/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.lock;

import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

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

    private static final int MIN_DELAY_SECONDS = 1;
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
            PREF_KEY_SET_PIN,
            PREF_KEY_MANAGE_KEYS,
            PREF_KEY_LOCK_NOW
    );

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
        return Math.max(MIN_DELAY_SECONDS, SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.get());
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
}
