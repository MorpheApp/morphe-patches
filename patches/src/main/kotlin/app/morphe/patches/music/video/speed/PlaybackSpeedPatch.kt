/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3295
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.speed

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.music.interaction.downloads.MusicMenuBottomSheetItemsFingerprint
import app.morphe.patches.music.layout.hide.flyoutmenu.MenuItemIconFingerprint
import app.morphe.patches.music.misc.playservice.is_9_35_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.misc.playermenu.addPlayerMenuItem
import app.morphe.patches.music.misc.playermenu.playerMenuItemPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.video.information.addExoPlayerHooks
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/PlaybackSpeedPatch;"

private const val MENU_EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/PlaybackSpeedMenuPatch;"

private val playbackSpeedIconResourcePatch = patch {
    execute {
        copyResources("swipecontrols", ResourceGroup("drawable", "morphe_ic_sc_speed.xml"))
    }
}

val playbackSpeedPatch = patch(
    name = "Playback speed",
    description = "Adds options to change the playback speed and pitch of tracks.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        playerMenuItemPatch,
        playbackSpeedIconResourcePatch,
        versionCheckPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_playback_speed_enabled", summary = true),
        )

        addExoPlayerHooks(EXTENSION_CLASS, usePlayerParameters = true)
        val insertSpeed = addPlayerMenuItem(MENU_EXTENSION_CLASS, "PlaybackSpeed")
        MergedPlayerMenuFingerprint.let {
            val appendItems = it.instructionMatches[3]
            val rows = (appendItems.instruction as FiveRegisterInstruction).registerD
            it.method.addInstructionsAtControlFlowLabel(
                appendItems.index,
                """
                    invoke-static/range { v$rows .. v$rows }, $insertSpeed
                    move-result-object v$rows
                """,
            )
        }

        // With the renderer iterator still untouched, check adjacency again:
        // YouTube Music can filter or transform the merged rows before this point.
        // Menu hooks can clone parameters and insert instructions after the shared match was cached.
        MusicMenuBottomSheetItemsFingerprint.clearMatch()
        val legacyMenu = MusicMenuBottomSheetItemsFingerprint.match()
        RenderedPlayerMenuFingerprint.clearMatch()
        val renderedMenu = if (is_9_35_or_greater) RenderedPlayerMenuFingerprint.match() else null
        listOfNotNull(legacyMenu, renderedMenu).distinctBy { it.method }.forEach { match ->
            val iterator = match.instructionMatches.first {
                it.instruction.getReference<MethodReference>()?.name == "iterator"
            }
            val listRegister = when (val call = iterator.instruction) {
                is FiveRegisterInstruction -> call.registerC
                is RegisterRangeInstruction -> call.startRegister
                else -> error("Unexpected player menu iterator: $call")
            }
            val method = match.method
            val firstParameter = method.p0Register
            val register = if (listRegister >= firstParameter) "p${listRegister - firstParameter}" else "v$listRegister"
            method.addInstructionsAtControlFlowLabel(
                iterator.index,
                """
                    invoke-static/range { $register .. $register }, $MENU_EXTENSION_CLASS->positionPlaybackSpeedItem(Ljava/util/List;)Ljava/util/List;
                    move-result-object $register
                """,
            )
        }

        // Replace the icon on our row after binding. The native binder can
        // call setImageDrawable with null when it has no mapping for the enum.
        MenuItemIconFingerprint.let {
            val matches = it.instructionMatches
            val renderer = matches[1].fieldReference
            val iconSet = matches.last().index
            it.method.apply {
                val image = getInstruction<FiveRegisterInstruction>(iconSet).registerC
                val drawableFallback = implementation!!.instructions.withIndex()
                    .drop(iconSet + 1)
                    .firstOrNull { (_, instruction) ->
                        instruction is FiveRegisterInstruction && instruction.registerC == image &&
                            instruction.getReference<MethodReference>()?.let { reference ->
                                reference.definingClass == "Landroid/widget/ImageView;" &&
                                    reference.name == "setImageDrawable"
                            } == true
                    }?.index
                listOfNotNull(drawableFallback, iconSet).forEach { index ->
                    addInstructions(
                        index + 1,
                        """
                            iget-object t0, p0, $renderer
                            invoke-static { t0, v$image }, $MENU_EXTENSION_CLASS->applyPlaybackSpeedIcon(Ljava/lang/Object;Landroid/widget/ImageView;)V
                        """,
                    )
                }
            }
        }

        OpenNativePlaybackSpeedFingerprint.method.apply {
            addInstructions(
                0,
                """
                    invoke-static {}, $MENU_EXTENSION_CLASS->openPlaybackSpeed()Z
                    move-result t0
                    if-eqz t0, :original_action
                    return-void
                """,
                ExternalLabel("original_action", getInstruction(0)),
            )
        }
    }
}
