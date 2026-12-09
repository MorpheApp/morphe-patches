package app.morphe.patches.music.interaction.askmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

private const val EXTENSION_TOOLBAR_CLASS =
    "Lapp/morphe/extension/music/patches/askmusic/AskMusicToolbar;"

val askMusicPatch = patch(
    name = "Ask Music Studio",
    description = "Adds a custom AI playlist studio powered by your own Gemini API key, "
            + "with mood curves, track locking/swapping, local M3U saving, and YouTube Data API sync."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.GENERAL.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_music_ask_music_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_music_ask_music_enabled", summary = true),
                    NonInteractivePreference(
                        key = "morphe_music_ask_music_open_studio",
                        titleKey = "morphe_music_ask_music_open_studio_title",
                        summaryKey = "morphe_music_ask_music_open_studio_summary",
                        tag = "app.morphe.extension.music.settings.preference.AskMusicStudioPreference",
                        selectable = true
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_ask_music_configure_apis",
                        titleKey = "morphe_music_ask_music_configure_apis_title",
                        summaryKey = "morphe_music_ask_music_configure_apis_summary",
                        tag = "app.morphe.extension.music.settings.preference.AskMusicConfigPreference",
                        selectable = true
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_ask_music_default_track_count",
                        titleKey = "morphe_music_ask_music_default_track_count_title",
                        summaryKey = "morphe_music_ask_music_default_track_count_summary",
                        tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference"
                    )
                )
            )
        )

        // Add the Ask Music Studio toolbar button to res/menu/main_menu.xml
        resourceXml("res/menu/main_menu.xml").use { menu ->
            val avatarItem = menu.elementByAttribute("android:id", "@id/action_avatar")
            val showAsActionAttribute = avatarItem.attributeNames.single { it.endsWith(":showAsAction") }

            avatarItem.parent!!.insertChild(avatarItem.index, "item") {
                setAttribute("android:id", "@+id/morphe_ask_music_menu_item")
                setAttribute("android:title", "@string/morphe_music_ask_music_screen_title")
                setAttribute("android:orderInCategory", avatarItem.attribute("android:orderInCategory")!!)
                setAttribute("android:visible", "false")
                setAttribute(showAsActionAttribute, "always")
            }
        }

        AskMusicOnCreateOptionsMenuFingerprint.let {
            it.method.apply {
                val menuRegister = it.instructionMatches[1].getInstruction<FiveRegisterInstruction>().registerE

                addInstructionsAtControlFlowLabel(
                    it.instructionMatches.last().index,
                    "invoke-static { v$menuRegister }, $EXTENSION_TOOLBAR_CLASS->showToolbarButton(Landroid/view/Menu;)V"
                )
            }
        }

        AskMusicToolbarServerButtonsFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.last().index + 1,
                "invoke-static { p1 }, $EXTENSION_TOOLBAR_CLASS->showToolbarButton(Landroid/view/Menu;)V"
            )
        }
    }
}
