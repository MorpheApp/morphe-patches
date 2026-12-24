/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2618
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.spoof

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchDefinition
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.getFreeRegisterProvider
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.all.misc.clone.setOrGetFallbackPackageName
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.util.setExtensionIsPatchIncluded
import app.morphe.util.toPublicAccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/shared/spoof/MicroGStreamSpoofingPatch;"

/**
 * Setting above the 'Spoof video streams' switch, or empty for a root installation.
 */
internal val microGStreamSpoofingPreferences = mutableSetOf<BasePreference>()

/**
 * @param descriptor Called with the bytes of each token the app receives. Can be hooked more than once.
 */
internal fun hookTokenReceived(descriptor: String) {
    ReturnPoTokenFingerprint.let {
        val tokenBytesField = mutableClassDefBy(it.method.returnType).fields.single { field -> field.type == "[B" }
        val returnMatch = it.instructionMatches.last()
        // Hooks are added at the index of the return, so the instruction there can be of another hook.
        val tokenRegister = returnMatch.instruction.registersUsed.first()

        it.method.apply {
            val freeRegister = getFreeRegisterProvider(returnMatch.index, 1, tokenRegister).getFreeRegister()

            addInstructions(
                returnMatch.index,
                """
                    iget-object v$freeRegister, v$tokenRegister, $tokenBytesField
                    invoke-static { v$freeRegister }, $descriptor
                """
            )
        }
    }
}

/**
 * Lets the app use tokens of Morphe MicroG, so its own video streams work without spoofing them.
 */
internal fun microGStreamSpoofingPatch(
    originalAppPackageName: String,
    block: PatchDefinition.() -> Unit,
) = patch(
    description = "microGStreamSpoofingPatch",
) {
    block()

    execute {
        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        ServiceBindIntentUtilsFingerprint.let {
            it.method.apply {
                val serviceActionMatch = it.instructionMatches[2]
                val serviceActionIndex = serviceActionMatch.index
                val serviceActionRegister = serviceActionMatch.instruction.registersUsed[2]

                addInstructionsAtControlFlowLabel(
                    serviceActionIndex,
                    """
                        invoke-static { v$serviceActionRegister }, $EXTENSION_CLASS->overrideServiceAction(Ljava/lang/String;)Ljava/lang/String;
                        move-result-object v$serviceActionRegister
                    """
                )
            }
        }

        // Morphe MicroG only gives out tokens of the API to apps that send a statement.
        GetRemoteServiceFingerprint.let {
            it.method.apply {
                val extrasIndex = it.instructionMatches[1].index
                val extrasRegister = getInstruction<OneRegisterInstruction>(extrasIndex).registerA
                val clientRegister = it.instructionMatches.first().instruction.registersUsed.first()
                val actionRegister = getFreeRegisterProvider(
                    extrasIndex + 1, 1, extrasRegister, clientRegister
                ).getFreeRegister()
                val getServiceAction = PoTokenServiceActionFingerprint.method.name

                addInstructions(
                    extrasIndex + 1,
                    """
                        invoke-virtual { v$clientRegister }, $definingClass->$getServiceAction()Ljava/lang/String;
                        move-result-object v$actionRegister
                        invoke-static { v$actionRegister, v$extrasRegister }, $EXTENSION_CLASS->addApiStatement(Ljava/lang/String;Landroid/os/Bundle;)V
                    """
                )
            }
        }

        // Show in 'Stats for nerds' if the app has a token.
        // Must be before the timeout is changed, which moves the instructions of the same method.
        hookTokenReceived("$EXTENSION_CLASS->onTokenReceived([B)V")

        // If the app stops waiting it does not ask again, and playback stops after a minute.
        RequestPoTokenFingerprint.let {
            it.method.apply {
                it.instructionMatches.take(2).asReversed().forEach { timeoutMatch ->
                    val timeoutRegister = getInstruction<TwoRegisterInstruction>(timeoutMatch.index).registerA

                    addInstructions(
                        timeoutMatch.index + 1,
                        """
                            invoke-static { v$timeoutRegister }, $EXTENSION_CLASS->overrideTokenTimeout(I)I
                            move-result v$timeoutRegister
                        """
                    )
                }
            }
        }

        // Offer to spoof the video streams if YouTube rejects the token.
        val errorCodeField = mutableClassDefBy(PLAYER_ERROR_CLASS).fields.single { field ->
            field.type == "Ljava/lang/String;"
        }
        errorCodeField.accessFlags = errorCodeField.accessFlags.toPublicAccessFlags()

        PlayerFatalErrorFingerprint.method.addInstructions(
            0,
            """
                iget-object v0, p1, $errorCodeField
                invoke-static { v0 }, $EXTENSION_CLASS->onPlaybackFailed(Ljava/lang/String;)V
            """
        )
    }

    finalize {
        // The package name is not known before, because 'GmsCore support' depends on this patch.
        val isRootInstall = setOrGetFallbackPackageName(originalAppPackageName) == originalAppPackageName
        if (!isRootInstall) {
            microGStreamSpoofingPreferences.add(
                ListPreference(
                    key = "morphe_microg_stream_spoofing",
                    tag = "app.morphe.extension.shared.settings.preference.MicroGStreamSpoofingPreference"
                )
            )
        }
    }
}
