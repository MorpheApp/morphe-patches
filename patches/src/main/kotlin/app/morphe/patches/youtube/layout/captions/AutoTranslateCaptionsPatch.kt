/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3566
 * https://github.com/MorpheApp/morphe-patches/pull/3754
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/AutoTranslateCaptionsPatch;"
private const val EXTENSION_CAPTION_TRACK_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/AutoTranslateCaptionsPatch$CaptionTrackInterface;"
private const val PREFERRED_CAPTION_TRACK_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/PreferredCaptionLanguagePatch$CaptionTrackInterface;"

internal val autoTranslateCaptionsPatch = patch(
    description = "Adds an option to add more auto-translate languages and sort the languages by name."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        preferredCaptionLanguagePatch
    )

    execute {
        settingsMenuCaptionGroup.add(
            NonInteractivePreference(
                "morphe_caption_translation_menu",
                tag = "app.morphe.extension.youtube.settings.preference.captions.CaptionLanguageOrderPreference",
                selectable = true,
                // The summary is set by the preference class.
                summaryKey = null,
            )
        )

        val labelField = CaptionTrackBuilderBuildFingerprint.instructionMatches[0]
            .fieldReference
        val urlField = CaptionTracksManagerAutoTranslateTracksFingerprint.instructionMatches[0]
            .fieldReference

        val setLanguageCodeMethod = CaptionTrackBuilderSetterFingerprint("Null languageCode").method
        val setUrlMethod = CaptionTrackBuilderSetterFingerprint("Null url").method
        val setVssIdMethod = CaptionTrackBuilderSetterFingerprint("Null vssId").method

        // Add interface and helper methods to allow extension code to call obfuscated code.
        mutableClassDefBy(CaptionTrackBuilderBuildFingerprint.method.returnType).apply {
            // 20.x tracks are an abstract class, and the url field is in the subclass.
            addPatchInterface(
                EXTENSION_CAPTION_TRACK_INTERFACE,
                "patch_getUrl",
                """
                    move-object v0, p0
                    check-cast v0, ${urlField.definingClass}
                    iget-object v0, v0, $urlField
                    return-object v0
                """
            )

            addPatchInterface(
                EXTENSION_CAPTION_TRACK_INTERFACE,
                "patch_copyTranslation",
                """
                    new-instance v0, ${CaptionTrackBuilderBuildFingerprint.classDef.type}
                    invoke-direct { v0, p0 }, ${CaptionTrackBuilderCopyConstructorFingerprint.method}
                    invoke-virtual { v0, p1 }, $setLanguageCodeMethod
                    invoke-virtual { v0, p2 }, $setUrlMethod
                    invoke-virtual { v0, p3 }, $setVssIdMethod
                    iput-object p4, v0, $labelField
                    invoke-virtual { v0 }, ${CaptionTrackBuilderBuildFingerprint.method}
                    move-result-object v0
                    return-object v0
                """
            )
        }

        val directTracks = CaptionTracksManagerDirectTracksFingerprint.method
        val autoTracks = CaptionTracksManagerAutoTranslateTracksFingerprint.method
        // Added by the preferred caption language patch.
        val translationSource = "${directTracks.definingClass}->patch_getTranslationSource()" +
                CaptionTrackBuilderBuildFingerprint.method.returnType
        // Keep both original getters intact. The adapter calls them once and cannot call itself.
        CaptionTracksManagerDirectTracksFingerprint.classDef.addMethod(
            name = "patch_getAutoTranslateTracks",
            accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
            returnType = "Ljava/util/List;",
            smali = """
                invoke-virtual { p0 }, $autoTracks
                move-result-object v0
                invoke-virtual { p0 }, $directTracks
                move-result-object v1
                invoke-virtual { p0 }, $translationSource
                move-result-object v2
                invoke-static { v0, v1, v2 }, $EXTENSION_CLASS->restoreTranslationTracks(Ljava/util/List;Ljava/util/List;$PREFERRED_CAPTION_TRACK_INTERFACE)Ljava/util/List;
                move-result-object v0
                return-object v0
            """
        )

        val adapter = "${directTracks.definingClass}->patch_getAutoTranslateTracks()Ljava/util/List;"
        CaptionTracksManagerDirectTracksFingerprint.classDef.addMethod(
            name = "patch_getAutoTranslateMenuTracks",
            accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
            returnType = "Ljava/util/List;",
            smali = """
                invoke-virtual { p0 }, $adapter
                move-result-object v0
                invoke-static { v0 }, $EXTENSION_CLASS->prioritizeMenuTracks(Ljava/util/List;)Ljava/util/List;
                move-result-object v0
                return-object v0
            """
        )
        val menuAdapter = "${directTracks.definingClass}->patch_getAutoTranslateMenuTracks()Ljava/util/List;"
        // The menu shows the favorite and recent languages first. The track selection uses the original order.
        AutoTranslateTracksCallFingerprint.matchAllMethodIndicesForEach { index ->
            val register = getInstruction(index).registersUsed[0]
            val getter = if (name == "patch_getAutoTranslateCaptionTracks") adapter else menuAdapter
            replaceInstruction(index, "invoke-virtual/range { v$register .. v$register }, $getter")
        }

        // Reuse YouTube's localized option factory and preserve its remaining native checks.
        CaptionTracksManagerTranslationCountFingerprint.apply {
            val countMatch = instructionMatches[1]
            val count = countMatch.getInstruction<OneRegisterInstruction>().registerA
            val result = instructionMatches.last().getInstruction<OneRegisterInstruction>().registerA
            method.addInstructions(
                countMatch.index + 1,
                """
                    invoke-virtual/range { p0 .. p0 }, $translationSource
                    move-result-object t0
                    invoke-static { v$count, v$result, t0 }, $EXTENSION_CLASS->getTranslationCount(ILjava/util/List;$PREFERRED_CAPTION_TRACK_INTERFACE)I
                    move-result v$count
                """
            )
        }

        CaptionTracksManagerAutoTranslateTracksFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->addTranslationLanguages(Ljava/util/List;)Ljava/util/List;
                        move-result-object v$register
                    """
                )
            }
        }
    }
}
