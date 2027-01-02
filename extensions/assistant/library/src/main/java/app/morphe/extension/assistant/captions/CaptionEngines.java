/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant.captions;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.Closeable;
import java.io.IOException;

import app.morphe.extension.shared.Logger;

/**
 * Creates the ML Kit classes, which other extensions cannot name because their build does not have ML Kit.
 */
public final class CaptionEngines {

    private CaptionEngines() {
    }

    public static CaptionEngine createNanoEngine(Context context) {
        return new CaptionNanoEngine(context);
    }

    public static CaptionTextRecognizer createTextRecognizer() {
        return new MlKitTextRecognizer();
    }

    /**
     * Closes an end of an audio pipe.
     */
    public static void close(@Nullable Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not close the audio pipe", ex);
        }
    }
}
