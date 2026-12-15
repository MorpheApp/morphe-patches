/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextSpannableString
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/captions/CaptionMenu;"
private const val EXTENSION_WATCH_ENTRY_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/CaptionMenu$WatchEntry;"

/**
 * Adds the community captions and caption appearance to the captions item of the player menu.
 */
internal fun hookCommunityCaptionMenu() {
    val availability = CaptionMenuItemAvailabilityFingerprint
    val availabilityMatches = availability.instructionMatches
    val providerType = availabilityMatches[1].fieldReference.definingClass
    val flagField = availabilityMatches[1].fieldReference
    val modelField = availabilityMatches[3].fieldReference
    val modelGetter = availabilityMatches[4].methodReference
    val availabilityPublish = availabilityMatches[9].methodReference

    val summaryUpdate = getCaptionMenuItemSummaryFingerprint(providerType, modelGetter)
    val summaryField = summaryUpdate.instructionMatches[2].fieldReference
    val summaryPublish = summaryUpdate.instructionMatches[4].methodReference

    val provider = mutableClassDefBy(providerType)
    val contextField = getCaptionMenuItemConstructorFingerprint(providerType)
        .instructionMatches.first().fieldReference

    hookLithoSpannableString(EXTENSION_CLASS, "onCaptionMenuText")
    hookRenderNextSpannableString(EXTENSION_CLASS, "onCaptionMenuText")

    MainActivityStartActivityForResultFingerprint.method.addInstructions(
        0,
        """
            invoke-static { p0, p1 }, $EXTENSION_CLASS->openAppearanceEditor(Landroid/content/Context;Landroid/content/Intent;)Z
            move-result t0
            if-eqz t0, :start
            return-void
            :start
            nop
        """
    )

    // Use the native bottom sheet state setter once the extra caption rows are installed.
    Fingerprint(definingClass = EXTENSION_CLASS, name = "expandNativeSheet").method.addInstructions(
        0,
        """
            invoke-static { p0 }, ${BottomSheetBehaviorFromViewFingerprint.method}
            move-result-object p0
            invoke-virtual { p0, p1 }, ${BottomSheetBehaviorSetStateFingerprint.method}
        """
    )
    Fingerprint(definingClass = EXTENSION_CLASS, name = "menuPresentationPatched").method.returnEarly(true)

    provider.addPatchInterface(
        EXTENSION_WATCH_ENTRY_INTERFACE,
        "patch_refreshCommunityCaptionEntry",
        """
            iget-boolean v0, p0, $flagField
            invoke-static { v0 }, $EXTENSION_CLASS->nativeCaptionEntryDisabled(Z)Z
            move-result v0
            invoke-static { v0 }, Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;
            move-result-object v0
            iget-object v1, p0, $modelField
            invoke-interface { v1 }, $modelGetter
            move-result-object v1
            const-string v2, "menu_item_captions"
            invoke-virtual { v1, v2, v0 }, $availabilityPublish
            iget-object v0, p0, $summaryField
            invoke-static { v0 }, $EXTENSION_CLASS->communityMenuSummary(Ljava/lang/String;)Ljava/lang/String;
            move-result-object v0
            invoke-virtual { v1, v2, v0 }, $summaryPublish
            return-void
        """
    )

    // Leave the native availability update intact when community captions are off.
    val provideRegister = availabilityMatches[0].getInstruction<OneRegisterInstruction>().registerA
    availability.method.addInstructions(
        availabilityMatches[1].index + 1,
        """
            invoke-static { v$provideRegister }, $EXTENSION_CLASS->bindWatchEntry($EXTENSION_WATCH_ENTRY_INTERFACE)Z
            move-result t0
            if-eqz t0, :native
            return-void
            :native
            nop
        """
    )

    getCaptionMenuOpenFingerprint(providerType).method.addInstructions(
        0,
        """
            iget-boolean v0, p0, $flagField
            iget-object v1, p0, $contextField
            invoke-static { v0, v1 }, $EXTENSION_CLASS->openCommunityWithoutNativeTracks(ZLandroid/content/Context;)Z
            move-result v0
            if-eqz v0, :native
            return-void
            :native
            nop
        """
    )

    getCaptionMenuRowFingerprint(providerType, summaryField).let {
        val rowSetter = it.instructionMatches[1].methodReference
        val rowField = it.instructionMatches[2].fieldReference
        val rowRead = it.instructionMatches[2].index

        it.method.apply {
            // The shared return overwrites p0 with the row. Keep p0, including when the row is reused.
            replaceInstruction(rowRead, "iget-object v0, p0, $rowField")
            replaceInstruction(rowRead + 1, "invoke-virtual { v0 }, Ljava/lang/Object;->getClass()Ljava/lang/Class;")
            replaceInstruction(rowRead + 2, "return-object v0")
            addInstructions(
                rowRead + 2,
                """
                    iget-object v1, p0, $summaryField
                    invoke-static { v1 }, $EXTENSION_CLASS->communityMenuSummary(Ljava/lang/String;)Ljava/lang/String;
                    move-result-object v2
                    invoke-virtual { v0, v2 }, $rowSetter
                """
            )
        }
    }
}
