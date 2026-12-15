/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3384
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.originaltitles

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patches.shared.MediaSessionSetMetadataFingerprint
import app.morphe.patches.shared.misc.litho.relayout.lithoRelayoutPatch
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.rendernext.PaintUnitDrawFingerprint
import app.morphe.patches.youtube.misc.litho.rendernext.TextPaintUnitSetLayoutFingerprint
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextSpannableString
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.playservice.is_21_13_or_greater
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.video.videoid.hookBackgroundPlayVideoId
import app.morphe.patches.youtube.video.videoid.hookVideoId
import app.morphe.patches.youtube.video.videoid.videoIdPatch
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/originaltitles/RestoreOriginalTitlesPatch;"

private const val EXTENSION_RELAYOUT_CLASS =
    "Lapp/morphe/extension/shared/patches/LithoRelayoutPatch;"

internal val videoTitlesHookPatch = patch(
    description = "Hooks the video titles, video descriptions and channel descriptions.",
) {
    dependsOn(
        sharedExtensionPatch,
        elementProtoParserHookPatch,
        lithoSpannableStringPatch,
        lithoRelayoutPatch,
        renderNextHookPatch,
        videoIdPatch,
    )

    execute {
        // Elements are parsed on the main thread, where the original title cannot be fetched.
        // The element hook finds the translated title and starts fetching the original title,
        // and the text hook replaces the title text when the element is laid out. Titles not yet
        // fetched are shown as loading, and the Litho views are laid out again when fetched.
        hookElement("$EXTENSION_CLASS->restoreOriginalTitle")
        hookLithoSpannableString(EXTENSION_CLASS)
        hookRenderNextSpannableString(EXTENSION_CLASS)

        // RenderNext lays out a title that is loading with the text it replaces, as the loading text is shorter,
        // and the loading text is drawn in the bounds of the text. The text hook of RenderNext is used from 21.13.
        if (is_21_13_or_greater) {
            TextPaintUnitSetLayoutFingerprint.method.apply {
                // The layout is the last parameter.
                val layoutRegister = implementation!!.registerCount - 1
                addInstructions(
                    0,
                    """
                        invoke-static/range { v$layoutRegister .. v$layoutRegister }, $EXTENSION_RELAYOUT_CLASS->onRenderNextTextLayoutSet(Landroid/text/Layout;)Landroid/text/Layout;
                        move-result-object v$layoutRegister
                    """
                )
            }

            // An element can be laid out before it's shown, and its title fetched meanwhile,
            // so a placeholder is checked again when it's drawn.
            val drawMethod = PaintUnitDrawFingerprint.method
            TextPaintUnitSetLayoutFingerprint.classDef.methods.first { method ->
                method.name == drawMethod.name && method.parameterTypes == drawMethod.parameterTypes
                        && method.implementation != null
            }.addInstruction(
                0,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_RELAYOUT_CLASS->onRenderNextTextDrawn(Ljava/lang/Object;)V"
            )
        }

        // The original description is fetched when the video is opened,
        // and replaced when the description panel is opened.
        hookVideoId("$EXTENSION_CLASS->newVideoLoaded(Ljava/lang/String;)V")
        hookBackgroundPlayVideoId("$EXTENSION_CLASS->newVideoLoaded(Ljava/lang/String;)V")

        // The title of the media notification.
        MediaSessionSetMetadataFingerprint.let {
            it.clearMatch()
            it.method.apply {
                val index = it.instructionMatches.last().index
                val instruction = getInstruction<FiveRegisterInstruction>(index)
                val sessionRegister = instruction.registerC
                val metadataRegister = instruction.registerD

                addInstructions(
                    index,
                    """
                        invoke-static { v$sessionRegister, v$metadataRegister }, $EXTENSION_CLASS->restoreMediaMetadataTitle(Landroid/media/session/MediaSession;Landroid/media/MediaMetadata;)Landroid/media/MediaMetadata;
                        move-result-object v$metadataRegister
                    """
                )
            }
        }

        // The playlist panel on the watch page does not use Litho.
        PlaylistPanelVideoBindFingerprint.matchAll().forEach {
            it.method.apply {
                val titleViewField = it.instructionMatches.first().fieldReference
                // Video id is stored in a field of the view holder.
                val videoIdIndex = it.instructionMatches.last().index
                val insertIndex = videoIdIndex + 1
                val videoIdInstruction = getInstruction<TwoRegisterInstruction>(videoIdIndex)
                val videoIdRegister = videoIdInstruction.registerA
                val viewHolderRegister = videoIdInstruction.registerB
                addInstructions(
                    insertIndex,
                    """
                        iget-object t0, v$viewHolderRegister, $titleViewField
                        invoke-static { t0, v$videoIdRegister }, $EXTENSION_CLASS->restoreOriginalTitle(Landroid/widget/TextView;Ljava/lang/String;)V
                    """
                )
            }
        }

        // Compact videos do not use Litho, such as the videos of the watch history.
        hookCompactVideoTitle("$EXTENSION_CLASS->restoreOriginalTitle")

        // The suggested video at the end of a video in fullscreen does not use Litho.
        SuggestedVideoEndScreenBindFingerprint.let {
            it.method.apply {
                val rendererGetterMatch = it.instructionMatches.first()
                val rendererGetter = rendererGetterMatch.methodReference
                val endScreenRegister = rendererGetterMatch.getInstruction<FiveRegisterInstruction>().registerC
                // Video id is the only string of the renderer.
                val videoIdField = classDefBy(rendererGetter.returnType).instanceFields.single { field ->
                    field.type == "Ljava/lang/String;"
                }

                val setTitleMatch = it.instructionMatches.last()
                val insertIndex = setTitleMatch.index + 1
                val titleViewRegister = setTitleMatch.getInstruction<FiveRegisterInstruction>().registerC
                addInstructions(
                    insertIndex,
                    """
                        invoke-virtual { v$endScreenRegister }, $rendererGetter
                        move-result-object t0
                        iget-object t0, t0, $videoIdField
                        invoke-static { v$titleViewRegister, t0 }, $EXTENSION_CLASS->restoreOriginalTitle(Landroid/widget/TextView;Ljava/lang/String;)V
                    """
                )
            }
        }

        // The video information shown while the video is loading shows the title of the element that opened the video,
        // which can be marked with the video id.
        LoadingVideoInformationBindFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[4].index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, $EXTENSION_CLASS->restoreLoadingVideoTitle(Landroid/widget/TextView;)V"
                )
            }
        }

        // The fullscreen engagement overlay shows the title of the opened video without the video id.
        FullscreenEngagementOverlayFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, $EXTENSION_CLASS->restorePlayerTitle(Landroid/widget/TextView;)V"
                )
            }
        }

        // The minimal miniplayer shows the title of the opened video without the video id.
        MinimalMiniplayerTitleViewFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, $EXTENSION_CLASS->restorePlayerTitle(Landroid/widget/TextView;)V"
                )
            }
        }

        // The next video of the collapsed playlist panel does not include the video id.
        NextVideoTitleViewFingerprint.matchAll().forEach {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, $EXTENSION_CLASS->restoreKnownTitles(Landroid/widget/TextView;)V"
                )
            }
        }
    }
}

