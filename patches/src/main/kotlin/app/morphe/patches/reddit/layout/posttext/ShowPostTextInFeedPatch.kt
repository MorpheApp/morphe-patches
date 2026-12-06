/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5897
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.posttext

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.flair.FeedPostSectionConstructorFingerprint
import app.morphe.patches.reddit.layout.flair.FeedPostSectionToStringFingerprint
import app.morphe.patches.reddit.layout.flair.PostFlairsElementMapperFingerprint
import app.morphe.patches.reddit.layout.keywordfilter.FeedElementGetLinkIdFingerprint
import app.morphe.patches.reddit.layout.keywordfilter.PreviewTextElementConstructorFingerprint
import app.morphe.patches.reddit.misc.compose.composePatch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.patches.reddit.shared.LinkConstructorFingerprint
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/ShowPostTextInFeedPatch;"
private const val POST_SECTION_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowPostTextInFeedPatch$PostSection;"
private const val PREVIEW_TEXT_SECTION_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowPostTextInFeedPatch$PreviewTextSection;"

/**
 * Register of the new preview text element. Its constructor arguments follow it, so the arguments
 * read with `iget-object` are in registers below 16, which that instruction requires.
 */
private const val ELEMENT_REGISTER = 8

@Suppress("unused")
val showPostTextInFeedPatch = patch(
    name = "Show post text in feed",
    description = "Adds an option to show the text of image, gallery and video posts " +
            "below the media in feeds, like the preview text of text posts. " +
            "This patch works with Reddit 2026.24.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch, composePatch)

    execute {
        if (!is_2026_24_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Show post text in feed' requires Reddit 2026.24.0+"
            )
        }

        //
        // Save the text of each post model that Reddit creates.
        //

        LinkConstructorFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { returnIndex ->
                addInstruction(
                    returnIndex,
                    "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->rememberText(Lcom/reddit/domain/model/Link;)V"
                )
            }
        }

        //
        // Resolve the app types and methods used to create a preview text section.
        //

        val (linkIdField, sectionsField, uniqueIdField, identifierField) =
            FeedPostSectionConstructorFingerprint.instructionMatches.map { it.fieldReference }

        val elementConstructor = PreviewTextElementConstructorFingerprint.method
        val elementType = elementConstructor.definingClass
        val elementParameters = elementConstructor.parameterTypes.map { it.toString() }

        // Link id, unique id, promoted, identifier, text, number of lines, is read, ...
        if (elementParameters.size < 7 ||
            elementParameters[0] != "Ljava/lang/String;" ||
            elementParameters[1] != "Ljava/lang/String;" ||
            elementParameters[2] != "Z" ||
            elementParameters[4] != "Ljava/lang/String;" ||
            elementParameters[5] != "I" ||
            elementParameters[6] != "Z"
        ) {
            throw PatchException("Unexpected PreviewTextElement constructor: $elementConstructor")
        }

        val previewTextSectionType = PreviewTextSectionToStringFingerprint.originalClassDef.type
        val previewTextSectionConstructor = PreviewTextSectionConstructorFingerprint.originalMethod
        val richTextSectionType = RichTextSectionToStringFingerprint.originalClassDef.type
        val mediaSectionTypes = listOf(
            ImageSectionToStringFingerprint,
            GallerySectionToStringFingerprint,
            VideoSectionToStringFingerprint
        ).map { it.originalClassDef.type }

        // Creates a persistent list from an array.
        val persistentListOfMethod = PostFlairsElementMapperFingerprint.instructionMatches[1].methodReference

        // Constructor arguments of the new element. The text is in p1 and the number of lines
        // in p2. Other values are false, 0 or null, the same as Reddit's own text post previews.
        var argumentRegister = ELEMENT_REGISTER + 1
        val constructorArgumentsSmali = elementParameters.mapIndexed { index, type ->
            val register = argumentRegister
            val isWide = type == "J" || type == "D"
            argumentRegister += if (isWide) 2 else 1

            when {
                index == 0 -> "iget-object v$register, v0, $linkIdField"
                index == 1 -> "iget-object v$register, v0, $uniqueIdField"
                index == 3 -> "iget-object v$register, v0, $identifierField\n" +
                        if (identifierField.type == type) "" else "check-cast v$register, $type"
                index == 4 -> "move-object/from16 v$register, p1"
                index == 5 -> "move/from16 v$register, p2"
                isWide -> "const-wide/16 v$register, 0x0"
                else -> "const/16 v$register, 0x0"
            }
        }.joinToString("\n")
        val lastArgumentRegister = argumentRegister - 1

        val mediaChecksSmali = mediaSectionTypes.joinToString("\n") { type ->
            """
                instance-of v6, v7, $type
                if-nez v6, :media_section
            """
        }

        // Copies the sections to a list in v3, and sets v5 to the index after the last media section.
        // Jumps to :return_false if the post already shows a text or has no media section.
        val copySectionsSmali = """
            move-object/from16 v0, p0
            new-instance v3, Ljava/util/ArrayList;
            invoke-direct { v3 }, Ljava/util/ArrayList;-><init>()V
            iget-object v4, v0, $sectionsField
            invoke-interface { v4 }, Ljava/lang/Iterable;->iterator()Ljava/util/Iterator;
            move-result-object v4
            const/4 v5, -0x1

            :copy_sections
            invoke-interface { v4 }, Ljava/util/Iterator;->hasNext()Z
            move-result v6
            if-eqz v6, :sections_copied
            invoke-interface { v4 }, Ljava/util/Iterator;->next()Ljava/lang/Object;
            move-result-object v7

            # The post already shows a text.
            instance-of v6, v7, $previewTextSectionType
            if-nez v6, :return_false
            instance-of v6, v7, $richTextSectionType
            if-nez v6, :return_false

            invoke-virtual { v3, v7 }, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z
            $mediaChecksSmali
            goto :copy_sections

            :media_section
            invoke-virtual { v3 }, Ljava/util/ArrayList;->size()I
            move-result v5
            goto :copy_sections

            :sections_copied
            # Not an image, gallery or video post.
            if-ltz v5, :return_false
        """

        val returnFalseSmali = """
            :return_false
            const/4 v1, 0x0
            return v1
        """

        //
        // Add the post text to feed post sections.
        //

        FeedPostSectionToStringFingerprint.classDef.apply {
            addPatchInterface(
                POST_SECTION_INTERFACE,
                "patch_getPostTextLinkId",
                linkIdField
            )

            addPatchInterface(
                POST_SECTION_INTERFACE,
                "patch_canAddPostText",
                """
                    $copySectionsSmali
                    const/4 v1, 0x1
                    return v1
                    $returnFalseSmali
                """
            )

            addPatchInterface(
                POST_SECTION_INTERFACE,
                "patch_addPostText",
                """
                    $copySectionsSmali

                    new-instance v$ELEMENT_REGISTER, $elementType
                    $constructorArgumentsSmali
                    invoke-direct/range { v$ELEMENT_REGISTER .. v$lastArgumentRegister }, $elementConstructor

                    new-instance v6, $previewTextSectionType
                    invoke-direct { v6, v$ELEMENT_REGISTER }, $previewTextSectionConstructor
                    invoke-virtual { v3, v5, v6 }, Ljava/util/ArrayList;->add(ILjava/lang/Object;)V

                    invoke-virtual { v3 }, Ljava/util/ArrayList;->toArray()[Ljava/lang/Object;
                    move-result-object v3
                    invoke-static { v3 }, $persistentListOfMethod
                    move-result-object v3
                    iput-object v3, v0, $sectionsField
                    const/4 v1, 0x1
                    return v1
                    $returnFalseSmali
                """
            )
        }

        // Reddit creates the sections of a feed page before the full posts with the text are
        // loaded, and rarely creates them again. The feed draws a post when it scrolls into view,
        // so the text is added on the main thread when the post is drawn, before it reads its sections.
        // The code is added in the restart group of the post, so that a state read by the extension
        // makes Compose draw the post again when the text arrives.
        FeedPostSectionContentFingerprint.let {
            val restartGroupMatch = it.instructionMatches.last()
            val startRestartGroup = restartGroupMatch.methodReference
            if (startRestartGroup.returnType != startRestartGroup.definingClass) {
                throw PatchException("Unexpected restart group call: $startRestartGroup")
            }

            val insertIndex = restartGroupMatch.index +
                    if (it.method.getInstruction(restartGroupMatch.index + 1).opcode ==
                        Opcode.MOVE_RESULT_OBJECT
                    ) 2 else 1

            it.method.addInstruction(
                insertIndex,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->showPostText(Ljava/lang/Object;)V"
            )
        }

        //
        // Add space between the media and the added text. Reddit copies the preview text element
        // when a post is read or translated, but keeps its link id, which tells the added texts apart.
        //

        PreviewTextSectionToStringFingerprint.classDef.addPatchInterface(
            PREVIEW_TEXT_SECTION_INTERFACE,
            "patch_getPreviewTextLinkId",
            """
                iget-object v0, p0, ${PreviewTextSectionConstructorFingerprint.instructionMatches.first().fieldReference}
                invoke-virtual { v0 }, ${FeedElementGetLinkIdFingerprint.originalMethod}
                move-result-object v0
                return-object v0
            """
        )

        PreviewTextSectionContentFingerprint.let {
            val modifierType = it.instructionMatches[1].methodReference.returnType
            val moveResultMatch = it.instructionMatches[2]
            val modifierRegister = moveResultMatch.getInstruction<OneRegisterInstruction>().registerA

            it.method.addInstructions(
                moveResultMatch.index + 1,
                """
                    move-object/from16 t0, p0
                    move-object/from16 t1, v$modifierRegister
                    invoke-static { t0, t1 }, $EXTENSION_CLASS->addPostTextTopPadding(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
                    move-result-object v$modifierRegister
                    check-cast v$modifierRegister, $modifierType
                """
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
