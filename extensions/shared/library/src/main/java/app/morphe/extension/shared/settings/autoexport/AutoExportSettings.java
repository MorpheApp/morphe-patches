/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/issues/6315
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

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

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
 * The file holds the same JSON as the settings import and export, so it can be imported again.
 * The file is replaced, and the previous content is kept in a backup file.
 */
@SuppressWarnings("unused")
public final class AutoExportSettings {

    /**
     * Time to wait before writing the file, so dragging a slider is one write.
     */
    private static final long WRITE_DELAY_MS = 1500;

    private static final Handler handler = new Handler(Looper.getMainLooper());

    /**
     * The listener is held by this class, because SharedPreferences only holds listeners weakly.
     */
    private static final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener =
            (preferences, key) -> {
                if (SharedSettings.AUTO_EXPORT_FOLDER.key.equals(key)) return;
                scheduleWrite();
            };

    /**
     * The number of the last write that was asked for.
     */
    private static final AtomicInteger writeNumber = new AtomicInteger();

    private static final Runnable writeTask = () -> {
        final String snapshot = createSnapshot();
        if (snapshot == null) return;
        final int number = writeNumber.incrementAndGet();
        Utils.runOnBackgroundThread(() -> writeFile(snapshot, number));
    };

    /**
     * The number of the write that wrote the file last.
     */
    private static int writtenNumber;

    /**
     * Only one write at a time, so a slow write cannot put older settings back into the file.
     */
    private static final Object writeLock = new Object();

    private static boolean listenerRegistered;

    /**
     * If the last write failed, so the settings row can show it.
     */
    private static volatile boolean writeFailed;

    private AutoExportSettings() {}

    /**
     * @return The app name used in the name of the settings file, such as "YouTube Music".
     */
    @SuppressWarnings("SameReturnValue")
    private static String getAppName() {
        return ""; // Value is replaced during patching.
    }

    /**
     * Injection point.
     * <p>
     * Does nothing when the user did not pick a folder, so the app does no extra work.
     */
    public static void registerIfEnabled() {
        try {
            if (SharedSettings.AUTO_EXPORT_FOLDER.get().isEmpty()) return;

            registerListener();
            // The file may have been changed, deleted or emptied outside the app.
            scheduleWrite();
        } catch (Exception ex) {
            Logger.printException(() -> "registerIfEnabled failure", ex);
        }
    }

    /**
     * Writes the settings file before the app restarts, so the last change is not lost.
     *
     * @param then Run after the file is written.
     */
    public static void flush(Runnable then) {
        handler.removeCallbacks(writeTask);

        final String snapshot = createSnapshot();
        if (snapshot == null) {
            then.run();
            return;
        }

        final int number = writeNumber.incrementAndGet();
        Utils.runOnBackgroundThread(() -> {
            writeFile(snapshot, number);
            Utils.runOnMainThread(then);
        });
    }

