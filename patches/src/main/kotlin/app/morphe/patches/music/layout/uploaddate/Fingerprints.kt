/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7018
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.uploaddate

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patches.music.interaction.jam.PlayerMetadataViewsFingerprint
import app.morphe.patches.music.video.information.playerResponseVideoIdMethod
import app.morphe.patches.shared.TextComponentConstructorFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Binds the title and the artist of the current queue item to the player.
 */
internal object PlayerSongBindFingerprint : Fingerprint(
    classFingerprint = PlayerMetadataViewsFingerprint,
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        // Queue item.
        methodCall(name = "get", parameters = listOf(), returnType = "Ljava/lang/Object;"),
        checkCast("L", location = MatchAfterWithin(3))
    )
)

/**
 * Binds the title and the artist of a player response to the player, if the queue is not loaded yet.
 */
internal object PlayerResponseSongBindFingerprint : Fingerprint(
    classFingerprint = PlayerMetadataViewsFingerprint,
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        // Title.
        methodCall(
            definingClass = { playerResponseVideoIdMethod.definingClass },
            parameters = listOf(),
            returnType = "Ljava/lang/String;"
        )
    )
)

/**
 * Creates the Litho text of a text component. Sets the text, and the line limit if the component has one.
 */
internal object TextComponentMaxLinesFingerprint : Fingerprint(
    classFingerprint = TextComponentConstructorFingerprint,
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        // Text.
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Ljava/lang/CharSequence;"),
        // The line limit is set only if it's more than zero.
        opcode(Opcode.IF_LEZ),
        methodCall(returnType = "I", parameters = listOf(), location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IPUT, type = "I", location = MatchAfterImmediately())
    )
)

internal object MenuHeaderConstructorFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "music_menu_title")
    )
)

/**
 * Binds the title and the artist to the header of a native menu.
 */
internal object MenuHeaderBindFingerprint : Fingerprint(
    classFingerprint = MenuHeaderConstructorFingerprint,
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(
        // Starts the marquee of the artist.
        methodCall(smali = "Landroid/widget/TextView;->setSelected(Z)V")
    )
)
