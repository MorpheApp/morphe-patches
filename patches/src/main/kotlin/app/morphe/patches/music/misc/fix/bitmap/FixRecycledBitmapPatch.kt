/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6191
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.fix.bitmap

import app.morphe.patches.shared.misc.fix.bitmap.fixRecycledBitmapPatch

internal val fixRecycledBitmapPatch = fixRecycledBitmapPatch(
    callsPutBitmap = { true },
    block = {}
)
