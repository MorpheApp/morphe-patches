/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3260
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.flair

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_45_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import java.util.logging.Logger

private const val EXTENSION_CLASS = "Lapp/morphe/extension/reddit/patches/ShowFlairsInHomeFeedPatch;"
private const val CACHED_POST_INTERFACE = $$"Lapp/morphe/extension/reddit/patches/ShowFlairsInHomeFeedPatch$CachedPost;"

@Suppress("unused")
val showFlairsInHomeFeedPatch = patch(
    name = "Show flairs in home feed",
    description = "Adds an option to show post flair badges in the home feed. " +
            "This patch works with Reddit 2026.24.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_24_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Show flairs in home feed' requires Reddit 2026.24.0+"
            )
        }

        LinkConstructorFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { returnIndex ->
                addInstruction(
                    returnIndex,
                    "invoke-static { p0 }, $EXTENSION_CLASS->rememberFlair(Lcom/reddit/domain/model/Link;)V"
                )
            }
        }

        //
        // Resolve the app types and methods used to create a flair element.
        //

        val presentationModelType = PostFlairFeedPresentationModelToStringFingerprint.classDef.type
        val flairsElementType = PostFlairsElementToStringFingerprint.classDef.type
        val flairsSectionType = PostFlairsSectionToStringFingerprint.classDef.type
        val titleSectionType = FeedPostTitleSectionToStringFingerprint.classDef.type

        val (presentationModelConstructor, persistentListOfMethod, flairsElementConstructor) =
            PostFlairsElementMapperFingerprint.instructionMatches.let { matches ->
                listOf(matches[0], matches[1], matches[3]).map {
                    it.getInstruction<ReferenceInstruction>().reference
                }
            }

        // Smali that creates a flair element with a single flair in register v14.
        // Expects the link id in v11, the unique id in v12 and the identifier in v13.
        // Registers v1 to v10 are overwritten.
        // Parameters p1 to p4 are the flair, community, text color and background color.
        val createFlairsElementSmali = """
            new-instance v1, $presentationModelType
            move-object/from16 v2, p1
            const/4 v3, 0x0
            move-object v4, v11
            move-object/from16 v5, p2
            const-string v6, ""
            move-object/from16 v7, p3
            move-object/from16 v8, p4
            move-object v9, v2
            move-object v10, v2
            invoke-direct/range { v1 .. v10 }, $presentationModelConstructor
            filled-new-array { v1 }, [Ljava/lang/Object;
            move-result-object v1
            invoke-static { v1 }, $persistentListOfMethod
            move-result-object v1
            new-instance v2, $flairsElementType
            move-object v3, v11
            move-object v4, v12
            const/4 v5, 0x0
            move-object v6, v13
            move-object v7, v1
            invoke-direct/range { v2 .. v7 }, $flairsElementConstructor
            move-object v14, v2
        """

        // Classic posts show their flairs inside the classic post element.
        val classicElementFlairsField =
            ClassicPostElementConstructorFingerprint.instructionMatches.first().fieldReference
        val flairsElementFlairsField =
            PostFlairsElementConstructorFingerprint.instructionMatches.last().fieldReference

        //
        // Add flairs to post preview elements.
        //

        val (previewLinkIdField, previewUniqueIdField, previewIdentifierField, previewChildrenField) =
            PostPreviewFeedElementConstructorFingerprint.instructionMatches.let { matches ->
                listOf(matches[0], matches[1], matches[3], matches[6]).map { it.fieldReference }
            }

        val previewCopyFingerprint = PostPreviewFeedElementCopyFingerprint
        val previewCopyMethod = previewCopyFingerprint.method
        val previewFlairsField = previewCopyFingerprint.instructionMatches.last().fieldReference
        val previewClassicElementField =
            PostPreviewFeedElementClassicPostFingerprint.instructionMatches.first().fieldReference
        // Copy method bit mask where all values except the flairs element are copied from the original.
        val previewCopyMask = previewCopyFingerprint.instructionMatches.first()
            .getInstruction<NarrowLiteralInstruction>().narrowLiteral.inv()

        // Copy method arguments start at v15.
        var copyArgumentRegister = 15
        val copyArgumentsSmali = previewCopyMethod.parameterTypes.mapIndexed { index, type ->
            val register = copyArgumentRegister
            val isWide = type == "J" || type == "D"
            copyArgumentRegister += if (isWide) 2 else 1

            when {
                index == 0 -> "move-object/from16 v$register, p0"
                index == previewCopyMethod.parameterTypes.lastIndex -> "const v$register, $previewCopyMask"
                type == flairsElementType -> "move-object/from16 v$register, v14"
                isWide -> "const-wide/16 v$register, 0x0"
                else -> "const/16 v$register, 0x0"
            }
        }.joinToString("\n")

        PostPreviewFeedElementToStringFingerprint.classDef.addCachedPostMethods(
            linkIdField = previewLinkIdField,
            addHomeFlairSmali = """
                move-object/from16 v0, p0
                iget-object v1, v0, $previewFlairsField
                if-nez v1, :return

                # The classic post element is only present in the classic post view.
                iget-object v1, v0, $previewClassicElementField
                if-eqz v1, :add_flairs
                iget-object v1, v1, $classicElementFlairsField
                iget-object v1, v1, $flairsElementFlairsField
                invoke-interface { v1 }, Ljava/util/Collection;->isEmpty()Z
                move-result v1
                if-eqz v1, :return

                :add_flairs
                iget-object v11, v0, $previewLinkIdField
                iget-object v12, v0, $previewUniqueIdField
                iget-object v13, v0, $previewIdentifierField
                $createFlairsElementSmali

                # Use the copy method to create the child elements with the flairs element included.
                $copyArgumentsSmali
                invoke-static/range { v15 .. v${copyArgumentRegister - 1} }, $previewCopyMethod
                move-result-object v1
                iget-object v1, v1, $previewChildrenField
                iput-object v14, v0, $previewFlairsField
                iput-object v1, v0, $previewChildrenField
                const/4 v1, 0x1
                return v1

                # The post already has flairs.
                :return
                const/4 v1, 0x0
                return v1
            """
        )

        //
        // Add flairs to post sections.
        //

        val feedPostType = FeedPostSectionToStringFingerprint.classDef.type
        val (sectionLinkIdField, sectionSectionsField, sectionUniqueIdField, sectionIdentifierField) =
            FeedPostSectionConstructorFingerprint.instructionMatches.map { it.fieldReference }

        // Classic posts have no flairs section, and show their flairs inside the classic post section.
        val classicSectionType = ClassicPostSectionToStringFingerprint.classDef.type
        val classicSectionElementField =
            ClassicPostSectionConstructorFingerprint.instructionMatches.first().fieldReference

        FeedPostSectionToStringFingerprint.classDef.addCachedPostMethods(
            linkIdField = sectionLinkIdField,
            addHomeFlairSmali = """
                move-object/from16 v0, p0
                iget-object v11, v0, $sectionLinkIdField
                iget-object v12, v0, $sectionUniqueIdField
                iget-object v13, v0, $sectionIdentifierField
                $createFlairsElementSmali

                new-instance v1, $flairsSectionType
                invoke-direct { v1, v14 }, $flairsSectionType-><init>($flairsElementType)V

                # Copy the sections and insert the flairs section after the title section.
                new-instance v2, Ljava/util/ArrayList;
                invoke-direct { v2 }, Ljava/util/ArrayList;-><init>()V
                iget-object v3, v0, $sectionSectionsField
                invoke-interface { v3 }, Ljava/lang/Iterable;->iterator()Ljava/util/Iterator;
                move-result-object v3
                const/4 v6, -0x1
                :copy_sections
                invoke-interface { v3 }, Ljava/util/Iterator;->hasNext()Z
                move-result v4
                if-eqz v4, :insert_flairs
                invoke-interface { v3 }, Ljava/util/Iterator;->next()Ljava/lang/Object;
                move-result-object v5
                instance-of v4, v5, $flairsSectionType
                if-nez v4, :return

                # The flairs of a classic post are empty if the feed has no flair data.
                instance-of v4, v5, $classicSectionType
                if-eqz v4, :copy_section
                move-object v7, v5
                check-cast v7, $classicSectionType
                iget-object v7, v7, $classicSectionElementField
                iget-object v7, v7, $classicElementFlairsField
                iget-object v7, v7, $flairsElementFlairsField
                invoke-interface { v7 }, Ljava/util/Collection;->isEmpty()Z
                move-result v4
                if-eqz v4, :return

                :copy_section
                invoke-virtual { v2, v5 }, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z
                instance-of v4, v5, $titleSectionType
                if-eqz v4, :copy_sections
                invoke-virtual { v2 }, Ljava/util/ArrayList;->size()I
                move-result v6
                goto :copy_sections

                :insert_flairs
                if-ltz v6, :append_flairs
                invoke-virtual { v2, v6, v1 }, Ljava/util/ArrayList;->add(ILjava/lang/Object;)V
                goto :set_sections
                :append_flairs
                invoke-virtual { v2, v1 }, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z

                :set_sections
                invoke-virtual { v2 }, Ljava/util/ArrayList;->toArray()[Ljava/lang/Object;
                move-result-object v2
                invoke-static { v2 }, $persistentListOfMethod
                move-result-object v2
                iput-object v2, v0, $sectionSectionsField
                const/4 v1, 0x1
                return v1

                # The post already has flairs.
                :return
                const/4 v1, 0x0
                return v1
            """
        )

        FeedPostSectionMapperFingerprint.let {
            val returnMatch = it.instructionMatches.last()
            val sectionRegister = returnMatch.getInstruction<OneRegisterInstruction>().registerA

            it.method.addInstructions(
                returnMatch.index,
                """
                    invoke-static { v$sectionRegister }, $EXTENSION_CLASS->showHomeFlair(Ljava/lang/Object;)Ljava/lang/Object;
                    move-result-object v$sectionRegister
                    check-cast v$sectionRegister, $feedPostType
                """
            )
        }

        FeedElementProcessorFingerprint.method.apply {
            val elementsRegister = p0Register + 2

            addInstructions(
                0,
                """
                    invoke-static { v$elementsRegister }, $EXTENSION_CLASS->showHomeFlairs(Ljava/util/List;)Ljava/util/List;
                    move-result-object v$elementsRegister
                """
            )
        }

        // After a feed page is shown, Reddit loads the full posts of the page in the background,
        // and the full posts include the flairs. This secondary fetch is removed for post previews,
        // by a feature flag before 2026.45.0. Keep the fetch, so their flairs are available.
        hookPostPreviewSecondaryFetch(EXTENSION_CLASS)

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

