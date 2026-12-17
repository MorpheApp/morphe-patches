/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6548
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.musiclinks

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall

/**
 * Both versions of the method, with and without an IntentSender.
 */
internal val createChooserCall = methodCall(definingClass = "Landroid/content/Intent;", name = "createChooser")

/**
 * Opens a system share sheet. The app does it in several places, such as for Share with other apps.
 */
internal object CreateChooserFingerprint : Fingerprint(
    filters = listOf(createChooserCall),
    custom = { _, classDef -> !classDef.type.startsWith("Lapp/morphe/extension/") }
)
