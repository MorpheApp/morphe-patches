/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7442
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.translation

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_50_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import java.util.logging.Logger

private const val EXTENSION_CLASS = "Lapp/morphe/extension/reddit/patches/AutoTranslatePatch;"
private const val EXTENSION_ITEM_INTERFACE =
    "Lapp/morphe/extension/reddit/patches/AutoTranslatePatch\$Item;"
private const val EXTENSION_LEGACY_CREDIT_BAR_INTERFACE =
    "Lapp/morphe/extension/reddit/patches/AutoTranslatePatch\$LegacyCreditBar;"

@Suppress("unused")
val autoTranslatePatch = patch(
    name = "Auto-translate",
    description = "Adds options to automatically translate posts and comments using Reddit's Translate button " +
        "and choose the translation language. This patch works with Reddit 2026.24.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_24_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Auto-translate' requires Reddit 2026.24.0 or newer"
            )
        }

        // region Add the id of the post or comment to the app models.

        val headerId = MetadataHeaderElementToStringFingerprint.instructionMatches.last().fieldReference
        val postCard = if (is_2026_40_0_or_greater) {
            PostCardHeaderFingerprint(headerId.definingClass)
        } else {
            PostCardHeaderLegacyFingerprint(headerId.definingClass)
        }
        val postCardHeader = postCard.instructionMatches.first().fieldReference
        postCard.classDef.addPatchInterface(
            EXTENSION_ITEM_INTERFACE,
            "patch_getTranslationId",
            """
                iget-object v0, p0, $postCardHeader
                iget-object v0, v0, $headerId
                return-object v0
            """
        )

        val classicPostId = ClassicPostElementToStringFingerprint.instructionMatches.last().fieldReference
        ClassicPostElementToStringFingerprint.classDef.addPatchInterface(
            EXTENSION_ITEM_INTERFACE,
            "patch_getTranslationId",
            classicPostId
        )

        val commentId = CommentHeaderViewStateToStringFingerprint.instructionMatches.last().fieldReference
        CommentHeaderViewStateToStringFingerprint.classDef.addPatchInterface(
            EXTENSION_ITEM_INTERFACE,
            "patch_getTranslationId",
            commentId
        )

        val postDetailMetadata = if (is_2026_40_0_or_greater) {
            PostUnitMetadataToStringFingerprint
        } else {
            PostUnitMetadataToStringLegacyFingerprint
        }
        val postDetailId = postDetailMetadata.instructionMatches.last().fieldReference
        postDetailMetadata.classDef.addPatchInterface(
            EXTENSION_ITEM_INTERFACE,
            "patch_getTranslationId",
            postDetailId
        )

        // The click handler of a button only holds the model of its post or comment.
        // Other handlers of the same model also match, but never reach the extension.
        listOf(
            postCardHeader.definingClass,
            classicPostId.definingClass,
            commentId.definingClass
        ).forEach { model ->
            ModelClickFingerprint(model).matchAll().forEach { match ->
                match.classDef.addPatchInterface(
                    EXTENSION_ITEM_INTERFACE,
                    "patch_getTranslationId",
                    """
                        iget-object v0, p0, ${match.instructionMatches.first().fieldReference}
                        invoke-interface { v0 }, $EXTENSION_ITEM_INTERFACE->patch_getTranslationId()Ljava/lang/String;
                        move-result-object v0
                        return-object v0
                    """
                )
            }
        }

        // endregion

        // region Hook the buttons where they are drawn, as Compose can draw one again without its caller.

        if (is_2026_50_0_or_greater) {
            // The static indicator has no Translate or Show original button.
            PostIndicatorFingerprint.method.addInstructions(
                0,
                """
                    if-nez p2, :static_indicator
                    invoke-static { p0, p6 }, $EXTENSION_CLASS->post(Ljava/lang/Enum;$FUNCTION0_TYPE)$FUNCTION0_TYPE
                    move-result-object p6
                    :static_indicator
                    nop
                """
            )
        } else {
            PostIndicatorLegacyFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { p0, p5 }, $EXTENSION_CLASS->post(Ljava/lang/Enum;$FUNCTION0_TYPE)$FUNCTION0_TYPE
                    move-result-object p5
                """
            )
        }

        CommentIndicatorFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p2 }, $EXTENSION_CLASS->comment(Ljava/lang/Enum;$FUNCTION0_TYPE)$FUNCTION0_TYPE
                move-result-object p2
            """
        )

        // The click handler of an opened post has no id, so hook the caller of the indicator,
        // where the second parameter is the metadata of the post.
        val indicatorClass = CommentIndicatorFingerprint.classDef.type
        val postDetail = if (is_2026_40_0_or_greater) {
            PostDetailFingerprint(postDetailId.definingClass, indicatorClass)
        } else {
            PostDetailLegacyFingerprint(postDetailId.definingClass, indicatorClass)
        }
        postDetail.let {
            val call = it.instructionMatches.last()
            val registers = call.instruction.registersUsed
            val stateRegister = registers[0]

            if (is_2026_50_0_or_greater) {
                val staticRegister = registers[2]
                val clickRegister = registers[3]
                it.method.addInstructions(
                    call.index,
                    """
                        if-nez v$staticRegister, :static_indicator
                        invoke-static { p1, v$stateRegister, v$clickRegister }, $EXTENSION_CLASS->postDetail(${EXTENSION_ITEM_INTERFACE}Ljava/lang/Enum;$FUNCTION0_TYPE)$FUNCTION0_TYPE
                        move-result-object v$clickRegister
                        :static_indicator
                        nop
                    """
                )
            } else {
                val clickRegister = registers[2]
                it.method.addInstructions(
                    call.index,
                    """
                        invoke-static { p1, v$stateRegister, v$clickRegister }, $EXTENSION_CLASS->postDetail(${EXTENSION_ITEM_INTERFACE}Ljava/lang/Enum;$FUNCTION0_TYPE)$FUNCTION0_TYPE
                        move-result-object v$clickRegister
                    """
                )
            }
        }

        // endregion

        // region Hook the credit bar, which some posts show in place of the indicator.

        // The click handler of a credit bar has no id either. Hook it where Compose created or reused it,
        // in the methods of the models that have the id.
        fun hookCreditBarClick(fingerprint: Fingerprint, extensionMethod: String, modelInterface: String) {
            val cast = fingerprint.instructionMatches.last()
            val clickRegister = cast.instruction.registersUsed.first()
            fingerprint.method.addInstructions(
                cast.index + 1,
                """
                    invoke-static { p0, v$clickRegister }, $EXTENSION_CLASS->$extensionMethod($modelInterface$FUNCTION0_TYPE)$FUNCTION0_TYPE
                    move-result-object v$clickRegister
                """
            )
        }

        if (is_2026_50_0_or_greater) {
            val showOriginal = CreditBarTranslateActionToStringFingerprint.instructionMatches.last().fieldReference
            val actionType = showOriginal.definingClass

            hookCreditBarClick(
                CreditBarCardFingerprint(headerId.definingClass, actionType),
                "feedCreditBarClick",
                EXTENSION_ITEM_INTERFACE
            )
            hookCreditBarClick(
                CreditBarClassicFingerprint(classicPostId.definingClass, actionType),
                "feedCreditBarClick",
                EXTENSION_ITEM_INTERFACE
            )
            hookCreditBarClick(
                CreditBarDetailFingerprint(postDetailId.definingClass, actionType),
                "detailCreditBarClick",
                EXTENSION_ITEM_INTERFACE
            )

            CreditBarButtonFingerprint(actionType).method.addInstructions(
                0,
                """
                    iget-boolean t0, p0, $showOriginal
                    invoke-static { t0, p3 }, $EXTENSION_CLASS->creditBarButton(Z$FUNCTION0_TYPE)$FUNCTION0_TYPE
                    move-result-object p3
                """
            )
        } else if (is_2026_40_0_or_greater) {
            // The credit bars of 2026.40.0 have no Translate button of their own,
            // and use the click handler of the indicator.
            val card = CreditBarCardLegacyFingerprint(headerId.definingClass)
            postCard.classDef.addPatchInterface(
                EXTENSION_LEGACY_CREDIT_BAR_INTERFACE,
                "patch_getTranslationState",
                """
                    iget-object v0, p0, $postCardHeader
                    iget-object v0, v0, ${card.instructionMatches[1].fieldReference}
                    return-object v0
                """
            )

            val classic = CreditBarClassicLegacyFingerprint(classicPostId.definingClass)
            ClassicPostElementToStringFingerprint.classDef.addPatchInterface(
                EXTENSION_LEGACY_CREDIT_BAR_INTERFACE,
                "patch_getTranslationState",
                classic.instructionMatches.first().fieldReference
            )

            hookCreditBarClick(card, "legacyCreditBar", EXTENSION_LEGACY_CREDIT_BAR_INTERFACE)
            hookCreditBarClick(classic, "legacyCreditBar", EXTENSION_LEGACY_CREDIT_BAR_INTERFACE)
        }

        // endregion

        TranslationHeaderFingerprint.let {
            val call = it.instructionMatches.last()
            val valueRegister = call.instruction.registersUsed[2]
            it.method.addInstructions(
                call.index,
                """
                    invoke-static { v$valueRegister }, $EXTENSION_CLASS->translationHeader(Ljava/lang/String;)Ljava/lang/String;
                    move-result-object v$valueRegister
                """
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