/**
 * Lets [extensionClass] keep the secondary fetch of the full posts of a feed page,
 * which Reddit removes for post previews. More patches hook it, and each hook passes the value on.
 */
internal fun hookPostPreviewSecondaryFetch(extensionClass: String) {
    val postsToLoadFingerprint = if (is_2026_45_0_or_greater) {
        PostsToLoadFingerprint
    } else {
        PostsToLoadLegacyFingerprint
    }

    postsToLoadFingerprint.let {
        val flagMatch = it.instructionMatches.last()
        val flagRegister = flagMatch.getInstruction<OneRegisterInstruction>().registerA

        it.method.addInstructionsAtControlFlowLabel(
            flagMatch.index,
            """
                invoke-static { v$flagRegister }, $extensionClass->isPostPreviewSecondaryFetchRemoved(Z)Z
                move-result v$flagRegister
            """
        )
    }
}

/**
 * Adds [CACHED_POST_INTERFACE] and its methods to a post class.
 */
private fun MutableClass.addCachedPostMethods(
    linkIdField: FieldReference,
    addHomeFlairSmali: String
) {
    addPatchInterface(
        CACHED_POST_INTERFACE,
        "patch_getLinkId",
        linkIdField
    )

    addPatchInterface(CACHED_POST_INTERFACE, "patch_addHomeFlair", addHomeFlairSmali)
}
