/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.hide.ambientmode

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.util.matchSingle
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.layout.theme.lithoColorHookPatch
import app.morphe.patches.shared.layout.theme.lithoDrawableColorHook
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayMethodRef
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.sponsorblock.ControlsOverlayFingerprint
import app.morphe.patches.youtube.layout.theme.MainActivityOnCreateFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.navigation.EXTENSION_BROWSE_PAGE_INTERFACE
import app.morphe.patches.youtube.misc.navigation.addBrowsePageHook
import app.morphe.patches.youtube.misc.navigation.addBrowseViewHook
import app.morphe.patches.youtube.misc.navigation.addSearchResultsHook
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.navigation.navigationBarHookPatch
import app.morphe.patches.youtube.misc.playservice.is_21_02_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_03_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_12_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_43_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.patches.youtube.video.information.videoTimeHook
import app.morphe.util.findFieldFromToString
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.util.MethodUtil

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/AmbientModePatch;"

private const val EXTENSION_SHORTS_AMBIENT_COLORS_CLASS =
    "Lapp/morphe/extension/youtube/ambientlight/ShortsAmbientColors;"

private const val EXTENSION_ENHANCED_AMBIENT_MODE_CLASS =
    "Lapp/morphe/extension/youtube/ambientlight/AmbientLightController;"

private const val EXTENSION_PAGE_AMBIENT_COLORS_CLASS =
    "Lapp/morphe/extension/youtube/ambientlight/PageAmbientColors;"

/**
 * `disableAmbientMode(true)` returns true if ambient mode is not disabled in the Morphe settings.
 */
private const val EXTENSION_IS_AMBIENT_MODE_ENABLED =
    "$EXTENSION_CLASS->disableAmbientMode(Z)Z"

/**
 * CinematicContainerRenderer field 3 (presentation style) DYNAMIC_BLURRED:
 * the background takes the colors of the video.
 */
private const val PRESENTATION_STYLE_DYNAMIC_BLURRED = 5

/**
 * CinematicContainerRenderer used when the /next response has none.
 * Serialized from a server response, with field 3 (presentation style) = 5 (DYNAMIC_BLURRED)
 * and field 4.11 (ambient mode on by default) = true.
 */
private const val DEFAULT_CINEMATIC_CONTAINER_RENDERER =
    "EgsQ94CqmwMdAAAAABIGEPeAqpsDEgsQgICAmAMdAACAPxgFIpEBCICAgPgPEICAgPgPGg0IkE4QiCcdAACAPyAUJQAAIEAoATUA" +
            "AIA/PQAAgkNFmpmZP00AAMA/VQAAgD9YAWpSDQAAIEAVAAAgQB0AACBAJQAAIEAyPBIREPeAqpsDHQAAAAAI94CqmwMSERCA" +
            "gICYAx0AAIA/CICAgJgDCAIdAAAAPyUAAAA/LQAAgD81AACAPw=="

