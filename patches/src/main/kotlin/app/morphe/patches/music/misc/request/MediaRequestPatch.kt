/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6191
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.request

import app.morphe.patches.music.misc.playservice.is_9_49_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.shared.misc.request.mediaRequestPatch

internal val mediaRequestPatch = mediaRequestPatch(
    hasNativeNetFetch = { is_9_49_or_greater },
    block = {
        dependsOn(versionCheckPatch)
    }
)
