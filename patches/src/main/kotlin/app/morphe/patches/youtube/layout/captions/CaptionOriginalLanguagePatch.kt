/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchFirst
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.shared.FormatStreamModelToStringFingerprint
import app.morphe.patches.shared.misc.videoformat.hookAdaptiveFormat
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.video.format.videoFormatPatch
import app.morphe.util.findMethodFromToString
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionOriginalLanguage;"
private const val FORMAT_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/CaptionOriginalLanguage$Format;"

private class AudioFormatFieldFingerprint(
    formatField: FieldReference,
    getter: MethodReference,
    readOpcode: Opcode,
    returnOpcode: Opcode
) : Fingerprint(
    classFingerprint = FormatStreamModelToStringFingerprint,
    name = getter.name,
    returnType = getter.returnType,
    filters = listOf(
        fieldAccess(reference = formatField, location = MatchFirst()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = formatField.type,
            location = MatchAfterImmediately()
        ),
        fieldAccess(opcode = readOpcode, type = getter.returnType),
        opcode(returnOpcode, location = MatchAfterImmediately())
    )
)

internal val captionOriginalLanguagePatch = patch {
    dependsOn(videoFormatPatch, versionCheckPatch)

    execute {
        if (!is_21_23_or_greater) return@execute

        val stream = FormatStreamModelToStringFingerprint
        val format = stream.instructionMatches[5].fieldReference
        val id = AudioFormatFieldFingerprint(
            format, stream.originalMethod.findMethodFromToString("audioTrackId="),
            Opcode.IGET_OBJECT, Opcode.RETURN_OBJECT
        ).instructionMatches
        val dubbed = AudioFormatFieldFingerprint(
            format, stream.originalMethod.findMethodFromToString("isAutoDubbedAudioTrack="),
            Opcode.IGET_BOOLEAN, Opcode.RETURN
        ).instructionMatches
        val audio = id[1].fieldReference
        if (validate) {
            check(audio == dubbed[1].fieldReference) { "Caption audio fields belong to different formats" }
        }

        mutableClassDefBy(format.type).apply {
            addPatchInterface(
                FORMAT_INTERFACE,
                "patch_getCaptionAudioTrackId",
                """
                    iget-object v0, p0, $audio
                    if-eqz v0, :missing
                    iget-object v0, v0, ${id[2].fieldReference}
                    return-object v0
                    :missing
                    const/4 v0, 0x0
                    return-object v0
                """
            )
            addPatchInterface(
                FORMAT_INTERFACE,
                "patch_isCaptionAudioAutoDubbed",
                """
                    iget-object v0, p0, $audio
                    if-eqz v0, :missing
                    iget-boolean v0, v0, ${dubbed[2].fieldReference}
                    return v0
                    :missing
                    const/4 v0, 0x0
                    return v0
                """
            )
        }
        hookAdaptiveFormat("$EXTENSION_CLASS->onFormats")
        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
