/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.videoquality

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string

/**
 * Handles the command of the Quality item of the player menu, and shows the old list of the qualities.
 * The class of the method also handles the clicks on the qualities of the list.
 */
internal object VideoQualityPickerCommandFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("VIDEO_QUALITIES_MENU_BOTTOM_SHEET_FRAGMENT")
    )
)
