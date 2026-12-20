/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6601
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.androidauto

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/AndroidAutoGeminiPatch;"
private const val MEDIA_SESSION_CALLBACK =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoGeminiPatch$MediaSessionCallback;"

/**
 * Gemini chooses the player before the Google app sends a request to YouTube Music's media session.
 * [androidAutoPatch] supplies the clients that search YouTube Music and load saved playlists.
 */
@Suppress("unused")
val androidAutoGeminiPatch = patch(
    name = "Gemini support for Android Auto",
    description = "Adds support for Gemini voice requests in Android Auto, such as \"Hey Google, play ... on Morphe Music\".",
) {
    dependsOn(androidAutoPatch)

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        val requestingApp = PlayFromSearchFingerprint.instructionMatches.last()
        val (requestingAppRegister) = requestingApp.instruction.registersUsed
        val packageNameField = mediaBrowserPackageNameFingerprint(requestingApp.fieldReference.type)
            .instructionMatches.single().fieldReference

        // Start playback on the same media session that received the search.
        PlayFromSearchFingerprint.classDef.addPatchInterface(
            MEDIA_SESSION_CALLBACK, "patch_playFromMediaId", PlayFromMediaIdFingerprint.method,
        )

        val handlePlayFromSearch = "$EXTENSION_CLASS->handlePlayFromSearch(" +
                "${MEDIA_SESSION_CALLBACK}Ljava/lang/String;Landroid/os/Bundle;Ljava/lang/String;)Z"
        // Read the package name before YouTube Music reuses the register to log the query.
        PlayFromSearchFingerprint.method.addInstructions(
            requestingApp.index + 1,
            """
                iget-object t0, v$requestingAppRegister, $packageNameField
                invoke-static { p0, p1, p2, t0 }, $handlePlayFromSearch
                move-result t0
                if-eqz t0, :native_search
                return-void
                :native_search
                nop
            """
        )
    }
}
