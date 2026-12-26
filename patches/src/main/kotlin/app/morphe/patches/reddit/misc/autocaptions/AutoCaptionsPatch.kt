/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.autocaptions

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.videopip.VideoMediaStateConstructorFingerprint
import app.morphe.patches.reddit.misc.extension.hooks.RedditActivityOnCreateFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.patches.shared.misc.assistant.PERMISSION_AICORE
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/AutoCaptionsPatch;"
private const val ACTION_RECOGNITION_SERVICE = "android.speech.RecognitionService"
private val PERMISSIONS = listOf(
    "android.permission.RECORD_AUDIO",
    PERMISSION_AICORE
)
private val QUERY_PACKAGES = listOf(
    "com.google.android.aicore",
    "com.google.android.tts"
)

@Suppress("unused")
val autoCaptionsPatch = patch(
    name = "Auto captions",
    description = "Adds an option to show captions over videos as they play, made on your phone. " +
        "This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    extendWith("extensions/assistant.mpe")

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Auto captions' requires Reddit 2026.40.0 or newer"
            )
        }

        configureManifest()

        AudioTrackWriteFingerprint.let {
            val write = it.instructionMatches.last()
            val registers = write.instruction.registersUsed.joinToString(", ") { register -> "v$register" }
            it.method.replaceInstructions(
                write.index,
                "invoke-static { $registers }, $EXTENSION_CLASS->write(" +
                    "Landroid/media/AudioTrack;Ljava/nio/ByteBuffer;II)I"
            )
        }

        RedditActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onMainActivityCreated(Landroid/app/Activity;)V"
        )

        SubtitleViewSetCuesFingerprint.method.addInstruction(
            0,
            "invoke-static { p0, p1 }, $EXTENSION_CLASS->onSubtitleCues(Landroid/view/View;Ljava/util/List;)V"
        )

        VideoMediaStateConstructorFingerprint.method.apply {
            // Playback key and player state parameters.
            addInstruction(
                indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_VOID),
                "invoke-static { p1, p5 }, " +
                    "$EXTENSION_CLASS->onVideoMediaState(Ljava/lang/Object;Ljava/lang/Object;)V"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun configureManifest() {
    resourceXml("AndroidManifest.xml").use { manifest ->
        PERMISSIONS.forEach { permission ->
            if (manifest.elements("uses-permission").none {
                    it.attribute("android:name") == permission
                }
            ) {
                manifest.root.appendChild("uses-permission") {
                    setAttribute("android:name", permission)
                }
            }
        }

        val queries = manifest.elements("queries").firstOrNull() ?: manifest.root.appendChild("queries")
        QUERY_PACKAGES.forEach { packageName ->
            if (queries.elements("package").none { it.attribute("android:name") == packageName }) {
                queries.appendChild("package") {
                    setAttribute("android:name", packageName)
                }
            }
        }

        val hasRecognitionIntent = queries.elements("intent").any { intent ->
            intent.elements("action").any { it.attribute("android:name") == ACTION_RECOGNITION_SERVICE }
        }
        if (!hasRecognitionIntent) {
            queries.appendChild("intent") {
                appendChild("action") {
                    setAttribute("android:name", ACTION_RECOGNITION_SERVICE)
                }
            }
        }
    }
}
