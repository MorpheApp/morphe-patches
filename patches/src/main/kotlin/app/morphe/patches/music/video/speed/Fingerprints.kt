/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.speed

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.methodCall
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patches.music.layout.hide.flyoutmenu.MenuItemFingerprint
import com.android.tools.smali.dexlib2.AccessFlags

/**
 * Click of the playback speed button of the player, such as for podcasts.
 * Shows the playback speed sheet of the app, or a dialog if the speed can't be changed.
 */
internal object PlaybackSpeedButtonClickFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "varispeed_unavailable_message")
    )
)

/**
 * Sets the icon of a native menu item. Both branches continue after the icon is set.
 */
internal object MenuItemSetIconFingerprint : Fingerprint(
    classFingerprint = MenuItemFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/widget/ImageView;->setImageResource(I)V"),
        // No icon.
        methodCall(
            smali = "Landroid/widget/ImageView;->setImageDrawable(Landroid/graphics/drawable/Drawable;)V",
            location = MatchAfterWithin(5)
        )
    )
)
