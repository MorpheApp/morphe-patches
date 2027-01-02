/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

import app.morphe.extension.music.shared.ReadOnlyFileProvider;

/**
 * Serves rendered lyrics share PNG cards from {@code cacheDir/lyrics_share/}.
 */
public final class LyricsShareImageProvider extends ReadOnlyFileProvider {

    public static final String AUTHORITY_SUFFIX = ".morphe.lyricsshare";
    private static final String SHARE_DIR_NAME = "lyrics_share";

    public LyricsShareImageProvider() {
        super("image/png");
    }

    public static Uri uriForFile(Context context, File file) {
        return createUri(context, AUTHORITY_SUFFIX, file);
    }

    @Override
    protected File getSharedFile(String name) throws FileNotFoundException {
        Context context = getContext();
        if (context == null) {
            throw new FileNotFoundException("Provider context unavailable");
        }
        if (name.contains("/") || name.contains("..") || !name.endsWith(".png")) {
            throw new FileNotFoundException("Invalid share image path: " + name);
        }
        File target = getTarget(context, name);
        if (!target.isFile()) {
            throw new FileNotFoundException("Share image not found: " + name);
        }
        return target;
    }

    private static File getTarget(Context context, String name) throws FileNotFoundException {
        File baseDir = new File(context.getCacheDir(), SHARE_DIR_NAME);
        File target = new File(baseDir, name);
        try {
            String baseCanonical = baseDir.getCanonicalPath();
            String targetCanonical = target.getCanonicalPath();
            if (!targetCanonical.startsWith(baseCanonical + File.separator)) {
                throw new SecurityException("Path traversal blocked");
            }
        } catch (IOException ex) {
            throw new FileNotFoundException("Canonical path check failed");
        }
        return target;
    }
}
