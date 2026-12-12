/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/issues/6315
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.settings

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags

internal const val AUTO_EXPORT_EXTENSION_CLASS =
    "Lapp/morphe/extension/shared/settings/autoexport/AutoExportSettings;"

internal object AutoExportAppNameFingerprint : Fingerprint(
    definingClass = AUTO_EXPORT_EXTENSION_CLASS,
    name = "getAppName",
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "Ljava/lang/String;",
    parameters = listOf()
)

/**
 * Writes the Morphe settings to a file in a folder the user picked, every time a setting changes.
 *
 * The settings row is added by the settings patch of each app.
 *
 * @param mainActivityFingerprint The fingerprint of the method that runs when the app starts.
 * @param appName The name of the app, used in the name of the settings file.
 */
internal fun autoExportPatch(mainActivityFingerprint: Fingerprint, appName: String) = patch(
    description = "Writes the Morphe settings to a file in a folder the user picked, every time a setting changes.",
) {
    execute {
        AutoExportAppNameFingerprint.method.returnEarly(appName)

        mainActivityFingerprint.method.addInstruction(
            0,
            "invoke-static {}, $AUTO_EXPORT_EXTENSION_CLASS->registerIfEnabled()V",
        )
    }
}
