/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.downloads

import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_37_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_44_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import java.util.logging.Logger

@Suppress("unused")
val downloadsPatch = patch(
    name = "Downloads",
    description = "Adds options to choose the folder and file name of downloaded images and videos, " +
            "to download videos that Reddit offers no download for, such as the videos of some subreddits " +
            "and videos in comments, and to download every item of a gallery post. " +
            "Downloading videos in comments works with Reddit 2026.37.0 and newer, " +
            "and downloading every item of a gallery works with Reddit 2026.44.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        val logger = Logger.getLogger(this::class.java.name)

        hookDownloadLocation()
        hookVideoDownloads()

        if (is_2026_37_0_or_greater) {
            hookCommentVideoDownloads()
        } else {
            logger.warning("Downloading videos in comments does not work with Reddit 2026.36.0 and earlier")
        }

        if (is_2026_44_0_or_greater) {
            hookDownloadAllFromGallery()
        } else {
            logger.warning("Downloading every item of a gallery does not work with Reddit 2026.43.0 and earlier")
        }
    }
}
