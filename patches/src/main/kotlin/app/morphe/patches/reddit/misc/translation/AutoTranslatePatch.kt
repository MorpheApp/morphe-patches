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
import app.morphe.patches.reddit.misc.version.is_2026_44_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_46_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import java.util.logging.Logger

private const val EXTENSION = "Lapp/morphe/extension/reddit/patches/AutoTranslatePatch;"
private const val LEGACY_BAR = "Lapp/morphe/extension/reddit/patches/AutoTranslatePatch\$LegacyBar;"
private const val ITEM = "Lapp/morphe/extension/reddit/patches/AutoTranslatePatch\$Item;"

@Suppress("unused")
val autoTranslatePatch = patch(
    name = "Auto-translate",
    description = "Adds options to automatically translate posts and comments using Reddit's Translate button and choose the translation language. This patch works with Reddit 2026.24.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)
    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_24_0_or_greater) {
            Logger.getLogger(this::class.java.name).info("Auto-translate requires Reddit 2026.24.0 or newer.")
            return@execute
        }

        fun addItemId(id: FieldReference, container: FieldReference? = null) {
            val capture = container?.definingClass ?: id.definingClass
            ItemClickFingerprint(capture).matchAll().forEach { match ->
                val field = match.instructionMatches.first().fieldReference
                match.classDef.addPatchInterface(
                    ITEM,
                    "patch_getTranslationId",
                    """
                        iget-object v0, p0, $field
                        ${if (container == null) "" else "iget-object v0, v0, $container"}
                        iget-object v0, v0, $id
                        return-object v0
                    """
                )
            }
        }

        val legacy = !is_2026_40_0_or_greater
        val headerId = ItemIdFingerprint("MetadataHeaderElement(linkId=").instructionMatches.last().fieldReference
        val cardModel = HeaderComponentFingerprint(headerId.definingClass, legacy)
        val component = cardModel.instructionMatches.first().fieldReference
        addItemId(headerId, component)
        val classicModel = ItemIdFingerprint("ClassicPostElement(linkId=")
        val classicId = classicModel.instructionMatches.last().fieldReference
        addItemId(classicId)
        addItemId(ItemIdFingerprint("CommentHeaderViewState(commentIdWithKind=").instructionMatches.last().fieldReference)

        // Hook the indicators when drawn, including when Compose reuses a click handler.
        fun hook(name: String, model: String, state: String, click: String, staticFlag: String? = null) = """
            ${if (staticFlag != null) "if-nez $staticFlag, :skip_auto_translate" else ""}
            move-object/from16 t0, $model
            move-object/from16 t1, $state
            move-object/from16 t2, $click
            invoke-static/range { t0 .. t2 }, $EXTENSION->$name(Ljava/lang/Object;Ljava/lang/Enum;$CLICK)$CLICK
            move-result-object $click
            ${if (staticFlag != null) ":skip_auto_translate\nnop" else ""}
        """

        val extraFlag = is_2026_44_0_or_greater
        val postClick = if (extraFlag) "p6" else "p5"
        // The static indicator has no Translate / Show original button.
        PostIndicatorFingerprint(extraFlag).method.addInstructions(
            0, hook("post", postClick, "p0", postClick, if (extraFlag) "p2" else null)
        )
        CommentIndicatorFingerprint.method.addInstructions(0, hook("comment", "p2", "p0", "p2"))

        val metadata = ItemIdFingerprint(", linkIdWithKind=", skipUrl = legacy)
        val id = metadata.instructionMatches.last().fieldReference
        metadata.classDef.addPatchInterface(ITEM, "patch_getTranslationId", id)

        // Credit bar callbacks may capture only the action and an event sink. Read the
        // post id from the enclosing card, classic post or detail model instead.
        val revert = if (is_2026_46_0_or_greater) {
            CreditBarActionFingerprint.instructionMatches.last().fieldReference
        } else null

        fun hookCreditBar(fingerprint: Fingerprint) {
            val cast = fingerprint.instructionMatches.last()
            val click = "v${cast.instruction.registersUsed.first()}"
            val bind = if (revert != null) {
                val remember = if (fingerprint is CreditBarDetailFingerprint) "rememberDetailId" else "rememberCreditBarId"
                """
                    invoke-interface/range { p0 .. p0 }, $ITEM->patch_getTranslationId()Ljava/lang/String;
                    move-result-object t0
                    move-object/from16 t1, $click
                    invoke-static/range { t0 .. t1 }, $EXTENSION->$remember(Ljava/lang/String;$CLICK)V
                """
            } else {
                // Older credit bars pass a normal post click and no separate action.
                """
                    invoke-interface/range { p0 .. p0 }, $LEGACY_BAR->patch_getTranslationState()Ljava/lang/Enum;
                    move-result-object t1
                    move-object/from16 t0, $click
                    move-object/from16 t2, $click
                    invoke-static/range { t0 .. t2 }, $EXTENSION->post(Ljava/lang/Object;Ljava/lang/Enum;$CLICK)$CLICK
                    move-result-object $click
                """
            }
            fingerprint.method.addInstructions(cast.index + 1, bind)
        }

        if (is_2026_40_0_or_greater) {
            val card = CreditBarFeedFingerprint(headerId.definingClass, true, revert?.definingClass)
            val classic = CreditBarFeedFingerprint(classicId.definingClass, false, revert?.definingClass)
            val type = if (revert == null) LEGACY_BAR else ITEM
            val getter = if (revert == null) "patch_getTranslationState" else "patch_getTranslationId"
            val cardField = if (revert == null) card.instructionMatches[1].fieldReference else headerId
            val classicField = if (revert == null) classic.instructionMatches.first().fieldReference else classicId
            cardModel.classDef.addPatchInterface(
                type, getter,
                """
                    iget-object v0, p0, $component
                    iget-object v0, v0, $cardField
                    return-object v0
                """
            )
            classicModel.classDef.addPatchInterface(type, getter, classicField)
            hookCreditBar(card)
            hookCreditBar(classic)
        }
        if (revert != null) {
            hookCreditBar(CreditBarDetailFingerprint(id.definingClass, revert.definingClass))
            CreditBarButtonFingerprint(revert.definingClass).method.addInstructions(
                0,
                """
                    move-object/from16 t0, p0
                    iget-boolean t0, t0, $revert
                    move-object/from16 t1, p3
                    invoke-static/range { t0 .. t1 }, $EXTENSION->creditBar(Z$CLICK)$CLICK
                    move-result-object p3
                """
            )
        }

        PostDetailFingerprint(id.definingClass, extraFlag, legacy).let {
            val call = it.instructionMatches.last()
            val args = call.instruction.registersUsed
            val click = args[if (extraFlag) 3 else 2]
            val staticFlag = if (extraFlag) "v${args[2]}" else null
            it.method.addInstructions(call.index, hook("detail", "p1", "v${args[0]}", "v$click", staticFlag))
        }

        TranslationHeaderFingerprint.let {
            val call = it.instructionMatches.last()
            val value = call.instruction.registersUsed[2]
            it.method.addInstructions(
                call.index,
                """
                    invoke-static { v$value }, $EXTENSION->translationHeader(Ljava/lang/String;)Ljava/lang/String;
                    move-result-object v$value
                """
            )
        }
        setExtensionIsPatchIncluded(EXTENSION)
    }
}
