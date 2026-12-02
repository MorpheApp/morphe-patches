/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5699
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.videopip

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.mediaviewer.FullBleedChromeStateToStringFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_45_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/VideoPipPatch;"
private const val PLAYER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/VideoPipPatch$Player;"
private const val VIDEO_PAGE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/VideoPipPatch$VideoPage;"
private const val VIDEO_METADATA_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/VideoPipPatch$VideoMetadata;"
private const val VIDEO_DIMENSIONS_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/VideoPipPatch$VideoDimensions;"
private const val CHROME_STATE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/VideoPipPatch$ChromeState;"

private const val PLAYER_ACTIVITY_NAME = "com.reddit.fullbleedplayer.common.FbpActivity"
private const val BACKGROUND_SERVICE_NAME = "app.morphe.extension.reddit.patches.VideoBackgroundService"
private const val PERMISSION_FOREGROUND_SERVICE_MEDIA_PLAYBACK =
    "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK"

/**
 * Changes the player activity must handle itself, otherwise it is recreated
 * when it enters or leaves picture-in-picture.
 */
private val PIP_CONFIG_CHANGES = listOf(
    "orientation",
    "screenSize",
    "smallestScreenSize",
    "screenLayout"
)

@Suppress("unused")
val videoPipPatch = patch(
    name = "Video picture-in-picture",
    description = "Adds options to continue a playing full screen video in a small window " +
            "or in the background when you leave the app. This patch works with Reddit 2026.45.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_45_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Video picture-in-picture' requires Reddit 2026.45.0 or newer"
            )
        }

        configureManifest()

        UserLeaveHintFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onUserLeaveHint(Landroid/app/Activity;)V"
        )

        PictureInPictureModeChangedFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p1 }, " +
                    "$EXTENSION_CLASS->onPictureInPictureModeChanged(Landroid/app/Activity;Z)V"
        )

        val toggleMatches = ToggleChromeFingerprint.instructionMatches
        val lambdaId = toggleMatches[3].getInstruction<NarrowLiteralInstruction>().narrowLiteral
        val lambdaType = toggleMatches[4].methodReference.definingClass
        val modificationType = ChromeStateModificationToStringFingerprint.originalClassDef.type
        val applyModificationMethod = toggleMatches[6].methodReference
        val chromeProducerField = FullBleedCurrentPageFingerprint.instructionMatches.first().fieldReference

        FullBleedUpdateActiveFingerprint.classDef.apply {
            addPatchInterface(
                PLAYER_INTERFACE,
                "patch_refreshActive",
                FullBleedUpdateActiveFingerprint.originalMethod
            )
            addPatchInterface(
                PLAYER_INTERFACE,
                "patch_getCurrentPage",
                FullBleedCurrentPageFingerprint.originalMethod
            )
            // Same as the app does when the video is tapped.
            addPatchInterface(
                PLAYER_INTERFACE,
                "patch_toggleChrome",
                """
                    iget-object v0, p0, $chromeProducerField
                    new-instance v1, $modificationType
                    new-instance v2, $lambdaType
                    const v3, $lambdaId
                    invoke-direct { v2, v3 }, $lambdaType-><init>(I)V
                    invoke-direct { v1, v2 }, $modificationType-><init>(Lkotlin/jvm/functions/Function1;)V
                    invoke-virtual { v0, v1 }, $applyModificationMethod
                    return-void
                """
            )
        }

        // Keep the player active while in picture-in-picture or in the background.
        FullBleedUpdateActiveFingerprint.let {
            // The combined result of the conditions is stored in the register of the second to last condition.
            val activeRegister = it.instructionMatches[2].getInstruction<OneRegisterInstruction>().registerA

            it.method.addInstructions(
                it.instructionMatches.last().index + 1,
                """
                    invoke-static { p0, v$activeRegister }, $EXTENSION_CLASS->resolveActive(${PLAYER_INTERFACE}Z)Z
                    move-result v$activeRegister
                """
            )
        }

        VideoMediaStateConstructorFingerprint.method.apply {
            // Playback key and player state parameters.
            addInstruction(
                indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_VOID),
                "invoke-static { p1, p5 }, " +
                        "$EXTENSION_CLASS->onVideoMediaState(Ljava/lang/Object;Ljava/lang/Object;)V"
            )
        }

        VideoPageToStringFingerprint.let {
            it.classDef.apply {
                addPatchInterface(
                    VIDEO_PAGE_INTERFACE,
                    "patch_getVideoMetadata",
                    it.instructionMatches[2].fieldReference
                )
                addPatchInterface(
                    VIDEO_PAGE_INTERFACE,
                    "patch_getChromeState",
                    it.instructionMatches[4].fieldReference
                )
            }
        }

        VideoMetadataToStringFingerprint.let {
            it.classDef.addPatchInterface(
                VIDEO_METADATA_INTERFACE,
                "patch_getDimensions",
                it.instructionMatches.last().fieldReference
            )
        }

        VideoDimensionsToStringFingerprint.let {
            it.classDef.apply {
                addPatchInterface(VIDEO_DIMENSIONS_INTERFACE, "patch_getWidth", it.instructionMatches[1].fieldReference)
                addPatchInterface(VIDEO_DIMENSIONS_INTERFACE, "patch_getHeight", it.instructionMatches[2].fieldReference)
            }
        }

        // Both fingerprints match the same toString method of the chrome state.
        val visibleField = FullBleedChromeStateToStringFingerprint.instructionMatches.last().fieldReference
        val nsfwField = ChromeStateNsfwFingerprint.instructionMatches.last().fieldReference
        ChromeStateNsfwFingerprint.classDef.apply {
            addPatchInterface(CHROME_STATE_INTERFACE, "patch_isVisible", visibleField)
            addPatchInterface(CHROME_STATE_INTERFACE, "patch_isNsfw", nsfwField)
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun configureManifest() {
    resourceXml("AndroidManifest.xml").use { manifest ->
        if (manifest.elements("uses-permission").none {
                it.attribute("android:name") == PERMISSION_FOREGROUND_SERVICE_MEDIA_PLAYBACK
            }
        ) {
            manifest.root.appendChild("uses-permission") {
                setAttribute("android:name", PERMISSION_FOREGROUND_SERVICE_MEDIA_PLAYBACK)
            }
        }

        val application = manifest.elements("application").first()

        val playerActivity = application.elements("activity").first {
            it.attribute("android:name") == PLAYER_ACTIVITY_NAME
        }
        playerActivity.setAttribute("android:supportsPictureInPicture", "true")
        val configChanges = playerActivity.attribute("android:configChanges")
            ?.split('|')
            ?.filter(String::isNotEmpty)
            .orEmpty()
        playerActivity.setAttribute(
            "android:configChanges",
            (configChanges + PIP_CONFIG_CHANGES).distinct().joinToString("|")
        )

        application.appendChild("service") {
            setAttribute("android:name", BACKGROUND_SERVICE_NAME)
            setAttribute("android:exported", "false")
            setAttribute("android:foregroundServiceType", "mediaPlayback")
        }
    }
}
