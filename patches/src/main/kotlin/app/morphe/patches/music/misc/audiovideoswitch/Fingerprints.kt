/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

private const val AUDIO_VIDEO_SWITCH_VIEW =
    "Lcom/google/android/apps/youtube/music/player/audiovideoswitcher/ui/AudioVideoSwitcherToggleView;"

/**
 * The wrapper every part of the app reads its preferences through.
 */
internal object SharedPreferencesGetBooleanFingerprint : Fingerprint(
    interfaces = listOf("Landroid/content/SharedPreferences;"),
    name = "getBoolean",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Ljava/lang/String;", "Z")
)

/**
 * Preferences that prefix every key with the account, like 'Don't play music videos'.
 */
internal object AccountPreferencesConstructorFingerprint : Fingerprint(
    classFingerprint = SharedPreferencesGetBooleanFingerprint,
    name = "<init>",
    returnType = "V",
)

internal object AudioVideoSwitchViewOnFinishInflateFingerprint : Fingerprint(
    definingClass = AUDIO_VIDEO_SWITCH_VIEW,
    name = "onFinishInflate",
    returnType = "V",
    parameters = listOf()
)

/**
 * Dims the switch if the track has no other version, and sets if the switch is available.
 */
internal object AudioVideoSwitchSetAvailableFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        methodCall(
            definingClass = AUDIO_VIDEO_SWITCH_VIEW,
            name = "setAlpha",
            parameters = listOf("F"),
            returnType = "V"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = AUDIO_VIDEO_SWITCH_VIEW,
            type = "Z"
        )
    )
)

/**
 * Icon colors of the switch, dimmed if the switch is not available. YouTube Music 9.30+.
 */
internal object AudioVideoSwitchIconTintFingerprint : Fingerprint(
    definingClass = AUDIO_VIDEO_SWITCH_VIEW,
    returnType = "Landroid/content/res/ColorStateList;",
    parameters = listOf("Z"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            type = "Z"
        )
    )
)

/**
 * A transport command of the media session, such as from the notification or a headset.
 */
internal fun mediaSessionCallbackFingerprint(name: String, parameters: List<String>) = Fingerprint(
    superclass = $$"Landroid/media/session/MediaSession$Callback;",
    name = name,
    returnType = "V",
    parameters = parameters
)
