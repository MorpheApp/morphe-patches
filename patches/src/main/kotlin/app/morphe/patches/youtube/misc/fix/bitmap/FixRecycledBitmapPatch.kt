/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6191
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.bitmap

import app.morphe.patches.shared.misc.fix.bitmap.fixRecycledBitmapPatch
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch

internal val fixRecycledBitmapPatch = fixRecycledBitmapPatch(
    // 20.26 does not call it.
    callsPutBitmap = { is_21_23_or_greater },
    block = {
        dependsOn(versionCheckPatch)
    }
)
