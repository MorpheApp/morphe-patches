package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.youtube.shared.YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString

private const val MENU = "Lapp/morphe/extension/youtube/patches/captions/CaptionMenu;"

/** Watch flyout dispatch and row binding verified against the 21.30.216 stock DEX. */
internal fun hookCaptionAppearanceMenu() {
    if (packageMetadata.versionName != "21.30.216") return
    hookLithoSpannableString(MENU, "onCaptionMenuText")
    hookCaptionAppearanceEntry()
    hookCaptionSheetExpansion()
    mutableClassDefBy(MENU).methods.single { it.name == "menuPresentationPatched" }.returnEarly(true)
}

/** Captions settings intents from the player can be built by a navigation endpoint at runtime. */
private fun hookCaptionAppearanceEntry() {
    val launch = mutableClassDefBy(YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE).methods.single {
        it.name == "startActivityForResult" &&
                it.parameterTypes == listOf("Landroid/content/Intent;", "I", "Landroid/os/Bundle;") &&
                it.returnType == "V"
    }
    launch.addInstruction(0,
        "invoke-static { p0, p1 }, $MENU->redirectAppearanceIntent(Landroid/content/Context;Landroid/content/Intent;)V"
    )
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
