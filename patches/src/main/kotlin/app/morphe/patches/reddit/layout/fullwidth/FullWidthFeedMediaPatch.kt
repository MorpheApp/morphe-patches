/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3516
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.fullwidth

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.extension.sharedExtensionPatch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_36_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_38_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_43_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_46_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_49_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_50_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_53_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/FullWidthFeedMediaPatch;"

private const val EXTENSION_POST_CONTENT_PROPS_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/FullWidthFeedMediaPatch$PostContentProps;"

private const val EXTENSION_VIDEO_CONTENT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/FullWidthFeedMediaPatch$VideoContent;"

/**
 * Lets the extension show images and videos of the feed edge to edge. Does nothing if Reddit is
 * lower than 2026.24.0. Shared with "Post card style", so both patches can be used together.
 */
internal val feedMediaInsetPatch = patch {
    dependsOn(sharedExtensionPatch, versionCheckPatch)

    execute {
        if (!is_2026_24_0_or_greater) return@execute

        // Find which boolean getter of the feed post style is 'mediaInsetEnabled'.
        val styleClass = FeedPostStyleToStringFingerprint.classDef
        val insetGetterName = MediaInsetGetterFingerprint.method.name

        feedPostStyleMediaInsetFingerprint(
            styleClass.superclass!!, insetGetterName
        ).matchAll().forEach { match ->
            match.method.apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN).forEach { index ->
                    val register = getInstruction<OneRegisterInstruction>(index).registerA
                    addInstructions(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->isFeedMediaInsetEnabled(Z)Z
                            move-result v$register
                        """
                    )
                }
            }
        }

        // Media height is computed from the screen width minus the inset padding, regardless of
        // the post style. Without the padding the media is wider, so it must be taller to keep
        // its aspect ratio instead of being cropped.
        listOf(
            FeedImageSizeFingerprint,
            FeedImageMaxHeightFingerprint,
            FeedVideoHeightFingerprint,
            FeedGalleryHeightFingerprint
        ).forEach { fingerprint ->
            fingerprint.method.apply {
                val index = fingerprint.instructionMatches[1].index + 1
                val register = getInstruction<OneRegisterInstruction>(index).registerA
                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->getFeedMediaInset(I)I
                        move-result v$register
                    """
                )
            }
        }

        // YouTube videos in the feed are inset by their own flag and padding.
        YouTubeVideoSectionToStringFingerprint.let { toString ->
            val sectionClass = toString.classDef.type

            YouTubeVideoSectionConstructorFingerprint.let { constructor ->
                val index = constructor.instructionMatches.first().index
                val register = constructor.method.getInstruction<TwoRegisterInstruction>(index).registerA
                constructor.method.addInstructions(
                    index,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->isFeedMediaInsetEnabled(Z)Z
                        move-result v$register
                    """
                )
            }

            YouTubeVideoSectionContentFingerprint.let { content ->
                content.method.apply {
                    // Inset used for the height. Patched first, since it is after the other changes.
                    val insetIndex = content.instructionMatches[4].index + 1
                    val insetRegister = getInstruction<OneRegisterInstruction>(insetIndex).registerA
                    addInstructions(
                        insetIndex + 1,
                        """
                            invoke-static { v$insetRegister }, $EXTENSION_CLASS->getFeedYouTubeInset(I)I
                            move-result v$insetRegister
                        """
                    )

                    // Both the video and its container are clipped.
                    val shapeMethod = content.instructionMatches[2]
                        .methodReference
                    findInstructionIndicesReversedOrThrow(
                        methodCall(reference = shapeMethod)
                    ).forEach { shapeIndex ->
                        val shapeRegister = getInstruction<FiveRegisterInstruction>(shapeIndex).registerC
                        val resultRegister = getInstruction<OneRegisterInstruction>(shapeIndex + 1).registerA
                        addInstruction(shapeIndex + 2, "check-cast v$resultRegister, ${shapeMethod.returnType}")
                        replaceInstruction(
                            shapeIndex,
                            "invoke-static { v$shapeRegister }, " +
                                    "$EXTENSION_CLASS->applyMediaShape(Ljava/lang/Object;)Ljava/lang/Object;"
                        )
                    }
                    ApplyOriginalMediaShapeFingerprint.method.addInstructions(
                        0,
                        """
                            check-cast p0, ${shapeMethod.parameterTypes.first()}
                            invoke-static { p0 }, $shapeMethod
                            move-result-object p0
                            return-object p0
                        """
                    )

                    val paddingIndex = content.instructionMatches.first().index
                    val paddingRegister = getInstruction<OneRegisterInstruction>(paddingIndex).registerA
                    addInstructions(
                        paddingIndex + 1,
                        """
                            invoke-static { v$paddingRegister }, $EXTENSION_CLASS->getFeedYouTubeSidePadding(F)F
                            move-result v$paddingRegister
                        """
                    )
                }
            }
        }
    }
}

@Suppress("unused")
val fullWidthFeedMediaPatch = patch(
    name = "Full width feed media",
    description = "Adds an option to show images and videos edge to edge in the feed and post details, " +
            "without side padding and rounded corners."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch, feedMediaInsetPatch)

    execute {
        if (!is_2026_24_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Full width feed media' requires Reddit 2026.24.0+"
            )
        }

        // Images in the post details are inset by their own flag.
        val imageInsetField = PostImagePropsToStringFingerprint.instructionMatches.last().fieldReference
        PostImagePropsConstructorFingerprint.matchAll().forEach { match ->
            match.method.apply {
                findInstructionIndicesReversedOrThrow(
                    fieldAccess(imageInsetField, Opcode.IPUT_BOOLEAN)
                ).forEach { index ->
                    val register = getInstruction<TwoRegisterInstruction>(index).registerA
                    addInstructions(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->isMediaInsetEnabled(Z)Z
                            move-result v$register
                        """
                    )
                }
            }
        }

        // Post details. Older versions keep the padding there.
        if (is_2026_38_0_or_greater) {
            // Videos are padded by the post content around them.
            PostContentPropsToStringFingerprint.let {
                it.classDef.addPatchInterface(
                    EXTENSION_POST_CONTENT_PROPS_INTERFACE,
                    "patch_getPostContent",
                    it.instructionMatches.last().fieldReference
                )
            }
            GifAndVideoContentToStringFingerprint.classDef.interfaces.add(EXTENSION_VIDEO_CONTENT_INTERFACE)

            val postContentLambdaConstructorFingerprint = if (is_2026_49_0_or_greater) {
                PostContentLambdaConstructorFingerprint
            } else if (is_2026_46_0_or_greater) {
                PostContentLambdaConstructor_2026_46_Fingerprint
            } else {
                PostContentLambdaConstructorLegacyFingerprint
            }

            postContentLambdaConstructorFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { p5, p1 }, $EXTENSION_CLASS->isPostContentInset(ZLjava/lang/Object;)Z
                    move-result p5
                """
            )

            // Shown at a precomputed size, for the padded width.
            // The method has many registers, so the parameter registers can be too high for move-result.
            PostDetailVideoFingerprint.method.apply {
                addInstructions(
                    0,
                    """
                        invoke-static { p2, p3 }, $EXTENSION_CLASS->getPostVideoHeight(II)I
                        move-result v0
                        move/16 p3, v0
                        invoke-static { p2 }, $EXTENSION_CLASS->getPostVideoWidth(I)I
                        move-result v0
                        move/16 p2, v0
                        invoke-static { p14 }, $EXTENSION_CLASS->isMediaInsetEnabled(Z)Z
                        move-result v0
                        move/16 p14, v0
                    """
                )
            }

            // Embedded videos in the post details.
            PostDetailEmbedVideoFingerprint.let { embed ->
                embed.method.apply {
                    // The result usually replaces the unclipped modifier in the same register,
                    // so the call itself is replaced.
                    val shapeMatch = embed.instructionMatches.last()
                    val shapeIndex = shapeMatch.index
                    val shapeMethod = shapeMatch.methodReference
                    val shapeRegisters = shapeMatch.instruction.registersUsed
                    val resultRegister = getInstruction<OneRegisterInstruction>(shapeIndex + 1).registerA
                    addInstruction(shapeIndex + 2, "check-cast v$resultRegister, ${shapeMethod.returnType}")
                    replaceInstruction(
                        shapeIndex,
                        "invoke-static { ${shapeRegisters.joinToString { "v$it" }} }, " +
                                "$EXTENSION_CLASS->applyEmbedMediaShape(" +
                                "Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"
                    )
                    ApplyOriginalEmbedMediaShapeFingerprint.method.addInstructions(
                        0,
                        """
                            check-cast p0, ${shapeMethod.parameterTypes[0]}
                            check-cast p1, ${shapeMethod.parameterTypes[1]}
                            check-cast p2, ${shapeMethod.parameterTypes[2]}
                            invoke-static { p0, p1, p2 }, $shapeMethod
                            move-result-object p0
                            return-object p0
                        """
                    )

                    // Used for both the size and the padding.
                    findInstructionIndicesReversedOrThrow(postDetailHorizontalPaddingFilter()).forEach { index ->
                        val register = getInstruction<OneRegisterInstruction>(index + 1).registerA
                        addInstructions(
                            index + 2,
                            """
                                invoke-static { v$register }, $EXTENSION_CLASS->getMediaSidePadding(F)F
                                move-result v$register
                            """
                        )
                    }
                }
            }
        }

        if (is_2026_36_0_or_greater) {
            // Galleries in the post details. Same register limits as videos.
            // 2026.49.0 removed a parameter before the inset parameter, and 2026.53.0 removed two more.
            val insetRegister = when {
                is_2026_53_0_or_greater -> "p10"
                is_2026_49_0_or_greater -> "p12"
                else -> "p13"
            }
            val postDetailGalleryFingerprint = if (is_2026_53_0_or_greater) {
                PostDetailGalleryFingerprint
            } else if (is_2026_50_0_or_greater) {
                PostDetailGallery_2026_50_Fingerprint
            } else if (is_2026_49_0_or_greater) {
                PostDetailGallery_2026_49_Fingerprint
            } else if (is_2026_43_0_or_greater) {
                PostDetailGallery_2026_43_Fingerprint
            } else {
                PostDetailGalleryLegacyFingerprint
            }

            postDetailGalleryFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { $insetRegister }, $EXTENSION_CLASS->isMediaInsetEnabled(Z)Z
                    move-result v0
                    move/16 $insetRegister, v0
                """
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
