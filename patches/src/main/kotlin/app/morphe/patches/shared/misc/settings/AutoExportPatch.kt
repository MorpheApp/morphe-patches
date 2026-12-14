/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6346
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.settings

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch

private const val AUTO_EXPORT_EXTENSION_CLASS =
    "Lapp/morphe/extension/shared/settings/autoexport/AutoExportSettings;"

/**
 * The preference is added by the settings patch of each app.
 *
 * @param mainActivityFingerprint The fingerprint of the method that runs when the app starts.
 */
internal fun autoExportPatch(mainActivityFingerprint: Fingerprint) = patch(
    description = "Writes the Morphe settings to a file in a folder the user picked, every time a setting changes.",
) {
    execute {
        mainActivityFingerprint.method.addInstruction(
            0,
            "invoke-static {}, $AUTO_EXPORT_EXTENSION_CLASS->registerIfEnabled()V",
        )
    }
}
