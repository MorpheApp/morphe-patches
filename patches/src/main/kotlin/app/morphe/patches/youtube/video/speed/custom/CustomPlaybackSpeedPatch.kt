/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2282
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.video.speed.custom

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.proxy.mutableTypes.MutableField
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.shared.misc.litho.context.conversionContextPatch
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.textcomponent.hookSpannableString
import app.morphe.patches.shared.misc.textcomponent.textComponentPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.youtube.misc.playservice.is_20_34_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_02_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_12_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.recyclerviewtree.addRecyclerViewTreeHook
import app.morphe.patches.youtube.misc.recyclerviewtree.recyclerViewTreeHookPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.InitializePlaybackSpeedValuesFingerprint
import app.morphe.patches.youtube.shared.PlaybackSpeedOnItemClickParentFingerprint
import app.morphe.patches.youtube.shared.SpeedLimiterFingerprint
import app.morphe.patches.youtube.shared.SpeedLimiterParentFingerprint
import app.morphe.patches.youtube.video.information.PlaybackSpeedOnItemClickFingerprint
import app.morphe.patches.youtube.video.speed.settingsMenuVideoSpeedGroup
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstLiteralInstructionOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/playback/speed/CustomPlaybackSpeedPatch;"

private const val EXTENSION_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/PlaybackSpeedMenuFilter;"

private const val EXTENSION_OLD_PLAYBACK_SPEED_MENU_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/playback/speed/CustomPlaybackSpeedPatch$OldPlaybackSpeedMenu;"

private val customPlaybackSpeedResourcePatch = patch {
    execute {
        copyResources(
            "speed",
            ResourceGroup(
                "drawable",
                "morphe_ic_link.xml",
                "morphe_ic_link_off.xml",
                "morphe_ic_music_note.xml",
                "morphe_ic_slow_motion_video.xml"
            )
        )
    }
}

