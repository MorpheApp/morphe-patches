/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6297
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.navigation

/**
 * @return Smali that creates the profile screen of a user, opened at a profile destination.
 *         [nullRegister] is set to null by the smali.
 */
internal fun createProfileScreenInstructions(
    screenRegister: String,
    usernameRegister: String,
    destinationRegister: String,
    nullRegister: String
): String {
    val constructor = ProfileScreenNavigatorFingerprint.instructionMatches[1].methodReference
    // Username and destination, then null for the rest (screen referrer, and CUJ intent since 2026.49.0).
    val arguments = (listOf(screenRegister, usernameRegister, destinationRegister) +
            List(constructor.parameterTypes.size - 2) { nullRegister }).joinToString()
    return """
        new-instance $screenRegister, ${constructor.definingClass}
        const/4 $nullRegister, 0x0
        invoke-direct { $arguments }, $constructor
    """
}
