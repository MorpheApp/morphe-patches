/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileNotFoundException;

import app.morphe.extension.music.shared.ReadOnlyFileProvider;

/** Serves the saved debug log files, for the share dialog. */
public final class CrossfadeLogProvider extends ReadOnlyFileProvider {

    /** Must match the authority in CrossfadePatch.kt. */
    private static final String AUTHORITY_SUFFIX = ".morphe.crossfadelog";

    public CrossfadeLogProvider() {
        super("text/plain");
    }

    public static Uri uriFor(Context context, File file) {
        return createUri(context, AUTHORITY_SUFFIX, file);
    }

    @Override
    protected File getSharedFile(String name) throws FileNotFoundException {
        File[] saved = CrossfadeLog.saved();
        if (saved.length > 0) {
            File shared = CrossfadeLog.shared(saved[0]);
            if (shared.getName().equals(name) && shared.isFile()) return shared;
        }
        throw new FileNotFoundException("No debug log file: " + name);
    }
}