internal val customPlaybackSpeedPatch = patch(
    description = "Adds custom playback speed options.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        lithoFilterPatch,
        versionCheckPatch,
        conversionContextPatch,
        textComponentPatch,
        recyclerViewTreeHookPatch,
        customPlaybackSpeedResourcePatch,
    )

    execute {
        settingsMenuVideoSpeedGroup.addAll(
            listOf(
                SwitchPreference("morphe_custom_speed_menu"),
                SwitchPreference("morphe_restore_old_speed_menu"),
                SwitchPreference("morphe_enable_playback_audio_pitch_controls"),
                SwitchPreference("morphe_playback_audio_time_stretching", summary = true),
                TextPreference(
                    "morphe_custom_playback_speeds",
                    inputType = InputType.TEXT_MULTI_LINE
                )
            )
        )

        settingsMenuVideoSpeedGroup.add(
            TextPreference("morphe_speed_tap_and_hold", inputType = InputType.NUMBER_DECIMAL),
        )

        // Override the min/max speeds that can be used.
        setOf(
            SpeedLimiterFingerprint,
            SpeedLimiterParentFingerprint
        ).forEach { fingerprint ->
            fingerprint.method.apply {
                val limitMinIndex = indexOfFirstLiteralInstructionOrThrow(0.25f)
                // Older unsupported targets use 2.0f and not 4.0f
                val limitMaxIndex = indexOfFirstLiteralInstructionOrThrow(4.0f)

                val limitMinRegister = getInstruction<OneRegisterInstruction>(limitMinIndex).registerA
                val limitMaxRegister = getInstruction<OneRegisterInstruction>(limitMaxIndex).registerA

                replaceInstruction(limitMinIndex, "const/high16 v$limitMinRegister, 0.0f")
                replaceInstruction(limitMaxIndex, "const/high16 v$limitMaxRegister, 8.0f")
            }
        }

        // Turn off client side flag that use server provided min/max speeds.
        if (is_20_34_or_greater) {
            ServerSideMaxSpeedFeatureFlagFingerprint.method.returnEarly(false)
        }

        // region Force old playback speed.

        // Replace the speeds float array with custom speeds.
        SpeedArrayGeneratorFingerprint.let {
            it.method.apply {
                val matches = it.instructionMatches
                val playbackSpeedsArrayType = "$EXTENSION_CLASS->customPlaybackSpeeds:[F"

                // Apply changes from last index to first to preserve indexes.
                val originalArrayFetchIndex = matches[5].index
                val originalArrayFetchDestination =
                    getInstruction<OneRegisterInstruction>(originalArrayFetchIndex).registerA
                replaceInstruction(
                    originalArrayFetchIndex,
                    "sget-object v$originalArrayFetchDestination, $playbackSpeedsArrayType"
                )

                val arrayLengthConstDestination = matches[3].getInstruction<OneRegisterInstruction>().registerA
                val newArrayIndex = matches[4].index
                addInstructions(
                    newArrayIndex,
                    """
                        sget-object v$arrayLengthConstDestination, $playbackSpeedsArrayType
                        array-length v$arrayLengthConstDestination, v$arrayLengthConstDestination
                    """
                )

                val sizeCallIndex = matches[0].index + 1
                val sizeCallResultRegister = getInstruction<OneRegisterInstruction>(sizeCallIndex).registerA
                replaceInstruction(sizeCallIndex, "const/4 v$sizeCallResultRegister, 0x0")
            }
        }

        // The extension shows the old playback speed menu with the speed menu last initialized.
        InitializePlaybackSpeedValuesFingerprint.let {
            it.classDef.addPatchInterface(
                EXTENSION_OLD_PLAYBACK_SPEED_MENU_INTERFACE,
                "patch_showOldPlaybackSpeedMenu",
                ShowOldPlaybackSpeedMenuFingerprint.method
            )
            it.method.addInstruction(
                0,
                "invoke-static { p0 }, $EXTENSION_CLASS->" +
                        "setOldPlaybackSpeedMenu($EXTENSION_OLD_PLAYBACK_SPEED_MENU_INTERFACE)V"
            )
        }

        // Fix restore old playback speed menu.
        if (is_21_12_or_greater) {
            val onItemClickClass: String
            val fragmentIdField: MutableField
            val fragmentManagerMethod : MethodReference
            PlaybackSpeedOnItemClickParentFingerprint.let {
                it.method.apply {
                    // Add a fragment id instance field to the class.
                    fragmentIdField = ImmutableField(
                        definingClass,
                        "INSTANCE",
                        "Ljava/lang/String;",
                        AccessFlags.PUBLIC.value,
                        null,
                        null,
                        null,
                    ).toMutable()
                    it.classDef.instanceFields.add(fragmentIdField)

                    onItemClickClass = definingClass
                    fragmentManagerMethod = it.instructionMatches.first()
                        .methodReference

                    val insertIndex = implementation!!.instructions.lastIndex

                    addInstruction(
                        insertIndex,
                        "iput-object p1, p0, $fragmentIdField"
                    )
                }
            }

            val bottomSheetAvailabilityPrimaryMethodCall : String
            val bottomSheetAvailabilitySecondaryMethodCall : String
            val bottomSheetBuilderMethodCall : String
            AudioTrackOldBottomSheetFingerprint.instructionMatches.apply {
                fun getMethodCall(offset: Int):String {
                    val methodReference = this[offset].methodReference

                    return methodReference.toString()
                        .replace(methodReference.definingClass, onItemClickClass)
                }
                bottomSheetAvailabilityPrimaryMethodCall = getMethodCall(0)
                bottomSheetAvailabilitySecondaryMethodCall = getMethodCall(1)
                bottomSheetBuilderMethodCall = getMethodCall(3)
            }

            ShowOldPlaybackSpeedMenuFingerprint.let {
                it.classDef.apply {
                    val onItemClickField = fields.single { field ->
                        field.type == onItemClickClass
                    }
                    val fragmentManagerField = fields.single { field ->
                        field.type == fragmentManagerMethod.definingClass
                    }
                    val helperMethod = addMethod(
                        name = "patch_showOldPlaybackSpeedBottomSheet",
                        accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
                        smali = """
                            # Check if the bottom sheet is available.
                            iget-object v0, p0, $onItemClickField
                            invoke-virtual { v0 }, $bottomSheetAvailabilityPrimaryMethodCall
                            move-result v1
                            if-nez v1, :ignore

                            # Check if the bottom sheet is available.
                            invoke-virtual { v0 }, $bottomSheetAvailabilitySecondaryMethodCall
                            move-result v1
                            if-nez v1, :ignore

                            # Check if the fragment ID is not null.
                            iget-object v2, v0, $fragmentIdField
                            if-eqz v2, :ignore

                            # Shows the bottom sheet dialog.
                            iget-object v1, p0, $fragmentManagerField
                            invoke-virtual { v1 }, $fragmentManagerMethod
                            move-result-object v1
                            invoke-virtual { v0, v1, v2 }, $bottomSheetBuilderMethodCall

                            :ignore
                            return-void
                        """
                    )

                    it.method.apply {
                        addInstructionsAtControlFlowLabel(
                            it.instructionMatches.last().index,
                            """
                                invoke-static { }, $EXTENSION_CLASS->restoreOldPlaybackSpeedMenu()Z
                                move-result t0
                                if-eqz t0, :ignore
                                invoke-direct { p0 }, $helperMethod
                                return-void
                                :ignore
                                nop
                            """
                        )
                    }
                }
            }
        } else if (is_21_02_or_greater) {
            FlyoutMenuNonLegacyFeatureFlagFingerprint.let {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$EXTENSION_CLASS->useNewFlyoutMenu(Z)Z"
                )
            }
        }

        // The playback speed item of the player settings menu shows the label of the speed in the
        // speeds of the old playback speed menu, and nothing for a speed that is not one of them.
        PlaybackSpeedItemSpeedFingerprint.let {
            it.method.addInstructionsAtControlFlowLabel(
                it.instructionMatches.last().index,
                "invoke-static { p2 }, $EXTENSION_CLASS->setPlaybackSpeedItemSpeed(F)V"
            )
        }

        PlaybackSpeedItemTextFingerprint.let {
            it.method.apply {
                val textIndex = it.instructionMatches.first().index
                val textRegister = getInstruction<TwoRegisterInstruction>(textIndex).registerA

                addInstructionsAtControlFlowLabel(
                    textIndex,
                    """
                        invoke-static { v$textRegister }, $EXTENSION_CLASS->getPlaybackSpeedItemText(Ljava/lang/String;)Ljava/lang/String;
                        move-result-object v$textRegister
                    """
                )
            }
        }

        // The old playback speed menu is a dialog at the bottom of the screen that cannot be dragged,
        // unlike the other menus. Let it be dragged downward to dismiss it.
        PlaybackSpeedOnItemClickFingerprint.classDef.apply {
            val superclasses = generateSequence(classDefBy(superclass!!)) { classDef ->
                classDef.superclass?.let { classDefByOrNull(it) }
            }
            val createViewParameters = listOf(
                "Landroid/view/LayoutInflater;",
                "Landroid/view/ViewGroup;",
                "Landroid/os/Bundle;"
            )
            fun Method.isCreateView() = returnType == "Landroid/view/View;" &&
                    parameterTypes.map { it.toString() } == createViewParameters

            if (methods.any { it.isCreateView() }) {
                throw PatchException("Old playback speed menu already creates its view")
            }
            // The list fragment of the menu that creates the view of the menu.
            val createViewMethod = superclasses.flatMap { it.methods }.first { method ->
                method.isCreateView() && method.implementation != null
            }
            // The dialog of the dialog fragment.
            val dialogField = superclasses.flatMap { it.fields }.single { field ->
                field.type == "Landroid/app/Dialog;"
            }

            addMethod(
                name = createViewMethod.name,
                returnType = "Landroid/view/View;",
                parameters = createViewParameters,
                smali = """
                    invoke-super { p0, p1, p2, p3 }, $superclass->${createViewMethod.name}(${createViewParameters.joinToString("")})Landroid/view/View;
                    move-result-object v0
                    iget-object v1, p0, $dialogField
                    invoke-static { v1, v0 }, $EXTENSION_CLASS->onOldPlaybackSpeedMenuViewCreated(Landroid/app/Dialog;Landroid/view/View;)Landroid/view/View;
                    move-result-object v0
                    return-object v0
                """
            )
        }

        // endregion

        // Close the unpatched playback dialog and show the custom speeds.
        addRecyclerViewTreeHook(EXTENSION_CLASS)

        // Required to check if the playback speed menu is currently shown.
        addLithoFilter(EXTENSION_FILTER)

        // endregion

        // region Custom tap and hold 2x speed.

        TapAndHoldSpeedFingerprint.let {
            it.clearMatch()
            it.method.apply {
                val speedIndex = it.instructionMatches.last().index
                val speedRegister = getInstruction<OneRegisterInstruction>(speedIndex).registerA

                addInstructions(
                    speedIndex + 1,
                    """
                        invoke-static { }, $EXTENSION_CLASS->getTapAndHoldSpeed()F
                        move-result v$speedRegister
                    """
                )

                val enabledIndex = it.instructionMatches[3].index
                val enabledRegister = getInstruction<OneRegisterInstruction>(enabledIndex).registerA

                addInstructions(
                    enabledIndex,
                    """
                        invoke-static { v$enabledRegister }, $EXTENSION_CLASS->disableTapAndHoldSpeed(Z)Z
                        move-result v$enabledRegister
                    """
                )
            }
        }

        hookSpannableString(
            classDescriptor = EXTENSION_CLASS,
            methodName = "onSeekEduOverlayLoaded",
            overrideSpan = true
        )

        // endregion

        // region Duplicate tap and hold speed overlay.

        // The player keeps one overlay per key in each of its two overlay layers. Online videos add the
        // overlay that shows the speed while the player is held to the layer the app keeps across videos,
        // and saved videos played without a connection add their own to the layer cleared for each video.
        // A saved video played after an online video then shows the speed twice.
        PlayerOverlayLayersFingerprint.instructionMatches.let { matches ->
            val firstLayerField = matches[0].fieldReference
            val secondLayerField = matches[2].fieldReference

            AddPlayerOverlaysFingerprint.let {
                val containsOverlayMethod = it.classDef.addMethod(
                    name = "patch_containsOverlay",
                    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
                    returnType = "Z",
                    parameters = listOf("Ljava/util/Set;", "Ljava/lang/Object;"),
                    smali = """
                        iget-object v0, p0, $firstLayerField
                        iget-object v1, p0, $secondLayerField
                        invoke-static { p1, p2, v0, v1 }, $EXTENSION_CLASS->containsOverlay(Ljava/util/Set;Ljava/lang/Object;Ljava/util/Map;Ljava/util/Map;)Z
                        move-result v0
                        return v0
                    """
                )

                it.method.apply {
                    val containsMatch = it.instructionMatches.last()
                    val keysRegister = containsMatch.instruction.registersUsed[0]
                    val keyRegister = containsMatch.instruction.registersUsed[1]

                    replaceInstruction(
                        containsMatch.index,
                        "invoke-direct { p0, v$keysRegister, v$keyRegister }, $containsOverlayMethod"
                    )
                }
            }
        }

        // endregion

        // region Disable audio offload if audio pitch controls are enabled.

        // With audio offload, the device hardware decodes the audio
        // and usually does not support changing the pitch, so the selected pitch is ignored.
        AudioOffloadEnabledFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->disableAudioOffload(Z)Z
                        move-result v$register
                    """
                )
            }
        }

        // endregion
    }
}
