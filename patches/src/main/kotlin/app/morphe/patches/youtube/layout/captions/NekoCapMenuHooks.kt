/*
 * Caption system enhancements contributed by itolkien.
 * https://github.com/itolkien
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.util.getReference
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.opcode
import app.morphe.patcher.methodCall
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.string
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.returnEarly
import app.morphe.patcher.util.p0Register
import app.morphe.patches.youtube.shared.YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val MENU = "Lapp/morphe/extension/youtube/patches/captions/CaptionMenu;"

/** Watch flyout dispatch and row binding verified against the 21.30.216 stock DEX. */
internal fun hookCommunityCaptionMenu() {
    val installed = installCommunityCaptionMenu()
    check(installed || !app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater) {
        "Required NekoCap caption menu capability is missing on YouTube 21.30+"
    }
}

private fun installCommunityCaptionMenu(): Boolean {
    val availability = Fingerprint(
        returnType = "V",
        parameters = listOf("L"),
        filters = listOf(
            opcode(Opcode.CHECK_CAST),
            fieldAccess(opcode = Opcode.IPUT_BOOLEAN, type = "Z", location = MatchAfterImmediately()),
            opcode(Opcode.XOR_INT_LIT8, location = MatchAfterImmediately()),
            fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
            methodCall(opcode = Opcode.INVOKE_INTERFACE, parameters = emptyList(), returnType = "L",
                location = MatchAfterImmediately()),
            opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
            string("menu_item_captions", location = MatchAfterImmediately()),
            methodCall(smali = "Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;", location = MatchAfterImmediately()),
            opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
            methodCall(opcode = Opcode.INVOKE_VIRTUAL,
                parameters = listOf("Ljava/lang/String;", "Ljava/lang/Boolean;"), returnType = "V",
                location = MatchAfterImmediately()),
            opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately()),
        ),
    ).matchAllOrNull()?.singleOrNull() ?: return false
    val instructions = availability.instructionMatches
    val cast = instructions[0].instruction as? OneRegisterInstruction ?: return false
    val fieldStore = instructions[1].instruction as? TwoRegisterInstruction ?: return false
    val flag = fieldStore.getReference<FieldReference>() ?: return false
    val providerType = cast.getReference<TypeReference>()?.type ?: return false
    if (flag.definingClass != providerType || cast.registerA != fieldStore.registerB) return false
    val accessor = instructions[3].instruction as? TwoRegisterInstruction ?: return false
    val modelField = accessor.getReference<FieldReference>() ?: return false
    val modelCall = instructions[4].instruction as? FiveRegisterInstruction ?: return false
    val getter = modelCall.getReference<MethodReference>() ?: return false
    val publish = instructions[9].methodReference
    if (modelField.definingClass != providerType || accessor.registerB != cast.registerA ||
        modelCall.registerC != accessor.registerA || getter.definingClass != modelField.type ||
        getter.returnType != publish.definingClass) return false
    val provider = mutableClassDefBy(providerType)
    val summaryUpdate = Fingerprint(
        definingClass = providerType,
        returnType = "V",
        filters = listOf(
            methodCall(reference = getter),
            opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
            fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = providerType, type = "Ljava/lang/String;",
                location = MatchAfterImmediately()),
            string("menu_item_captions", location = MatchAfterImmediately()),
            methodCall(opcode = Opcode.INVOKE_VIRTUAL, definingClass = getter.returnType,
                parameters = listOf("Ljava/lang/String;", "Ljava/lang/String;"), returnType = "V",
                location = MatchAfterImmediately()),
        ),
    ).matchAllOrNull()?.singleOrNull() ?: return false
    val summary = summaryUpdate.instructionMatches[2].fieldReference
    val summaryPublish = summaryUpdate.instructionMatches[4].methodReference
    val rowMatch = Fingerprint(
        definingClass = providerType,
        parameters = emptyList(),
        returnType = "L",
        filters = listOf(
            fieldAccess(opcode = Opcode.IGET_OBJECT, reference = summary),
            methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf("Ljava/lang/String;"),
                returnType = "V", location = MatchAfterImmediately()),
        ),
    ).matchAllOrNull()?.singleOrNull() ?: return false
    val row = rowMatch.method
    val rowSet = rowMatch.instructionMatches[1].methodReference
    val open = Fingerprint(
        definingClass = providerType,
        parameters = emptyList(),
        returnType = "V",
        filters = listOf(
            opcode(Opcode.NEW_INSTANCE),
            methodCall(opcode = Opcode.INVOKE_DIRECT, name = "<init>", parameters = listOf("Ljava/lang/Object;", "I")),
            fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = providerType, location = MatchAfterImmediately()),
            methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf("L"), returnType = "V",
                location = MatchAfterImmediately()),
            opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately()),
        ),
    ).matchAllOrNull()?.singleOrNull()?.method ?: return false
    val context = provider.fields.singleOrNull { it.type == "Landroid/content/Context;" } ?: return false
    val rowField = provider.fields.singleOrNull { it.type == row.returnType } ?: return false
    val implementation = row.implementation ?: return false
    val end = implementation.instructions.lastIndex
    val rowLoad = implementation.instructions.getOrNull(end - 2) as? TwoRegisterInstruction ?: return false
    val rowReturn = implementation.instructions.getOrNull(end) as? OneRegisterInstruction ?: return false
    // At the shared return, the preceding branch targets the stock row load.
    // Keep its receiver live and use locals only when the tail has the verified shape.
    if (open.p0Register < 2 || open.p0Register >= 16 || row.p0Register < 3 || row.p0Register >= 16 ||
        rowLoad.opcode != Opcode.IGET_OBJECT || rowLoad.getReference<FieldReference>() != rowField ||
        rowLoad.registerB != row.p0Register || rowLoad.registerA != rowReturn.registerA ||
        rowReturn.opcode != Opcode.RETURN_OBJECT ||
        implementation.instructions[end - 1].getReference<MethodReference>()?.name != "getClass") return false
    val appearanceLaunch = mutableClassDefBy(YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE).methods.singleOrNull {
        it.name == "startActivityForResult" &&
                it.parameterTypes == listOf("Landroid/content/Intent;", "I", "Landroid/os/Bundle;") &&
                it.returnType == "V"
    } ?: return false
    if (appearanceLaunch.p0Register >= 16) return false
    hookLithoSpannableString(MENU, "onCaptionMenuText")
    appearanceLaunch.addInstruction(0,
        "invoke-static { p0, p1 }, $MENU->redirectAppearanceIntent(Landroid/content/Context;Landroid/content/Intent;)V"
    )
    hookCaptionSheetExpansion()
    mutableClassDefBy(MENU).methods.single { it.name == "menuPresentationPatched" }.returnEarly(true)
    val entry = MENU.removeSuffix(";") + "\$WatchEntry;"
    provider.addPatchInterface(entry, "patch_refreshCommunityCaptionEntry", """
        iget-boolean v0, p0, $flag
        invoke-static { v0 }, $MENU->nativeCaptionEntryDisabled(Z)Z
        move-result v0
        invoke-static { v0 }, Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;
        move-result-object v0
        iget-object v1, p0, $modelField
        invoke-interface { v1 }, $getter
        move-result-object v1
        const-string v2, "menu_item_captions"
        invoke-virtual { v1, v2, v0 }, $publish
        iget-object v0, p0, $summary
        invoke-static { v0 }, $MENU->communityMenuSummary(Ljava/lang/String;)Ljava/lang/String;
        move-result-object v0
        invoke-virtual { v1, v2, v0 }, $summaryPublish
        return-void
    """)
    val receiver = cast.registerA
    availability.method.addInstructions(instructions[1].index + 1, """
        invoke-static/range { v$receiver .. v$receiver }, $MENU->bindWatchEntry($entry)V
        return-void
    """)

    open.addInstructions(0, """
        iget-boolean v0, p0, $flag
        iget-object v1, p0, $context
        invoke-static { v0, v1 }, $MENU->openCommunityWithoutNativeTracks(ZLandroid/content/Context;)Z
        move-result v0
        if-eqz v0, :native
        return-void
        :native
        nop
    """)

    // Keep p0 live through the shared return path, including when YouTube reuses the row.
    row.replaceInstruction(end - 2, "iget-object v0, p0, $rowField")
    row.replaceInstruction(end - 1, "invoke-virtual { v0 }, Ljava/lang/Object;->getClass()Ljava/lang/Class;")
    row.replaceInstruction(end, "return-object v0")
    row.addInstructions(end, """
        iget-object v1, p0, $summary
        invoke-static { v1 }, $MENU->communityMenuSummary(Ljava/lang/String;)Ljava/lang/String;
        move-result-object v2
        invoke-virtual { v0, v2 }, $rowSet
    """)
    return true
}

/** Use the native bottom sheet state setter once the extra caption rows are installed. */
private fun hookCaptionSheetExpansion() {
    val behavior = "Lcom/google/android/material/bottomsheet/BottomSheetBehavior;"
    val lookup = Fingerprint(
        definingClass = behavior,
        parameters = listOf("Landroid/view/View;"),
        returnType = behavior,
        filters = listOf(string("The view is not associated with BottomSheetBehavior")),
    ).matchAllOrNull()?.singleOrNull()?.originalMethod ?: return
    val changeState = Fingerprint(
        definingClass = behavior,
        parameters = listOf("I"),
        returnType = "V",
        filters = listOf(string("Cannot set state: 5")),
    ).matchAllOrNull()?.singleOrNull()?.originalMethod ?: return
    if (lookup.accessFlags and AccessFlags.STATIC.value == 0 ||
        changeState.accessFlags and AccessFlags.STATIC.value != 0) return
    val expand = mutableClassDefBy(MENU).methods.single { it.name == "expandNativeSheet" }
    expand.addInstructions(0, """
        invoke-static { p0 }, $lookup
        move-result-object p0
        invoke-virtual { p0, p1 }, $changeState
    """)
}
