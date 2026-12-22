/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.darktheme

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.literal
import com.android.tools.smali.dexlib2.AccessFlags

/**
 * Returns the app theme of the dark theme switch, used on Android 9 and lower.
 */
internal object DarkThemeSwitchThemeFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        // Feature flag: the dark theme switch value is cached and read from the cache.
        anyInstruction(
            literal(0x10011d9eL), // 20.26
            literal(0x40011d9eL)  // 21.23
        ),
        // Key of the cached dark theme switch value.
        literal(0x41da7L)
    )
)
