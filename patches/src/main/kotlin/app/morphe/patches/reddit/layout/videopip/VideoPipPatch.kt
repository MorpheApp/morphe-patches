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
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.addPatchInterface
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
private const val CHROME_STATE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/VideoPipPatch$ChromeState;"

private const val PLAYER_ACTIVITY_NAME = "com.reddit.fullbleedplayer.common.FbpActivity"
private const val BACKGROUND_SERVICE_NAME = "app.morphe.extension.reddit.patches.VideoBackgroundService"
private const val PERMISSION_FOREGROUND_SERVICE_MEDIA_PLAYBACK =
    "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK"

private val REQUIRED_CONFIG_CHANGES = listOf(
    "orientation",
    "screenSize",
    "smallestScreenSize",
    "screenLayout"
)

@Suppress("unused")
val videoPipPatch = patch(
    name = "Video picture-in-picture",
    description = "Adds options to continue a playing full screen video in a small window or in the background when you leave the app."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_45_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Video picture-in-picture' requires Reddit 2026.45.0+"
            )
        }

        configureManifest()

        UserLeaveHintFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onUserLeaveHint(Landroid/app/Activity;)V"
        )

        PictureInPictureModeChangedFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p1 }, $EXTENSION_CLASS->onPictureInPictureModeChanged(Landroid/app/Activity;Z)V"
        )

        FullBleedUpdateActiveFingerprint.let {
            val register = it.instructionMatches[2].getInstruction<OneRegisterInstruction>().registerA
            val insertIndex = it.instructionMatches[4].index + 1

            it.method.addInstructions(
                insertIndex,
                """
                    invoke-static { p0, v$register }, $EXTENSION_CLASS->resolveActive(Ljava/lang/Object;Z)Z
                    move-result v$register
                """
            )
        }

        VideoMediaStateConstructorFingerprint.method.apply {
            addInstruction(
                indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_VOID),
                "invoke-static { p1, p5 }, $EXTENSION_CLASS->onVideoMediaState(Ljava/lang/Object;Ljava/lang/Object;)V"
            )
        }

        val toggleMatches = ToggleChromeFingerprint.instructionMatches
        val lambdaInitMatch = toggleMatches[3]
        val lambdaType = lambdaInitMatch.methodReference.definingClass
        val lambdaId = ToggleChromeFingerprint.method
            .getInstruction<NarrowLiteralInstruction>(lambdaInitMatch.index - 1)
            .narrowLiteral
        val producerCallMatch = toggleMatches.last()
        val producerCallRef = producerCallMatch.methodReference
        val producerInvoke = if (producerCallMatch.instruction.opcode == Opcode.INVOKE_INTERFACE) {
            "invoke-interface"
        } else {
            "invoke-virtual"
        }
        val csmType = ChromeStateModificationToStringFingerprint.originalClassDef.type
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
            addPatchInterface(
                PLAYER_INTERFACE,
                "patch_toggleChrome",
                """
                    iget-object v0, p0, $chromeProducerField
                    new-instance v1, $csmType
                    new-instance v2, $lambdaType
                    const v3, $lambdaId
                    invoke-direct { v2, v3 }, $lambdaType-><init>(I)V
                    invoke-direct { v1, v2 }, $csmType-><init>(Lkotlin/jvm/functions/Function1;)V
                    $producerInvoke { v0, v1 }, $producerCallRef
                    return-void
                """
            )
        }

        VideoPageToStringFingerprint.let {
            val videoMetadataField = it.instructionMatches[2].fieldReference
            val chromeStateField = it.instructionMatches[4].fieldReference

            it.classDef.apply {
                addPatchInterface(VIDEO_PAGE_INTERFACE, "patch_getVideoMetadata", videoMetadataField)
                addPatchInterface(VIDEO_PAGE_INTERFACE, "patch_getChromeState", chromeStateField)
            }
        }

        ChromeStateToStringFingerprint.let {
            val visibleField = it.instructionMatches[1].fieldReference
            val nsfwField = it.instructionMatches[5].fieldReference

            it.classDef.apply {
                addPatchInterface(CHROME_STATE_INTERFACE, "patch_isVisible", visibleField)
                addPatchInterface(CHROME_STATE_INTERFACE, "patch_isNsfw", nsfwField)
            }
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

        val application = manifest.elements("application").firstOrNull()
            ?: throw PatchException("Could not find application element in AndroidManifest.xml")
        val playerActivity = application.elements("activity").firstOrNull {
            it.attribute("android:name") == PLAYER_ACTIVITY_NAME
        } ?: throw PatchException("Could not find FbpActivity element in AndroidManifest.xml")

        playerActivity.setAttribute("android:supportsPictureInPicture", "true")

        val existingConfigChanges = playerActivity.attribute("android:configChanges")
            ?.split('|')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        val mergedConfigChanges = (existingConfigChanges + REQUIRED_CONFIG_CHANGES).distinct()
        playerActivity.setAttribute("android:configChanges", mergedConfigChanges.joinToString("|"))

        if (application.elements("service").none {
                it.attribute("android:name") == BACKGROUND_SERVICE_NAME
            }
        ) {
            application.appendChild("service") {
                setAttribute("android:name", BACKGROUND_SERVICE_NAME)
                setAttribute("android:exported", "false")
                setAttribute("android:foregroundServiceType", "mediaPlayback")
            }
        }
    }
}
