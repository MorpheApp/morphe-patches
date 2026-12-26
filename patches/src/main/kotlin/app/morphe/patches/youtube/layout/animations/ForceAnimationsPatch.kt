/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3872
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.animations

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.interaction.seekbar.smoothSeekbarPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_20_41_or_greater
import app.morphe.patches.youtube.misc.playservice.is_20_49_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_45_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/ForceAnimationsPatch;"
private const val EXTENSION_ANIMATIONS_MODE_CLASS =
    $$"Lapp/morphe/extension/youtube/patches/ForceAnimationsPatch$AnimationsMode;"
private const val EXTENSION_SETTINGS_CLASS = "Lapp/morphe/extension/youtube/settings/Settings;"
private const val EXTENSION_ENUM_SETTING_CLASS = "Lapp/morphe/extension/shared/settings/EnumSetting;"

/**
 * Adds a static method to the extension class that takes one value of [type] and returns it,
 * or another value for the "Force animations" setting.
 *
 * @param smali Code that runs after `v0` is set to the setting value. `v1` is free and `p0` is the value.
 */
private fun addForceAnimationsMethod(name: String, type: String, smali: String) {
    mutableClassDefBy(EXTENSION_CLASS).addMethod(
        name = name,
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
        returnType = type,
        parameters = listOf(type),
        smali = """
            sget-object v0, $EXTENSION_SETTINGS_CLASS->FORCE_ANIMATIONS:$EXTENSION_ENUM_SETTING_CLASS
            invoke-virtual { v0 }, $EXTENSION_ENUM_SETTING_CLASS->get()Ljava/lang/Enum;
            move-result-object v0
        """ + smali
    )
}

