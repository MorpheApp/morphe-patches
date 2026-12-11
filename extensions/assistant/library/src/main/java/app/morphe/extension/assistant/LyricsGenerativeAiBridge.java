/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6158
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import android.content.Context;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;

/**
 * Public bridge that lets the lyrics extension use the on-device Gemini Nano model for text
 * generation. It deliberately exposes only a check and a single blocking prompt, so callers
 * cannot disturb the settings-search model lifecycle (download, close, cancelled replies).
 *
 * <p>The methods here must be called off the main thread. They never start a model download:
 * a model that is still {@code DOWNLOADABLE} / {@code DOWNLOADING} is simply not usable here.
 */
public final class LyricsGenerativeAiBridge {

    private LyricsGenerativeAiBridge() {
    }

    /**
     * @return Whether Gemini Nano is installed and ready on this device. False when ML Kit is
     *         unavailable (no AICore), the model still needs downloading, or the check fails.
     */
    public static boolean isAvailable(Context context) {
        try {
            return AssistantModel.checkAvailable(context.getApplicationContext());
        } catch (Throwable ex) {
            Logger.printDebug(() -> "Gemini Nano unavailable to lyrics: " + ex);
            return false;
        }
    }

    /**
     * Sends a prompt to Gemini Nano and waits for its reply. Must be called off the main thread.
     *
     * @return The reply text, or null when the model is unavailable or the request failed.
     */
    @Nullable
    public static String generate(Context context, String prompt) {
        if (prompt == null || !isAvailable(context)) {
            return null;
        }
        return AssistantModel.generateBlocking(context.getApplicationContext(), prompt);
    }

    /** A stable model name for logs, credits and cache keys. */
    public static String modelName() {
        return AssistantModel.modelName();
    }
}
