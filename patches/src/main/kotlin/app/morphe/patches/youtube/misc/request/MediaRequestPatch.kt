/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6191
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.request

import app.morphe.patches.shared.misc.request.mediaRequestPatch
import app.morphe.patches.youtube.misc.playservice.is_21_46_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch

internal val mediaRequestPatch = mediaRequestPatch(
    hasNativeNetFetch = { is_21_46_or_greater },
    block = {
        dependsOn(versionCheckPatch)
    }
)