val forceAnimationsPatch = patch(
    name = "Force animations",
    description = "Adds an option to always turn on or off the app animations " +
            "that YouTube can turn off, such as the player transitions, " +
            "to animate the floating menus and the cursor of the search bar, " +
            "and to move the seekbar progress continuously while the video plays.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        // The seekbar progress moves continuously unless the animations are forced off.
        smoothSeekbarPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.APPEARANCE.addPreferences(
            ListPreference("morphe_force_animations"),
            SwitchPreference("morphe_animate_search_cursor", summary = true)
        )

        // The server can throttle or turn off each animation category, and then the app skips
        // the animation. For the watch transitions the player then jumps between the miniplayer,
        // the maximized player and its other states.
        AnimationDecisionForCategoryFingerprint.method.apply {
            val decisionType = returnType

            findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->getAnimationDecision(Ljava/lang/Object;)Ljava/lang/Object;
                        move-result-object v$register
                        check-cast v$register, $decisionType
                    """
                )
            }
        }

        // A/B tests can make the page transitions and the Shorts player skip the decision
        // above. Ask for it whenever the decision is overridden.
        buildList {
            add(PageTransitionAnimationHintsFeatureFlagFingerprint to PAGE_TRANSITION_ANIMATION_HINTS_FEATURE_FLAG)
            // 21.45+ always uses the Shorts animations.
            if (is_20_41_or_greater && !is_21_45_or_greater) {
                add(ShortsAnimationHintsFeatureFlagFingerprint to SHORTS_ANIMATION_HINTS_FEATURE_FLAG)
            }
        }.forEach { (fingerprint, flag) ->
            fingerprint.matchAll().forEach {
                it.method.insertLiteralOverride(
                    flag,
                    "$EXTENSION_CLASS->useAnimationDecision(Z)Z"
                )
            }
        }

        // The server can set the page animation type of navigation command to none,
        // and then the page transition is not animated even when the decision above is on.
        // When the animations are always on, the default animation is used instead.
        val pageAnimationTypeMethodName = "patch_getPageAnimationType"

        addForceAnimationsMethod(
            pageAnimationTypeMethodName,
            "I",
            """
                sget-object v1, $EXTENSION_ANIMATIONS_MODE_CLASS->ALWAYS_ON:$EXTENSION_ANIMATIONS_MODE_CLASS
                if-ne v0, v1, :server_value
                const/4 v1, $PAGE_ANIMATION_TYPE_NONE
                if-ne p0, v1, :server_value
                const/4 p0, $PAGE_ANIMATION_TYPE_UNSPECIFIED
                :server_value
                nop
                return p0
            """
        )

        val pageAnimationTypeMethod =
            PageTransitionEnterAnimationFingerprint.instructionMatches.first().getMethodCalled()

        pageAnimationTypeFingerprint(pageAnimationTypeMethod).method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->$pageAnimationTypeMethodName(I)I
                        move-result v$register
                    """
                )
            }
        }

        // The floating menus, such as the menu of a feed video on a tablet, are shown without an animation.
        // The animations are set when the popup window is created, before it is shown the first time.
        // The window animation is only used to close the menu.
        copyResources(
            "animations",
            ResourceGroup("anim", "morphe_floating_menu_exit.xml")
        )

        resourceXml("res/values/styles.xml").use { styles ->
            styles.root.appendChild("style") {
                setAttribute("name", "morphe_floating_menu_animation")
                appendChild("item") {
                    setAttribute("name", "android:windowExitAnimation")
                    text = "@anim/morphe_floating_menu_exit"
                }
            }
        }

        FloatingMenuPopupWindowShowFingerprint.matchAll(1..2).forEach { match ->
            // The view the popup is shown on is the button that opens the menu.
            val showCall = match.instructionMatches[1]
            val (showPopupRegister, anchorRegister) = showCall.instruction.registersUsed
            match.method.addInstruction(
                showCall.index,
                "invoke-static { v$showPopupRegister, v$anchorRegister }, $EXTENSION_CLASS->" +
                        "setFloatingMenuAnchor(Landroid/widget/PopupWindow;Landroid/view/View;)V"
            )

            val constructorCall = match.instructionMatches.first()
            val popupRegister = constructorCall.instruction.registersUsed[0]
            match.method.addInstruction(
                constructorCall.index + 1,
                "invoke-static { v$popupRegister }, $EXTENSION_CLASS->" +
                        "setFloatingMenuAnimation(Landroid/widget/PopupWindow;)V"
            )
        }

        // The cursor of the search bar blinks and jumps. It is drawn after the text instead,
        // so it fades in and out, and moves to its new position while typing.
        SearchEditTextFingerprint.classDef.apply {
            addMethod(
                name = "onDraw",
                accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL),
                returnType = "V",
                parameters = listOf("Landroid/graphics/Canvas;"),
                smali = """
                    invoke-super { p0, p1 }, $superclass->onDraw(Landroid/graphics/Canvas;)V
                    invoke-static { p0, p1 }, $EXTENSION_CLASS->drawSearchCursor(Landroid/widget/EditText;Landroid/graphics/Canvas;)V
                    return-void
                """
            )
        }

        // A/B test: the list below the player stops animating its content when it loads.
        // The flag is turned off when the animations are always on, and on when they are always off.
        if (is_20_49_or_greater) {
            val overrideMethodName = "patch_useFlowLayoutWatchPanel"

            addForceAnimationsMethod(
                overrideMethodName,
                "Z",
                """
                    sget-object v1, $EXTENSION_ANIMATIONS_MODE_CLASS->ALWAYS_ON:$EXTENSION_ANIMATIONS_MODE_CLASS
                    if-ne v0, v1, :not_always_on
                    const/4 p0, 0x0
                    return p0
                    :not_always_on
                    nop
                    sget-object v1, $EXTENSION_ANIMATIONS_MODE_CLASS->ALWAYS_OFF:$EXTENSION_ANIMATIONS_MODE_CLASS
                    if-ne v0, v1, :server_value
                    const/4 p0, 0x1
                    :server_value
                    nop
                    return p0
                """
            )

            FlowLayoutWatchPanelFeatureFlagFingerprint.matchAll().forEach {
                it.method.insertLiteralOverride(
                    FLOW_LAYOUT_WATCH_PANEL_FEATURE_FLAG,
                    "$EXTENSION_CLASS->$overrideMethodName(Z)Z"
                )
            }
        }
    }
}
