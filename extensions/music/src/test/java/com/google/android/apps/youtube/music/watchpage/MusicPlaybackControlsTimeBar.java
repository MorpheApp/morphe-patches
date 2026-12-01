/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package com.google.android.apps.youtube.music.watchpage;

import android.view.View;

/**
 * Stands in for YouTube Music's player time bar in unit tests. The seek crossfade only arms for
 * touches on a view of this class name.
 */
public class MusicPlaybackControlsTimeBar extends View {
    public MusicPlaybackControlsTimeBar() {
        super(null);
    }
}
