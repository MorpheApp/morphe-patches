/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;

/**
 * Serves files of the app as read-only {@code content://} URIs, to share them with
 * {@link android.content.Intent#ACTION_SEND} without the FileProvider of AndroidX.
 */
public abstract class ReadOnlyFileProvider extends ContentProvider {

    private static final String[] DEFAULT_COLUMNS = {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};

    private final String mimeType;

    protected ReadOnlyFileProvider(String mimeType) {
        this.mimeType = mimeType;
    }

    protected static Uri createUri(Context context, String authoritySuffix, File file) {
        return new Uri.Builder()
                .scheme("content")
                .authority(context.getPackageName() + authoritySuffix)
                .appendPath(file.getName())
                .build();
    }

    /**
     * @param name Last part of the path of the URI. Comes from another app, so it can be anything.
     * @throws FileNotFoundException If it is not the name of a shared file.
     */
    protected abstract File getSharedFile(String name) throws FileNotFoundException;

    private File getSharedFile(Uri uri) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name == null) {
            throw new FileNotFoundException("No file name: " + uri);
        }
        return getSharedFile(name);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection,
                        @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        File file;
        try {
            file = getSharedFile(uri);
        } catch (FileNotFoundException ex) {
            Logger.printInfo(() -> "Shared file not found", ex);
            return null;
        }

        List<String> columns = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        for (String column : projection != null ? projection : DEFAULT_COLUMNS) {
            if (OpenableColumns.DISPLAY_NAME.equals(column)) {
                columns.add(column);
                values.add(file.getName());
            } else if (OpenableColumns.SIZE.equals(column)) {
                columns.add(column);
                values.add(file.length());
            }
        }
        MatrixCursor cursor = new MatrixCursor(columns.toArray(new String[0]), 1);
        cursor.addRow(values);
        return cursor;
    }

    @Override
    public String getType(@NonNull Uri uri) {
        return mimeType;
    }

    @Nullable
    @Override
    public ParcelFileDescriptor openFile(@NonNull Uri uri, @NonNull String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) {
            throw new SecurityException("Shared files are read-only");
        }
        return ParcelFileDescriptor.open(getSharedFile(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String selection, @Nullable String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues values, @Nullable String selection,
                      @Nullable String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }
}
