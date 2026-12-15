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
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_20_29_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_02_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_28_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_41_or_greater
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
    description = "Adds options to show captions in picture-in-picture mode and in the miniplayer.",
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

        val overlayNameMethodName = CaptionsOverlayNameFingerprint.originalMethod.name

        // 20.29+ gives overlays a player state that includes whether picture-in-picture is active.
        // Report it as inactive to the captions overlay.
        if (is_20_29_or_greater) {
            val stateType = PlayerOverlayStateToStringFingerprint.originalClassDef.type
            val fieldNames = PlayerOverlayStateToStringFingerprint.instructionMatches.first()
                .instruction.getReference<StringReference>()!!.string.split(';')
            // Argument position of isPipActive when creating the player state, after the state itself.
            val pipArgument = fieldNames.indexOf("isPipActive") + 1
            if (pipArgument == 0) throw PatchException("Unexpected player state fields: $fieldNames")

            PlayerOverlayVisibilityFingerprint.matchAll().forEach {
                it.method.apply {
                    val stateIndex = it.instructionMatches.first().index
                    val constructor = it.instructionMatches.first().methodReference
                    val args = getInstruction(stateIndex).registersUsed
                    check(constructor.parameterTypes.size == fieldNames.size &&
                            constructor.parameterTypes.none { type -> type == "J" || type == "D" } &&
                            constructor.parameterTypes[pipArgument - 1] == "Z" &&
                            args.size == fieldNames.size + 1) { "Unexpected overlay state constructor operands" }
                    val pipRegister = args[pipArgument]
                    val overlayCall = getInstruction<FiveRegisterInstruction>(stateIndex + 1)
                    check(overlayCall.registerCount == 2 && overlayCall.registerD == args.first() &&
                            overlayCall.registerC !in args) { "Unexpected overlay state receiver mapping" }
                    val overlayType = overlayCall.getReference<MethodReference>()!!.definingClass
                    val overlayResultRegister =
                        getInstruction<OneRegisterInstruction>(stateIndex + 2).registerA

                    // Keep the native call and its result, but hide the captions overlay in
                    // picture-in-picture while the setting is off, even if it ignores isPipActive.
                    // The move-result may reuse the receiver or pip register, so preserve both first.
                    replaceInstructionsAtControlFlowLabel(
                        stateIndex + 1,
                        2,
                        """
                            move-object t1, v${overlayCall.registerC}
                            move t2, v$pipRegister
                            invoke-interface { v${overlayCall.registerC}, v${overlayCall.registerD} }, ${overlayCall.getReference<MethodReference>()}
                            move-result v$overlayResultRegister
                            invoke-interface { t1 }, $overlayType->$overlayNameMethodName()Ljava/lang/String;
                            move-result-object t0
                            invoke-static { t0, t2 }, $EXTENSION_CLASS->hideInPipState(Ljava/lang/String;Z)Z
                            move-result t0
                            if-eqz t0, :pip_visible
                            const/4 v$overlayResultRegister, 0x0
                            :pip_visible
                            nop
                        """
                    )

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

        // Before 21.41, overlays are also given the player type, which can be picture-in-picture.
        // 21.05+ only uses it depending on a server flag.
        // Show the captions overlay anyway, and hide it in picture-in-picture while the setting is off.
        if (!is_21_41_or_greater) {
            // 21.28+ also uses the player type to remove the captions overlay from the miniplayer.
            if (is_21_28_or_greater) {
                settingsMenuCaptionGroup.add(
                    SwitchPreference("morphe_captions_in_miniplayer")
                )
                installMiniplayerCaptionHooks()
            }

            PlayerTypeOverlayVisibilityFingerprint
                .matchAll()
                .forEach {
                    it.method.apply {
                        val callIndex = it.instructionMatches.first().index
                        val overlayCall = getInstruction<FiveRegisterInstruction>(callIndex)
                        val overlayType = overlayCall.getReference<MethodReference>()!!.definingClass
                        val resultRegister = getInstruction<OneRegisterInstruction>(callIndex + 1).registerA
                        check(overlayCall.registerCount == 2) { "Unexpected overlay visibility call arguments" }

                        // Keep the native call and its result, also show the overlay if the extension allows it,
                        // but hide the captions overlay in picture-in-picture while the setting is off.
                        // The move-result may reuse the receiver or player type register, so preserve both first.
                        replaceInstructionsAtControlFlowLabel(
                            callIndex,
                            2,
                            """
                                move-object t1, v${overlayCall.registerC}
                                move-object t2, v${overlayCall.registerD}
                                invoke-interface { t1 }, $overlayType->$overlayNameMethodName()Ljava/lang/String;
                                move-result-object t0
                                invoke-static { t0, t2 }, $EXTENSION_CLASS->showInPip(Ljava/lang/String;Ljava/lang/Enum;)Z
                                move-result t0
                                invoke-interface { v${overlayCall.registerC}, v${overlayCall.registerD} }, ${overlayCall.getReference<MethodReference>()}
                                move-result v$resultRegister
                                or-int/2addr v$resultRegister, t0
                                invoke-interface { t1 }, $overlayType->$overlayNameMethodName()Ljava/lang/String;
                                move-result-object t0
                                invoke-static { t0, t2 }, $EXTENSION_CLASS->hideInPip(Ljava/lang/String;Ljava/lang/Enum;)Z
                                move-result t0
                                if-eqz t0, :pip_visible
                                const/4 v$resultRegister, 0x0
                                :pip_visible
                                nop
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