    /**
     * Called when the user picked the folder the settings file is written to.
     *
     * @param activity The activity the dialog is shown in.
     * @param tree     The folder the user picked.
     */
    public static void onFolderPicked(Activity activity, Uri tree) {
        try {
            DocumentTree.takePermission(tree);
            final String folder = tree.toString();

            Utils.runOnBackgroundThread(() -> {
                try {
                    final Uri file = DocumentTree.findFile(folder, settingsFileName());
                    String text = null;
                    if (file != null) {
                        try {
                            text = DocumentTree.readText(file);
                        } catch (IOException ex) {
                            Logger.printException(() -> "Reading the settings file failure", ex);
                        }
                    }
                    final String existing = text;
                    Utils.runOnMainThread(() -> askWhatToDo(activity, folder, file != null, existing));
                } catch (Exception ex) {
                    Logger.printException(() -> "onFolderPicked failure", ex);
                    Utils.runOnMainThread(() -> Utils.showToastLong(str("morphe_auto_export_write_failed")));
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onFolderPicked failure", ex);
        }
    }

    /**
     * Turns auto-export off and releases the folder.
     */
    public static void disable() {
        final String folder = SharedSettings.AUTO_EXPORT_FOLDER.get();

        SharedSettings.AUTO_EXPORT_FOLDER.save("");
        handler.removeCallbacks(writeTask);
        unregisterListener();

        if (!folder.isEmpty()) {
            releasePermission(folder);
        }
    }

    /**
     * @return The summary of the settings row.
     */
    public static String getStatus() {
        final String folder = SharedSettings.AUTO_EXPORT_FOLDER.get();
        if (folder.isEmpty()) return str("morphe_auto_export_summary_off");
        if (writeFailed) return str("morphe_auto_export_write_failed");
        return str("morphe_auto_export_summary_location", DocumentTree.getLabel(folder));
    }

    /**
     * Asks what to do with the settings file that is already in the picked folder.
     * Nothing is written before the user answered.
     */
    private static void askWhatToDo(Activity activity, String folder, boolean fileExists,
                                    @Nullable String existing) {
        try {
            if (!fileExists) {
                arm(folder);
                return;
            }

            final String importable = existing;
            if (importable != null && AutoExportSnapshot.isImportable(importable, AutoExportSettings::isKnownKey)) {
                new CustomDialog.Builder(activity)
                        .setTitle(str("morphe_auto_export_existing_title"))
                        .setMessage(str("morphe_auto_export_existing_message", settingsFileName()))
                        .setOkButton(str("morphe_auto_export_import"),
                                () -> importSettings(activity, folder, importable))
                        .setNeutralButton(str("morphe_auto_export_overwrite"), () -> arm(folder))
                        .setCancelButton(() -> cancel(folder))
                        .show();
            } else {
                // A file that is empty or cannot be read is never imported,
                // because importing it resets every setting it does not hold to its default.
                new CustomDialog.Builder(activity)
                        .setTitle(str("morphe_auto_export_existing_title"))
                        .setMessage(str("morphe_auto_export_unreadable_message", settingsFileName()))
                        .setOkButton(str("morphe_auto_export_overwrite"), () -> arm(folder))
                        .setCancelButton(() -> cancel(folder))
                        .show();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "askWhatToDo failure", ex);
        }
    }

    /**
     * Applies the settings of the file and writes the folder.
     */
    private static void importSettings(Activity activity, String folder, String existing) {
        try {
            if (Setting.importFromJSON(activity, existing)) {
                // A setting that needs the app to restart was changed.
                AbstractPreferenceFragment.setRestartNeeded();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Importing the settings file failure", ex);
            Utils.showToastLong(str("morphe_auto_export_import_failed"));
        }
        arm(folder);
    }

    /**
     * Starts writing the settings to the folder.
     */
    private static void arm(String folder) {
        final String previous = SharedSettings.AUTO_EXPORT_FOLDER.get();

        SharedSettings.AUTO_EXPORT_FOLDER.save(folder);
        if (!previous.isEmpty() && !previous.equals(folder)) {
            releasePermission(previous);
        }

        registerListener();
        scheduleWrite();
    }

    /**
     * Called when the user did not want the folder they picked.
     */
    private static void cancel(String folder) {
        if (!SharedSettings.AUTO_EXPORT_FOLDER.get().equals(folder)) {
            releasePermission(folder);
        }
    }

    private static void scheduleWrite() {
        handler.removeCallbacks(writeTask);
        handler.postDelayed(writeTask, WRITE_DELAY_MS);
    }

    /**
     * @return The settings as JSON, or null if auto-export is off.
     */
    @Nullable
    private static String createSnapshot() {
        if (SharedSettings.AUTO_EXPORT_FOLDER.get().isEmpty()) return null;
        return AutoExportSnapshot.toJson(Setting.exportToJson(null));
    }

    /**
     * Writes the settings file, if the file does not hold the settings already.
     *
     * @param snapshot The settings to write.
     * @param number   The number of this write. A write that is older than the one that wrote the
     *                 file last is skipped, so a slow write cannot put older settings back.
     */
    private static void writeFile(String snapshot, int number) {
        synchronized (writeLock) {
            if (number < writtenNumber) return;
            writtenNumber = number;

            try {
                final String folder = SharedSettings.AUTO_EXPORT_FOLDER.get();
                if (folder.isEmpty()) return;

                final Uri file = DocumentTree.findFile(folder, settingsFileName());
                final String existing = file == null ? null : DocumentTree.readText(file);

                if (AutoExportSnapshot.isSameContent(existing, snapshot)) {
                    writeFailed = false;
                    return;
                }

                if (existing != null) {
                    // The previous settings are kept, so a change that is regretted can be restored.
                    DocumentTree.writeText(DocumentTree.findOrCreateFile(folder, backupFileName()), existing);
                }

                final Uri target = file == null ? DocumentTree.findOrCreateFile(folder, settingsFileName()) : file;
                DocumentTree.writeText(target, snapshot);

                writeFailed = false;
            } catch (Exception ex) {
                Logger.printException(() -> "Writing the settings file failure", ex);
                showWriteFailure();
            }
        }
    }

    private static void showWriteFailure() {
        final boolean firstFailure = !writeFailed;
        writeFailed = true;
        if (!firstFailure) return;

        Utils.runOnMainThread(() -> Utils.showToastLong(str("morphe_auto_export_write_failed")));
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

    /**
     * @return If the key is a setting of this app.
     */
    private static boolean isKnownKey(String key) {
        // The export drops the "morphe_" prefix of the setting keys.
        return Setting.getSettingFromPath(key) != null
                || Setting.getSettingFromPath("morphe_" + key) != null;
    }

    private static void releasePermission(String folder) {
        try {
            DocumentTree.releasePermission(folder);
        } catch (Exception ex) {
            Logger.printException(() -> "Releasing the folder permission failure", ex);
        }
    }

    private static String settingsFileName() {
        return AutoExportSnapshot.settingsFileName(getAppName());
    }

    private static String backupFileName() {
        return AutoExportSnapshot.backupFileName(getAppName());
    }
}
