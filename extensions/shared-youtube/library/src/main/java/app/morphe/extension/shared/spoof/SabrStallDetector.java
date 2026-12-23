/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2618
 * https://github.com/MorpheApp/morphe-patches/pull/7017
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.spoof;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.innertube.utils.ProtoFields;

/**
 * Finds out if YouTube no longer sends media. If the app has no token that works, YouTube sends the first minute.
 * After that the responses have no media, and only tell the app to wait before it asks again.
 */
public final class SabrStallDetector {

    /**
     * The app asks about every 2 seconds. With a token that works, no response is like this.
     */
    static final int MIN_RESPONSES_WITHOUT_MEDIA = 5;

    /**
     * Readers of the responses, by the native callbacks of their request.
     */
    private final Map<Object, SabrResponseReader> responseReaders =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Responses in a row that have no media and tell the app to wait.
     */
    private int responsesWithoutMedia;

    /**
     * @param callbacks Native callbacks of a media request, which are also given the response.
     */
    public void onRequest(Object callbacks) {
        responseReaders.put(callbacks, new SabrResponseReader(this::onPart,
                SabrReadaheadLimit.PART_MEDIA_HEADER, SabrReadaheadLimit.PART_NEXT_REQUEST_POLICY));
    }

    /**
     * @return If this chunk belongs to a response without media, and the responses before it had none as well.
     */
    public boolean isStalled(Object callbacks, ByteBuffer chunk) {
        SabrResponseReader reader = responseReaders.get(callbacks);
        if (reader == null) {
            return false;
        }
        try {
            reader.read(chunk);
        } catch (Exception ex) {
            responseReaders.remove(callbacks);
            Logger.printInfo(() -> "Could not read media response", ex);
            return false;
        }
        synchronized (this) {
            return responsesWithoutMedia >= MIN_RESPONSES_WITHOUT_MEDIA;
        }
    }

    private synchronized void onPart(long partType, byte[] part) {
        if (partType == SabrReadaheadLimit.PART_MEDIA_HEADER) {
            responsesWithoutMedia = 0;
            return;
        }
        try {
            // Media can follow in the same response, and then this is reset.
            if (ProtoFields.readVarint(part, SabrReadaheadLimit.POLICY_BACKOFF_TIME_MS_FIELD, 0) > 0) {
                responsesWithoutMedia++;
            }
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not read next request policy", ex);
        }
    }
}
