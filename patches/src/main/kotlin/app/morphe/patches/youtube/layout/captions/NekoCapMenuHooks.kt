/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5740
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.returnEarly
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import app.morphe.patches.youtube.shared.YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/captions/CaptionMenu;"
private const val EXTENSION_ENTRY_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/CaptionMenu$WatchEntry;"

/**
 * Adds NekoCap and caption appearance to the Captions item of the watch player flyout menu.
 */
internal fun hookCommunityCaptionMenu() {
    val availability = CaptionMenuItemAvailabilityFingerprint
    val matches = availability.instructionMatches
    val providerType = matches[1].fieldReference.definingClass
    val enabledField = matches[1].fieldReference
    val modelField = matches[3].fieldReference
    val modelGetter = matches[4].methodReference
    val publishEnabled = matches[9].methodReference
    val summaryField = CaptionMenuItemSummaryFingerprint.instructionMatches[2].fieldReference
    val publishSummary = CaptionMenuItemSummaryFingerprint.instructionMatches[4].methodReference
    val provider = mutableClassDefBy(providerType)
    val contextField = provider.fields.single { it.type == "Landroid/content/Context;" }

    hookLithoSpannableString(EXTENSION_CLASS, "onCaptionMenuText")
    mutableClassDefBy(YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE).methods.single {
        it.name == "startActivityForResult" &&
                it.parameterTypes == listOf("Landroid/content/Intent;", "I", "Landroid/os/Bundle;")
    }.addInstruction(
        0,
        "invoke-static { p0, p1 }, $EXTENSION_CLASS->" +
                "redirectAppearanceIntent(Landroid/content/Context;Landroid/content/Intent;)V"
    )
    mutableClassDefBy(EXTENSION_CLASS).methods.single { it.name == "menuPresentationPatched" }.returnEarly(true)

    // Expand the flyout menu once the extra rows are added.
    mutableClassDefBy(EXTENSION_CLASS).methods.single { it.name == "expandNativeSheet" }.addInstructions(
        0,
        """
            invoke-static { p0 }, ${BottomSheetBehaviorFromFingerprint.originalMethod}
            move-result-object p0
            invoke-virtual { p0, p1 }, ${BottomSheetBehaviorSetStateFingerprint.originalMethod}
        """
    )

    provider.addPatchInterface(
        EXTENSION_ENTRY_INTERFACE,
        "patch_refreshCommunityCaptionEntry",
        """
            iget-boolean v0, p0, $enabledField
            invoke-static { v0 }, $EXTENSION_CLASS->nativeCaptionEntryDisabled(Z)Z
            move-result v0
            invoke-static { v0 }, Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;
            move-result-object v0
            iget-object v1, p0, $modelField
            invoke-interface { v1 }, $modelGetter
            move-result-object v1
            const-string v2, "menu_item_captions"
            invoke-virtual { v1, v2, v0 }, $publishEnabled
            iget-object v0, p0, $summaryField
            invoke-static { v0 }, $EXTENSION_CLASS->communityMenuSummary(Ljava/lang/String;)Ljava/lang/String;
            move-result-object v0
            invoke-virtual { v1, v2, v0 }, $publishSummary
            return-void
        """
    )

    // The extension publishes the availability, which also enables the item without native tracks.
    availability.method.apply {
        val provider = getInstruction<OneRegisterInstruction>(matches[0].index).registerA
        addInstructions(
            matches[1].index + 1,
            """
                invoke-static/range { v$provider .. v$provider }, $EXTENSION_CLASS->bindWatchEntry($EXTENSION_ENTRY_INTERFACE)V
                return-void
            """
        )
    }

    CaptionMenuItemClickFingerprint.method.apply {
        addInstructionsWithLabels(
            0,
            """
                iget-boolean v0, p0, $enabledField
                iget-object v1, p0, $contextField
                invoke-static { v0, v1 }, $EXTENSION_CLASS->openCommunityWithoutNativeTracks(ZLandroid/content/Context;)Z
                move-result v0
                if-eqz v0, :native
                return-void
            """,
            ExternalLabel("native", getInstruction(0))
        )
    }

    // Update the summary of a reused row.
    CaptionMenuItemRowFingerprint.let {
        it.method.apply {
            val setSummary = it.instructionMatches[1].methodReference
            val returnIndex = it.instructionMatches.last().index
            val row = getInstruction<OneRegisterInstruction>(returnIndex).registerA
            val summary = if (row == 0) 1 else 0
            addInstructionsAtControlFlowLabel(
                returnIndex,
                """
                    iget-object v$summary, p0, $summaryField
                    invoke-static { v$summary }, $EXTENSION_CLASS->communityMenuSummary(Ljava/lang/String;)Ljava/lang/String;
                    move-result-object v$summary
                    invoke-virtual { v$row, v$summary }, $setSummary
                """
            )
        }
    }
}
