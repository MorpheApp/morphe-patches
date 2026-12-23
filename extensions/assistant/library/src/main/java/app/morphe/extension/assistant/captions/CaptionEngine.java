/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant.captions;

import android.os.ParcelFileDescriptor;

public interface CaptionEngine {

    enum Availability {
        UNAVAILABLE,
        NEEDS_DOWNLOAD,
        DOWNLOADING,
        READY
    }

    interface StatusCallback {
        void onStatus(Availability availability);
    }

    interface DownloadCallback {
        void onComplete();

        void onError();
    }

    interface Listener {
        void onPartial(String text);

        void onFinal(String text);

        void onDone();

        void onError(String text);
    }

    void checkStatus(String language, StatusCallback callback);

    void download(String language, DownloadCallback callback);

    void start(ParcelFileDescriptor audioReadFd, String language, Listener listener);

    void stop();

    void close();
}
