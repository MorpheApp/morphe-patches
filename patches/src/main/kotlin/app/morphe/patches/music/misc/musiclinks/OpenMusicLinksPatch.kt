/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5669
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.musiclinks

import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.xml.XmlElement
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC

private const val EXTENSION_ACTIVITY =
    "app.morphe.extension.music.patches.musiclinks.OpenMusicLinksActivity"

/**
 * Android cannot verify that the app owns the domains of the services, so the user turns the
 * links on once in the system "Open by default" settings of the app. If the app of a service is
 * installed, its own verified links take precedence, and the share sheet entry still works.
 */
@Suppress("unused")
val openMusicLinksPatch = patch(
    name = "Open other music player links",
    description = "Opens Spotify, Apple Music and Deezer song, album and artist links in YouTube Music. " +
        "The links must be turned on in the \"Open by default\" settings of the app. " +
        "Root installation is not supported.",
    // The share menu lists the app for all shared text, including text without a link.
    default = false,
) {
    dependsOn(
        sharedExtensionPatch,
        // Adds the strings of the extension.
        settingsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        resourceXml("AndroidManifest.xml").use { manifest ->
            manifest.elements("application").first().appendChild("activity") {
                setAttribute("android:name", EXTENSION_ACTIVITY)
                setAttribute("android:exported", "true")
                setAttribute("android:label", "@string/morphe_music_open_music_links_share_label")
                setAttribute("android:theme", "@android:style/Theme.Translucent.NoTitleBar")
                setAttribute("android:excludeFromRecents", "true")
                setAttribute("android:noHistory", "true")
                // Opens on top of the app with the link instead of bringing YouTube Music forward.
                setAttribute("android:taskAffinity", "")

                // Spotify song, album and artist links, such as open.spotify.com/track/<id>
                // or open.spotify.com/intl-fr/album/<id>. Playlist links of all services stay with
                // the app of the service or the browser.
                addIntentFilter(
                    "android.intent.action.VIEW",
                    browsable = true,
                    listOf("android:scheme" to "https", "android:host" to "open.spotify.com") +
                        listOf("track", "album", "artist").flatMap { type ->
                            listOf(
                                "android:pathPrefix" to "/$type/",
                                "android:pathPattern" to "/intl-.*/$type/.*"
                            )
                        }
                )

                // Apple Music links, such as music.apple.com/fr/song/<name>/<id>.
                addIntentFilter(
                    "android.intent.action.VIEW",
                    browsable = true,
                    listOf("android:scheme" to "https", "android:host" to "music.apple.com") +
                        listOf("song", "album", "artist").map { type ->
                            "android:pathPattern" to "/.*/$type/.*"
                        }
                )

                // Deezer links, such as deezer.com/track/<id> or www.deezer.com/fr/album/<id>.
                addIntentFilter(
                    "android.intent.action.VIEW",
                    browsable = true,
                    listOf(
                        "android:scheme" to "https",
                        "android:host" to "deezer.com",
                        "android:host" to "www.deezer.com"
                    ) + listOf("track", "album", "artist").flatMap { type ->
                        listOf(
                            "android:pathPrefix" to "/$type/",
                            "android:pathPattern" to "/.*/$type/.*"
                        )
                    }
                )

                // Short links. They can also lead to a playlist,
                // which the extension then hands back to the app of the service or the browser.
                addIntentFilter(
                    "android.intent.action.VIEW",
                    browsable = true,
                    listOf(
                        "android:scheme" to "https",
                        "android:host" to "spotify.link",
                        "android:host" to "spotify.app.link",
                        "android:host" to "link.deezer.com"
                    )
                )

                // Links shared as text, for apps that open links in their own browser.
                addIntentFilter(
                    "android.intent.action.SEND",
                    browsable = false,
                    listOf("android:mimeType" to "text/plain")
                )
            }
        }
    }
}

/**
 * Adds an intent filter with the default category, and a data element for each attribute in [data].
 */
private fun XmlElement.addIntentFilter(
    action: String,
    browsable: Boolean,
    data: List<Pair<String, String>>
) {
    appendChild("intent-filter") {
        appendChild("action") {
            setAttribute("android:name", action)
        }
        appendChild("category") {
            setAttribute("android:name", "android.intent.category.DEFAULT")
        }
        if (browsable) {
            appendChild("category") {
                setAttribute("android:name", "android.intent.category.BROWSABLE")
            }
        }
        data.forEach { (name, value) ->
            appendChild("data") {
                setAttribute(name, value)
            }
        }
    }
}
