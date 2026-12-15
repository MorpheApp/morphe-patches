/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.musiclinks

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/musiclinks/ShareMusicServiceLinksPatch;"
private const val EXTENSION_ACTIVITY =
    "app.morphe.extension.music.patches.musiclinks.ShareMusicServiceLinkActivity"

@Suppress("unused")
val shareMusicServiceLinksPatch = patch(
    name = "Share links of other music services",
    description = "Adds a button to the system share sheet of songs that copies the Spotify, " +
        "Apple Music, Deezer or TIDAL link of the song.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        CreateChooserFingerprint.matchAll()
            .filterNot { it.classDef.type.startsWith("Lapp/morphe/extension/") }
            .forEach { it.method.addShareButtons() }

        resourceXml("AndroidManifest.xml").use { manifest ->
            manifest.appendActivityWithoutLayout(
                EXTENSION_ACTIVITY,
                "@string/morphe_music_share_music_service_link_share_button"
            ) {
                // Opened by the share sheet of the app only.
                setAttribute("android:exported", "false")
            }
        }
    }
}

/**
 * Adds the button to each system share sheet the method creates.
 */
private fun MutableMethod.addShareButtons() {
    implementation!!.instructions
        .withIndex()
        .filter { (_, instruction) ->
            instruction.getReference<MethodReference>()?.let {
                it.definingClass == INTENT_CLASS && it.name == CREATE_CHOOSER_NAME
            } == true
        }
        .map { (index, _) -> index + 1 }
        // A share sheet the app does not keep is not opened.
        .filter { getInstruction(it).opcode == Opcode.MOVE_RESULT_OBJECT }
        .reversed()
        .forEach { moveResultIndex ->
            val chooserRegister = getInstruction<OneRegisterInstruction>(moveResultIndex).registerA
            addInstruction(
                moveResultIndex + 1,
                "invoke-static { v$chooserRegister }, $EXTENSION_CLASS->addShareButton(Landroid/content/Intent;)V"
            )
        }
}
