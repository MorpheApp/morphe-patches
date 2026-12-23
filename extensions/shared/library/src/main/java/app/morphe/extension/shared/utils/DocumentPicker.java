/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import androidx.annotation.Nullable;

import java.util.Locale;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;

/**
 * Picks a file with the system file picker, for preferences of the Morphe settings.
 */
@SuppressWarnings("deprecation")
public final class DocumentPicker {

    public static final String MIME_TYPE_ANY = "*/*";

    private DocumentPicker() {
    }

    /**
     * Opens the file picker. The settings fragment gets the result with the request code.
     * <p>
     * Not all document providers report a font MIME type for font files, so to pick a font use
     * {@link #MIME_TYPE_ANY} and check the file after.
     *
     * @param extraMimeTypes MIME types to limit {@link #MIME_TYPE_ANY} to, or none for all files.
     */
    public static void open(int requestCode, String mimeType, String... extraMimeTypes) {
        AbstractPreferenceFragment fragment = AbstractPreferenceFragment.instance.get();
        if (fragment == null) {
            Logger.printException(() -> "No settings fragment to open the file picker");
            return;
        }

        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mimeType);
        if (extraMimeTypes.length != 0) {
            intent.putExtra(Intent.EXTRA_MIME_TYPES, extraMimeTypes);
        }

        try {
            fragment.startActivityForResult(intent, requestCode);
        } catch (ActivityNotFoundException ex) {
            Logger.printException(() -> "No file picker found", ex);
        }
    }

    /**
     * @return The file the user picked, or null if the picker was closed without one.
     */
    @Nullable
    public static Uri getPickedFile(int resultCode, @Nullable Intent data) {
        return resultCode == Activity.RESULT_OK && data != null
                ? data.getData()
                : null;
    }

    public interface FileImporter {
        /**
         * Called off the main thread.
         *
         * @return If the file could be imported.
         */
        boolean importFile(Context context, Uri uri, @Nullable String fileName);
    }

    /**
     * Imports the file the user picked, or does nothing if the picker was closed without one.
     *
     * @param onImported     Called on the main thread with the name of the file, if it was imported.
     * @param invalidMessage Shown if the file was not imported.
     */
    public static void importPickedFile(Context context, int resultCode, @Nullable Intent data,
                                        FileImporter importer, Consumer<String> onImported,
                                        String invalidMessage) {
        Uri uri = getPickedFile(resultCode, data);
        if (uri == null) {
            return;
        }

        Context appContext = context.getApplicationContext();
        // Off the main thread, because the document provider can download the file first.
        Utils.runOnBackgroundThread(() -> {
            String fileName = getFileName(appContext, uri);
            final boolean imported = importer.importFile(appContext, uri, fileName);

            Utils.runOnMainThread(() -> {
                try {
                    if (imported) {
                        onImported.accept(fileName);
                    } else {
                        Utils.showToastLong(invalidMessage);
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "importPickedFile failure", ex);
                }
            });
        });
    }

    /**
     * @return The name of a picked file, or the end of its uri if the document provider gives no name.
     */
    @Nullable
    public static String getFileName(Context context, Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.isEmpty()) {
                    return name;
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not query file name: " + uri, ex);
        }

        return uri.getLastPathSegment();
    }

    public static boolean isFontFileName(@Nullable String fileName) {
        if (fileName == null) return false;

        String lowerCaseName = fileName.toLowerCase(Locale.ENGLISH);
        return lowerCaseName.endsWith(".ttf") || lowerCaseName.endsWith(".otf");
    }
}
