/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1994
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.returnyoutubedislike

import app.morphe.patcher.patch.patch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoIdHook
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.shared.layout.returnyoutubedislike.hookLikeDislikeButtons
import app.morphe.patches.shared.layout.returnyoutubedislike.hookVoteRequests
import app.morphe.patches.shared.layout.returnyoutubedislike.returnYouTubeDislikePreferences
import app.morphe.patches.shared.misc.litho.hosts.lithoHostsPatch
import app.morphe.patches.shared.misc.textcomponent.hookSpannableString
import app.morphe.patches.shared.misc.textcomponent.textComponentPatch

private val returnYouTubeDislikeResourcePatch = patch {
    dependsOn(settingsPatch)

    execute {
        PreferenceScreen.RETURN_YOUTUBE_DISLIKE.addPreferences(
            *returnYouTubeDislikePreferences()
        )
    }
}

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/ReturnYouTubeDislikePatch;"

val returnYouTubeDislikePatch = patch(
    name = "Return YouTube Dislike",
    description = "Adds an option to show the dislike count of tracks with Return YouTube Dislike.",
) {
    dependsOn(
        returnYouTubeDislikeResourcePatch,
        settingsPatch,
        musicVideoInformationPatch,
        textComponentPatch,
        // Reads the texts drawn by the Litho hosts of the buttons.
        lithoHostsPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        // Send the votes of the like, dislike and remove like button clicks to the API.
        hookVoteRequests(EXTENSION_CLASS)

        // region Hook code for creation and cached lookup of text Spans.

        hookSpannableString(
            classDescriptor = EXTENSION_CLASS,
            overrideSpan = true
        )

        // endregion

        // region Inject newVideoLoaded event handler to update dislikes when a new track is loaded.

        musicVideoIdHook("$EXTENSION_CLASS->newVideoLoaded(Ljava/lang/String;)V")

        // endregion

        hookLikeDislikeButtons(EXTENSION_CLASS)
    }
}
