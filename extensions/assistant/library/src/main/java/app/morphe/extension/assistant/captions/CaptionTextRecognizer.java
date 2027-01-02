/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant.captions;

import android.content.Context;
import android.graphics.Bitmap;

import java.util.List;
import java.util.concurrent.Executor;

public interface CaptionTextRecognizer {

    /**
     * A line of text in the picture. Position and height are fractions of the picture size.
     */
    record TextLine(String text, float centerX, float centerY, float height) {
    }

    enum Failure {
        MODEL_UNAVAILABLE,
        NO_PLAY_SERVICES,
        OTHER
    }

    interface Callback {
        void onResult(List<TextLine> lines);

        void onFailure(Failure failure);
    }

    /**
     * Must be called on the main thread. The callback runs on the executor.
     */
    void process(Context context, Bitmap bitmap, Executor executor, Callback callback);

    void close();
}
