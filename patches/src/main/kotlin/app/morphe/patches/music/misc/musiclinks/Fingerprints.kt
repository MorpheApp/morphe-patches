/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.musiclinks

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall

internal const val INTENT_CLASS = "Landroid/content/Intent;"
internal const val CREATE_CHOOSER_NAME = "createChooser"

/**
 * Opens a system share sheet. The app does it in several places, such as for Share with other apps.
 */
internal object CreateChooserFingerprint : Fingerprint(
    filters = listOf(methodCall(definingClass = INTENT_CLASS, name = CREATE_CHOOSER_NAME))
)
