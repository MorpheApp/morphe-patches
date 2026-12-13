/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6359
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.sleeptimer

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import com.android.tools.smali.dexlib2.AccessFlags

/**
 * Shows the player settings menu. The class has the menus of the current video.
 */
internal object PlayerSettingsMenuShowFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "I", "Ljava/util/Set;")
)

/**
 * Merges the menu of the video with the menu of the player. Its type is the type of the menus.
 */
internal object PlayerSettingsMenuMergeFingerprint : Fingerprint(
    classFingerprint = PlayerSettingsMenuShowFingerprint,
    accessFlags = listOf(AccessFlags.STATIC),
    returnType = "L",
    parameters = listOf("L", "L")
)

internal object PlayerSettingsMenuConstructorFingerprint : Fingerprint(
    classFingerprint = PlayerSettingsMenuShowFingerprint,
    name = "<init>",
    filters = listOf(
        methodCall(smali = "Ljava/lang/Object;-><init>()V")
    )
)
