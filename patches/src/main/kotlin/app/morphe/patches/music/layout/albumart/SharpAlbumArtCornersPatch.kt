/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6651
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.albumart

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/SharpAlbumArtCornersPatch;"

@Suppress("unused")
val sharpAlbumArtCornersPatch = patch(
    name = "Sharp album art corners",
    description = "Adds an option to show the album art of the player with square corners."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_sharp_album_art_corners", summary = true)
        )

        // The player card that holds the artwork rounds its corners.
        WatchWhileLayoutConstructorFingerprint.method.hookGetDimensionPixelSize(TYPED_ARRAY_CLASS)

        // The artwork pages shown while swiping to another track round their corners too.
        SwipeableThumbnailAdapterConstructorFingerprint.method.hookGetDimensionPixelSize(RESOURCES_CLASS)
    }
}

/**
 * Replaces every getDimensionPixelSize call of the method with a static extension call
 * that takes the same arguments.
 */
private fun MutableMethod.hookGetDimensionPixelSize(definingClass: String) {
    findInstructionIndicesReversedOrThrow(
        methodCall(definingClass = definingClass, name = "getDimensionPixelSize")
    ).forEach { index ->
        val instruction = getInstruction(index)
        val parameters = instruction.getReference<MethodReference>()!!.parameterTypes.joinToString("")
        val registers = instruction.registersUsed.joinToString { "v$it" }

        replaceInstruction(
            index,
            "invoke-static { $registers }, " +
                    "$EXTENSION_CLASS->getDimensionPixelSize($definingClass$parameters)I"
        )
    }
}
