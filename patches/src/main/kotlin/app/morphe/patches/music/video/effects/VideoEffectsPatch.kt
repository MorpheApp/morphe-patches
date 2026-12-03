/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5137
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.effects

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patches.music.interaction.downloads.MenuItemClickFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoIdHook
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstanceFingerprint
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.videoeffects.videoEffectsPatch
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/VideoEffectMenuPatch;"

@Suppress("unused")
val videoEffectsPatch = videoEffectsPatch(
    description = "Adds an option to change the colors of videos or add visual effects, such as black and white.",
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            musicVideoInformationPatch,
            fixProtoLibraryPatch
        )

        compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    },
    preferenceScreen = PreferenceScreen.VIDEO_PICTURE,
    hookVideoId = ::musicVideoIdHook,
    executeBlock = {
        PreferenceScreen.VIDEO_PICTURE.addPreferences(
            SwitchPreference("morphe_music_video_effect_menu", titleKey = "morphe_show_video_effect_menu_title", summary = true)
        )

        // Quality is only present in video mode.
        addPlayerMenuItem(EXTENSION_CLASS, "VideoEffect", "getVideoEffectMenuItem", "addVideoEffectMenuItem")
    }
)

/** Appends a native menu provider result and dispatches clicks on its renderer. */
internal fun addPlayerMenuItem(extension: String, name: String, getItem: String, addItem: String) {
    PlayerMenuAppItemsFingerprint.let {
        it.clearMatch()
        val menuItemType = it.instructionMatches.last().methodReference.returnType
        val menuItemDefaultInstance =
            protoDefaultInstanceFingerprint(menuItemType).instructionMatches.first().fieldReference

        val addMenuItemMethod = it.classDef.addMethod(
            name = "patch_add${name}MenuItem",
            accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
            returnType = "Ljava/util/List;",
            parameters = listOf("Ljava/util/List;"),
            smali = """
                invoke-static { p0 }, $extension->$getItem(Ljava/util/List;)[B
                move-result-object v0
                if-eqz v0, :no_item
                sget-object v1, $menuItemDefaultInstance
                invoke-static { v1, v0 }, ${parseByteArrayMethodRef.get()!!}
                move-result-object v0
                invoke-static { p0, v0 }, $extension->$addItem(Ljava/util/List;Ljava/lang/Object;)Ljava/util/List;
                move-result-object p0
                :no_item
                return-object p0
            """
        )

        it.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                // The loop jumps to the return when it ends, so the code goes at its label.
                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$register }, $addMenuItemMethod
                        move-result-object v$register
                    """
                )
            }
        }
    }

    // The item has no command, so the app only closes the menu when it is clicked.
    MenuItemClickFingerprint.let {
        val menuItemField = it.instructionMatches.first().fieldReference

        it.method.addInstructions(
            0,
            """
                iget-object v0, p0, $menuItemField
                invoke-static { v0 }, $extension->onMenuItemClick(Ljava/lang/Object;)V
            """
        )
    }
}
