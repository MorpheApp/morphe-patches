/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/#3014
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.jam;

import android.view.View;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;

/** Supplies host state to the native icon renderer, including its accessibility labels. */
public final class JamPlayerState {

    public interface Icon {
        View patch_jamView();
        Object patch_jamState(boolean playing);
        void patch_jamRender(Object state);
    }

    private static final Map<Icon, Object> localStates = new WeakHashMap<>();

    private JamPlayerState() {}

    @SuppressWarnings("unused")
    public static Object model(Icon icon, Object local) {
        if (!JamUI.enabled()) return local;
        if (!JamPlayback.isPlayPauseButton(icon.patch_jamView())) return local;
        localStates.put(icon, local);
        Boolean playing = JamClock.hostPlaying();
        return playing == null ? local : icon.patch_jamState(playing);
    }

    static void refresh() {
        Boolean playing = JamClock.hostPlaying();
        for (Map.Entry<Icon, Object> entry : new ArrayList<>(
            localStates.entrySet()
        )) {
            try {
                Icon icon = entry.getKey();
                icon.patch_jamRender(
                    playing == null
                        ? entry.getValue()
                        : icon.patch_jamState(playing)
                );
            } catch (Exception error) {
                Logger.printInfo(
                    () -> "Could not refresh Jam playback icon",
                    error
                );
            }
        }
    }
}
