package app.morphe.patches.music.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

internal object Constants {
    val COMPATIBILITY_YOUTUBE_MUSIC = Compatibility(
        name = "YouTube Music",
        packageName = "com.google.android.apps.youtube.music",
        apkFileType = ApkFileType.APK_REQUIRED,
        appIconColor = 0xFF0000,
        signatures = setOf(
            // Android 13+
            "6a2f65ec694a6a632acdcb5080912a565f903d4b8d83f0eb8e44fbdf2660d8e1",
            // Android 7+
            "a2a1ad7ba7f41dfca4514e2afeb90691719af6d0fdbed4b09bbf0ed897701ceb"
        ),
        targets = listOf(
            AppTarget(
                version = "9.47.52",
                minSdk = 28,
                isExperimental = true,
            ),
            AppTarget(
                version = "9.46.55",
                minSdk = 28,
                isExperimental = true,
            ),
            AppTarget(
                version = "9.45.52",
                minSdk = 28,
                isExperimental = true,
            ),
            AppTarget(
                version = "9.44.52",  // Last version for Android 8.0
                minSdk = 26,
                isExperimental = true,
            ),
            AppTarget(
                version = "9.30.53",
                minSdk = 26
            ),
            AppTarget(
                version = "9.20.53",
                minSdk = 26
            ),
            AppTarget(
                version = "9.15.51",
                minSdk = 26
            )
        )
    )

    /**
     * Versions for the `No automatic mix` patch. The queue code of older versions is different.
     */
    val COMPATIBILITY_YOUTUBE_MUSIC_NO_AUTOMATIC_MIX = Compatibility(
        name = "YouTube Music",
        packageName = "com.google.android.apps.youtube.music",
        apkFileType = COMPATIBILITY_YOUTUBE_MUSIC.apkFileType,
        appIconColor = COMPATIBILITY_YOUTUBE_MUSIC.appIconColor,
        signatures = COMPATIBILITY_YOUTUBE_MUSIC.signatures,
        targets = COMPATIBILITY_YOUTUBE_MUSIC.targets.filter {
            it.version in setOf("9.46.51", "9.45.51", "9.44.52")
        }
    )
}
