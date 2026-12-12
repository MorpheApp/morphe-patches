/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.gemini

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.misc.mediabrowser.mediaBrowserPackageNameFingerprint
import app.morphe.patches.music.misc.mediabrowser.musicBrowserPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/GeminiSupportPatch;"
private const val MEDIA_SESSION_CALLBACK =
    $$"Lapp/morphe/extension/music/patches/GeminiSupportPatch$MediaSessionCallback;"

/**
 * Gemini chooses the player before the Google app sends a search to the media session.
 * `onPlayFromSearch` can run with or without Android Auto. Opening a link or resuming
 * playback skips this callback.
 */
@Suppress("unused")
val geminiSupportPatch = patch(
    name = "Gemini support",
    description = "Uses YouTube Music's catalog and your saved playlists when Gemini sends a music search to this app.",
) {
    dependsOn(musicBrowserPatch)

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        val caller = PlayFromSearchFingerprint.instructionMatches.last()
        val (callerRegister) = caller.instruction.registersUsed
        val packageNameField = mediaBrowserPackageNameFingerprint(caller.fieldReference.type)
            .instructionMatches.single().fieldReference

        // The hook below passes the callback (p0) to the extension. Expose onPlayFromMediaId
        // on that instance so the extension can play the selected result.
        PlayFromSearchFingerprint.classDef.addPatchInterface(
            MEDIA_SESSION_CALLBACK, "patch_playFromMediaId", PlayFromMediaIdFingerprint.method,
        )

        // Read the caller's package while the register still holds the caller object
        // and the extras still contain the original search fields.
        PlayFromSearchFingerprint.method.addInstructions(
            caller.index + 1,
            """
                iget-object t0, v$callerRegister, $packageNameField
                invoke-static { p0, p1, p2, t0 }, $EXTENSION_CLASS->handlePlayFromSearch(${MEDIA_SESSION_CALLBACK}Ljava/lang/String;Landroid/os/Bundle;Ljava/lang/String;)Z
                move-result t0
                if-eqz t0, :native_search
                return-void
                :native_search
                nop
            """
        )
    }
}
