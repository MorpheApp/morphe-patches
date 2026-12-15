/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3907
 * Additional adaptations from https://github.com/itolkien/morphe-universal-captions
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.getReference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_20_29_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_02_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_41_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionsInPipPatch;"

internal val captionsInPipPatch = patch(
    description = "Adds options to show captions in picture-in-picture mode and in the miniplayer.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
    )

    execute {
        settingsMenuCaptionGroup.addAll(
            listOf(
                SwitchPreference("morphe_captions_in_pip"),
                SwitchPreference("morphe_captions_in_miniplayer"),
            )
        )

        val overlayNameMethodName = CaptionsOverlayNameFingerprint.originalMethod.name

        // 20.29+ gives overlays a player state that includes whether picture-in-picture is active.
        // Report it as inactive to the captions overlay.
        if (is_20_29_or_greater) {
            PlayerOverlayVisibilityFingerprint.matchAll().forEach {
                it.method.apply {
                    val state = it.instructionMatches.first()
                    val constructor = state.methodReference
                    val args = state.getInstruction<FiveRegisterInstruction>()
                    if (validate) {
                        // Field order is pinned by PlayerOverlayStateToStringFingerprint.
                        check(args.registerCount == 5 && constructor.parameterTypes.size == 4 &&
                                constructor.parameterTypes.drop(1) == listOf("Z", "Z", "Z") &&
                                classDefBy(constructor.parameterTypes.first().toString()).superclass == "Ljava/lang/Enum;") {
                            "Unexpected overlay state constructor"
                        }
                    }
                    val overlayCall = it.instructionMatches[1].getInstruction<FiveRegisterInstruction>()
                    val overlayType = it.instructionMatches[1].methodReference.definingClass
                    val receiver = overlayCall.registerC
                    val result = it.instructionMatches[2].getInstruction<OneRegisterInstruction>().registerA
                    val (layout, vr, inline, pip) = listOf(args.registerD, args.registerE, args.registerF, args.registerG)
                    if (validate) {
                        check(overlayCall.registerCount == 2 && overlayCall.registerD == args.registerC &&
                                receiver !in listOf(args.registerC, layout, vr, inline, pip) &&
                                result !in listOf(layout, vr, inline)) { "Unexpected overlay state registers" }
                    }

                    // The result register can alias the PiP flag or state. Keep the native
                    // answer in the one free temporary until the layout decision is complete.
                    replaceInstructionsAtControlFlowLabel(
                        state.index,
                        3,
                        """
                            if-eqz v$pip, :state
                            invoke-interface { v$receiver }, $overlayType->$overlayNameMethodName()Ljava/lang/String;
                            move-result-object t0
                            invoke-static { t0 }, $EXTENSION_CLASS->isPipActive(Ljava/lang/String;)Z
                            move-result v$pip
                            :state
                            invoke-direct { v${args.registerC}, v$layout, v$vr, v$inline, v$pip }, $constructor
                            invoke-interface { v$receiver, v${args.registerC} }, ${it.instructionMatches[1].methodReference}
                            move-result t0
                            if-nez v$pip, :pip
                            if-nez v$vr, :keep
                            if-nez v$inline, :keep
                            invoke-interface { v$receiver }, $overlayType->$overlayNameMethodName()Ljava/lang/String;
                            move-result-object v$result
                            invoke-static { v$result, v$layout, t0 }, $EXTENSION_CLASS->overlayVisible(Ljava/lang/String;Ljava/lang/Enum;Z)Z
                            move-result t0
                            goto :keep
                            :pip
                            if-eqz t0, :keep
                            invoke-interface { v$receiver }, $overlayType->$overlayNameMethodName()Ljava/lang/String;
                            move-result-object t0
                            invoke-static { t0, v$pip }, $EXTENSION_CLASS->hideInPipState(Ljava/lang/String;Z)Z
                            move-result t0
                            xor-int/lit8 t0, t0, 0x1
                            :keep
                            move v$result, t0
                        """
                    )
                }
            }
        }

        // Earlier versions also have a player-type path. Either argument can alias
        // the result register, so keep the native result in a temporary until the decision.
        if (!is_21_41_or_greater) {
            PlayerTypeOverlayVisibilityFingerprint
                .matchAll()
                .forEach {
                    it.method.apply {
                        val callIndex = it.instructionMatches.first().index
                        val overlayCall = getInstruction<FiveRegisterInstruction>(callIndex)
                        val overlayType = overlayCall.getReference<MethodReference>()!!.definingClass
                        val resultRegister = getInstruction<OneRegisterInstruction>(callIndex + 1).registerA
                        if (validate) {
                            check(overlayCall.registerCount == 2) { "Unexpected overlay visibility call arguments" }
                        }

                        // Older three-register methods only have one free temporary.
                        val name = if (resultRegister == overlayCall.registerD) "t1" else "v$resultRegister"
                        replaceInstructionsAtControlFlowLabel(
                            callIndex,
                            2,
                            """
                                invoke-interface { v${overlayCall.registerC}, v${overlayCall.registerD} }, ${overlayCall.getReference<MethodReference>()}
                                move-result t0
                                invoke-interface { v${overlayCall.registerC} }, $overlayType->$overlayNameMethodName()Ljava/lang/String;
                                move-result-object $name
                                invoke-static { $name, v${overlayCall.registerD}, t0 }, $EXTENSION_CLASS->overlayVisible(Ljava/lang/String;Ljava/lang/Enum;Z)Z
                                move-result v$resultRegister
                            """
                        )
                    }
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
            val currentTrackField = getCaptionTrackSetterFingerprint(it.instructionMatches.last().getMethodCalled())
                .instructionMatches.first().fieldReference
            val setTrackIfChangedMethod = "patch_setCaptionTrackIfChanged"

            it.classDef.addMethod(
                name = setTrackIfChangedMethod,
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
                parameters = listOf(trackType),
                smali = """
                    iget-object v0, p0, $currentTrackField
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
