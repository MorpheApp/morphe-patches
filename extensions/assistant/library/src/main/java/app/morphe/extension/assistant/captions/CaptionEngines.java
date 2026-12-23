/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant.captions;

import android.content.Context;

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
}