val ambientModePatch = patch(
    name = "Ambient mode",
    description = "Adds Enhanced Ambient mode, Shorts ambient mode, ambient colors for the home page and channel pages, and options to force Ambient mode on, bypass its power saving restrictions, and disable it entirely or in fullscreen.",
) {
    dependsOn(
        settingsPatch,
        sharedExtensionPatch,
        versionCheckPatch,
        fixProtoLibraryPatch,
        playerTypeHookPatch,
        videoInformationPatch,
        browseIdHookPatch,
        navigationBarHookPatch,
        lithoColorHookPatch { is_21_30_or_greater },
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_ambient_mode_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_enhanced_ambient_mode", summary = true),
                    ListPreference("morphe_enhanced_ambient_mode_placement"),
                    NonInteractivePreference(
                        key = "morphe_enhanced_ambient_mode_strength",
                        tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference",
                        selectable = true
                    ),
                    NonInteractivePreference(
                        key = "morphe_enhanced_ambient_mode_blur",
                        tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference",
                        selectable = true
                    ),
                    NonInteractivePreference(
                        key = "morphe_enhanced_ambient_mode_smoothing",
                        tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference",
                        selectable = true
                    ),
                    SwitchPreference("morphe_enhanced_ambient_mode_readable_text", summary = true),
                    SwitchPreference("morphe_enhanced_ambient_mode_dim_while_scrolling", summary = true),
                    NonInteractivePreference(
                        key = "morphe_enhanced_ambient_mode_dim_duration",
                        tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference",
                        selectable = true
                    ),
                    ListPreference("morphe_enhanced_ambient_mode_battery_saving"),
                    SwitchPreference("morphe_shorts_ambient_mode", summary = true),
                    SwitchPreference("morphe_interface_ambient_colors", summary = true),
                    SwitchPreference("morphe_bypass_ambient_mode_restrictions", summary = true),
                    SwitchPreference("morphe_disable_ambient_mode"),
                    SwitchPreference("morphe_disable_fullscreen_ambient_mode"),
                )
            )
        )

        //
        // Enhanced Ambient mode.
        //
        lithoDrawableColorHook("$EXTENSION_ENHANCED_AMBIENT_MODE_CLASS->getLithoColor(Landroid/graphics/drawable/Drawable;I)I")
        videoTimeHook(EXTENSION_ENHANCED_AMBIENT_MODE_CLASS, "setVideoTime")

        // Battery saving captures the video less often, and a scene cut as it goes to the screen.
        // The coded frames are followed from decoder input to output release (including flush on seek).
        val queueInputBufferCall = "Landroid/media/MediaCodec;->queueInputBuffer(IIIJI)V"
        Fingerprint(
            filters = listOf(methodCall(smali = queueInputBufferCall)),
            custom = { _, classDef -> !classDef.type.startsWith("Lapp/morphe/extension") }
        ).matchAllOrNull()?.forEach { match ->
            match.method.apply {
                findInstructionIndicesReversedOrThrow(methodCall(smali = queueInputBufferCall)).forEach { index ->
                    val start = getInstruction<RegisterRangeInstruction>(index).startRegister
                    addInstruction(
                        index,
                        "invoke-static/range { v$start .. v${start + 6} }, $EXTENSION_ENHANCED_AMBIENT_MODE_CLASS->" +
                                "onCodecInput(Landroid/media/MediaCodec;IIIJI)V"
                    )
                }
            }
        }
        val releaseOutputBufferCall = "Landroid/media/MediaCodec;->releaseOutputBuffer(IZ)V"
        Fingerprint(
            filters = listOf(methodCall(smali = releaseOutputBufferCall)),
            custom = { _, classDef -> !classDef.type.startsWith("Lapp/morphe/extension") }
        ).matchAllOrNull()?.forEach { match ->
            match.method.apply {
                findInstructionIndicesReversedOrThrow(methodCall(smali = releaseOutputBufferCall)).forEach { index ->
                    val instruction = getInstruction(index)
                    val call = "$EXTENSION_ENHANCED_AMBIENT_MODE_CLASS->" +
                            "onOutputBufferReleased(Landroid/media/MediaCodec;IZ)V"
                    if (instruction is RegisterRangeInstruction) {
                        val start = instruction.startRegister
                        addInstruction(index, "invoke-static/range { v$start .. v${start + 2} }, $call")
                    } else {
                        instruction as FiveRegisterInstruction
                        addInstruction(
                            index,
                            "invoke-static { v${instruction.registerC}, v${instruction.registerD}, " +
                                    "v${instruction.registerE} }, $call"
                        )
                    }
                }
            }
        }
        val releaseAtTimeCall = "Landroid/media/MediaCodec;->releaseOutputBuffer(IJ)V"
        Fingerprint(
            filters = listOf(methodCall(smali = releaseAtTimeCall)),
            custom = { _, classDef -> !classDef.type.startsWith("Lapp/morphe/extension") }
        ).matchAllOrNull()?.forEach { match ->
            match.method.apply {
                findInstructionIndicesReversedOrThrow(methodCall(smali = releaseAtTimeCall)).forEach { index ->
                    val instruction = getInstruction(index)
                    val call = "$EXTENSION_ENHANCED_AMBIENT_MODE_CLASS->" +
                            "onVideoFrameReleased(Landroid/media/MediaCodec;IJ)V"
                    if (instruction is RegisterRangeInstruction) {
                        val start = instruction.startRegister
                        addInstruction(index + 1, "invoke-static/range { v$start .. v${start + 3} }, $call")
                    } else {
                        instruction as FiveRegisterInstruction
                        addInstruction(
                            index + 1,
                            "invoke-static { v${instruction.registerC}, v${instruction.registerD}, " +
                                    "v${instruction.registerE}, v${instruction.registerF} }, $call"
                        )
                    }
                }
            }
        }
        val flushCall = "Landroid/media/MediaCodec;->flush()V"
        Fingerprint(
            filters = listOf(methodCall(smali = flushCall)),
            custom = { _, classDef -> !classDef.type.startsWith("Lapp/morphe/extension") }
        ).matchAllOrNull()?.forEach { match ->
            match.method.apply {
                findInstructionIndicesReversedOrThrow(methodCall(smali = flushCall)).forEach { index ->
                    val instruction = getInstruction(index)
                    val register = if (instruction is RegisterRangeInstruction) {
                        instruction.startRegister
                    } else {
                        (instruction as FiveRegisterInstruction).registerC
                    }
                    addInstruction(
                        index,
                        "invoke-static/range { v$register .. v$register }, $EXTENSION_ENHANCED_AMBIENT_MODE_CLASS->" +
                                "onCodecFlushed(Landroid/media/MediaCodec;)V"
                    )
                }
            }
        }
        // Without this the rows of the playlist panel keep their plain background.
        TouchFeedbackDrawableDrawFingerprint.let {
            it.methodOrNull?.apply {
                val index = it.instructionMatches.first().index
                val instruction = getInstruction<FiveRegisterInstruction>(index)

                replaceInstruction(
                    index,
                    "invoke-static { v${instruction.registerC}, v${instruction.registerD}, p0 }, " +
                            "$EXTENSION_ENHANCED_AMBIENT_MODE_CLASS->drawTouchFeedbackBackground(" +
                            "Landroid/graphics/drawable/Drawable;Landroid/graphics/Canvas;" +
                            "Landroid/graphics/drawable/Drawable;)V"
                )
            }
        }
        AmbientModeToggleFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<FiveRegisterInstruction>(index).registerE

                addInstruction(
                    index,
                    "invoke-static { v$register }, $EXTENSION_ENHANCED_AMBIENT_MODE_CLASS->" +
                            "setAmbientModeToggle(Ljava/lang/Boolean;)V"
                )
            }
        }
        ControlsOverlayFingerprint.let {
            it.clearMatch() // Parent fingerprint is shared and may have changed.
            it.method.apply {
                val checkCastIndex = it.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(checkCastIndex).registerA
                addInstruction(
                    checkCastIndex + 1,
                    "invoke-static { v$register }, $EXTENSION_ENHANCED_AMBIENT_MODE_CLASS->initialize(Landroid/view/ViewGroup;)V"
                )
            }
        }

        //
        // Shorts ambient mode.
        //
        MainActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { }, $EXTENSION_SHORTS_AMBIENT_COLORS_CLASS->initialize()V"
        )

        //
        // Interface ambient colors (home feeds and channel pages).
        //
        addBrowsePageHook(
            "$EXTENSION_PAGE_AMBIENT_COLORS_CLASS->setBrowsePage(${EXTENSION_BROWSE_PAGE_INTERFACE}Ljava/lang/String;)V"
        )
        addBrowseViewHook(
            "$EXTENSION_PAGE_AMBIENT_COLORS_CLASS->onBrowseViewCreated(${EXTENSION_BROWSE_PAGE_INTERFACE}Landroid/view/View;)V"
        )
        addSearchResultsHook("$EXTENSION_PAGE_AMBIENT_COLORS_CLASS->clearBrowseId()V")

        //
        // Bypass ambient mode restrictions.
        //
        fun MutableMethod.hook() {
            findInstructionIndicesReversedOrThrow(
                methodCall(IS_POWER_SAVE_MODE_METHOD_CALL)
            ).forEach { index ->
                val register = getInstruction<FiveRegisterInstruction>(index).registerC

                replaceInstruction(
                    index,
                    "invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->" +
                            "bypassAmbientModeRestrictions(Landroid/os/PowerManager;)Z",
                )
            }
        }

        val intentActionFingerprints = mutableListOf<Fingerprint>(
            IntentActionBroadcastReceiverFingerprint
        )
        if (!is_21_43_or_greater) {
            intentActionFingerprints += IntentActionSyntheticFingerprint
        }
        if (is_21_02_or_greater) {
            intentActionFingerprints += IntentActionBroadcastReceiverAlternativeFingerprint
        }
        intentActionFingerprints.forEach { fingerprint ->
            fingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches[2].index
                    val reference =
                        getInstruction<ReferenceInstruction>(index).reference as MethodReference

                    // This fingerprint is used multiple times.
                    PowerSaveModeSyntheticFingerprint.clearMatch()

                    // Match may be null, as it may have already been replaced by another fingerprint.
                    PowerSaveModeSyntheticFingerprint.matchOrNull(
                                        mutableClassDefBy(reference.definingClass)
                                    )?.method?.hook()

                    // 21.43+ inlines the lambda into the receiver.
                    if (is_21_43_or_greater) hook()
                }
            }
        }

        if (is_21_43_or_greater) {
            IntentActionSyntheticAlternativeFingerprint.method.hook()

            // 21.43+ inlines the lambdas that read the first value for the Ambient mode receiver.
            // The receiver is registered on the main thread, or asynchronously if a server flag is on.
            PowerSaveModeInitialValueFingerprint.method.hook()
            PowerSaveModeInitialValueAsyncFingerprint.method.hook()
        } else if (is_21_03_or_greater) {
            IntentActionSyntheticAlternativeLegacyFingerprint.method.hook()
        }

        //
        // Force ambient mode, unless it is disabled in the Morphe settings.
        // The flyout menu toggle of the player still turns it on and off.
        //

        // Feature flags. 21.30+ inlines the flag lookups and must patch 4 places for each flag.
        // Each flag is on if ambient mode is not disabled.
        if (!is_21_43_or_greater) AmbientModeFeatureFlagFingerprint.matchAllMethodIndicesForEach { index ->
            val moveResultIndex = indexOfFirstInstructionOrThrow(index, Opcode.MOVE_RESULT)
            val register = getInstruction<OneRegisterInstruction>(moveResultIndex).registerA

            addInstructions(
                moveResultIndex + 1,
                """
                    const v$register, 0x1
                    invoke-static/range { v$register .. v$register }, $EXTENSION_IS_AMBIENT_MODE_ENABLED
                    move-result v$register
                """
            )
        }

        // Black background experiment: ambient mode is always inactive, whatever the
        // CinematicContainerRenderer, power save mode or flyout menu toggle say.
        // Turn it off, so the watch page uses the same ambient mode and layout as outside the experiment.
        if (is_21_12_or_greater) AmbientModeBlackBackgroundFeatureFlagFingerprint.matchAllMethodIndicesForEach { index ->
            insertLiteralOverride(index, false)
        }

        // The /next response can have no CinematicContainerRenderer, a static color style
        // (the background does not change with the video, issue #3783)
        // or ambient mode off by default. Override what the server decides.
        val rendererClass = CinematicContainerRendererFingerprint.classDef
        val rendererType = rendererClass.type

        val styleMatches = CinematicContainerPresentationStyleFingerprint.instructionMatches
        val hasBitsField = styleMatches[0].fieldReference
        val styleHasBitMask = styleMatches[1].getInstruction<NarrowLiteralInstruction>().narrowLiteral
        val styleField = styleMatches[3].fieldReference

        val configField = CinematicContainerConfigFingerprint.matchSingle()
            .instructionMatches.last().fieldReference
        val enabledByDefaultField = CinematicContainerEnabledByDefaultFingerprint.matchSingle()
            .instructionMatches[3].fieldReference

        val defaultRendererField = rendererClass.fields.first { field ->
            field.type == rendererType && AccessFlags.STATIC.isSet(field.accessFlags)
        }

        val stateType = CinematicContainerRendererWithStateFingerprint.method
            .findFieldFromToString("rendererLoadedState=").type
        val stateMatch = cinematicContainerRendererLoadedStateFingerprint(stateType).matchSingle()
        val waitingStateField = stateMatch.instructionMatches[1].fieldReference
        val loadedStateField = stateMatch.instructionMatches[3].fieldReference

        CinematicContainerRendererWithStateFingerprint.classDef.apply {
            val constructor = methods.first { method ->
                MethodUtil.isConstructor(method) && method.parameterTypes.size == 2 &&
                        method.parameterTypes.first().toString() == stateType
            }
            val optionalType = constructor.parameterTypes[1].toString()
            val parameters = listOf(stateType, optionalType)

            val forceRendererMethod = addMethod(
                name = "patch_forceAmbientModeRenderer",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
                returnType = optionalType,
                parameters = parameters,
                smali = """
                    const/4 v0, 0x1
                    invoke-static { v0 }, $EXTENSION_IS_AMBIENT_MODE_ENABLED
                    move-result v0
                    if-nez v0, :enabled

                    # Ambient mode is disabled, so the renderer of the server is not used either.
                    # 21.43+ has no feature flags that turn ambient mode off.
                    invoke-static { }, $optionalType->empty()$optionalType
                    move-result-object p1
                    return-object p1

                    :enabled
                    # No /next response yet.
                    sget-object v0, $waitingStateField
                    if-eq p0, v0, :keep

                    invoke-virtual { p1 }, $optionalType->isPresent()Z
                    move-result v0
                    if-eqz v0, :create
                    invoke-virtual { p1 }, $optionalType->get()Ljava/lang/Object;
                    move-result-object v0
                    check-cast v0, $rendererType
                    goto :force

                    :create
                    sget-object v0, $defaultRendererField
                    const-string v1, "$DEFAULT_CINEMATIC_CONTAINER_RENDERER"
                    const/4 v2, 0x0
                    invoke-static { v1, v2 }, Landroid/util/Base64;->decode(Ljava/lang/String;I)[B
                    move-result-object v1
                    invoke-static { v0, v1 }, ${parseByteArrayMethodRef.get()!!}
                    move-result-object v0
                    check-cast v0, $rendererType

                    :force
                    iget v1, v0, $hasBitsField
                    or-int/lit8 v1, v1, $styleHasBitMask
                    iput v1, v0, $hasBitsField
                    const/4 v1, $PRESENTATION_STYLE_DYNAMIC_BLURRED
                    iput v1, v0, $styleField

                    # Only the default: the flyout menu toggle is saved separately and still applies.
                    iget-object v1, v0, $configField
                    if-eqz v1, :wrap
                    const/4 v2, 0x1
                    iput-boolean v2, v1, $enabledByDefaultField

                    :wrap
                    invoke-static { v0 }, $optionalType->of(Ljava/lang/Object;)$optionalType
                    move-result-object p1

                    :keep
                    return-object p1
                """
            )

            val rendererStateMethod = addMethod(
                name = "patch_getAmbientModeRendererState",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
                returnType = stateType,
                parameters = parameters,
                smali = """
                    invoke-virtual { p1 }, $optionalType->isPresent()Z
                    move-result v0
                    if-eqz v0, :keep
                    sget-object p0, $loadedStateField
                    :keep
                    return-object p0
                """
            )

            // Index 0: p1 and p2 are not written yet, so no free register is needed.
            constructor.addInstructions(
                0,
                """
                    invoke-static { p1, p2 }, $forceRendererMethod
                    move-result-object p2
                    invoke-static { p1, p2 }, $rendererStateMethod
                    move-result-object p1
                """
            )
        }

        //
        // Disable fullscreen ambient mode.
        //
        SetFullScreenBackgroundColorFingerprint.let {
            it.method.apply {
                val insertIndex = it.instructionMatches.first().index
                val register = getInstruction<FiveRegisterInstruction>(insertIndex).registerD

                addInstructions(
                    insertIndex,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->getFullScreenBackgroundColor(I)I
                        move-result v$register
                    """
                )
            }
        }
    }
}
