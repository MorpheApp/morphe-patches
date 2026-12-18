/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.branding.header

import app.morphe.patcher.anyInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.layout.branding.header.baseChangeHeaderPatch
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private val targetResourceDirectoryNames = mapOf(
    "drawable-hdpi" to "121x36 px",
    "drawable-xhdpi" to "160x48 px",
    "drawable-xxhdpi" to "240x72 px",
    "drawable-xxxhdpi" to "320x96 px"
)

private val variants = arrayOf("dark")
private val logoResourceNames = arrayOf("morphe_header_dark")

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/ChangeHeaderPatch;"

private val changeHeaderBytecodePatch = patch {
    execute {
        // A server flag switches the header to ringo3, the logo without the "Music" text.
        // Older app versions have no ringo3.
        anyInstruction(
            resourceLiteral(ResourceType.DRAWABLE, "action_bar_logo_ringo2"),
            resourceLiteral(
                ResourceType.DRAWABLE,
                "action_bar_logo_ringo3",
                exceptionIfResourceNotFound = false
            )
        ).matchAllMethodIndicesForEach { index ->
            val register = getInstruction<OneRegisterInstruction>(index).registerA

            addInstructions(
                index + 1,
                """
                    invoke-static { v$register }, $EXTENSION_CLASS->getHeaderDrawableId(I)I
                    move-result v$register
                """
            )
        }
    }
}

val changeHeaderPatch = baseChangeHeaderPatch(
    targetResourceDirectoryNames = targetResourceDirectoryNames,
    variants = variants,
    logoResourceNames = logoResourceNames,
    appendVariantToLogo = false,
    preferenceScreen = PreferenceScreen.APPEARANCE,
    block = {
        dependsOn(changeHeaderBytecodePatch)
        compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    }
)
