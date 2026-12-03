/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3566
 * https://github.com/MorpheApp/morphe-patches/pull/3837
 * https://github.com/MorpheApp/morphe-patches/pull/3891
 * Additional adaptations from https://github.com/itolkien/morphe-universal-captions
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/TranslatedCaptionPensPatch;"
private const val EXTENSION_CAPTION_REQUEST_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/TranslatedCaptionPensPatch$CaptionRequestInterface;"

/**
 * Auto-translated captions keep the pen (text style) ids of the original track, but the translated
 * text no longer lines up with the original segments. Channels that style their captions
 * (such as using an invisible pen for padding characters) can end up with the entire translated
 * line drawn with an invisible or black pen, so only the caption background is shown.
 *
 * Keep the user caption style unless the delivered translation proves a visible cue-wide pen.
 */
internal val translatedCaptionPensPatch = patch(
    description = "Fixes auto-translated captions of styled caption tracks showing an empty background.",
) {
    // Adds the caption track interface.
    dependsOn(sharedExtensionPatch, autoTranslateCaptionsPatch, versionCheckPatch)

    execute {
        // Track whether the caption track that is parsed is auto-translated.
        // The track is set from the request being parsed and not from the last requested url,
        // because cached tracks are parsed without a new request.
        CaptionFileParserFingerprint.let {
            val trackField = it.instructionMatches[1].fieldReference

            mutableClassDefBy(trackField.definingClass).apply {
                addPatchInterface(
                    EXTENSION_CAPTION_REQUEST_INTERFACE,
                    "patch_getCaptionTrack",
                    trackField
                )
            }

            it.method.addInstruction(
                0,
                "invoke-static { p1 }, $EXTENSION_CLASS->setParsedRequest(Ljava/lang/Object;)V"
            )
        }

        RequestResponseParserFingerprint.let {
            val requestMatch = it.instructionMatches[2]

            it.method.addInstructions(
                0,
                """
                    iget-object t0, p0, ${requestMatch.instruction.getReference<FieldReference>()}
                    invoke-static { t0 }, $EXTENSION_CLASS->setResponseParsedRequest(Ljava/lang/Object;)V
                """
            )
        }

        // Translated automatic captions can have orphan line break events,
        // and stable caption blocks use the source timing of automatic captions.
        CaptionFileParserFingerprint.instructionMatches.last().getMethodCalled().addInstructions(
            0,
            """
                invoke-static { p1 }, $EXTENSION_CLASS->repairPublisherInput(Ljava/io/InputStream;)Ljava/io/InputStream;
                move-result-object p1
            """
        )

        // Every pen lookup of the timed text parser (<pen>, <p> and <s> elements) uses the same method.
        val penLookup = TimedTextSegmentElementFingerprint.instructionMatches[2].getMethodCalled()
        penLookup.addInstructions(
            0,
            """
                invoke-static { p1 }, $EXTENSION_CLASS->getPenId(I)I
                move-result p1
            """
        )
        val penEdits = mutableListOf<() -> Unit>()
        try {
            val parser = TimedTextPenDefinitionFingerprint
            val fields = parser.instructionMatches
            val offset = fields[1].fieldReference
            check(offset.definingClass == penLookup.returnType)
            val color = fields[5].getInstruction<OneRegisterInstruction>().registerA
            val attributes = fields[4].getInstruction<FiveRegisterInstruction>().registerC

            val spans = Fingerprint(
                definingClass = penLookup.definingClass,
                returnType = "Ljava/lang/CharSequence;",
                parameters = listOf("Ljava/lang/String;", penLookup.returnType),
                filters = listOf(
                    methodCall(smali = "Landroid/text/style/RelativeSizeSpan;-><init>(F)V"),
                    methodCall(parameters = listOf("Landroid/text/SpannableStringBuilder;", "Ljava/lang/Object;"),
                        returnType = "V", location = MatchAfterImmediately()),
                    methodCall(parameters = listOf(penLookup.returnType), returnType = "I",
                        location = MatchAfterImmediately()),
                    opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
                ),
            )
            val spanFields = spans.instructionMatches
            val builder = spanFields[1].getInstruction<FiveRegisterInstruction>().registerC
            val pen = spanFields[2].getInstruction<FiveRegisterInstruction>().registerC
            val scratch = spanFields[3].getInstruction<OneRegisterInstruction>().registerA
            check(scratch != pen && scratch != builder && builder != pen)
            penEdits.add {
                parser.method.addInstructions(
                    fields[6].index,
                    """
                        invoke-static { v$color, v$attributes }, $EXTENSION_CLASS->explicitForegroundColor(Ljava/lang/String;Lorg/xml/sax/Attributes;)Ljava/lang/String;
                        move-result-object v$color
                    """,
                )
                spans.method.addInstructionsAtControlFlowLabel(
                    spanFields[2].index,
                    """
                        iget v$scratch, v$pen, $offset
                        invoke-static { v$builder, v$scratch }, $EXTENSION_CLASS->applyScriptOffset(Landroid/text/SpannableStringBuilder;I)V
                    """,
                )
            }
        } catch (e: Exception) {
            penEdits.clear()
            println("Caption pen restoration capability unavailable: ${e.message}")
        }
        penEdits.forEach { it() }
    }
}
