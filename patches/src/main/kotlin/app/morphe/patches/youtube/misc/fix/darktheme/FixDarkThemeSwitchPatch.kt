/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.darktheme

import app.morphe.patcher.patch.patch
import app.morphe.patches.youtube.misc.playservice.is_21_24_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.util.insertLiteralOverride

internal val fixDarkThemeSwitchPatch = patch(
    description = "Fixes dark theme setting does nothing on Android 9 and lower."
) {
    dependsOn(versionCheckPatch)

    execute {
        if (is_21_24_or_greater) return@execute

        // Android 9 and lower has a dark theme switch in the General settings instead of
        // the appearance list. If the server enables it (usually after the first restart),
        // the theme of the switch is cached and then always read from the cache,
        // but the switch saves only to the theme settings and never updates the cache.
        // Turning the switch on or off then does nothing.
        // The theme is always read from the theme settings, as if the server does not enable it.
        DarkThemeSwitchThemeFingerprint.let {
            it.method.insertLiteralOverride(
                it.instructionMatches.first().index,
                false
            )
        }
    }
}
