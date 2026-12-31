/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import java.nio.ByteBuffer;

/** the app's own time stretch, the patch adds this to the player's speed processor so ours matches the player */
public interface AppSonic {
    void patch_sonicStart(int sampleRate, int channels, float speed);

    void patch_sonicQueueInput(ByteBuffer buffer);

    void patch_sonicQueueEndOfStream();

    ByteBuffer patch_sonicGetOutput();

    int patch_sonicPendingInputBytes();

    /** Injection point. */
    static AppSonic create() {
        return null;
    }
}
