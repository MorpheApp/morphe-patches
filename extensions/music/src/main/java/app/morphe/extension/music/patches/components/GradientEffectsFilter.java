/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6074
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.components;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;

@SuppressWarnings("unused")
public final class GradientEffectsFilter extends Filter {

    public GradientEffectsFilter() {
        addPathCallbacks(
                new StringFilterGroup(
                        Settings.DISABLE_HEADER_GRADIENT,
                        "music_blurred_background_image.e"
                )
        );
    }
}
