/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/issues/4955
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.spotify

import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC

private const val EXTENSION_ACTIVITY =
    "app.morphe.extension.music.patches.spotify.OpenSpotifyLinksActivity"

/**
 * Android cannot verify that the app owns the Spotify domains, so the user turns the links on
 * once in the system "Open by default" settings of the app. If the Spotify app is installed,
 * its own verified links take precedence, and the share sheet entry still works.
 */
@Suppress("unused")
val openSpotifyLinksPatch = patch(
    name = "Open Spotify links",
    description = "Opens Spotify song and album links in YouTube Music. " +
        "The links must be turned on in the \"Open by default\" settings of the app."
) {
    dependsOn(
        sharedExtensionPatch,
        // Adds the strings of the extension.
        settingsPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        resourceXml("AndroidManifest.xml").use { manifest ->
            manifest.elements("application").first().appendChild("activity") {
                setAttribute("android:name", EXTENSION_ACTIVITY)
                setAttribute("android:exported", "true")
                setAttribute("android:label", "@string/morphe_music_open_spotify_links_share_label")
                setAttribute("android:theme", "@android:style/Theme.Translucent.NoTitleBar")
                setAttribute("android:excludeFromRecents", "true")
                setAttribute("android:noHistory", "true")
                // Opens on top of the app with the link instead of bringing YouTube Music forward.
                setAttribute("android:taskAffinity", "")

                // Song and album links, such as open.spotify.com/track/<id> or open.spotify.com/intl-fr/album/<id>.
                // Playlist and artist links stay with Spotify or the browser.
                appendChild("intent-filter") {
                    appendChild("action") {
                        setAttribute("android:name", "android.intent.action.VIEW")
                    }
                    appendChild("category") {
                        setAttribute("android:name", "android.intent.category.DEFAULT")
                    }
                    appendChild("category") {
                        setAttribute("android:name", "android.intent.category.BROWSABLE")
                    }
                    appendChild("data") {
                        setAttribute("android:scheme", "https")
                    }
                    appendChild("data") {
                        setAttribute("android:host", "open.spotify.com")
                    }
                    listOf("track", "album").forEach { type ->
                        appendChild("data") {
                            setAttribute("android:pathPrefix", "/$type/")
                        }
                        appendChild("data") {
                            setAttribute("android:pathPattern", "/intl-.*/$type/.*")
                        }
                    }
                }

                // Short links. They can also lead to a playlist or an artist,
                // which the extension then hands back to Spotify or the browser.
                appendChild("intent-filter") {
                    appendChild("action") {
                        setAttribute("android:name", "android.intent.action.VIEW")
                    }
                    appendChild("category") {
                        setAttribute("android:name", "android.intent.category.DEFAULT")
                    }
                    appendChild("category") {
                        setAttribute("android:name", "android.intent.category.BROWSABLE")
                    }
                    appendChild("data") {
                        setAttribute("android:scheme", "https")
                    }
                    listOf("spotify.link", "spotify.app.link").forEach { host ->
                        appendChild("data") {
                            setAttribute("android:host", host)
                        }
                    }
                }

                // Links shared as text, for apps that open links in their own browser.
                appendChild("intent-filter") {
                    appendChild("action") {
                        setAttribute("android:name", "android.intent.action.SEND")
                    }
                    appendChild("category") {
                        setAttribute("android:name", "android.intent.category.DEFAULT")
                    }
                    appendChild("data") {
                        setAttribute("android:mimeType", "text/plain")
                    }
                }
            }
        }
    }
}
