/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6346
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.autoexport;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.Iterator;
import java.util.concurrent.atomic.AtomicReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.utils.DocumentTree;

/**
 * Writes the Morphe settings to a file in a folder the user picked, every time a setting changes.
 * <p>
 * The file holds the same text as the settings export, so it can be imported again.
 * The previous content of the file is kept in a second file.
 */
@SuppressWarnings("unused")
public final class AutoExportSettings {

    /**
     * Time to wait before writing the file, so dragging a slider is one write.
     */
    private static final long WRITE_DELAY_MS = 1500;

    private static final Handler handler = new Handler(Looper.getMainLooper());

    /**
     * Held by this class, because SharedPreferences only holds listeners weakly.
     */
    private static final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener =
            (preferences, key) -> {
                Setting<?> setting = key == null ? null : Setting.getSettingFromPath(key);
                if (setting != null && setting.importExport != Setting.ImportExport.EXCLUDE) {
                    scheduleWrite();
                }
            };

    /**
     * The settings that are not written yet. Only the newest settings are written,
     * so a slow write cannot put older settings back into the file.
     */
    private static final AtomicReference<String> pendingSettings = new AtomicReference<>();

    private static final Runnable writeTask = () -> {
        // The export callbacks must run on the main thread.
        pendingSettings.set(Setting.exportToJson(null));
        Utils.runOnBackgroundThread(AutoExportSettings::writeFile);
    };

    private static final Object writeLock = new Object();

    private static boolean listenerRegistered;

    /**
     * If the last write failed, so the settings row can show it.
     */
    private static volatile boolean writeFailed;

    private AutoExportSettings() {}

    /**
     * Injection point.
     * <p>
     * Does nothing if the user did not pick a folder.
     */
    public static void registerIfEnabled() {
        try {
            if (SharedSettings.AUTO_EXPORT_FOLDER.get().isEmpty()) return;

            registerListener();
            // The last change may not have been written before the app closed,
            // or the file may have been changed outside the app.
            scheduleWrite();
        } catch (Exception ex) {
            Logger.printException(() -> "registerIfEnabled failure", ex);
        }
    }