/**
 * Calls the extension method with the title view and the video id, after the title of a compact video is set.
 * Compact videos do not use Litho, such as the videos of the watch history.
 * Other patches can hook the same method, so its instructions are matched again.
 *
 * @param extensionMethod The class and name of a method with a TextView and a String parameter.
 */
internal fun hookCompactVideoTitle(extensionMethod: String) {
    CompactVideoBindFingerprint.let {
        it.clearMatch()
        it.method.apply {
            val rendererMatch = it.instructionMatches.first()
            val rendererRegister = rendererMatch.getInstruction<OneRegisterInstruction>().registerA
            val rendererType = rendererMatch.instruction.getReference<TypeReference>()!!.type
            // Video id is the only string of the renderer.
            val videoIdField = classDefBy(rendererType).instanceFields.single { field ->
                field.type == "Ljava/lang/String;"
            }

            val titleSetterMatch = it.instructionMatches.last()
            val titleSetter = titleSetterMatch.getMethodCalled()
            val titleViewField = compactVideoTitleSetterFingerprint(titleSetter.definingClass, titleSetter.name)
                .instructionMatches.first().fieldReference

            val insertIndex = titleSetterMatch.index + 1
            val presenterRegister = titleSetterMatch.getInstruction<FiveRegisterInstruction>().registerC
            addInstructions(
                insertIndex,
                """
                    iget-object t0, v$presenterRegister, $titleViewField
                    iget-object t1, v$rendererRegister, $videoIdField
                    invoke-static { t0, t1 }, $extensionMethod(Landroid/widget/TextView;Ljava/lang/String;)V
                """
            )
        }
    }
}
