/*
 * Copyright 2026 Morphe.
 *
 * https://github.com/MorpheApp/morphe-patches/pull/1780
 * https://github.com/MorpheApp/morphe-patches/pull/5068
 * https://github.com/MorpheApp/morphe-patches/pull/5730
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.videoactionbar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.BuildInnerTubeProtoRequestUriFingerprint
import app.morphe.patches.shared.BuildInnerTubeProtoRequestUriLegacyFingerprint
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.immutableMethodRef
import app.morphe.patches.shared.misc.fix.proto.mutableCopyMethodRef
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.request.buildRequestPatch
import app.morphe.patches.shared.misc.request.hookBuildRequest
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.shared.misc.spoof.addMediaSessionOverride
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
import app.morphe.patches.youtube.interaction.nativeplaylistqueue.parseProtoInstructions
import app.morphe.patches.youtube.layout.hide.relatedvideos.watchNextResultsFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextSpannableString
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_39_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_02_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_25_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_49_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.WatchNextResponseParserFingerprint
import app.morphe.patches.youtube.shared.overrideRelatedVideoOverlay
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/RestoreOldVideoActionBarPatch;"

private const val EXTENSION_CONFIG_INFO_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/RestoreOldVideoActionBarPatch$ConfigInfoInterface;"

private const val EXTENSION_REQUEST_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/RestoreOldVideoActionBarPatch$RequestInterface;"

internal val restoreOldVideoActionBarPatch = patch(
    description = "Overrides 'X-Youtube-Cold-Config-Data', fixes 'Hide video action buttons' and 'Return YouTube Dislike', "
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        buildRequestPatch,
        fixProtoLibraryPatch,
        elementProtoParserHookPatch,
        lithoSpannableStringPatch,
        renderNextHookPatch,
    )

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            noTitleUnsortedPreferenceCategory(
                ListPreference("morphe_video_action_bar_layout"),
                SwitchPreference("morphe_show_full_video_title", summary = true),
            )
        )

        // The layout of the action bar is a field of its element, so the Classic and Minimal layouts
        // do not depend on the layout that the server sends.
        hookElement("$EXTENSION_CLASS->setVideoActionBarLayout")

        // The channel name below the title of the watch page opens the channel instead of the
        // description, as the rest of the text below the title does. Also shows the full title.
        hookElement("$EXTENSION_CLASS->setVideoMetadata")

        // The template of the title limits it to two lines. The limit is removed where the title is laid out.
        hookLithoSpannableString(EXTENSION_CLASS)
        hookRenderNextSpannableString(EXTENSION_CLASS)

        LithoTextLayoutMaxLinesFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.first().index
                val instruction = getInstruction<TwoRegisterInstruction>(index)
                val maxLinesRegister = instruction.registerA

                addInstructions(
                    index + 1,
                    """
                        iget-object t0, v${instruction.registerB}, ${it.instructionMatches[1].fieldReference}
                        invoke-static { t0, v$maxLinesRegister }, $EXTENSION_CLASS->getTextMaxLines(Ljava/lang/CharSequence;I)I
                        move-result v$maxLinesRegister
                    """
                )
            }
        }

        if (is_21_25_or_greater) {
            RenderNextTextLayoutMaxLinesFingerprint.matchAll().forEach { match ->
                match.method.addInstructions(
                    0,
                    """
                        move-object/from16 v0, p0
                        move/from16 v1, p8
                        invoke-static { v0, v1 }, $EXTENSION_CLASS->getTextMaxLines(Ljava/lang/CharSequence;I)I
                        move-result v0
                        move/from16 p8, v0
                    """
                )
            }

            RenderNextTextLineCountFingerprint.method.addInstructions(
                0,
                """
                    invoke-virtual { p2 }, Landroid/text/Layout;->getText()Ljava/lang/CharSequence;
                    move-result-object v0
                    invoke-static { v0, p0 }, $EXTENSION_CLASS->getTextMaxLines(Ljava/lang/CharSequence;I)I
                    move-result p0
                """
            )
        }

        // The two rows of the Classic Two-Rows layout are two elements, and the server sends one.
        watchNextResultsFingerprint(
            immutableMethodRef.get()!!.definingClass,
            with (WatchNextResponseParserFingerprint) {
                clearMatch() // Fingerprint is shared and indexes may no longer be correct.
                instructionMatches[2].fieldReference.definingClass
            }
        ).let {
            val sectionsField = it.instructionMatches.first().fieldReference
            val sectionClass = it.instructionMatches.last().fieldReference.definingClass
            val makeImmutableMethod = Fingerprint(
                definingClass = sectionsField.type,
                returnType = "V",
                parameters = listOf()
            ).originalMethod

            it.method.apply {
                val helperMethod = it.classDef.addMethod(
                    name = "patch_setTwoRowsSection",
                    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
                    parameters = listOf(parameterTypes.first().toString()),
                    smali = """
                        iget-object v0, p1, $sectionsField
                        invoke-interface { v0 }, Ljava/util/List;->isEmpty()Z
                        move-result v1
                        if-nez v1, :exit

                        # The section of the channel and the buttons is the first section.
                        # The others may have been changed in place by 'Hide related videos',
                        # and cannot be serialized.
                        const/4 v2, 0x0
                        invoke-interface { v0, v2 }, Ljava/util/List;->get(I)Ljava/lang/Object;
                        move-result-object v3
                        check-cast v3, Lcom/google/protobuf/MessageLite;
                        invoke-static { v3 }, $EXTENSION_CLASS->getTwoRowsSection(Lcom/google/protobuf/MessageLite;)[B
                        move-result-object v3
                        if-eqz v3, :exit

                        ${parseProtoInstructions(sectionClass, "v3", "v4", "v5")}
                        check-cast v4, $sectionClass

                        # The list of a parsed response cannot be modified. 'Hide related videos'
                        # relies on it, so the new list cannot be modified either.
                        invoke-interface { v0 }, ${immutableMethodRef.get()!!}
                        move-result v5
                        if-nez v5, :set
                        invoke-static { v0 }, ${mutableCopyMethodRef.get()!!}
                        move-result-object v0

                        :set
                        invoke-interface { v0, v2, v4 }, Ljava/util/List;->set(ILjava/lang/Object;)Ljava/lang/Object;
                        if-nez v5, :exit
                        invoke-interface { v0 }, $makeImmutableMethod
                        iput-object v0, p1, $sectionsField

                        :exit
                        return-void
                    """
                )

                addInstruction(
                    0,
                    "invoke-direct { p0, p1 }, $helperMethod"
                )
            }
        }

        if (is_20_39_or_greater) {
            addMediaSessionOverride("$EXTENSION_CLASS->useMediaSessionFeatureFlag(Z)Z")
        }

        hookBuildRequest(
            descriptor = "$EXTENSION_CLASS->fixVideoActionBar",
            hookHeader = true
        )

        val buildInnerTubeFingerprint = if (is_21_02_or_greater) BuildInnerTubeProtoRequestUriFingerprint
        else BuildInnerTubeProtoRequestUriLegacyFingerprint

        // Comment requests use the same 'next' endpoint as watch page requests.
        // Their config must not be overridden, so find out which requests are for the watch page.
        // Some app versions build requests in more than one class (21.16 has two, and the watch
        // page 'next' request uses the second one), so every request class is hooked.
        buildInnerTubeFingerprint.matchAll().forEach { uriMatch ->
            // uri.buildUpon().appendEncodedPath("youtubei/v1").appendEncodedPath(this.request.endpoint)
            val (requestField, endpointField) = uriMatch.method.let { method ->
                val appendEndpointIndex = method.indexOfFirstInstructionReversedOrThrow(
                    methodCall(name = "appendEncodedPath")
                )
                val endpointRegister = method.getInstruction<FiveRegisterInstruction>(appendEndpointIndex).registerD
                val endpointIndex = method.indexOfFirstInstructionReversedOrThrow(appendEndpointIndex) {
                    opcode == Opcode.IGET_OBJECT && (this as TwoRegisterInstruction).registerA == endpointRegister
                }
                val requestRegister = method.getInstruction<TwoRegisterInstruction>(endpointIndex).registerB
                val requestIndex = method.indexOfFirstInstructionReversedOrThrow(endpointIndex) {
                    opcode == Opcode.IGET_OBJECT && (this as TwoRegisterInstruction).registerA == requestRegister
                }
                Pair(
                    method.getInstruction<ReferenceInstruction>(requestIndex).reference as FieldReference,
                    method.getInstruction<ReferenceInstruction>(endpointIndex).reference as FieldReference
                )
            }

            uriMatch.classDef.apply {
                addPatchInterface(
                    EXTENSION_REQUEST_INTERFACE,
                    "patch_getEndpoint",
                    """
                        iget-object v0, p0, $requestField
                        iget-object v0, v0, $endpointField
                        return-object v0
                    """
                )
            }

            InnerTubeRequestBodyFingerprint.matchAll(uriMatch.classDef).forEach { bodyMatch ->
                bodyMatch.method.apply {
                    findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                        val register = getInstruction<OneRegisterInstruction>(index).registerA

                        addInstruction(
                            index,
                            "invoke-static { v$register, p0 }, $EXTENSION_CLASS->" +
                                    "onBuildRequestBody(Lcom/google/protobuf/MessageLite;$EXTENSION_REQUEST_INTERFACE)V"
                        )
                    }
                }
            }
        }

        // Each request class sets the config info of its request body, such as both request classes of 20.51.
        val configInfoClass = buildInnerTubeFingerprint.matchAll().map { uriMatch ->
            BuildInnerTubeProtoRequestBodyFingerprint.match(uriMatch.originalClassDef).let {
                val match = it.instructionMatches.first()
                val index = match.index
                val instruction = match.instruction
                val register = instruction.registersUsed[0]

                it.method.addInstructions(
                    index,
                    "invoke-static { v$register }, $EXTENSION_CLASS->fixVideoActionBar($EXTENSION_CONFIG_INFO_INTERFACE)V"
                )

                instruction.getReference<FieldReference>()!!.type
            }
        }.distinct().single()

        getConfigInfoFingerprint(configInfoClass).let {
            it.classDef.apply {
                mapOf(
                    0 to "patch_setColdConfigData",
                    1 to "patch_setColdHashData"
                ).forEach { (matchIndex, interfaceMethodName) ->
                    val coldDataField = it.instructionMatches[matchIndex].fieldReference

                    addPatchInterface(EXTENSION_CONFIG_INFO_INTERFACE, interfaceMethodName, coldDataField)
                }
            }
        }

        // fix: related video overlay is broken due to patch.
        overrideRelatedVideoOverlay("$EXTENSION_CLASS->fixRelatedVideoOverlay(Z)Z")

        // fix: The comment of the fullscreen quick actions is only in the response for the current config.
        // Without it, a loading spinner is shown in its place until the video is closed.
        if (is_21_49_or_greater) {
            listOf(
                PortraitFullscreenPivotFeatureFlagFingerprint,
                LandscapeFullscreenPivotFeatureFlagFingerprint
            ).forEach {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$EXTENSION_CLASS->useFullscreenPivot(Z)Z"
                )
            }
        }
    }
}
