/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.DebugLevel;

/**
 * A minimal fake Android {@link Context} for unit tests of code that needs {@link Utils#getContext()},
 * such as anything that reads or saves a setting.
 *
 * <p>{@link #bootstrap()} installs an in-memory {@link SharedPreferences} and a temporary files
 * directory once per JVM. Call it from a {@code @BeforeClass} before the first use of a setting,
 * so the static initializer of the settings finds the context.
 */
@SuppressWarnings({"deprecation", "unchecked"})
public final class TestEnvironment {

    /**
     * What was sent with {@link Context#sendBroadcast(Intent)}.
     */
    public static final List<Intent> broadcasts = new ArrayList<>();

    private static boolean bootstrapped;

    private TestEnvironment() {
    }

    /**
     * Installs the fake context if not already done. Safe to call repeatedly and from any thread.
     */
    public static synchronized void bootstrap() {
        if (bootstrapped) {
            return;
        }

        try {
            FakeContext context = new FakeContext(Files.createTempDirectory("morphe-test").toFile());

            // Utils.setContext() logs before it sets the context, and the logger reads its settings.
            // The settings need the context when they are loaded, so set the context field first.
            Field contextField = Utils.class.getDeclaredField("context");
            contextField.setAccessible(true);
            contextField.set(null, context);

            Utils.setContext(context);
        } catch (Exception ex) {
            throw new RuntimeException("Could not install the fake context", ex);
        }

        // The mockable android.jar stubs Resources.getSystem() to null, which makes
        // Utils.isDarkModeEnabled() throw. Static initializers of settings read it, so pin the value.
        Utils.setIsDarkModeEnabled(false);
        // Showing a toast needs the main looper, which the mockable android.jar stubs to null.
        BaseSettings.DEBUG_TOAST_ON_ERROR.save(false);
        // Without a context everything is logged. Keep that, as other tests of the same JVM read the log.
        BaseSettings.DEBUG_LEVEL.save(DebugLevel.DEBUG);
        bootstrapped = true;
    }

    private static final class FakeContext extends ContextWrapper {
        private final File filesDir;
        private final File noBackupDir;
        private final Map<String, FakeSharedPreferences> prefs = new HashMap<>();

        FakeContext(File filesDir) {
            // The mockable android jar does not use the base, and every method we need is overridden.
            super(null);
            this.filesDir = filesDir;
            this.noBackupDir = new File(filesDir.getParentFile(), "no_backup_" + filesDir.getName());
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
        public File getNoBackupFilesDir() {
            return noBackupDir;
        }

        @Override
        public File getCacheDir() {
            return filesDir;
        }

        @Override
        public File getExternalFilesDir(String type) {
            return filesDir;
        }

        @Override
        public String getPackageName() {
            return "app.morphe.test";
        }

        @Override
        public void sendBroadcast(Intent intent) {
            broadcasts.add(intent);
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
        public Context createPackageContext(String packageName, int flags) {
            return this;
        }

        /**
         * A bare {@link Resources}, so static initializers can look up resource ids. The mockable
         * jar stubs {@code Resources.getIdentifier()} to return {@code 0}, which is the value of
         * a resource that is not found.
         */
        @Override
        public Resources getResources() {
            return new Resources(null, null, null);
        }
    }

    /** In-memory {@link SharedPreferences} with a working {@link FakeEditor}. */
    private static final class FakeSharedPreferences implements SharedPreferences {
        private final Map<String, Object> map = new HashMap<>();
        private final Set<OnSharedPreferenceChangeListener> listeners = new HashSet<>();

        @Override
        public String getString(String key, String defValue) {
            Object value = map.get(key);
            return value instanceof String ? (String) value : defValue;
        }

        @Override
        public Set<String> getStringSet(String key, Set<String> defValues) {
            Object value = map.get(key);
            return value instanceof Set ? (Set<String>) value : defValues;
        }

        @Override
        public int getInt(String key, int defValue) {
            Object value = map.get(key);
            return value instanceof Integer ? (Integer) value : defValue;
        }

        @Override
        public long getLong(String key, long defValue) {
            Object value = map.get(key);
            return value instanceof Long ? (Long) value : defValue;
        }

        @Override
        public float getFloat(String key, float defValue) {
            Object value = map.get(key);
            return value instanceof Float ? (Float) value : defValue;
        }

        @Override
        public boolean getBoolean(String key, boolean defValue) {
            Object value = map.get(key);
            return value instanceof Boolean ? (Boolean) value : defValue;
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
        public void registerOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) {
            listeners.add(listener);
        }

        @Override
        public void unregisterOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) {
            listeners.remove(listener);
        }

        void applyChanges(Map<String, Object> changes, Set<String> removals) {
            map.putAll(changes);
            removals.forEach(map::remove);
            for (OnSharedPreferenceChangeListener listener : new ArrayList<>(listeners)) {
                for (String key : changes.keySet()) {
                    notify(listener, key);
                }
                for (String key : removals) {
                    notify(listener, key);
                }
            }
        }

        private void notify(OnSharedPreferenceChangeListener listener, String key) {
            try {
                listener.onSharedPreferenceChanged(this, key);
            } catch (Exception ignored) {
                // UI listeners call Utils.runOnMainThreadNowOrLater, which throws a
                // NullPointerException in the mockable jar as Looper.getMainLooper() returns null.
                // The setting value is already stored, so the exception is safe to swallow.
            }
        }
    }

    /** {@link SharedPreferences.Editor} that stages changes until {@code apply}/{@code commit}. */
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
            return this;
        }

        @Override
        public boolean commit() {
            if (cleared) {
                owner.map.clear();
            } else {
                owner.applyChanges(changes, removals);
            }
            changes.clear();
            removals.clear();
            cleared = false;
            return true;
        }

        @Override
        public void apply() {
            commit();
        }
    }
}
