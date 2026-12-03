/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.patches;

import java.util.List;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class VideoFormat {

    /**
     * Interface to use obfuscated methods.
     */
    public interface FormatInterface {
        // Methods are added during patching.
        String patch_getMimeType();
        int patch_getWidth();
        int patch_getHeight();
        int patch_getItag();
    }

    /**
     * Injection point.
     */
    public static List<FormatInterface> hookAdaptiveFormats(@Nullable String videoId, @NonNull List<FormatInterface> adaptiveFormats) {
        app.morphe.extension.shared.Logger.printDebug(() -> { // DBG
            StringBuilder dbg = new StringBuilder("DBG 5683 formats of ").append(videoId).append(" count: ").append(adaptiveFormats.size()).append(" itags:"); // DBG
            for (FormatInterface f : adaptiveFormats) dbg.append(' ').append(f.patch_getItag()); // DBG
            dbg.append(" thread: ").append(Thread.currentThread().getName()).append(" built by:"); // DBG
            StackTraceElement[] st = new Exception().getStackTrace(); // DBG
            for (int i = 1; i < Math.min(st.length, 28); i++) dbg.append("\n  ").append(st[i].getClassName()).append('.').append(st[i].getMethodName()); // DBG
            return dbg.toString(); // DBG
        }); // DBG
        return Utils.isNotEmpty(videoId) && !"zzzzzzzzzzz".equals(videoId) && !adaptiveFormats.isEmpty()
                ? privateHookAdaptiveFormats(videoId, adaptiveFormats)
                : adaptiveFormats;
    }

    public static void dbgPlayerError(Object error) { // DBG
        app.morphe.extension.shared.Logger.printDebug(() -> "DBG 5683 player error: " + error); // DBG
    } // DBG

    private static List<FormatInterface> privateHookAdaptiveFormats(@NonNull String videoId, @NonNull List<FormatInterface> adaptiveFormats) {
        // Code added during patching.
        return adaptiveFormats;
    }
}
