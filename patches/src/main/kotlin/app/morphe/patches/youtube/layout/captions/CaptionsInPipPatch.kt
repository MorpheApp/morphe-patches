/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3907
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 *
 * Caption system enhancements contributed by itolkien.
 * https://github.com/itolkien
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.findFreeRegister
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_20_29_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_02_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionsInPipPatch;"

internal val captionsInPipPatch = patch(
    description = "Adds an option to show captions in picture-in-picture mode.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
    )

    execute {
        settingsMenuCaptionGroup.add(
            SwitchPreference("morphe_captions_in_pip")
        )

        // The helper preflights the legacy attachment contract; state-only layouts stay native.
        installMiniplayerCaptionHooks()

        val overlayNameMethodName = CaptionsOverlayNameFingerprint.originalMethod.name

        // 20.29+ gives overlays a player state that includes whether picture-in-picture is active.
        // Report it as inactive to the captions overlay.
        if (is_20_29_or_greater) {
            val state = PlayerOverlayStateToStringFingerprint
            val fieldNames = state.instructionMatches.single().instruction
                .getReference<StringReference>()?.string.orEmpty().split(';')
            val pipArgument = fieldNames.indexOf("isPipActive")
            val matches = PlayerOverlayVisibilityFingerprint.matchAllOrNull().orEmpty()
            // Resolve every operand before editing any state-based call site.
            val sites = matches.mapNotNull { match ->
                val (constructor, callback) = match.instructionMatches
                val args = constructor.instruction.registersUsed
                val overlayCall = callback.instruction as? FiveRegisterInstruction ?: return@mapNotNull null
                val stateCtor = constructor.methodReference
                if (pipArgument < 0 || stateCtor.parameterTypes.size != fieldNames.size ||
                    stateCtor.parameterTypes.any { it == "J" || it == "D" } ||
                    stateCtor.parameterTypes.getOrNull(pipArgument) != "Z" ||
                    args.size != fieldNames.size + 1 || overlayCall.registerCount != 2 ||
                    overlayCall.registerD != args.first() || overlayCall.registerC in args
                ) return@mapNotNull null
                val pipRegister = args[pipArgument + 1]
                if (pipRegister > 255) return@mapNotNull null
                Triple(match, pipRegister, overlayCall)
            }
            if (sites.size == matches.size) for ((match, pipRegister, overlayCall) in sites) {
                match.method.apply {
                    val stateIndex = match.instructionMatches.first().index
                    val overlayType = overlayCall.getReference<MethodReference>()!!.definingClass

                    // Placed on the branch target where isPipActive is set, so it runs for both values.
                    addInstructionsAtControlFlowLabel(
                        stateIndex,
                        """
                            if-eqz v$pipRegister, :not_pip
                            invoke-interface { v${overlayCall.registerC} }, $overlayType->$overlayNameMethodName()Ljava/lang/String;
                            move-result-object t0
                            invoke-static { t0 }, $EXTENSION_CLASS->isPipActive(Ljava/lang/String;)Z
                            move-result v$pipRegister
                            :not_pip
                            nop
                        """
                    )
                }
            }
        }

        // Some overlay layouts also expose a player-type callback. Hook it only when present.
        // State-only layouts keep their native attachment policy and use the state hook above.
        PlayerTypeOverlayVisibilityFingerprint
            .matchAllOrNull().orEmpty()
            .forEach {
                it.method.apply {
                    val callIndex = it.instructionMatches.first().index
                    val overlayCall = getInstruction<FiveRegisterInstruction>(callIndex)
                    val overlayType = overlayCall.getReference<MethodReference>()!!.definingClass
                    val resultRegister = getInstruction<OneRegisterInstruction>(callIndex + 1).registerA
                    val showRegister = findFreeRegister(callIndex, overlayCall.registerC, overlayCall.registerD)

                    addInstruction(callIndex + 2, "or-int/2addr v$resultRegister, v$showRegister")
                    addInstructionsAtControlFlowLabel(
                        callIndex,
                        """
                            invoke-interface { v${overlayCall.registerC} }, $overlayType->$overlayNameMethodName()Ljava/lang/String;
                            move-result-object v$showRegister
                            invoke-static { v$showRegister, v${overlayCall.registerD} }, $EXTENSION_CLASS->showInPip(Ljava/lang/String;Ljava/lang/Enum;)Z
                            move-result v$showRegister
                        """
                    )
                }
            }

        // The current caption track can be set again when entering or leaving picture-in-picture,
        // which clears the caption on screen until the next one. Only set the track if it changed.
        val trackType = (
            if (is_21_02_or_greater) CaptionTrackIsDisableOptionFingerprint
            else CaptionTrackIsDisableOptionLegacyFingerprint
        ).originalClassDef.type

        getCaptionTrackEventFingerprint(trackType).match().let {
            val presenterType = it.classDef.type
            val setTrackIndex = it.instructionMatches.last().index
            val setTrackCall = it.method.getInstruction<FiveRegisterInstruction>(setTrackIndex)
            val currentTrackField = it.classDef.fields.single { field -> field.type == trackType }.name
            val setTrackIfChangedMethod = "patch_setCaptionTrackIfChanged"

            it.classDef.addMethod(
                name = setTrackIfChangedMethod,
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
                parameters = listOf(trackType),
                smali = """
                    iget-object v0, p0, $presenterType->$currentTrackField:$trackType
                    invoke-static { p1, v0 }, $EXTENSION_CLASS->isCurrentTrack(Ljava/lang/Object;Ljava/lang/Object;)Z
                    move-result v0
                    if-nez v0, :current
                    invoke-virtual { p0, p1 }, ${setTrackCall.getReference<MethodReference>()}
                    :current
                    return-void
                """
            )

            it.method.replaceInstruction(
                setTrackIndex,
                "invoke-virtual { v${setTrackCall.registerC}, v${setTrackCall.registerD} }, " +
                        "$presenterType->$setTrackIfChangedMethod($trackType)V"
            )
        }
    }
}