    /**
     * Called when the user picked the folder to write the settings file to.
     */
    static void onFolderPicked(Activity activity, Uri tree) {
        try {
            DocumentTree.takePermission(tree);
            final String folder = tree.toString();

            Utils.runOnBackgroundThread(() -> {
                try {
                    Uri file = DocumentTree.findFile(folder, settingsFileName());
                    if (file == null) {
                        Utils.runOnMainThread(() -> enable(folder));
                        return;
                    }

                    String text = null;
                    try {
                        text = DocumentTree.readText(file);
                    } catch (Exception ex) {
                        Logger.printException(() -> "Could not read the settings file", ex);
                    }
                    final String existing = text;
                    Utils.runOnMainThread(() -> askWhatToDoWithFile(activity, folder, existing));
                } catch (Exception ex) {
                    Logger.printException(() -> "onFolderPicked background failure", ex);
                    Utils.showToastLong(str("morphe_auto_export_write_failed"));
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onFolderPicked failure", ex);
        }
    }

    /**
     * Turns auto-export off and releases the folder.
     */
    static void disable() {
        final String folder = SharedSettings.AUTO_EXPORT_FOLDER.get();

        SharedSettings.AUTO_EXPORT_FOLDER.resetToDefault();
        handler.removeCallbacks(writeTask);
        unregisterListener();

        if (!folder.isEmpty()) {
            releasePermission(folder);
        }
    }

    /**
     * @return The summary of the settings row.
     */
    static String getStatus() {
        final String folder = SharedSettings.AUTO_EXPORT_FOLDER.get();
        if (folder.isEmpty()) return str("morphe_auto_export_summary_off");
        if (writeFailed) return str("morphe_auto_export_write_failed");
        return str("morphe_auto_export_summary_location", DocumentTree.getLabel(folder));
    }

    /**
     * Asks what to do with the settings file that is already in the picked folder.
     * Nothing is written before the user answers.
     *
     * @param existing The content of the file, or null if it could not be read.
     */
    private static void askWhatToDoWithFile(Activity activity, String folder, @Nullable String existing) {
        try {
            CustomDialog.Builder builder = new CustomDialog.Builder(activity)
                    .setTitle(str("morphe_auto_export_existing_title"))
                    .setCancelButton(() -> {
                        if (!SharedSettings.AUTO_EXPORT_FOLDER.get().equals(folder)) {
                            releasePermission(folder);
                        }
                    });

            if (existing != null && isImportable(existing)) {
                builder.setMessage(str("morphe_auto_export_existing_message", settingsFileName()))
                        .setOkButton(str("morphe_auto_export_import"), () -> {
                            if (Setting.importFromJSON(activity, existing)) {
                                AbstractPreferenceFragment.setRestartNeeded();
                            }
                            enable(folder);
                        })
                        .setNeutralButton(str("morphe_auto_export_overwrite"), () -> enable(folder));
            } else {
                builder.setMessage(str("morphe_auto_export_unreadable_message", settingsFileName()))
                        .setOkButton(str("morphe_auto_export_overwrite"), () -> enable(folder));
            }

            builder.show();
        } catch (Exception ex) {
            Logger.printException(() -> "askWhatToDoWithFile failure", ex);
        }
    }

    /**
     * Importing resets every setting the text does not hold, so text that is
     * not valid or holds no setting of this app is never imported.
     */
    private static boolean isImportable(String text) {
        JSONObject json = AbstractPreferenceFragment.parseSettingsText(text);
        if (json == null) return false;

        for (Iterator<String> keys = json.keys(); keys.hasNext(); ) {
            String key = keys.next();
            // The export removes the optional "morphe_" prefix of the keys.
            if (Setting.getSettingFromPath(key) != null || Setting.getSettingFromPath("morphe_" + key) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * Starts writing the settings to the folder.
     */
    private static void enable(String folder) {
        final String previous = SharedSettings.AUTO_EXPORT_FOLDER.get();

        SharedSettings.AUTO_EXPORT_FOLDER.save(folder);
        if (!previous.isEmpty() && !previous.equals(folder)) {
            releasePermission(previous);
        }

        registerListener();
        scheduleWrite();
    }

    private static void scheduleWrite() {
        handler.removeCallbacks(writeTask);
        handler.postDelayed(writeTask, WRITE_DELAY_MS);
    }

    /**
     * Writes the pending settings, if the file does not hold them already.
     */
    private static void writeFile() {
        synchronized (writeLock) {
            final String settings = pendingSettings.getAndSet(null);
            if (settings == null) return;

            try {
                final String folder = SharedSettings.AUTO_EXPORT_FOLDER.get();
                if (folder.isEmpty()) return;

                Uri file = DocumentTree.findFile(folder, settingsFileName());
                if (file == null) {
                    file = DocumentTree.createFile(folder, null, settingsFileName(), null);
                } else {
                    String existing = DocumentTree.readText(file);
                    if (existing.equals(settings)) {
                        writeFailed = false;
                        return;
                    }
                    // Keep the previous settings, so an unwanted change can be undone.
                    DocumentTree.writeText(DocumentTree.findOrCreateFile(folder, previousFileName()), existing);
                }
                DocumentTree.writeText(file, settings);

                writeFailed = false;
            } catch (Exception ex) {
                Logger.printException(() -> "Could not write the settings file", ex);
                if (!writeFailed) {
                    writeFailed = true;
                    Utils.showToastLong(str("morphe_auto_export_write_failed"));
                }
            }
        }
    }

    private static void registerListener() {
        if (listenerRegistered) return;

        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        listenerRegistered = true;
    }

    private static void unregisterListener() {
        if (!listenerRegistered) return;

        Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener);
        listenerRegistered = false;
    }

    private static void releasePermission(String folder) {
        try {
            DocumentTree.releasePermission(folder);
        } catch (Exception ex) {
            Logger.printException(() -> "releasePermission failure", ex);
        }
    }

    /**
     * Uses the app name, so different apps and app clones can use the same folder.
     */
    private static String settingsFileName() {
        return Utils.getApplicationName().replaceAll("\\s+", "_") + "_Settings.txt";
    }

    private static String previousFileName() {
        return Utils.getApplicationName().replaceAll("\\s+", "_") + "_Settings_previous.txt";
    }
}
