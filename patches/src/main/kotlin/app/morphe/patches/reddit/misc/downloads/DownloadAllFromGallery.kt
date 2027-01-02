/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5193
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.downloads

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.misc.openlink.FbpActivityOnCreateFingerprint
import app.morphe.util.fiveRegisters
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_DOWNLOAD_ALL_CLASS =
    "Lapp/morphe/extension/reddit/patches/DownloadAllFromGalleryPatch;"

private const val EXTENSION_SHARE_ACTION_HANDLER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/DownloadAllFromGalleryPatch$ShareActionHandler;"

/**
 * Shows a dialog to download the item in view or every item of a gallery with the Download action of the share sheet.
 */
internal fun hookDownloadAllFromGallery() {
    ShareSheetLoadLinkFingerprint.let {
        val castIndex = it.instructionMatches.first().index
        val linkRegister = it.method.getInstruction<OneRegisterInstruction>(castIndex).registerA

        // Keep the cast and the field read adjacent, because other patches match this fingerprint again.
        it.method.addInstruction(
            it.instructionMatches.last().index + 1,
            "invoke-static { v$linkRegister }, " +
                    "$EXTENSION_DOWNLOAD_ALL_CLASS->setShareSheetLink(Lcom/reddit/domain/model/Link;)V"
        )
    }

    // The media viewer is an activity of its own, and the dialog must show over it.
    FbpActivityOnCreateFingerprint.method.addInstruction(
        0,
        "invoke-static { p0 }, $EXTENSION_DOWNLOAD_ALL_CLASS->setMediaViewerActivity(Landroid/app/Activity;)V"
    )

    ShareActionDownloadMediaFingerprint.let {
        val launchDownloadMatch = it.instructionMatches[1]

        it.classDef.apply {
            addPatchInterface(
                EXTENSION_SHARE_ACTION_HANDLER_INTERFACE,
                "patch_launchDownload",
                launchDownloadMatch.methodReference
            )

            val argsField = ShareActionHandlerConstructorFingerprint.instructionMatches[0].fieldReference
            addPatchInterface(
                EXTENSION_SHARE_ACTION_HANDLER_INTERFACE,
                "patch_getPostId",
                """
                    iget-object v0, p0, $argsField
                    invoke-static { v0 }, ${ShareSheetPostIdFingerprint.method}
                    move-result-object v0
                    return-object v0
                """
            )
        }

        // Show the dialog instead of launching the download.
        it.method.replaceInstruction(
            launchDownloadMatch.index,
            "invoke-static { ${it.method.fiveRegisters(launchDownloadMatch.index)} }, " +
                    "$EXTENSION_DOWNLOAD_ALL_CLASS->launchDownload($EXTENSION_SHARE_ACTION_HANDLER_INTERFACE" +
                    "Ljava/lang/Object;)V"
        )
    }

    setExtensionIsPatchIncluded(EXTENSION_DOWNLOAD_ALL_CLASS)
}
