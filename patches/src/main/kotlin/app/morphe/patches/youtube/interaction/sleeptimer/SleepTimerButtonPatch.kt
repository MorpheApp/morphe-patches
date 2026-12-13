/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6359
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.sleeptimer

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import app.morphe.patches.youtube.layout.buttons.overlay.playerOverlayButtonsSettingsPatch
import app.morphe.patches.youtube.layout.player.icons.copyPlayerIconStyles
import app.morphe.patches.youtube.misc.commandrouter.commandRouterHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playercontrols.addPlayerTopButton
import app.morphe.patches.youtube.misc.playercontrols.playerTopButtonsPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import com.android.tools.smali.dexlib2.AccessFlags

private const val EXTENSION_BUTTON = "Lapp/morphe/extension/youtube/videoplayer/SleepTimerButton;"
private const val EXTENSION_PLAYER_SETTINGS_MENU_INTERFACE =
    $$"Lapp/morphe/extension/youtube/videoplayer/SleepTimerButton$PlayerSettingsMenu;"

@Suppress("unused")
val sleepTimerButtonPatch = patch(
    name = "Sleep timer button",
    description = "Adds an option to display a button in the video player that opens the sleep timer.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        playerTopButtonsPatch,
        playerOverlayButtonsSettingsPatch,
        commandRouterHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        // The thin and bold icons are in the app.
        copyPlayerIconStyles("sleeptimerbutton", "morphe_sleep_timer_button")

        addPlayerOverlayPreferences(
            SwitchPreference("morphe_sleep_timer_button")
        )

        addPlayerTopButton(EXTENSION_BUTTON)

        PlayerSettingsMenuShowFingerprint.classDef.apply {
            // Merges the menu of the video with the menu of the player.
            val menuType = methods.single {
                AccessFlags.STATIC.isSet(it.accessFlags) && it.parameterTypes.size == 2 &&
                        it.parameterTypes.all { type -> type.toString() == it.returnType }
            }.returnType
            val menuFields = fields.filter { it.type == menuType }

            addPatchInterface(
                EXTENSION_PLAYER_SETTINGS_MENU_INTERFACE,
                "patch_getMenus",
                """
                    const/4 v0, ${menuFields.size}
                    new-array v0, v0, [Lcom/google/protobuf/MessageLite;
                """ + menuFields.withIndex().joinToString("") { (index, field) ->
                    """
                        const/4 v1, $index
                        iget-object v2, p0, $field
                        aput-object v2, v0, v1
                    """
                } + """
                    return-object v0
                """
            )
        }

        PlayerSettingsMenuConstructorFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index + 1,
                "invoke-static { p0 }, $EXTENSION_BUTTON->" +
                        "setPlayerSettingsMenu($EXTENSION_PLAYER_SETTINGS_MENU_INTERFACE)V"
            )
        }
    }
}
