/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.video.speed.custom

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.OpcodesFilter
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.youtube.shared.InitializePlaybackSpeedValuesFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object AudioTrackOldBottomSheetFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "Z"
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "Z"
        ),
        string("AUDIO_TRACKS_MENU_BOTTOM_SHEET_FRAGMENT"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("L", "Ljava/lang/String;"),
            returnType = "V"
        ),
    )
)

internal object ShowOldPlaybackSpeedMenuFingerprint : Fingerprint(
    classFingerprint = InitializePlaybackSpeedValuesFingerprint,
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "varispeed_unavailable_message"),
        opcode(Opcode.RETURN_VOID),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this"
        )
    )
)

/**
 * Looks up the playback speed in the speeds of the old playback speed menu,
 * and updates the playback speed item of the player settings menu with its index.
 */
internal object PlaybackSpeedItemSpeedFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("[L", "F"),
    filters = listOf(
        methodCall(
            definingClass = "Ljava/lang/Float;",
            name = "compare"
        ),
        methodCall(reference = { InitializePlaybackSpeedValuesFingerprint.originalMethod })
    )
)

/**
 * Sets the text of the playback speed item of the player settings menu.
 */
internal object PlaybackSpeedItemTextFingerprint : Fingerprint(
    classFingerprint = InitializePlaybackSpeedValuesFingerprint,
    parameters = listOf("[L", "I"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        string("menu_item_playback_speed")
    )
)

internal object ServerSideMaxSpeedFeatureFlagFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    filters = listOf(
        literal(45719140L)
    )
)

internal object FlyoutMenuNonLegacyFeatureFlagFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        literal(45731126)
    )
)

internal object SpeedArrayGeneratorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "[L",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            name = "size",
            returnType = "I"
        ),
        newInstance("Ljava/text/DecimalFormat;"),
        string("0.0#"),
        literal(7),
        opcode(Opcode.NEW_ARRAY),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            type = "[F"
        )
    )
)

internal object TapAndHoldSpeedFingerprint : Fingerprint(
    name = "run",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/os/Handler;"
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/os/Handler;->removeCallbacks(Ljava/lang/Runnable;)V"
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "Z"
        ),
        opcode(Opcode.IF_EQZ),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            type = "Z"
        ),
        opcode(Opcode.IF_NEZ),
        opcode(Opcode.IGET_OBJECT),
        literal(2.0f)
    )
)

/**
 * Checks if the audio offload supports changing the playback speed.
 */
internal object AudioOffloadVariableRateSupportedFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        string("offloadVariableRateSupported")
    )
)

/**
 * Checks if the audio offload is enabled.
 */
internal object AudioOffloadEnabledFingerprint : Fingerprint(
    classFingerprint = AudioOffloadVariableRateSupportedFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = OpcodesFilter.opcodesToFilters(
        Opcode.INVOKE_VIRTUAL,
        Opcode.MOVE_RESULT_OBJECT,
        Opcode.IGET_BOOLEAN,
        Opcode.CONST_4,
        Opcode.IF_NEZ,
        Opcode.IGET_BOOLEAN,
        Opcode.CONST_4,
        Opcode.IF_NEZ,
        Opcode.INVOKE_VIRTUAL,
        Opcode.MOVE_RESULT_OBJECT,
        Opcode.IGET_BOOLEAN
    )
)

private const val PLAYER_OVERLAYS_LAYOUT_CLASS =
    "Lcom/google/android/apps/youtube/app/common/player/overlay/YouTubePlayerOverlaysLayout;"

/**
 * Adds the overlays of a player response to the player. The player has two layers of overlays,
 * each a map from the overlay key to the overlay, and each layer is added with its own call.
 */
internal object PlayerOverlayLayersFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = PLAYER_OVERLAYS_LAYOUT_CLASS,
            type = "Ljava/util/Map;"
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = PLAYER_OVERLAYS_LAYOUT_CLASS,
            parameters = listOf("Ljava/util/List;", "Ljava/util/Map;"),
            returnType = "V",
            location = MatchAfterWithin(5)
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = PLAYER_OVERLAYS_LAYOUT_CLASS,
            type = "Ljava/util/Map;",
            location = MatchAfterWithin(10)
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = PLAYER_OVERLAYS_LAYOUT_CLASS,
            parameters = listOf("Ljava/util/List;", "Ljava/util/Map;"),
            returnType = "V",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Adds overlays to one layer of the player, skipping the overlays whose key the layer already has.
 */
internal object AddPlayerOverlaysFingerprint : Fingerprint(
    definingClass = PLAYER_OVERLAYS_LAYOUT_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/util/List;", "Ljava/util/Map;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            smali = "Ljava/util/Map;->keySet()Ljava/util/Set;"
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            smali = "Ljava/util/Set;->contains(Ljava/lang/Object;)Z"
        )
    )
)
